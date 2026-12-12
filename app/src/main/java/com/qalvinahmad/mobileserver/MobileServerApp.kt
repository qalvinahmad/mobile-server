package com.qalvinahmad.mobileserver

import android.app.Application
import com.qalvinahmad.mobileserver.core.ServerController

class MobileServerApp : Application() {
    lateinit var controller: ServerController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = ServerController(this)
    }
}
