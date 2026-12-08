package com.melanie.ecosystem

import android.app.Application
import com.melanie.ecosystem.di.AppContainer

class MelanieApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
