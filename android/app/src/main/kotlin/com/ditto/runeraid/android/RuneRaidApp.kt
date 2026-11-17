package com.ditto.runeraid.android

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

class RuneRaidApp : Application() {
    /** App-wide scope; Ditto lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob())

    lateinit var dittoService: DittoService
        private set

    override fun onCreate() {
        super.onCreate()
        dittoService = DittoService(this, appScope).also { it.start() }
    }
}
