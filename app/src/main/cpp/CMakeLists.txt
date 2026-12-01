# Dzeck AI Local - JNI bridge for llama.cpp (release v1.1.0, CPU backend).
#
# The vendored tree lives in llama.cpp/ (git submodule-style folder, pinned
# to release v1.1.0). The bridge dzeck_llama.cpp links against llama +
# llama-common + ggml and exposes the JNI contract documented in
# LlamaCppBridge.kt.

cmake_minimum_required(VERSION 3.22.1)
project(dzeck_llama LANGUAGES C CXX)

# ---------------------------------------------------------------------------
# llama.cpp configuration: CPU-only, no tools/tests/examples, static libs.
# ---------------------------------------------------------------------------
set(BUILD_SHARED_LIBS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON   ON  CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP          OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL      OFF CACHE BOOL "" FORCE)
set(GGML_CUDA            OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN          OFF CACHE BOOL "" FORCE)
set(GGML_METAL           OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL          OFF CACHE BOOL "" FORCE)
set(GGML_SYCL            OFF CACHE BOOL "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp llama.cpp-build)

# ---------------------------------------------------------------------------
# Bridge library
# ---------------------------------------------------------------------------
add_library(dzeck_llama SHARED dzeck_llama.cpp)

# Match llama.cpp's exception/RTTI settings for the TU that includes its
# headers (the libs themselves are built with their own flags).
set_target_properties(dzeck_llama PROPERTIES
    CXX_STANDARD 17
    CXX_STANDARD_REQUIRED ON
    CXX_EXTENSIONS OFF)

target_compile_options(dzeck_llama PRIVATE -O3 -fvisibility=hidden)

find_library(log-lib log)
target_link_libraries(dzeck_llama
    PRIVATE
        llama-common
        ${log-lib})
