package com.ditto.runeraid.stats

/**
 * Prize claim codes, e.g. `RR-7KQ4-2M9X-PA7`: ten random characters and one check character from a
 * 31-character alphabet with no look-alikes (no 0, O, 1, I or L): 31¹⁰ ≈ 8.2 × 10¹⁴ codes (~49.5 bits). The
 * phone makes the code with a secure random source and keeps it; synced records hold only [digestOf] (SHA-256
 * iterated [HASH_ROUNDS] times over the salted body), so a code can't practically be recovered from Ditto data.
 * The host hashes what it scans or types and looks the hash up.
 *
 * Check character: with v₁…v₁₁ the alphabet positions of the eleven body characters, Σ i·vᵢ ≡ 0 (mod 31).
 * 31 is prime and every weight is below it, so every single wrong character and every swap of two
 * neighbouring characters fails the check.
 *
 * Input is forgiving about case, spaces, dashes, underscores, dots and the leading `RR`.
 * The Swift twin is RRNet's `ClaimCode` (`Sources/RRFormat/ClaimCode.swift`); both are tested against the
 * same vectors (`ClaimCodeTest`, `ClaimCodeTests.swift`).
 */
object ClaimCode {
    const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    const val PREFIX = "RR"
    /** Prepended to the 11-character body before hashing. Changing it orphans every code already handed out. */
    const val SALT = "runeraid-claim-v1:"
    /** Random characters; the check character makes the body eleven. */
    const val RANDOM_LENGTH = 10
    const val BODY_LENGTH = 11
    /**
     * SHA-256 applications in [digestOf]: h₁ = SHA-256(UTF-8(SALT + body)), hₙ₊₁ = SHA-256(hₙ) (the 32 raw
     * bytes), output hex(h₅₀₀₀₀). Changing it orphans every code already handed out.
     */
    const val HASH_ROUNDS = 50_000

    private const val BASE = 31
    /** The inverse of the check character's weight (11) mod 31: 11 × 17 = 187 = 6 × 31 + 1. */
    private const val INVERSE_OF_ELEVEN = 17
    /** Characters dropped from typed input. */
    private const val SEPARATORS = "-‐‑‒–—_.·"

    /** A new code from the platform's secure random source, in display form (`RR-XXXX-XXXX-XXX`). */
    fun generate(): String {
        while (true) fromRandomBytes(secureRandomBytes(24))?.let { return it }
    }

