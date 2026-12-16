#ifndef RR_GAME_H
#define RR_GAME_H
#include "rrarena_bot.h"
#include "rrarena_room.h"
#ifdef __cplusplus
extern "C" {
#endif
/* Requests and replies are UTF-8 JSON. Free returned replies with rr_game_free.
 */
char *rr_game_query(const char *request, int32_t size);
void rr_game_free(char *reply);
/* Class identifiers and optional deck/class lists are UTF-8. Constructors copy
 * their inputs. */
rr_arena_hero *rr_game_hero(const char *balance, int32_t size,
                            const char *class_id, int64_t start_ms,
                            const char *deck_json);
rr_arena_room *rr_game_arena_room(const char *balance, int32_t size,
                                  const char *classes_json, int64_t start_ms,
                                  uint32_t bot_mask);
rr_arena_bot *rr_game_arena_bot(const char *balance, int32_t size,
                                int32_t stale_after);
#ifdef __cplusplus
}
#endif
#endif
