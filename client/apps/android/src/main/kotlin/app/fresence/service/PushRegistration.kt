package app.fresence.service

import android.content.Context
import app.fresence.client.runtime.Logger
import app.fresence.ui.feedback.FirebaseValues
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging

class PushRegistration(
    private val allowed: () -> Boolean,
    private val register: () -> Unit,
    private val set: suspend (String) -> Unit,
    private val clear: suspend () -> Unit,
) {
    suspend fun refresh() {
        if (allowed()) register() else clear()
    }

    suspend fun registered(installationId: String) {
        if (allowed()) set(installationId)
    }
}

fun initFirebase(context: Context, values: FirebaseValues?) {
    if (values == null || FirebaseApp.getApps(context).isNotEmpty()) return
    val options = FirebaseOptions.Builder()
        .setApplicationId(values.appId)
        .setProjectId(values.projectId)
        .setApiKey(values.apiKey)
        .setGcmSenderId(values.senderId)
        .build()
    FirebaseApp.initializeApp(context, options)
}

// FCM answers a successful register() with onRegistered(installationId) on the messaging service.
fun registerWithFcm(context: Context, log: Logger) {
    if (FirebaseApp.getApps(context).isEmpty()) return
    FirebaseMessaging.getInstance().register().addOnCompleteListener { task ->
        if (!task.isSuccessful) log.warn("push_registration_failed", cause = task.exception)
    }
}
