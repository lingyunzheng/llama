cmake_minimum_required(VERSION 3.18)
project(llama-android)

# ============ 路径配置 ============
# 你的项目结构：
# src/main/cpp/
#   ├── CMakeLists.txt (本文件)
#   ├── llama-android.cpp
#   └── llama.cpp/        (llama.cpp 项目根目录)
#       ├── CMakeLists.txt
#       ├── llama.cpp
#       ├── ggml/
#       ├── examples/llava/
#       └── ...

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)

# 禁用 llama.cpp 的子项目，只编译核心库
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "")
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "")
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "")
set(LLAMA_BUILD_COMMON ON CACHE BOOL "")

# ============ 使用 llama.cpp 的 CMakeLists.txt 作为子项目 ============
# 这是最稳妥的方法 - 让官方的 CMakeLists.txt 处理所有源文件

add_subdirectory(llama.cpp llama_build)

# ============ 包含目录 ============

include_directories(
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/include
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/examples/llava
)

# ============ 源文件列表 ============
# 只包含我们自己的文件和多模态支持文件

set(LLAMA_ANDROID_SOURCES
        llama-android.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/examples/llava/clip.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/examples/llava/llava.cpp
)

# ============ 创建库 ============

add_library(llama-android SHARED ${LLAMA_ANDROID_SOURCES})

# ============ 链接库 ============

# 链接 llama 核心库（通过子项目自动生成）
target_link_libraries(llama-android PRIVATE
        llama
        android
        log
)

# ============ 编译选项 ============

target_compile_options(llama-android PRIVATE
        -fPIC
        -Wall
        -O3
)

# ✅ 修复：针对特定 ABI 的优化（ARM64 不支持 -mfpu）
if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_options(llama-android PRIVATE
            -march=armv8-a
    )
elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
    target_compile_options(llama-android PRIVATE
            -march=armv7-a
            -mfpu=neon
    )
endif()

message(STATUS "Building llama-android for ${ANDROID_ABI}")
