package com.cop110s.mytv.core.data

import android.content.Context
import com.cop110s.mytv.core.data.utils.Globals
import com.cop110s.mytv.core.data.utils.SP

object AppData {
    fun init(context: Context) {
        Globals.cacheDir = context.cacheDir
        SP.init(context)
    }
}