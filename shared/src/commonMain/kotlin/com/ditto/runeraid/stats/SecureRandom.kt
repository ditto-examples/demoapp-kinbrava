package com.ditto.runeraid.stats

/** [count] bytes from the platform's cryptographically secure random source (claim codes are secrets). */
internal expect fun secureRandomBytes(count: Int): ByteArray
