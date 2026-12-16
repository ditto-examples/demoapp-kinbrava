#ifndef RR_RAID_H
#define RR_RAID_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
/* One host-owned Raid simulation. The owner serializes calls on each room.
 * Input lengths count UTF-8 bytes. Creation copies the balance configuration. */
typedef struct rr_raid rr_raid;
rr_raid* rr_raid_create(const char* balance_utf8, int32_t size, int64_t seed);
/* A request names its operation in "op". The returned UTF-8 JSON contains
 * "value" on success or "error" on failure. Release it with rr_raid_free.
 * A null result means that the response could not be allocated. */
char* rr_raid_command(rr_raid* room, const char* request_utf8, int32_t size);
void rr_raid_free(char* response);
void rr_raid_destroy(rr_raid* room);
#ifdef __cplusplus
}
#endif
#endif
