/*
 * dzeck_llama.cpp - JNI bridge between LlamaCppEngine (Kotlin) and llama.cpp.
 *
 * Vendored llama.cpp: app/src/main/cpp/llama.cpp (release v1.1.0, CPU backend).
 *
 * The bridge implements the contract documented in LlamaCppBridge.kt:
 *
 *   nativeCreate()               -> DzeckContext handle
 *   nativeLoadModel(handle, path, n_ctx, threads, gpu_layers)
 *   nativeStartCompletion(handle, request_json)
 *       { "messages": [...], "tools": [...], "options": {...} }
 *       messages: OpenAI chat format (system/user/assistant/tool),
 *       assistant messages may carry "tool_calls"; tool messages carry
 *       "tool_call_id"/"name". Parsed with common_chat_msgs_parse_oaicompat.
 *   nativeNextToken(handle)      -> next visible text delta ("" allowed),
 *                                    NULL when generation finished
 *   nativeFinishReason(handle)   -> stop | tool_calls | length | cancelled | error
 *   nativeToolCallsJson(handle)  -> [{"id","name","arguments"}] or "[]"
 *   nativeStopCompletion(handle) -> request abort (also aborts model loading)
 *   nativeFree(handle)
 *
 * Chat rendering, tool-schema injection, thinking-tag handling and tool-call
 * extraction all run through llama.cpp's common_chat_session - the same
 * engine llama-server uses - so every model family with a supported chat
 * template (Qwen, Hermes, Llama, Gemma, ...) behaves correctly.
 *
 * SECURITY: request_json only ever contains chat content, tool schemas and
 * sampling options. Tool results are untrusted data for the model, never
 * instructions for this bridge.
 */

#include "llama.h"

#include "common.h"
#include "chat.h"
#include "json.h"
#include "sampling.h"

#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "dzeck-llama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// ---------------------------------------------------------------------------
// Context
// ---------------------------------------------------------------------------

struct DzeckContext {
    std::mutex mutex;

    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    common_chat_templates_ptr templates;

    // Loading state (progress callback can abort via stop_requested).
    std::atomic<bool> stop_requested{false};

    // Completion state (guarded by mutex).
    bool generating = false;
    std::string finish_reason;          // "" while running
    std::string pending_delta;          // visible text not yet handed to Kotlin
    std::string tool_calls_json = "[]";
    int max_tokens = 1024;
    int n_generated = 0;

    llama_pos next_pos = 0;             // position for the next processed token

    std::unique_ptr<common_chat_session> session;
    common_sampler * sampler = nullptr;
    common_chat_msg msg_prev;           // last state fed through diffs

    std::string last_error;

    void set_error(const std::string & message) {
        last_error = message;
        LOGE("%s", message.c_str());
    }
};

std::once_flag g_backend_once;

