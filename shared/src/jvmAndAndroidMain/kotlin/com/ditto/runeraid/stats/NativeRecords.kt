package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.NativeHandles

internal actual object NativeRecords {
    init { NativeHandles.load() }
    actual external fun query(request: ByteArray): ByteArray
}
