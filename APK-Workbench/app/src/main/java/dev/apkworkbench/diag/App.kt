package dev.apkworkbench.diag

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Diag.install(this)
    }
}
