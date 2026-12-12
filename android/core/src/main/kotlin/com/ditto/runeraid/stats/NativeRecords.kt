package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.NativeHandles

internal object NativeRecords {
    init { NativeHandles.load() }
    external fun query(request: ByteArray): ByteArray
}
