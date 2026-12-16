package com.ditto.runeraid.stats

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Claim codes: format, check character, input clean-up, the hash records store. The vectors here are the
 * cross-platform contract: RRNet's Swift twin (`Sources/RRFormat/ClaimCode.swift`) is tested against the
 * same values in `ClaimCodeTests.swift`. Change both together.
 */
class ClaimCodeTest {
    /**
     * Code → hex of SHA-256 iterated 50,000 times over "runeraid-claim-v1:" + the 11-character body
     * (computed independently with Python's hashlib).
     */
    private val vectors = listOf(
        "RR-7KQ4-2M9X-PA7" to "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c",
        "RR-2222-2222-222" to "f34d456251cab4734968161c4ee1d654b92b27e3dad35be6b7bea0bbc44c1f82",
        "RR-ZZZZ-ZZZZ-ZZ7" to "4ec0ebb2d61da094c4c994548ba2aaab2e36768597060dcc6e2c0a2c64556ba7",
        "RR-ABCD-EFGH-JKS" to "0126de20736977b9320d925ccf8e901a3d70941058f865b73187d065433897f7",
        "RR-HJKM-NPQR-STN" to "39f3e94fc5a176e190be0c5a53350f9ce42984506a79def9e0308b87bc28ca44",
    )

    @Test
    fun theAlphabetHasNoLookAlikes() {
        assertEquals("23456789ABCDEFGHJKMNPQRSTUVWXYZ", ClaimCode.ALPHABET)
        assertEquals(31, ClaimCode.ALPHABET.length)
        "0O1IL".forEach { assertFalse(it in ClaimCode.ALPHABET, "$it must not be in the alphabet") }
    }

    @Test
    fun checkCharactersMatchTheVectors() {
        assertEquals("7", ClaimCode.checkCharacter("7KQ42M9XPA"))
        assertEquals("2", ClaimCode.checkCharacter("2222222222"))
        assertEquals("7", ClaimCode.checkCharacter("ZZZZZZZZZZ"))
        assertEquals("S", ClaimCode.checkCharacter("ABCDEFGHJK"))
        assertEquals("N", ClaimCode.checkCharacter("HJKMNPQRST"))
        assertEquals("Z", ClaimCode.checkCharacter("RR23456789"))
        assertNull(ClaimCode.checkCharacter("7KQ42M9XP"))
        assertNull(ClaimCode.checkCharacter("7KQ42M9XP0"))
    }

    @Test
    fun hashesMatchTheCrossPlatformVectors() {
        vectors.forEach { (code, hex) -> assertEquals(hex, ClaimCode.digestOf(code), code) }
    }

    @Test
    fun theHashIgnoresHowTheCodeWasTyped() {
        val hex = vectors[0].second
        listOf("RR-7KQ4-2M9X-PA7", "rr-7kq4-2m9x-pa7", " RR 7KQ4 2M9X PA7 ", "RR7KQ42M9XPA7", "7KQ42M9XPA7", "7kq4-2m9x-pa7", "RR–7KQ4–2M9X–PA7", "rr_7kq4.2m9x.pa7", "RR\t7KQ4\u00A02M9X\nPA7")
            .forEach { assertEquals(hex, ClaimCode.digestOf(it), it) }
    }

    @Test
    fun parseGivesTheDisplayForm() {
        assertEquals("RR-7KQ4-2M9X-PA7", ClaimCode.parse("7kq42m9xpa7"))
        assertEquals("RR-7KQ4-2M9X-PA7", ClaimCode.parse("rr 7kq4 2m9x pa7"))
        // A body that itself starts with RR is kept when typed without the prefix.
        assertEquals("RR-RR23-4567-89Z", ClaimCode.parse("RR23456789Z"))
        assertEquals("RR-RR23-4567-89Z", ClaimCode.parse("RRRR23456789Z"))
    }

    @Test
    fun everySingleTypoIsRejected() {
        vectors.map { it.first }.forEach { code ->
            val body = code.filter { it != '-' }.drop(2)
            for (i in body.indices) for (c in ClaimCode.ALPHABET) {
                if (c == body[i]) continue
                val typo = body.substring(0, i) + c + body.substring(i + 1)
                assertNull(ClaimCode.parse(typo), "$typo (from $code) must be rejected")
            }
        }
    }

