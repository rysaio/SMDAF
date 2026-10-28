package com.smdaf.app

import android.app.Application
import com.smdaf.app.di.AppContainer

class SmdafApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

