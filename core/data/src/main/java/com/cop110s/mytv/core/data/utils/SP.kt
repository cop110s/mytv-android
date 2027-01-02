package com.cop110s.mytv.core.data.utils

import android.content.Context
import android.content.SharedPreferences

object SP {
    private val log = Logger.create(javaClass.simpleName)
    private const val SP_NAME = "com.cop110s.mytv"
    private const val LEGACY_SP_NAME = "mytv-android"
    private const val SP_MODE = Context.MODE_PRIVATE
    private lateinit var sp: SharedPreferences

    fun getInstance(context: Context): SharedPreferences {
        val preferences = context.getSharedPreferences(SP_NAME, SP_MODE)
        migrateLegacyPreferencesIfNeeded(context, preferences)
        return preferences
    }

    fun init(context: Context) {
        sp = getInstance(context)
    }

    private fun migrateLegacyPreferencesIfNeeded(
        context: Context,
        preferences: SharedPreferences,
    ) {
        if (preferences.all.isNotEmpty()) return
        val legacy = context.getSharedPreferences(LEGACY_SP_NAME, SP_MODE)
        val values = legacy.all
        if (values.isEmpty()) return

        val editor = preferences.edit()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        if (editor.commit()) {
            legacy.edit().clear().commit()
        }
    }

    private fun <T> safeGet(key: String, defValue: T, op: (key: String, defValue: T) -> T): T {
        try {
            return op(key, defValue)
        } catch (ex: Exception) {
            log.e("SP", ex)
            sp.edit().remove(key).apply()
            return defValue
        }
    }

    fun getString(key: String, defValue: String) = safeGet(key, defValue, sp::getString)!!
    fun putString(key: String, value: String) = sp.edit().putString(key, value).apply()

    fun getStringSet(key: String, defValue: Set<String>): Set<String> =
        safeGet(key, defValue, sp::getStringSet)!!

    fun putStringSet(key: String, value: Set<String>) = sp.edit().putStringSet(key, value).apply()

    fun getInt(key: String, defValue: Int) = safeGet(key, defValue, sp::getInt)
    fun putInt(key: String, value: Int) = sp.edit().putInt(key, value).apply()

    fun getLong(key: String, defValue: Long) = safeGet(key, defValue, sp::getLong)
    fun putLong(key: String, value: Long) = sp.edit().putLong(key, value).apply()

    fun getFloat(key: String, defValue: Float) = safeGet(key, defValue, sp::getFloat)
    fun putFloat(key: String, value: Float) = sp.edit().putFloat(key, value).apply()

    fun getBoolean(key: String, defValue: Boolean) = safeGet(key, defValue, sp::getBoolean)
    fun putBoolean(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    fun clear() = sp.edit().clear().apply()
}
