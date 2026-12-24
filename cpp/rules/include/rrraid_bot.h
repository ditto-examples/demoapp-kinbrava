#ifndef RR_RAID_BOT_H
#define RR_RAID_BOT_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct rr_raid_bot rr_raid_bot;
enum rr_raid_bot_op {
    RRB_DECIDE,
    RRB_COUNTER,
    RRB_RESULTS_MOVE,
    RRB_WANTS_LOOT,
    RRB_RESET_BRAIN,
    RRB_IGNORE_RECOVERY,
    RRB_REACTION,
    RRB_READ,
    RRB_DRAG,
    RRB_RANDOM,
    RRB_SEATED,
    RRB_WELCOME,
    RRB_REFUSED,
    RRB_PHASE,
    RRB_STATE,
    RRB_ACK,
    RRB_RESULTS,
    RRB_CATCH,
    RRB_RESET_PLAYER,
    RRB_TICK,
    RRB_GESTURES
};
/* A bot is owned by one game loop. player=0 constructs a standalone decision policy.
 * Only generated protobuf clients encode/decode stream envelopes. Views in this ABI
 * are local snapshots, never bytes sent on the network. */
rr_raid_bot *rr_raid_bot_create(const char *balance, int32_t size, int32_t skill, const char *hero, int64_t seed,
                                int32_t no_mistakes, int32_t player);
float rr_raid_bot_wobble(int32_t seed, float progress);
void rr_raid_bot_destroy(rr_raid_bot *bot);
/* Returns an array owned by this bot until its next call; count=-1 for invalid input.
 * View fields: slot,powerMilli,catchId,catchDeadline,interruptReady,lethalSignatures,
 * counts for monsters/heroes/hand/belt/loot. Each monster has 14 fields: index,alive,
 * hpPct,glow (element wire enum),frozen,poisoned,marked,ability,msLeft,target,boss,
 * predictedDamage,monsterId,setupLength then setupLength ASCII characters (one per word).
 * Each hero has 9: slot,hp,maxHp,life (wire enum),away,
 * shielded,taunting,guarded,regenTicks. A telegraph target of -1 means everyone, -2 means absent.
 * Hand/belt/loot are lists of wire IDs.
 *
 * DECIDE/COUNTER/RESULTS_MOVE return kind,id,monster,hero,hit,accuracy,lastWasCounter.
 * Target indices use -1 for the card's default. Floats use IEEE 754 binary32 bits.
 * TICK returns batches of kind,seq,slot,id,a,b,c. AIM carries cardId,x,y; CAST
 * carries castId,cardId,monster,hero; CLAIM carries itemId,tapTime; CATCH carries
 * catchId,success,accuracy; CONTINUE carries roomIndex. GESTURES returns batches
 * of id,kind,wire,monster,hero,startMs,pressMs,releaseMs,wobbleSeed,hit. */
const int64_t *rr_raid_bot_step(rr_raid_bot *bot, int32_t op, int64_t now, int64_t a, int64_t b, int64_t c,
                                const int64_t *fields, int32_t length, int32_t *count);
#ifdef __cplusplus
}
#endif
#endif
