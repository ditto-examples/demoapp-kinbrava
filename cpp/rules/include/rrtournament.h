#ifndef RR_TOURNAMENT_H
#define RR_TOURNAMENT_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
char *rr_tournament_query(const char *request, int32_t size);
void rr_tournament_free(char *response);
#ifdef __cplusplus
}
#endif
#endif
