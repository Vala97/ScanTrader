package com.scantrader.app.data.prefs

import android.content.Context
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Who this phone is when it shares a collection with a friend.
 * The id is made once and never changes, so a friend's re-import replaces
 * the earlier snapshot. The name is what the friend sees.
 */
class SharerProfile(context: Context) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val nameState = MutableStateFlow(prefs.getString(KEY_NAME, null).orEmpty())

    val name: StateFlow<String> = nameState.asStateFlow()

    @get:Synchronized
    val id: String
        get() {
            prefs.getString(KEY_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
            val fresh = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_ID, fresh).apply()
            return fresh
        }

    fun setName(value: String) {
        val clean = cleanName(value)
        prefs.edit().putString(KEY_NAME, clean).apply()
        nameState.value = clean
    }

    companion object {
        private const val FILE = "condivisione"
        private const val KEY_ID = "sharer_id"
        private const val KEY_NAME = "sharer_name"
        const val MAX_NAME = 40

        fun cleanName(value: String): String =
            value.replace(Regex("\\s+"), " ").trim().take(MAX_NAME)
    }
}
