package com.aperture.extension

import android.app.Application
import com.aperture.extension.runtime.BridgeRuntimeHost

/**
 * Application entry point ensuring shared runtime singletons are registered
 * before either the UI or the exported IPC ContentProvider executes.
 */
class BridgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        BridgeRuntimeHost.ensureInitialized(this)
    }
}
