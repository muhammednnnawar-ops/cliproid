package com.cliproid.app.data

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("cliproid_prefs", Context.MODE_PRIVATE)

    var skipSensitive: Boolean
        get() = sp.getBoolean(KEY_SKIP_SENSITIVE, true)
        set(value) = sp.edit().putBoolean(KEY_SKIP_SENSITIVE, value).apply()

    var deduplicate: Boolean
        get() = sp.getBoolean(KEY_DEDUPLICATE, true)
        set(value) = sp.edit().putBoolean(KEY_DEDUPLICATE, value).apply()

    var autoStartOnBoot: Boolean
        get() = sp.getBoolean(KEY_AUTO_START, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_START, value).apply()

    companion object {
        private const val KEY_SKIP_SENSITIVE = "skip_sensitive"
        private const val KEY_DEDUPLICATE = "deduplicate"
        private const val KEY_AUTO_START = "auto_start"
    }
}
