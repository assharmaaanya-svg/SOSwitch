package com.soswitch.responder

import android.content.Context
import androidx.core.content.edit

/**
 * The little the responder app keeps on the phone: its push token and the households it
 * has joined. Households are added when an invite is accepted, which needs the onboarding
 * screen (not built yet, awaiting a sketch).
 */
class ResponderState(context: Context) {
    private val prefs = context.getSharedPreferences("soswitch_responder", Context.MODE_PRIVATE)

    var token: String?
        get() = prefs.getString("token", null)
        set(v) { prefs.edit { putString("token", v) } }

    var households: Set<String>
        get() = prefs.getStringSet("households", emptySet())!!.toSet()
        set(v) { prefs.edit { putStringSet("households", v) } }
}
