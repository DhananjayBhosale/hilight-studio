package com.hilight.studio

import android.content.SharedPreferences

/**
 * Reads a value stored with another type as missing. The plain getters throw, and one damaged value
 * then stopped the whole app from starting.
 */
internal class TypeSafePreferences(private val stored: SharedPreferences) : SharedPreferences by stored {
    private inline fun <T> read(default: T, get: () -> T): T =
        try { get() } catch (_: ClassCastException) { default }

    override fun getString(key: String?, defValue: String?) = read(defValue) { stored.getString(key, defValue) }
    override fun getBoolean(key: String?, defValue: Boolean) = read(defValue) { stored.getBoolean(key, defValue) }
    override fun getInt(key: String?, defValue: Int) = read(defValue) { stored.getInt(key, defValue) }
    override fun getLong(key: String?, defValue: Long) = read(defValue) { stored.getLong(key, defValue) }
}
