package com.soswitch.responder.net

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import java.util.concurrent.TimeUnit

// these calls block, so they only run on a worker thread. the backend identifies the caller
// from the signed in account and never from anything the app puts in the request
interface Backend {
    // failures throw and the worker decides whether to retry
    fun call(name: String, data: Map<String, Any?>)
    val ready: Boolean
}

class FirebaseBackend(private val context: Context) : Backend {
    override val ready: Boolean
        get() = FirebaseApp.getApps(context).isNotEmpty() && FirebaseAuth.getInstance().currentUser != null

    override fun call(name: String, data: Map<String, Any?>) {
        Tasks.await(FirebaseFunctions.getInstance().getHttpsCallable(name).call(data), 30, TimeUnit.SECONDS)
    }
}
