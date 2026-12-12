#ifndef RR_CLAIMS_H
#define RR_CLAIMS_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
const char *rr_claim_alphabet(void);
const char *rr_claim_salt(void);
int32_t rr_claim_rounds(void);
/* Returns the ASCII check character for exactly ten alphabet characters, or zero. */
int32_t rr_claim_check(const char *bytes, int32_t size);
/* Input is uppercased UTF-8 with separators removed by the platform's text layer.
   Returns the validated, unprefixed 11-character body in out (NUL terminated). */
int32_t rr_claim_body(const char *cleaned, int32_t size, char out[12]);
/* The caller supplies cryptographically random bytes. Returns zero if too few survive rejection sampling. */
int32_t rr_claim_draw(const uint8_t *random, int32_t size, char out[17]);
#ifdef __cplusplus
}
#endif
#endif
