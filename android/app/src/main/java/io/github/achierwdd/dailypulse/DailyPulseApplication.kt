package io.github.achierwdd.dailypulse

import android.app.Application
import io.github.achierwdd.dailypulse.di.AppContainer

class DailyPulseApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(context = this)
    }
}
