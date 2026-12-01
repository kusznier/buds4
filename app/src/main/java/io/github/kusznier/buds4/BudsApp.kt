package io.github.kusznier.buds4

import android.app.Application

class BudsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Buds.init(this)
    }
}
