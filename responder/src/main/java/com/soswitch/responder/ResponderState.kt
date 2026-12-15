package com.soswitch.responder

import android.content.Context
import androidx.core.content.edit

// the push token and the households this phone has joined. households are added when an
// invite is accepted, which needs the onboarding screen that is still waiting for a sketch
class ResponderState(context: Context) {
    private val prefs = context.getSharedPreferences("soswitch_responder", Context.MODE_PRIVATE)

    var token: String?
        get() = prefs.getString("token", null)
        set(v) { prefs.edit { putString("token", v) } }

    // kept in order as one string because a string set loses the order the bound relies on
    var seenMessageIds: List<String>
        get() = prefs.getString("seen_mids", "")!!.split(',').filter { it.isNotEmpty() }
        set(v) { prefs.edit { putString("seen_mids", v.joinToString(",")) } }

    var households: Set<String>
        get() = prefs.getStringSet("households", emptySet())!!.toSet()
        set(v) { prefs.edit { putStringSet("households", v) } }
}
