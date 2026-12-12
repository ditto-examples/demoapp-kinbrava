package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.NativeHandles

internal actual object NativeTournaments {
    init { NativeHandles.load() }
    actual external fun query(request: ByteArray): ByteArray
}