    @Test
    fun everyAdjacentSwapIsRejected() {
        vectors.map { it.first }.forEach { code ->
            val body = code.filter { it != '-' }.drop(2)
            for (i in 0 until body.length - 1) {
                if (body[i] == body[i + 1]) continue
                val swapped = body.substring(0, i) + body[i + 1] + body[i] + body.substring(i + 2)
                assertNull(ClaimCode.parse(swapped), "$swapped (from $code) must be rejected")
            }
        }
    }

    @Test
    fun junkIsRejected() {
        listOf("", "RR", "RR-7KQ4-2M9X", "RR-7KQ4-2M9X-PA75", "RR-7KQ4-2M9X-PA", "RR-7KQ0-2M9X-PA7", "RR-7KQ4-2M9X-PAO", "XX-7KQ4-2M9X-PA7", "hello world", "RR-7KQ4-2M9X-PA7-RR", "RR-7KQ4-2S")
            .forEach {
                assertNull(ClaimCode.parse(it), it)
                assertNull(ClaimCode.digestOf(it), it)
                assertFalse(ClaimCode.isValid(it), it)
            }
        assertTrue(ClaimCode.isValid("rr-7kq4-2m9x-pa7"))
    }

    @Test
    fun codesFromBytesUseRejectionSampling() {
        // Bytes 248–255 are skipped so every character is equally likely (248 = 8 × 31).
        assertEquals("RR-2345-6789-AB3", ClaimCode.fromRandomBytes(ByteArray(10) { it.toByte() }))
        assertEquals("RR-Z2Z2-Z923-458", ClaimCode.fromRandomBytes(bytes(248, 255, 30, 31, 61, 62, 247, 100, 0, 1, 2, 3, 250, 4)))
        assertNull(ClaimCode.fromRandomBytes(bytes(250, 250, 250, 250, 250, 250, 250, 250, 250, 1, 1, 1, 1, 1, 1, 1, 1, 1)))
    }

    @Test
    fun generatedCodesAreValidAndDiffer() {
        val codes = (1..200).map { ClaimCode.generate() }
        codes.forEach {
            assertTrue(Regex("RR-[${ClaimCode.ALPHABET}]{4}-[${ClaimCode.ALPHABET}]{4}-[${ClaimCode.ALPHABET}]{3}").matches(it), it)
            assertEquals(it, ClaimCode.parse(it))
        }
        assertEquals(200, codes.toSet().size, "200 random codes never repeat in practice (31^10 possible)")
        assertNotEquals(ClaimCode.digestOf(codes[0]), ClaimCode.digestOf(codes[1]))
    }

    @Test
    fun theOldSixCharacterFormIsRejected() {
        assertNull(ClaimCode.parse("RR-7KQ4-2S"))
        assertEquals(11, ClaimCode.BODY_LENGTH)
        assertEquals(50_000, ClaimCode.HASH_ROUNDS)
    }

    /** The hash cost (printed for the report; the bound is loose so a slow CI machine doesn't flake). */
    @Test
    fun hashingIsQuickEnough() {
        repeat(3) { ClaimCode.digestOf(vectors[0].first) } // warm up
        val runs = 10
        val start = kotlin.time.TimeSource.Monotonic.markNow()
        repeat(runs) { ClaimCode.digestOf(vectors[it % vectors.size].first) }
        val perHash = start.elapsedNow() / runs
        println("ClaimCode.digestOf: $perHash per hash (${ClaimCode.HASH_ROUNDS} SHA-256 rounds)")
        assertTrue(perHash.inWholeMilliseconds < 500, "digestOf took $perHash")
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
}

class Sha256Test {
    private fun hex(s: String) = NativeClaimCodes.hashBytes(s.encodeToByteArray(), 1)

    @Test
    fun nistVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hex(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex("abc"))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
        assertEquals("41edece42d63e8d9bf515a9ba6932e1c20cbc9f5a5d134645adb5db1b9737ea3", hex("a".repeat(1000)))
    }

    @Test
    fun iteratedRoundsRehashTheRawDigest() {
        val abc = "abc".encodeToByteArray()
        assertEquals(hex("abc"), NativeClaimCodes.hashBytes(abc, 1))
        assertEquals("4f8b42c22dd3729b519ba6f68d2da7cc5b2d606d05daed5ad5128cc03e6c6358", NativeClaimCodes.hashBytes(abc, 2))
        assertEquals("fc8a6b86a13f71cd9a67f558ab6fd82a3dd89186163a017ed8051acf6d3f8f99", NativeClaimCodes.hashBytes(abc, 1_000))
    }
}
