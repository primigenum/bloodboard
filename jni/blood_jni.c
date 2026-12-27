/* JNI shim between BloodNative (Kotlin) and the Blood C ABI in libteclado_blood.so.
 *
 * Text crosses the JNI boundary as byte arrays carrying standard UTF-8. JNI strings are
 * modified UTF-8 and corrupt non-BMP or NUL-adjacent input, so none of the Get/NewStringUTF
 * entry points are used for words. All calls are made from a single Kotlin engine thread
 * named "blood-engine"; because that single thread serializes every export, the static
 * input/output scratch buffers below are safely reused without per-call heap allocation.
 * Do not call these entry points concurrently or from additional threads.
 *
 * Input scratch is a trio of 4 KiB static buffers (the contextual suggest call needs
 * three inputs at once), with a malloc fallback only when a single input exceeds 4 KiB.
 * Output scratch is one static 64 KiB buffer for every export. If the native call still
 * reports -2, the shim returns NULL without re-running the native call; there is no heap
 * retry buffer.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "teclado_blood.h"

#define BLOOD_JNI_IN_CAP 4096u
#define BLOOD_JNI_OUT_CAP 65536u

static uint8_t g_input_a[BLOOD_JNI_IN_CAP];
static uint8_t g_input_b[BLOOD_JNI_IN_CAP];
static uint8_t g_input_c[BLOOD_JNI_IN_CAP];
static uint8_t g_output[BLOOD_JNI_OUT_CAP];

typedef int64_t (*blood_call_fn)(void *ctx, uint8_t *out, size_t cap);

static int read_byte_array(JNIEnv *env, jbyteArray array, uint8_t *inline_buf, size_t inline_cap,
                           uint8_t **out, size_t *out_len) {
    *out = inline_buf;
    *out_len = 0;
    if (array == NULL) return 1;
    jsize len = (*env)->GetArrayLength(env, array);
    if (len < 0 || (*env)->ExceptionCheck(env)) return -1;
    if (len == 0) return 1;
    uint8_t *buf = inline_buf;
    if ((size_t)len > inline_cap) {
        buf = (uint8_t *)malloc((size_t)len);
        if (buf == NULL) return -1;
    }
    (*env)->GetByteArrayRegion(env, array, 0, len, (jbyte *)buf);
    if ((*env)->ExceptionCheck(env)) {
        if (buf != inline_buf) free(buf);
        return -1;
    }
    *out = buf;
    *out_len = (size_t)len;
    return 1;
}

static void release_byte_array(uint8_t *buf, uint8_t *inline_buf) {
    if (buf != NULL && buf != inline_buf) free(buf);
}

static jbyteArray call_output(JNIEnv *env, blood_call_fn fn, void *ctx) {
    int64_t n = fn(ctx, g_output, sizeof(g_output));
    if (n < 0) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, (jsize)n);
    if (result != NULL && n > 0) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize)n, (const jbyte *)g_output);
    }
    return result;
}

struct predict_ctx {
    uint64_t handle;
    const uint8_t *prefix;
    size_t prefix_len;
};

static int64_t predict_call(void *raw, uint8_t *out, size_t cap) {
    const struct predict_ctx *c = (const struct predict_ctx *)raw;
    return teclado_blood_predict(c->handle, c->prefix, c->prefix_len, out, cap);
}

struct next_words_ctx {
    uint64_t handle;
    const uint8_t *prev;
    size_t prev_len;
    const uint8_t *current;
    size_t current_len;
};

static int64_t next_words_call(void *raw, uint8_t *out, size_t cap) {
    const struct next_words_ctx *c = (const struct next_words_ctx *)raw;
    return teclado_blood_next_words(c->handle, c->prev, c->prev_len, c->current, c->current_len, out, cap);
}

struct autocorrect_ctx {
    uint64_t handle;
    const uint8_t *word;
    size_t word_len;
    uint32_t max_edits;
};

static int64_t autocorrect_call(void *raw, uint8_t *out, size_t cap) {
    const struct autocorrect_ctx *c = (const struct autocorrect_ctx *)raw;
    return teclado_blood_autocorrect(c->handle, c->word, c->word_len, c->max_edits, out, cap);
}

struct suggest_ctx {
    uint64_t handle;
    const uint8_t *text;
    size_t text_len;
    uint32_t max_edits;
    int32_t want_autocorrect;
};

static int64_t suggest_call(void *raw, uint8_t *out, size_t cap) {
    const struct suggest_ctx *c = (const struct suggest_ctx *)raw;
    return teclado_blood_suggest(c->handle, c->text, c->text_len, c->max_edits, c->want_autocorrect, out, cap);
}

struct suggest_ex_ctx {
    uint64_t handle;
    const uint8_t *word;
    size_t word_len;
    const uint8_t *prev;
    size_t prev_len;
    uint32_t max_edits;
    int32_t want_autocorrect;
};

static int64_t suggest_ex_call(void *raw, uint8_t *out, size_t cap) {
    const struct suggest_ex_ctx *c = (const struct suggest_ex_ctx *)raw;
    return teclado_blood_suggest_ex(
        c->handle, c->word, c->word_len, c->prev, c->prev_len,
        c->max_edits, c->want_autocorrect, out, cap
    );
}

struct suggest_ex_ctx_call {
    uint64_t handle;
    const uint8_t *word;
    size_t word_len;
    const uint8_t *prev1;
    size_t prev1_len;
    const uint8_t *prev2;
    size_t prev2_len;
    uint32_t max_edits;
    int32_t want_autocorrect;
};

static int64_t suggest_ex_ctx_call(void *raw, uint8_t *out, size_t cap) {
    const struct suggest_ex_ctx_call *c = (const struct suggest_ex_ctx_call *)raw;
    return teclado_blood_suggest_ex_ctx(
        c->handle, c->word, c->word_len, c->prev1, c->prev1_len,
        c->prev2, c->prev2_len, c->max_edits, c->want_autocorrect, out, cap
    );
}

JNIEXPORT jlong JNICALL
Java_primigenum_blood_keyboard_BloodNative_init(JNIEnv *env, jobject thiz, jbyteArray dir) {
    (void)thiz;
    uint8_t *buf = NULL;
    size_t len = 0;
    if (read_byte_array(env, dir, g_input_a, sizeof(g_input_a), &buf, &len) != 1) return 0;
    uint64_t handle = 0;
    int64_t rc = teclado_blood_init(buf, len, &handle);
    release_byte_array(buf, g_input_a);
    if (rc != 0 || handle == 0) return 0;
    return (jlong)handle;
}

JNIEXPORT jbyteArray JNICALL
Java_primigenum_blood_keyboard_BloodNative_predict(JNIEnv *env, jobject thiz, jlong handle, jbyteArray prefix) {
    (void)thiz;
    uint8_t *buf = NULL;
    size_t len = 0;
    if (read_byte_array(env, prefix, g_input_a, sizeof(g_input_a), &buf, &len) != 1) return NULL;
    struct predict_ctx ctx = { (uint64_t)handle, buf, len };
    jbyteArray result = call_output(env, predict_call, &ctx);
    release_byte_array(buf, g_input_a);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_primigenum_blood_keyboard_BloodNative_nextWords(JNIEnv *env, jobject thiz, jlong handle,
                                                     jbyteArray prev, jbyteArray current) {
    (void)thiz;
    uint8_t *prev_buf = NULL;
    uint8_t *current_buf = NULL;
    size_t prev_len = 0;
    size_t current_len = 0;
    if (read_byte_array(env, prev, g_input_a, sizeof(g_input_a), &prev_buf, &prev_len) != 1) return NULL;
    if (read_byte_array(env, current, g_input_b, sizeof(g_input_b), &current_buf, &current_len) != 1) {
        release_byte_array(prev_buf, g_input_a);
        return NULL;
    }
    struct next_words_ctx ctx = { (uint64_t)handle, prev_buf, prev_len, current_buf, current_len };
    jbyteArray result = call_output(env, next_words_call, &ctx);
    release_byte_array(prev_buf, g_input_a);
    release_byte_array(current_buf, g_input_b);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_primigenum_blood_keyboard_BloodNative_autocorrect(JNIEnv *env, jobject thiz, jlong handle,
                                                       jbyteArray word, jint max_edits) {
    (void)thiz;
    uint8_t *buf = NULL;
    size_t len = 0;
    if (read_byte_array(env, word, g_input_a, sizeof(g_input_a), &buf, &len) != 1) return NULL;
    uint32_t edits = max_edits < 0 ? 0u : (uint32_t)max_edits;
    struct autocorrect_ctx ctx = { (uint64_t)handle, buf, len, edits };
    jbyteArray result = call_output(env, autocorrect_call, &ctx);
    release_byte_array(buf, g_input_a);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_primigenum_blood_keyboard_BloodNative_suggest(JNIEnv *env, jobject thiz, jlong handle,
                                                   jbyteArray text, jint max_edits,
                                                   jboolean want_autocorrect) {
    (void)thiz;
    uint8_t *buf = NULL;
    size_t len = 0;
    if (read_byte_array(env, text, g_input_a, sizeof(g_input_a), &buf, &len) != 1) return NULL;
    uint32_t edits = max_edits < 0 ? 0u : (uint32_t)max_edits;
    int32_t want = want_autocorrect != JNI_FALSE ? 1 : 0;
    struct suggest_ctx ctx = { (uint64_t)handle, buf, len, edits, want };
    jbyteArray result = call_output(env, suggest_call, &ctx);
    release_byte_array(buf, g_input_a);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_primigenum_blood_keyboard_BloodNative_suggestEx(JNIEnv *env, jobject thiz, jlong handle,
                                                     jbyteArray word, jbyteArray prev,
                                                     jint max_edits, jboolean want_autocorrect) {
    (void)thiz;
    uint8_t *word_buf = NULL;
    uint8_t *prev_buf = NULL;
    size_t word_len = 0;
    size_t prev_len = 0;
    if (read_byte_array(env, word, g_input_a, sizeof(g_input_a), &word_buf, &word_len) != 1) return NULL;
    if (read_byte_array(env, prev, g_input_b, sizeof(g_input_b), &prev_buf, &prev_len) != 1) {
        release_byte_array(word_buf, g_input_a);
        return NULL;
    }
    uint32_t edits = max_edits < 0 ? 0u : (uint32_t)max_edits;
    int32_t want = want_autocorrect != JNI_FALSE ? 1 : 0;
    struct suggest_ex_ctx ctx = {
        (uint64_t)handle, word_buf, word_len, prev_buf, prev_len, edits, want
    };
    jbyteArray result = call_output(env, suggest_ex_call, &ctx);
    release_byte_array(word_buf, g_input_a);
    release_byte_array(prev_buf, g_input_b);
    return result;
}

JNIEXPORT jbyteArray JNICALL
Java_primigenum_blood_keyboard_BloodNative_suggestExCtx(JNIEnv *env, jobject thiz, jlong handle,
                                                        jbyteArray word, jbyteArray prev1,
                                                        jbyteArray prev2, jint max_edits,
                                                        jboolean want_autocorrect) {
    (void)thiz;
    uint8_t *word_buf = NULL;
    uint8_t *prev1_buf = NULL;
    uint8_t *prev2_buf = NULL;
    size_t word_len = 0;
    size_t prev1_len = 0;
    size_t prev2_len = 0;
    if (read_byte_array(env, word, g_input_a, sizeof(g_input_a), &word_buf, &word_len) != 1) return NULL;
    if (read_byte_array(env, prev1, g_input_b, sizeof(g_input_b), &prev1_buf, &prev1_len) != 1) {
        release_byte_array(word_buf, g_input_a);
        return NULL;
    }
    if (read_byte_array(env, prev2, g_input_c, sizeof(g_input_c), &prev2_buf, &prev2_len) != 1) {
        release_byte_array(word_buf, g_input_a);
        release_byte_array(prev1_buf, g_input_b);
        return NULL;
    }
    uint32_t edits = max_edits < 0 ? 0u : (uint32_t)max_edits;
    int32_t want = want_autocorrect != JNI_FALSE ? 1 : 0;
    struct suggest_ex_ctx_call ctx = {
        (uint64_t)handle, word_buf, word_len, prev1_buf, prev1_len, prev2_buf, prev2_len, edits, want
    };
    jbyteArray result = call_output(env, suggest_ex_ctx_call, &ctx);
    release_byte_array(word_buf, g_input_a);
    release_byte_array(prev1_buf, g_input_b);
    release_byte_array(prev2_buf, g_input_c);
    return result;
}

JNIEXPORT jint JNICALL
Java_primigenum_blood_keyboard_BloodNative_isKnown(JNIEnv *env, jobject thiz, jlong handle,
                                                   jbyteArray word) {
    (void)thiz;
    uint8_t *buf = NULL;
    size_t len = 0;
    if (read_byte_array(env, word, g_input_a, sizeof(g_input_a), &buf, &len) != 1) return -1;
    int64_t rc = teclado_blood_is_known((uint64_t)handle, buf, len);
    release_byte_array(buf, g_input_a);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_primigenum_blood_keyboard_BloodNative_userAdd(JNIEnv *env, jobject thiz, jlong handle,
                                                   jbyteArray word) {
    (void)thiz;
    uint8_t *buf = NULL;
    size_t len = 0;
    if (read_byte_array(env, word, g_input_a, sizeof(g_input_a), &buf, &len) != 1) return -1;
    int64_t rc = teclado_blood_user_add((uint64_t)handle, buf, len);
    release_byte_array(buf, g_input_a);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_primigenum_blood_keyboard_BloodNative_userClear(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    return (jint)teclado_blood_user_clear((uint64_t)handle);
}

JNIEXPORT jint JNICALL
Java_primigenum_blood_keyboard_BloodNative_learn(JNIEnv *env, jobject thiz, jlong handle,
                                                 jbyteArray prev2, jbyteArray prev1,
                                                 jbyteArray next, jint delta) {
    (void)thiz;
    uint8_t *prev2_buf = NULL;
    uint8_t *prev1_buf = NULL;
    uint8_t *next_buf = NULL;
    size_t prev2_len = 0;
    size_t prev1_len = 0;
    size_t next_len = 0;
    if (read_byte_array(env, prev2, g_input_a, sizeof(g_input_a), &prev2_buf, &prev2_len) != 1) {
        return -1;
    }
    if (read_byte_array(env, prev1, g_input_b, sizeof(g_input_b), &prev1_buf, &prev1_len) != 1) {
        release_byte_array(prev2_buf, g_input_a);
        return -1;
    }
    if (read_byte_array(env, next, g_input_c, sizeof(g_input_c), &next_buf, &next_len) != 1) {
        release_byte_array(prev2_buf, g_input_a);
        release_byte_array(prev1_buf, g_input_b);
        return -1;
    }
    uint32_t d = delta < 0 ? 0u : (uint32_t)delta;
    int64_t rc = teclado_blood_learn(
        (uint64_t)handle, prev2_buf, prev2_len, prev1_buf, prev1_len, next_buf, next_len, d
    );
    release_byte_array(prev2_buf, g_input_a);
    release_byte_array(prev1_buf, g_input_b);
    release_byte_array(next_buf, g_input_c);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_primigenum_blood_keyboard_BloodNative_learnClear(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    return (jint)teclado_blood_learn_clear((uint64_t)handle);
}

JNIEXPORT jint JNICALL
Java_primigenum_blood_keyboard_BloodNative_setPersonalization(JNIEnv *env, jobject thiz,
                                                              jlong handle, jboolean enabled) {
    (void)env;
    (void)thiz;
    uint32_t flag = enabled != JNI_FALSE ? 1u : 0u;
    return (jint)teclado_blood_set_personalization((uint64_t)handle, flag);
}

JNIEXPORT void JNICALL
Java_primigenum_blood_keyboard_BloodNative_close(JNIEnv *env, jobject thiz, jlong handle) {
    (void)env;
    (void)thiz;
    teclado_blood_close((uint64_t)handle);
}