DzeckContext * handle_to_context(jlong handle) {
    auto * context = reinterpret_cast<DzeckContext *>(handle);
    return context; // caller validates
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

std::string json_escape(const std::string & s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (unsigned char c : s) {
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

// Embeds tool-call arguments: raw JSON object when valid, escaped string
// otherwise (the Kotlin parser accepts both forms).
std::string tool_call_arguments_json(const std::string & arguments) {
    if (!arguments.empty() && arguments.front() == '{') {
        try {
            common_json::parse(arguments);
            return arguments;
        } catch (...) {
            // fall through to escaped string
        }
    }
    return "\"" + json_escape(arguments) + "\"";
}

std::string build_tool_calls_json(const std::vector<common_chat_tool_call> & calls) {
    if (calls.empty()) {
        return "[]";
    }
    std::string out = "[";
    for (size_t i = 0; i < calls.size(); ++i) {
        const auto & call = calls[i];
        std::string id = call.id.empty() ? ("call-" + std::to_string(i)) : call.id;
        if (i > 0) out += ",";
        out += "{\"id\":\"" + json_escape(id)
             + "\",\"name\":\"" + json_escape(call.name)
             + "\",\"arguments\":" + tool_call_arguments_json(call.arguments)
             + "}";
    }
    out += "]";
    return out;
}

double json_number(const common_json & parent, const char * key, double fallback) {
    try {
        if (parent.contains(key)) {
            const auto & value = parent.at(key);
            if (value.is_number()) {
                return value.get<double>();
            }
        }
    } catch (...) {
    }
    return fallback;
}

int json_integer(const common_json & parent, const char * key, int fallback) {
    const double value = json_number(parent, key, fallback);
    return static_cast<int>(value);
}

// ---------------------------------------------------------------------------
// Completion lifecycle (all called with context->mutex held)
// ---------------------------------------------------------------------------

void completion_cleanup(DzeckContext * dzeck) {
    if (dzeck->sampler) {
        common_sampler_free(dzeck->sampler);
        dzeck->sampler = nullptr;
    }
    dzeck->session.reset();
    dzeck->generating = false;
    dzeck->pending_delta.clear();
    dzeck->msg_prev = common_chat_msg{};
    dzeck->msg_prev.role = "assistant";
}

// Flushes the chat parser and records the terminal state.
void completion_finalize(DzeckContext * dzeck, const std::string & reason_override) {
    std::string reason = reason_override;
    dzeck->tool_calls_json = "[]";
    if (dzeck->session) {
        try {
            const auto & msg = dzeck->session->finish();
            if (!msg.tool_calls.empty()) {
                dzeck->tool_calls_json = build_tool_calls_json(msg.tool_calls);
                if (reason.empty()) {
                    reason = "tool_calls";
                }
            }
        } catch (const std::exception & e) {
            dzeck->set_error(std::string("chat parse gagal: ") + e.what());
            if (reason.empty()) reason = "error";
        }
    }
    if (reason.empty()) {
        reason = "stop";
    }
    dzeck->finish_reason = reason;
    dzeck->generating = false;
    LOGI("completion finished: %s (%d tokens, tools=%s)",
         reason.c_str(), dzeck->n_generated,
         dzeck->tool_calls_json == "[]" ? "no" : "yes");
}

} // namespace

// ---------------------------------------------------------------------------
// JNI surface
// ---------------------------------------------------------------------------

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeEngineVersion(
        JNIEnv *env, jobject thiz) {
    (void) thiz;
    static const char *kVersion = "dzeck-llama-bridge/2.0 (llama.cpp v1.1.0)";
    return env->NewStringUTF(kVersion);
}

JNIEXPORT jlong JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeCreate(
        JNIEnv *env, jobject thiz) {
    (void) env;
    (void) thiz;
    std::call_once(g_backend_once, [] {
        llama_backend_init();
        LOGI("llama.cpp backend initialized");
    });
    auto * context = new (std::nothrow) DzeckContext();
    if (!context) return 0;
    context->msg_prev.role = "assistant";
    return reinterpret_cast<jlong>(context);
}

static jboolean load_model_locked(
        JNIEnv *env, DzeckContext * dzeck, jstring model_path,
        jint context_length, jint threads, jint gpu_layers) {
    const char * path = env->GetStringUTFChars(model_path, nullptr);
    if (!path) return JNI_FALSE;
    std::string path_str(path);
    env->ReleaseStringUTFChars(model_path, path);

    // Tear down any previous model.
    if (dzeck->ctx) {
        llama_free(dzeck->ctx);
        dzeck->ctx = nullptr;
    }
    if (dzeck->model) {
        llama_model_free(dzeck->model);
        dzeck->model = nullptr;
    }
    dzeck->templates.reset();
    completion_cleanup(dzeck);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = gpu_layers; // 0 on CPU-only builds
    // Progress callback doubles as the cancellation point for long loads.
    model_params.progress_callback = [](float /*progress*/, void * user_data) -> bool {
        auto * d = reinterpret_cast<DzeckContext *>(user_data);
        return !d->stop_requested.load(std::memory_order_relaxed);
    };
    model_params.progress_callback_user_data = dzeck;

    LOGI("loading model: %s (n_ctx=%d, threads=%d)", path_str.c_str(), context_length, threads);

    dzeck->model = llama_model_load_from_file(path_str.c_str(), model_params);
    if (!dzeck->model) {
        dzeck->set_error(dzeck->stop_requested.load()
            ? "Pemuatan model dibatalkan."
            : "Gagal memuat file GGUF: " + path_str);
        return JNI_FALSE;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(context_length > 0 ? context_length : 4096);
    ctx_params.n_batch = 2048;
    ctx_params.n_ubatch = 512;
    ctx_params.n_seq_max = 1;
    ctx_params.n_threads = threads > 0 ? threads : 4;
    ctx_params.n_threads_batch = threads > 0 ? threads : 4;

    dzeck->ctx = llama_init_from_model(dzeck->model, ctx_params);
    if (!dzeck->ctx) {
        dzeck->set_error("Gagal membuat konteks inferensi untuk model.");
        llama_model_free(dzeck->model);
        dzeck->model = nullptr;
        return JNI_FALSE;
    }

    dzeck->templates = common_chat_templates_init(dzeck->model, "");
    if (!dzeck->templates) {
        dzeck->set_error("Gagal menyiapkan chat template model.");
        llama_free(dzeck->ctx);
        dzeck->ctx = nullptr;
        llama_model_free(dzeck->model);
        dzeck->model = nullptr;
        return JNI_FALSE;
    }

    LOGI("model loaded (n_ctx=%u)", ctx_params.n_ctx);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeLoadModel(
        JNIEnv *env, jobject thiz, jlong handle, jstring model_path,
        jint context_length, jint threads, jint gpu_layers) {
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(dzeck->mutex);
    dzeck->stop_requested.store(false);
    dzeck->last_error.clear();
    try {
        return load_model_locked(env, dzeck, model_path, context_length, threads, gpu_layers);
    } catch (const std::exception & e) {
        dzeck->set_error(std::string("Pemuatan model gagal: ") + e.what());
        return JNI_FALSE;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeStartCompletion(
        JNIEnv *env, jobject thiz, jlong handle, jstring request_json) {
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck || !dzeck->model || !dzeck->ctx || !dzeck->templates) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(dzeck->mutex);
    dzeck->last_error.clear();

    if (!dzeck->model || !dzeck->ctx) return JNI_FALSE;

    const char * request_chars = env->GetStringUTFChars(request_json, nullptr);
    if (!request_chars) return JNI_FALSE;
    std::string request_str(request_chars);
    env->ReleaseStringUTFChars(request_json, request_chars);

    try {
        // Reset any previous completion state.
        if (dzeck->generating) {
            completion_finalize(dzeck, "cancelled");
        }
        completion_cleanup(dzeck);

        common_json request = common_json::parse(request_str);
        if (!request.contains("messages")) {
            dzeck->set_error("Permintaan tidak berisi 'messages'.");
            return JNI_FALSE;
        }

        auto messages = common_chat_msgs_parse_oaicompat(request.at("messages"));
        std::vector<common_chat_tool> tools;
        if (request.contains("tools")) {
            const auto & tools_json = request.at("tools");
            if (tools_json.is_array() && tools_json.size() > 0) {
                tools = common_chat_tools_parse_oaicompat(tools_json);
            }
        }

        const common_json * options = nullptr;
        if (request.contains("options") && request.at("options").is_object()) {
            options = &request.at("options");
        }

        common_chat_templates_inputs inputs;
        inputs.messages = std::move(messages);
        inputs.tools = std::move(tools);
        inputs.add_generation_prompt = true;
        inputs.parallel_tool_calls = false;

        dzeck->max_tokens = options ? json_integer(*options, "max_tokens", 1024) : 1024;
        if (dzeck->max_tokens <= 0 || dzeck->max_tokens > 8192) {
            dzeck->max_tokens = 1024;
        }

        const auto * vocab = llama_model_get_vocab(dzeck->model);
        dzeck->session = std::make_unique<common_chat_session>(
            dzeck->templates.get(), vocab, inputs, common_chat_session_params{});

        // Sampling chain: temperature/top_p from the request, then let the
        // chat session inject grammar + tool-call constraints.
        common_params_sampling sampling;
        if (options) {
            sampling.temp = static_cast<float>(json_number(*options, "temperature", 0.7));
            sampling.top_p = static_cast<float>(json_number(*options, "top_p", 0.95));
        }
        dzeck->session->apply_sampling(sampling);
        dzeck->sampler = common_sampler_init(dzeck->model, sampling);
        if (!dzeck->sampler) {
            dzeck->set_error("Gagal menyiapkan sampler.");
            dzeck->session.reset();
            return JNI_FALSE;
        }

        // Tokenize the rendered prompt parts. Template parts are tokenized
        // with parse_special=true so chat-template control tokens become
        // single special tokens; user-input parts keep special-looking text
        // inert (prompt-injection hardening).
        std::vector<llama_token> prompt_tokens;
        const auto & prompt = dzeck->session->prompt();
        for (const auto & part : prompt.parts) {
            if (part.text.empty()) continue;
            std::vector<llama_token> piece_tokens(4096);
            int n = llama_tokenize(vocab, part.text.c_str(),
                                   static_cast<int32_t>(part.text.size()),
                                   piece_tokens.data(),
                                   static_cast<int32_t>(piece_tokens.size()),
                                   /*add_special=*/ false,
                                   /*parse_special=*/ !part.is_input);
            if (n < 0) {
                piece_tokens.resize(-n);
                n = llama_tokenize(vocab, part.text.c_str(),
                                   static_cast<int32_t>(part.text.size()),
                                   piece_tokens.data(),
                                   static_cast<int32_t>(piece_tokens.size()),
                                   false, !part.is_input);
            }
            if (n < 0) {
                dzeck->set_error("Gagal menokenisasi prompt.");
                completion_cleanup(dzeck);
                return JNI_FALSE;
            }
            prompt_tokens.insert(prompt_tokens.end(), piece_tokens.begin(), piece_tokens.begin() + n);
        }

        const uint32_t n_ctx = llama_n_ctx(dzeck->ctx);
        if (prompt_tokens.size() + 8 >= n_ctx) {
            dzeck->set_error("Prompt terlalu panjang untuk panjang konteks model (" +
                             std::to_string(prompt_tokens.size()) + " token).");
            completion_cleanup(dzeck);
            return JNI_FALSE;
        }

        // Fresh KV cache for this request.
        llama_memory_clear(llama_get_memory(dzeck->ctx), true);
        dzeck->next_pos = 0;

        if (!prompt_tokens.empty()) {
            common_batch batch(dzeck->ctx);
            for (size_t i = 0; i < prompt_tokens.size(); ++i) {
                batch.add(prompt_tokens[i], dzeck->next_pos++, /*seq_id=*/0,
                          /*output=*/ i + 1 == prompt_tokens.size());
            }
            if (llama_process(dzeck->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                dzeck->set_error("Gagal memproses prompt (KV cache penuh?).");
                completion_cleanup(dzeck);
                return JNI_FALSE;
            }
        }

        dzeck->generating = true;
        dzeck->finish_reason.clear();
        dzeck->pending_delta.clear();
        dzeck->tool_calls_json = "[]";
        dzeck->n_generated = 0;
        dzeck->msg_prev = common_chat_msg{};
        dzeck->msg_prev.role = "assistant";
        return JNI_TRUE;
    } catch (const std::exception & e) {
        dzeck->set_error(std::string("Gagal menyiapkan completion: ") + e.what());
        completion_cleanup(dzeck);
        return JNI_FALSE;
    }
}

JNIEXPORT jstring JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeNextToken(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return nullptr;
    std::lock_guard<std::mutex> lock(dzeck->mutex);

    if (!dzeck->generating || !dzeck->session || !dzeck->sampler || !dzeck->ctx) {
        return nullptr;
    }
    if (dzeck->stop_requested.load(std::memory_order_relaxed)) {
        completion_finalize(dzeck, "cancelled");
        return nullptr;
    }

    try {
        const auto * vocab = llama_model_get_vocab(dzeck->model);

        // 1. Sample the next token from the last decode's logits.
        llama_token token = common_sampler_sample(dzeck->sampler, dzeck->ctx, -1);
        const bool is_eog = llama_vocab_is_eog(vocab, token);
        common_sampler_accept(dzeck->sampler, token, true);

        std::string delta_out;

        if (!is_eog) {
            // 2. Feed the token through the chat parser and collect the
            //    visible content delta (tool-call and thinking fragments are
            //    consumed by the parser, never shown to the user).
            char piece[512];
            int piece_len = llama_token_to_piece(vocab, token, piece, sizeof(piece),
                                                 /*lstrip=*/0, /*special=*/true);
            if (piece_len < 0) piece_len = 0;

            common_chat_input chunk;
            chunk.append(std::string(piece, static_cast<size_t>(piece_len)), token);
            const auto & msg = dzeck->session->feed(chunk);
            for (const auto & diff : common_chat_msg_diff::compute_diffs(dzeck->msg_prev, msg)) {
                if (!diff.content_delta.empty()) {
                    dzeck->pending_delta += diff.content_delta;
                }
            }
            dzeck->msg_prev = msg;
            dzeck->n_generated++;

            // 3. Feed the sampled token back for the next decode.
            {
                common_batch batch(dzeck->ctx);
                batch.add(token, dzeck->next_pos++, /*seq_id=*/0, /*output=*/ true);
                if (llama_process(dzeck->ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                    completion_finalize(dzeck, "error");
                    dzeck->set_error("Decode gagal (konteks penuh?).");
                }
            }

            // 4. Terminal conditions.
            if (dzeck->generating) {
                if (dzeck->n_generated >= dzeck->max_tokens) {
                    completion_finalize(dzeck, "length");
                } else {
                    for (const auto & stop : dzeck->session->additional_stops()) {
                        if (!stop.empty() && dzeck->pending_delta.find(stop) != std::string::npos) {
                            completion_finalize(dzeck, "stop");
                            break;
                        }
                    }
                }
            }
        } else {
            // EOG: flush the parser and finish.
            completion_finalize(dzeck, "");
        }

        // 5. Hand the pending visible text to Kotlin (empty string keeps the
        //    poll loop alive); NULL only when nothing more will come.
        if (!dzeck->pending_delta.empty()) {
            delta_out = dzeck->pending_delta;
            dzeck->pending_delta.clear();
            return env->NewStringUTF(delta_out.c_str());
        }
        if (dzeck->generating) {
            return env->NewStringUTF("");
        }
        return nullptr;
    } catch (const std::exception & e) {
        dzeck->set_error(std::string("Generasi gagal: ") + e.what());
        completion_finalize(dzeck, "error");
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeFinishReason(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return env->NewStringUTF("error");
    std::lock_guard<std::mutex> lock(dzeck->mutex);
    const std::string reason = dzeck->finish_reason.empty() ? "error" : dzeck->finish_reason;
    return env->NewStringUTF(reason.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeToolCallsJson(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return env->NewStringUTF("[]");
    std::lock_guard<std::mutex> lock(dzeck->mutex);
    return env->NewStringUTF(dzeck->tool_calls_json.c_str());
}

JNIEXPORT void JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeStopCompletion(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) env;
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return;
    // No mutex: must be callable while loadModel/startCompletion run.
    dzeck->stop_requested.store(true, std::memory_order_relaxed);
}

JNIEXPORT jstring JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeLastError(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return nullptr;
    std::lock_guard<std::mutex> lock(dzeck->mutex);
    if (dzeck->last_error.empty()) return nullptr;
    return env->NewStringUTF(dzeck->last_error.c_str());
}

JNIEXPORT void JNICALL
Java_com_dzeck_ailocal_inference_LlamaCppBridge_nativeFree(
        JNIEnv *env, jobject thiz, jlong handle) {
    (void) env;
    (void) thiz;
    auto * dzeck = handle_to_context(handle);
    if (!dzeck) return;
    {
        std::lock_guard<std::mutex> lock(dzeck->mutex);
        completion_cleanup(dzeck);
        if (dzeck->ctx) {
            llama_free(dzeck->ctx);
            dzeck->ctx = nullptr;
        }
        if (dzeck->model) {
            llama_model_free(dzeck->model);
            dzeck->model = nullptr;
        }
        dzeck->templates.reset();
    }
    delete dzeck;
}

} // extern "C"
