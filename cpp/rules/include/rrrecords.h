#ifndef RR_RECORDS_H
#define RR_RECORDS_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
/* UTF-8 documents in, UTF-8 JSON value or error out. Each call owns its reply. */
char *rr_records_query(const char *request, int32_t size);
void rr_records_free(char *response);
#ifdef __cplusplus
}
#endif
#endif
