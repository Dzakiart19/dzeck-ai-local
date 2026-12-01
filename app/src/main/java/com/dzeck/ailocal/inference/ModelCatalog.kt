package com.dzeck.ailocal.inference

/**
 * A curated GGUF preset that can be downloaded straight from Hugging Face.
 *
 * [url] points at a `resolve/main` URL that redirects to the CDN; OkHttp
 * follows the redirect transparently. [approxSizeBytes] is the authoritative
 * Content-Length observed for that URL, so the disk-space pre-check and the
 * initial progress hint stay honest. [toolFormat] holds the display label
 * used by the Model Store UI ("QWEN", "LLAMA31", "NONE"), matching
 * TOOL_FORMAT_OPTIONS in ModelStoreScreen.kt.
 */
data class CatalogModel(
    val id: String,
    val displayName: String,
    val description: String,
    val url: String,
    val approxSizeBytes: Long,
    val minRamGb: Int,
    val toolFormat: String,
    val supportsToolCalling: Boolean,
    val contextLength: Int,
    val source: String = "Hugging Face"
) {
    /** Human-readable size, formatted like [ModelInfo.sizeLabel]. */
    val sizeLabel: String
        get() = when {
            approxSizeBytes >= 1L shl 30 -> String.format("%.1f GB", approxSizeBytes / 1e9)
            else -> String.format("%.0f MB", approxSizeBytes / 1e6)
        }

    /** File name used when the download is stored in the models directory. */
    val fileName: String
        get() = url.substringAfterLast('/')
}

/**
 * Hand-picked Q4_K_M presets for on-device use. Every URL was verified to
 * resolve with HTTP 200 and the exact Content-Length recorded in
 * [CatalogModel.approxSizeBytes]; entries that could not be verified are
 * not listed. The capability claims (tool format, context length) come
 * from the model cards and stay UNTESTED until verified against the real
 * model - the UI never claims more than that.
 */
object ModelCatalog {

    val MODELS: List<CatalogModel> = listOf(
        CatalogModel(
            id = "qwen2.5-3b-instruct",
            displayName = "Qwen2.5 3B Instruct",
            description = "Serbaguna dan cepat; pilihan utama untuk mode Agen.",
            url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            approxSizeBytes = 2_104_932_768L,
            minRamGb = 6,
            toolFormat = "QWEN",
            supportsToolCalling = true,
            contextLength = 4096
        ),
        CatalogModel(
            id = "qwen2.5-1.5b-instruct",
            displayName = "Qwen2.5 1.5B Instruct",
            description = "Versi Qwen yang lebih ringan untuk perangkat RAM 4 GB.",
            url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            approxSizeBytes = 1_117_320_736L,
            minRamGb = 4,
            toolFormat = "QWEN",
            supportsToolCalling = true,
            contextLength = 4096
        ),
        CatalogModel(
            id = "llama-3.2-3b-instruct",
            displayName = "Llama 3.2 3B Instruct",
            description = "Asisten percakapan Meta yang seimbang antara kualitas dan ukuran.",
            url = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 2_019_377_696L,
            minRamGb = 6,
            toolFormat = "LLAMA31",
            supportsToolCalling = true,
            contextLength = 4096
        ),
        CatalogModel(
            id = "llama-3.2-1b-instruct",
            displayName = "Llama 3.2 1B Instruct",
            description = "Paling ringan dari keluarga Llama; cepat dimuat di perangkat RAM 4 GB.",
            url = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            approxSizeBytes = 807_694_464L,
            minRamGb = 4,
            toolFormat = "LLAMA31",
            supportsToolCalling = true,
            contextLength = 4096
        ),
        CatalogModel(
            id = "qwen2.5-coder-3b-instruct",
            displayName = "Qwen2.5 Coder 3B",
            description = "Dituning untuk pemrograman; membantu menulis dan meninjau kode.",
            url = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            approxSizeBytes = 2_104_932_800L,
            minRamGb = 6,
            toolFormat = "QWEN",
            supportsToolCalling = true,
            contextLength = 4096
        ),
        CatalogModel(
            id = "gemma-2-2b-it",
            displayName = "Gemma 2 2B IT",
            description = "Model kompak Google untuk percakapan umum tanpa tool calling.",
            url = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/main/gemma-2-2b-it-Q4_K_M.gguf",
            approxSizeBytes = 1_708_582_752L,
            minRamGb = 4,
            toolFormat = "NONE",
            supportsToolCalling = false,
            contextLength = 4096
        )
    )
}
