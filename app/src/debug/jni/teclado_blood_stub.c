/* Debug-only x86_64 stub for the Blood C ABI.
 *
 * The x86_64 emulator has no upstream libteclado_blood.so, so this library fails
 * teclado_blood_init() with -1 and the Kotlin engine falls back to UNAVAILABLE
 * without predictions, keeping the keyboard UI usable.
 */
#include <stddef.h>
#include <stdint.h>

#include "teclado_blood.h"

int64_t teclado_blood_init(const uint8_t *dir_ptr, size_t dir_len, uint64_t *out_handle) {
    (void)dir_ptr;
    (void)dir_len;
    (void)out_handle;
    return -1;
}

/* Init always fails, so every handle is invalid and no output buffer is touched. */
int64_t teclado_blood_predict(uint64_t handle, const uint8_t *prefix_ptr, size_t prefix_len,
                              uint8_t *out_ptr, size_t out_len) {
    (void)handle;
    (void)prefix_ptr;
    (void)prefix_len;
    (void)out_ptr;
    (void)out_len;
    return -1;
}

int64_t teclado_blood_next_words(uint64_t handle, const uint8_t *prev_ptr, size_t prev_len,
                                 const uint8_t *current_ptr, size_t current_len,
                                 uint8_t *out_ptr, size_t out_len) {
    (void)handle;
    (void)prev_ptr;
    (void)prev_len;
    (void)current_ptr;
    (void)current_len;
    (void)out_ptr;
    (void)out_len;
    return -1;
}

int64_t teclado_blood_autocorrect(uint64_t handle, const uint8_t *word_ptr, size_t word_len,
                                  uint32_t max_edits, uint8_t *out_ptr, size_t out_len) {
    (void)handle;
    (void)word_ptr;
    (void)word_len;
    (void)max_edits;
    (void)out_ptr;
    (void)out_len;
    return -1;
}

int64_t teclado_blood_suggest(uint64_t handle, const uint8_t *text_ptr, size_t text_len,
                              uint32_t max_edits, int32_t want_autocorrect,
                              uint8_t *out_ptr, size_t out_len) {
    (void)handle;
    (void)text_ptr;
    (void)text_len;
    (void)max_edits;
    (void)want_autocorrect;
    (void)out_ptr;
    (void)out_len;
    return -1;
}

int64_t teclado_blood_suggest_ex(uint64_t handle, const uint8_t *word_ptr, size_t word_len,
                                 const uint8_t *prev_ptr, size_t prev_len, uint32_t max_edits,
                                 int32_t want_autocorrect, uint8_t *out_ptr, size_t out_len) {
    (void)handle;
    (void)word_ptr;
    (void)word_len;
    (void)prev_ptr;
    (void)prev_len;
    (void)max_edits;
    (void)want_autocorrect;
    (void)out_ptr;
    (void)out_len;
    return -1;
}

int64_t teclado_blood_suggest_ex_ctx(uint64_t handle, const uint8_t *word_ptr, size_t word_len,
                                     const uint8_t *prev1_ptr, size_t prev1_len,
                                     const uint8_t *prev2_ptr, size_t prev2_len,
                                     uint32_t max_edits, int32_t want_autocorrect,
                                     uint8_t *out_ptr, size_t out_len) {
    (void)handle;
    (void)word_ptr;
    (void)word_len;
    (void)prev1_ptr;
    (void)prev1_len;
    (void)prev2_ptr;
    (void)prev2_len;
    (void)max_edits;
    (void)want_autocorrect;
    (void)out_ptr;
    (void)out_len;
    return -1;
}

int64_t teclado_blood_is_known(uint64_t handle, const uint8_t *word_ptr, size_t word_len) {
    (void)handle;
    (void)word_ptr;
    (void)word_len;
    return -1;
}

int64_t teclado_blood_user_add(uint64_t handle, const uint8_t *word_ptr, size_t word_len) {
    (void)handle;
    (void)word_ptr;
    (void)word_len;
    return -1;
}

int64_t teclado_blood_user_clear(uint64_t handle) {
    (void)handle;
    return -1;
}

int64_t teclado_blood_learn(uint64_t handle, const uint8_t *prev2_ptr, size_t prev2_len,
                            const uint8_t *prev1_ptr, size_t prev1_len,
                            const uint8_t *next_ptr, size_t next_len, uint32_t delta) {
    (void)handle;
    (void)prev2_ptr;
    (void)prev2_len;
    (void)prev1_ptr;
    (void)prev1_len;
    (void)next_ptr;
    (void)next_len;
    (void)delta;
    return -1;
}

int64_t teclado_blood_learn_clear(uint64_t handle) {
    (void)handle;
    return -1;
}

int64_t teclado_blood_set_personalization(uint64_t handle, uint32_t enabled) {
    (void)handle;
    (void)enabled;
    return -1;
}

void teclado_blood_close(uint64_t handle) {
    (void)handle;
}
