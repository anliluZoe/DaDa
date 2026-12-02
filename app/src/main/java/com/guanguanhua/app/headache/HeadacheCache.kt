package com.guanguanhua.app.headache

import android.content.Context
import androidx.core.content.edit
import com.google.gson.Gson
import com.guanguanhua.app.data.HeadacheState

/** 上次同步成功的头疼记录，按成员 id 存。换到另一个身份时整段清掉。 */
object HeadacheCache {
    private const val PREFS = "headache"

    private val gson = Gson()

    fun read(context: Context, memberId: Long): HeadacheState? {
        if (memberId <= 0) return null
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(stateKey(memberId), null) ?: return null
        val state = runCatching { gson.fromJson(raw, HeadacheState::class.java) }.getOrNull() ?: return null
        if (state.memberId == 0L) return null
        return state.copy(loaded = true)
    }

    fun write(context: Context, state: HeadacheState) {
        if (state.memberId == 0L) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(stateKey(state.memberId), gson.toJson(state))
        }
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { clear() }
    }

    private fun stateKey(memberId: Long): String = "state_$memberId"
}
