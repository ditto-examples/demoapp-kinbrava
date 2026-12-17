package com.ditto.runeraid.sound

/**
 * Kotlin's way into the shared sound rules (`cpp/sfx`, `rrsfx.h`): JNI in `cpp/sfx/jni/SfxJni.cpp`, built into
 * `librrrules` (the one native library the phone and the JVM tests already load). No rule lives here.
 *
 * Handles (`stings*`, `phone*`) are native pointers: 0 (never made, or out of memory) is safe everywhere and plays
 * nothing; free each one exactly once. The detector results are flat `[kind, element, weakness(0|1), …]` triples:
 * kind `RRSFX_RAID_*`, element `RRFX_ELEMENT_*`. The phone functions take proto enum numbers (pinned by
 * [protoNumbers]).
 */
object NativeSfx {
    init { System.loadLibrary("rrrules") }

    external fun elementFrom(name: String): Int
    external fun hostType(name: String): Int
    external fun musicPlayer(screen: Int, raidFighting: Boolean, tourneyMatch: Boolean): Int
    external fun musicHost(tournamentMode: Boolean, booth: Int, raidRunning: Boolean): Int
    /** The cue id of an Arena match's sting, or null (a draw). */
    external fun arenaSting(outcome: Int): String?
    external fun stingsNew(): Long
    external fun stingsFree(h: Long)
    /** The sting's cue id the first time a tournament's match ends for this phone, null after (or for a 0 handle). */
    external fun stingsNext(h: Long, tournament: String, match: String, won: Boolean): String?
    external fun sliderStep(value: Int, delta: Int): Int
    external fun pctValid(v: Int): Boolean
    /** "on" → 1, "off" → 0 (any case, ASCII spaces trimmed), anything else → -1. */
    external fun parseOn(raw: String): Int
    /** 0..100 (ASCII spaces trimmed) → the number, anything else → -1. */
    external fun parsePct(raw: String): Int
    external fun stingAudible(on: Boolean, master: Int, music: Int): Boolean
    /** The SOUND words (`RRSFX_WORD_*`); "" for an unknown one. */
    external fun word(which: Int): String
    /** "MASTER · 80%". */
    external fun row(name: String, pct: Int): String
    /** `[master, music, effects, step]`. Null only if the JVM could not allocate the array (SfxJni's `ints`). */
    external fun defaults(): IntArray?

    // The phone* results are flat moment triples (SfxJni's `triples`); null only if the JVM could not allocate the array.
    external fun phoneNew(): Long
    external fun phoneFree(h: Long)
    external fun phoneReset(h: Long)
    external fun phoneCast(h: Long, outcome: Int, element: Int, weakness: Boolean, damage: Int, kills: Int, nowMs: Long): IntArray?
    external fun phoneHurt(h: Long, damage: Int, protectedHit: Boolean): IntArray?
    external fun phoneTargeted(h: Long): IntArray?
    external fun phoneHealed(h: Long, mine: Boolean, amount: Int): IntArray?
    external fun phoneItem(h: Long, mine: Boolean): IntArray?
    external fun phasePhone(h: Long, phase: Int, roomIndex: Int, roomKind: Int, outcome: Int): IntArray?
    external fun phoneResults(h: Long, roomIndex: Int): IntArray?
    external fun phoneState(h: Long, enraged: Boolean, myLife: Int, hpPct: IntArray, nowMs: Long): IntArray?
    /** Every `RRSFX_PROTO_*` in header order, for the pin test against the Wire enums. */
    external fun protoNumbers(): IntArray?
}
