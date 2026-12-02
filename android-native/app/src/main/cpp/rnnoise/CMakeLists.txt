# Xiph RNNoise v0.1.1 with its embedded pretrained model.
set(RNNOISE_SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/xiph" CACHE PATH "Path to RNNoise sources")
add_library(concat_rnnoise SHARED
    jni.c
    "${RNNOISE_SOURCE_DIR}/src/denoise.c"
    "${RNNOISE_SOURCE_DIR}/src/rnn.c"
    "${RNNOISE_SOURCE_DIR}/src/rnn_data.c"
    "${RNNOISE_SOURCE_DIR}/src/rnn_reader.c"
    "${RNNOISE_SOURCE_DIR}/src/pitch.c"
    "${RNNOISE_SOURCE_DIR}/src/kiss_fft.c"
    "${RNNOISE_SOURCE_DIR}/src/celt_lpc.c"
)
target_include_directories(concat_rnnoise PRIVATE "${RNNOISE_SOURCE_DIR}/include" "${RNNOISE_SOURCE_DIR}/src")
set_target_properties(concat_rnnoise PROPERTIES C_VISIBILITY_PRESET hidden)
target_link_libraries(concat_rnnoise PRIVATE m)
