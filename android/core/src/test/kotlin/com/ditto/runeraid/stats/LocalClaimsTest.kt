package com.ditto.runeraid.stats

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** MY CODES shows only the selected hero's codes (a shared booth phone must not hand out earlier players' codes). */
class LocalClaimsTest {
    private val list = listOf(
        LocalClaim(code = "RR1", kind = "run", heroId = "hero-a", atMs = 1),
        LocalClaim(code = "RR2", kind = "arena", heroId = "hero-b", atMs = 2),
        LocalClaim(code = "RR3", kind = "run", heroId = "hero-a", atMs = 3),
        LocalClaim(code = "RR4", kind = "run", heroId = "", atMs = 4),
    )

    @Test
    fun onlyTheSelectedHerosCodesInTheirOrder() {
        assertEquals(listOf("RR1", "RR3"), LocalClaims.forHero(list, "hero-a").map { it.code })
        assertEquals(listOf("RR2"), LocalClaims.forHero(list, "hero-b").map { it.code })
    }

    @Test
    fun noHeroSelectedShowsNone() {
        assertTrue(LocalClaims.forHero(list, null).isEmpty())
        assertTrue(LocalClaims.forHero(list, "").isEmpty())
    }

    @Test
    fun anUnknownHeroOrACodeWithoutAHeroShowsNone() {
        assertTrue(LocalClaims.forHero(list, "hero-z").isEmpty())
        assertTrue(LocalClaims.forHero(emptyList(), "hero-a").isEmpty())
    }
}
