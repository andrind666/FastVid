package com.fast.vid

import android.app.Application
import com.fast.vid.di.AppContainer

class FastVidApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
