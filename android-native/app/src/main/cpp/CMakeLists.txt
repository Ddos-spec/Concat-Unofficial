cmake_minimum_required(VERSION 3.22)
project(concat_mobile_whisper LANGUAGES C CXX)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
add_subdirectory(
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../src/patches/whisper-rs-sys/whisper.cpp"
    "${CMAKE_CURRENT_BINARY_DIR}/whisper"
)
add_library(concat_whisper SHARED whisper_jni.cpp)
target_compile_features(concat_whisper PRIVATE cxx_std_17)
target_link_libraries(concat_whisper PRIVATE whisper)
add_subdirectory(rnnoise)
