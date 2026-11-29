package com.localflow

import android.app.Application
import android.os.StrictMode

class LocalFlowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            // M7: the UI thread must never block. Log violations in debug builds.
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build()
            )
        }
    }
}
