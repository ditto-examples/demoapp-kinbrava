package com.ditto.runeraid.stats

import java.security.SecureRandom

private val random = SecureRandom()

internal fun secureRandomBytes(count: Int): ByteArray = ByteArray(count).also { random.nextBytes(it) }
