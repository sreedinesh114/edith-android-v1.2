package com.edith.assistant

import android.app.Application

class EdithApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Voice.init(this)
        Assistant.init(this)
    }
}
