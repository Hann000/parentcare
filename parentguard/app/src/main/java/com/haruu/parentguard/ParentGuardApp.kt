package com.haruu.parentguard

import android.app.Application

class ParentGuardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: ParentGuardApp
            private set
    }
}
