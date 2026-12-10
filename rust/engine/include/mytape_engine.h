/* MyTape 판단 엔진 — Rust 가 내보내는 C 함수 (jni_shim.c 가 부른다) */
#ifndef MYTAPE_ENGINE_H
#define MYTAPE_ENGINE_H
#include <stdint.h>

uint16_t *mytape_refine16(const uint16_t *ptr, int32_t len, int32_t *out_len);
int32_t mytape_pick16(const uint16_t *ptr, int32_t len);
int32_t mytape_pick_query16(const uint16_t *ptr, int32_t len, const uint16_t *qptr, int32_t qlen);
void mytape_free16(uint16_t *ptr, int32_t len);
int32_t mytape_version(void);
uint16_t *mytape_deck16(const uint16_t *ptr, int32_t len, int32_t *out_len);
void mytape_tilt(const float *refq, const float *curq, float *out);

#endif
