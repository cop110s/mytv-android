package com.cop110s.mytv.tv

import android.app.Application
import com.cop110s.mytv.core.data.AppData

class MyTVApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        AppData.init(applicationContext)
        UnsafeTrustManager.enableUnsafeTrustManager()
    }
}
