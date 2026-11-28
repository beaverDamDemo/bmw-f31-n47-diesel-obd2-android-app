package io.github.beaverdamdemo.dieselobd

import android.app.Application
import io.github.beaverdamdemo.dieselobd.debug.CrashLog

class F31ObdApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this) // First, so even a crash during start-up is saved.
        ObdManager.init(this)
    }
}
