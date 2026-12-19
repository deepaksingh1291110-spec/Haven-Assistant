cmake_minimum_required(VERSION 3.22.1)
project(haven_gguf C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Path to llama.cpp v1.1.1 (cloned by GitHub Actions at build time)
set(LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp" CACHE PATH "Path to llama.cpp")

if(NOT EXISTS "${LLAMA_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp not found at ${LLAMA_DIR}. Clone tag v1.1.1 there first.")
endif()

# Build one self-contained .so (avoids missing shared-library errors on Android)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

# Keep ONLY CPU backend; disable every GPU/NPU/network/server/test target
set(GGML_CPU ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_SYCL OFF CACHE BOOL "" FORCE)
set(GGML_HIP OFF CACHE BOOL "" FORCE)
set(GGML_MUSA OFF CACHE BOOL "" FORCE)
set(GGML_WEBGPU OFF CACHE BOOL "" FORCE)
set(GGML_HEXAGON OFF CACHE BOOL "" FORCE)
set(GGML_RPC OFF CACHE BOOL "" FORCE)
set(GGML_BLAS OFF CACHE BOOL "" FORCE)
set(GGML_CANN OFF CACHE BOOL "" FORCE)
set(GGML_OPENVINO OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_HTTPLIB OFF CACHE BOOL "" FORCE)

# Snapdragon 6 Gen 4 (Cortex-A720 + A520):
# Enables NEON, DotProd, I8MM, FP16. NO +sve and NO +sme (prevents SIGILL).
if(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64" OR ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM" CACHE STRING "" FORCE)
    set(GGML_CPU_AARCH64 ON CACHE BOOL "" FORCE)
    set(GGML_CPU_ARM_ARCH "armv8.6-a+i8mm+dotprod+fp16" CACHE STRING "" FORCE)
    set(HAVEN_ARCH_FLAGS "-march=armv8.6-a+i8mm+dotprod+fp16 -O3 -DNDEBUG")
    set(CMAKE_C_FLAGS_RELEASE "${CMAKE_C_FLAGS_RELEASE} ${HAVEN_ARCH_FLAGS}")
    set(CMAKE_CXX_FLAGS_RELEASE "${CMAKE_CXX_FLAGS_RELEASE} ${HAVEN_ARCH_FLAGS}")
endif()

add_subdirectory("${LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp" EXCLUDE_FROM_ALL)

add_library(haven_gguf SHARED
    gguf_jni.cpp
)

target_include_directories(haven_gguf PRIVATE
    "${LLAMA_DIR}/include"
    "${LLAMA_DIR}/ggml/include"
)

target_link_libraries(haven_gguf PRIVATE
    llama
    ggml
    android
    log
)

# 16KB page-size alignment for Android 15/16
target_link_options(haven_gguf PRIVATE
    "-Wl,-z,max-page-size=16384"
)

# Optional: whisper.cpp offline STT engine (reuses llama.cpp's ggml to avoid duplicate targets)
set(WHISPER_DIR "${CMAKE_CURRENT_SOURCE_DIR}/whisper.cpp" CACHE PATH "Path to whisper.cpp")
if(EXISTS "${WHISPER_DIR}/src/whisper.cpp")
    add_library(haven_whisper SHARED
        whisper_jni.cpp
        "${WHISPER_DIR}/src/whisper.cpp"
    )

    target_include_directories(haven_whisper PRIVATE
        "${WHISPER_DIR}/include"
        "${WHISPER_DIR}/src"
        "${LLAMA_DIR}/ggml/include"
    )

    target_compile_definitions(haven_whisper PRIVATE
        WHISPER_VERSION="1.7"
    )

    target_link_libraries(haven_whisper PRIVATE
        ggml
        android
        log
    )

    target_link_options(haven_whisper PRIVATE
        "-Wl,-z,max-page-size=16384"
    )
else()
    message(WARNING "whisper.cpp not found at ${WHISPER_DIR}; building without haven_whisper STT library.")
endif()