    /**
     * A code from random bytes (rejection sampling: bytes 248–255 are skipped so every character is equally
     * likely), or null if fewer than ten bytes were usable. Exposed for tests and the Swift twin's vectors.
     */
    fun fromRandomBytes(bytes: ByteArray): String? {
        val chars = StringBuilder(BODY_LENGTH)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            if (v >= BASE * 8) continue
            chars.append(ALPHABET[v % BASE])
            if (chars.length == RANDOM_LENGTH) break
        }
        if (chars.length < RANDOM_LENGTH) return null
        val random = chars.toString()
        return display(random + checkCharacter(random)!!)
    }

    /** The check character for ten alphabet characters, or null if [random] isn't ten of them. */
    fun checkCharacter(random: String): String? {
        if (random.length != RANDOM_LENGTH || random.any { it !in ALPHABET }) return null
        val sum = random.withIndex().sumOf { (i, c) -> (i + 1) * ALPHABET.indexOf(c) } % BASE
        return ALPHABET[(BASE - sum) % BASE * INVERSE_OF_ELEVEN % BASE].toString()
    }

    /** The 11-character body of a typed or scanned code (upper case, no separators, no prefix) if it's valid. */
    fun body(input: String): String? {
        val cleaned = StringBuilder()
        for (c in input.uppercase()) {
            if (c.isWhitespace() || c in SEPARATORS) continue
            cleaned.append(c)
        }
        var s = cleaned.toString()
        if (s.length == PREFIX.length + BODY_LENGTH && s.startsWith(PREFIX)) s = s.substring(PREFIX.length)
        if (s.length != BODY_LENGTH || s.any { it !in ALPHABET }) return null
        val sum = s.withIndex().sumOf { (i, c) -> (i + 1) * ALPHABET.indexOf(c) }
        return if (sum % BASE == 0) s else null
    }

    /** The display form (`RR-7KQ4-2M9X-PA7`) of a valid code, or null. Also the QR content. */
    fun parse(input: String): String? = body(input)?.let { display(it) }

    fun isValid(input: String): Boolean = body(input) != null

    /**
     * What records store instead of the code: lower-case hex of SHA-256 iterated [HASH_ROUNDS] times over
     * UTF-8 `SALT + body`. Null for an invalid code. The salt is fixed so a lookup is a direct hash; the rounds
     * make guessing slow. (Not called `hash`: Kotlin/Native would clash with NSObject's `hash` in Swift.)
     */
    fun digestOf(input: String): String? = body(input)?.let { Sha256.iteratedHex((SALT + it).encodeToByteArray(), HASH_ROUNDS) }

    /** How far a code being typed has got (the host's ENTER CODE field). */
    enum class TypingState { EMPTY, PARTIAL, COMPLETE, TYPO }

    /**
     * A code as it's being typed: [body] the alphabet characters so far (at most eleven), [display] them grouped like
     * the printed code (`RR-7KQ4-2M`), [state] and the characters that are never in a code ([rejected]: 0 O 1 I L,
     * other symbols), which are left out rather than guessed. A leading `RR` is the prefix, unless the input is exactly
     * eleven characters that pass the check on their own (a body that starts with RR). Twin of Swift `Stats.ClaimCode.typing` (same vectors).
     */
    data class Typing(val body: String, val display: String, val state: TypingState, val rejected: String)

    /**
     * What the ENTER CODE field holds after an edit (the screens call it on every change): what was typed, in upper case,
     * never regrouped. Regrouping on every key (adding "RR-") pushed a typed "RR" into the body; the grouped reading is
     * shown next to the field instead ([Typing.display]).
     */
    fun fieldText(input: String): String = input.uppercase().take(FIELD_MAX)

    /** Longest field text: a code with a space between every character still fits. */
    const val FIELD_MAX = 32

    fun typing(input: String): Typing {
        val upper = input.uppercase().trim()
        val kept = StringBuilder()
        val rejected = StringBuilder()
        var prefixed = false
        if (upper.length > PREFIX.length && upper.startsWith(PREFIX)) {
            val next = upper[PREFIX.length]
            if (next.isWhitespace() || next in SEPARATORS) prefixed = true
        }
        for (c in if (prefixed) upper.substring(PREFIX.length) else upper) {
            when {
                c.isWhitespace() || c in SEPARATORS -> {}
                c in ALPHABET -> kept.append(c)
                c !in rejected -> rejected.append(c)
            }
        }
        var s = kept.toString()
        // A leading "RR" with no separator is the prefix unless the eleven characters make a valid code on their own
        // (a body can start with RR): so "RRGMYK…" typed key by key reads as RR-GMYK… and never shows a false typo.
        if (!prefixed && s.startsWith(PREFIX) && !(s.length == BODY_LENGTH && body(s) != null)) s = s.substring(PREFIX.length)
        val body = s.take(BODY_LENGTH)
        val state = when {
            body.isEmpty() -> TypingState.EMPTY
            body.length < BODY_LENGTH -> TypingState.PARTIAL
            body(body) != null -> TypingState.COMPLETE
            else -> TypingState.TYPO
        }
        val groups = listOf(body.take(4), body.drop(4).take(4), body.drop(8)).filter { it.isNotEmpty() }
        return Typing(body, if (body.isEmpty()) "" else (listOf(PREFIX) + groups).joinToString("-"), state, rejected.toString())
    }

    private fun display(body: String) = "$PREFIX-${body.substring(0, 4)}-${body.substring(4, 8)}-${body.substring(8)}"
}
