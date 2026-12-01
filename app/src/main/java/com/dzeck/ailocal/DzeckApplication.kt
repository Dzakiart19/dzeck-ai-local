package com.dzeck.ailocal

import android.app.Application
import com.dzeck.ailocal.di.AppContainer

class DzeckApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
