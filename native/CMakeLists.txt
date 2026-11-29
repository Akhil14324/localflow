cmake_minimum_required(VERSION 3.22.1)
project(localflow_native LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)

# --- whisper.cpp build options (CPU only, no examples, no OpenMP) ---
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
# armv8.2 + fp16 + dotprod (plan M0). Fall back to plain armv8-a via -DLOCALFLOW_ARM_ARCH=armv8-a
if(NOT DEFINED LOCALFLOW_ARM_ARCH)
    set(LOCALFLOW_ARM_ARCH "armv8.2-a+fp16+dotprod")
endif()
set(GGML_CPU_ARM_ARCH ${LOCALFLOW_ARM_ARCH} CACHE STRING "" FORCE)

add_subdirectory(whisper.cpp ${CMAKE_CURRENT_BINARY_DIR}/whisper EXCLUDE_FROM_ALL)

add_library(localflow_jni SHARED whisper_jni.cpp)
target_include_directories(localflow_jni PRIVATE whisper.cpp/include whisper.cpp/ggml/include)
target_link_libraries(localflow_jni whisper log)
target_compile_options(localflow_jni PRIVATE -O3 -fvisibility=hidden)
target_link_options(localflow_jni PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
