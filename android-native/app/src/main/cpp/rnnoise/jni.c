#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <math.h>
#include "rnnoise.h"

enum { FRAME_SIZE = 480 };

/* RNNoise v0.1.1 lazily initializes shared FFT tables on the first frame. */
static pthread_once_t init_once = PTHREAD_ONCE_INIT;

static void initialize_tables(void) {
    DenoiseState *state = rnnoise_create(NULL);
    float silence[FRAME_SIZE] = {0}, output[FRAME_SIZE];
    rnnoise_process_frame(state, output, silence);
    rnnoise_destroy(state);
}

JNIEXPORT jlong JNICALL
Java_org_standalones_concat_spike_RnnoiseDenoiser_createNative(JNIEnv *env, jobject self) {
    (void) env;
    (void) self;
    if (rnnoise_get_frame_size() != FRAME_SIZE || pthread_once(&init_once, initialize_tables)) return 0;
    return (jlong) (intptr_t) rnnoise_create(NULL);
}

JNIEXPORT void JNICALL
Java_org_standalones_concat_spike_RnnoiseDenoiser_destroyNative(JNIEnv *env, jobject self, jlong handle) {
    (void) env;
    (void) self;
    rnnoise_destroy((DenoiseState *) (intptr_t) handle);
}

JNIEXPORT void JNICALL
Java_org_standalones_concat_spike_RnnoiseDenoiser_processNative(
    JNIEnv *env, jobject self, jlong handle, jshortArray pcm
) {
    (void) self;
    jshort samples[FRAME_SIZE];
    float input[FRAME_SIZE], output[FRAME_SIZE];
    (*env)->GetShortArrayRegion(env, pcm, 0, FRAME_SIZE, samples);
    if ((*env)->ExceptionCheck(env)) return;
    for (int i = 0; i < FRAME_SIZE; i++) input[i] = samples[i];
    rnnoise_process_frame((DenoiseState *) (intptr_t) handle, output, input);
    for (int i = 0; i < FRAME_SIZE; i++) {
        const float bounded = fmaxf(-32768.f, fminf(32767.f, output[i]));
        samples[i] = (jshort) lroundf(bounded);
    }
    (*env)->SetShortArrayRegion(env, pcm, 0, FRAME_SIZE, samples);
}
