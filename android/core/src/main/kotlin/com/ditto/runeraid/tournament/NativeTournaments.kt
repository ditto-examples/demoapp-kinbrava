package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.NativeHandles

internal object NativeTournaments {
    init { NativeHandles.load() }
    external fun query(request: ByteArray): ByteArray
}
