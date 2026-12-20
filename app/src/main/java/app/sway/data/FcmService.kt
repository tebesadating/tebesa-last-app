package app.sway.data

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Instant notifications. The server (tebesa-push) sends an empty "wake" push when a message, like, match or
 * Plus notice arrives; the app then runs the same check as the 15-minute background job ([Push.check]), so the
 * text, the language and the Settings > Notifications choices all stay the same. No message text goes through Google.
 * Phones without Google services simply keep the 15-minute check.
 */
class FcmService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        LiveApi.init(applicationContext)
        if (!AppConfig.LIVE || LiveApi.session == null) return
        // A high-priority push gives the app about 20 seconds; the check normally takes 1-3.
        runBlocking { withTimeoutOrNull(15_000) { runCatching { Push.check(applicationContext) } } }
    }

    override fun onNewToken(token: String) {
        LiveApi.init(applicationContext)
        CoroutineScope(Dispatchers.IO).launch { FcmTokens.send(token) }
    }
}

object FcmTokens {
    private val URL get() = "${LiveApi.SB_URL}/functions/v1/tebesa-push"

    /** After sign-in: tell the server which phone to wake. Quietly does nothing without Google services. */
    fun register(ctx: Context) {
        runCatching {
            FirebaseMessaging.getInstance().token.addOnSuccessListener { t ->
                CoroutineScope(Dispatchers.IO).launch { send(t) }
            }
        }
    }

    suspend fun send(token: String) {
        val s = LiveApi.session ?: return
        if (LiveApi.localGet("fcm_sent") == "$token|${s.hashCode()}") return
        runCatching {
            val (code, _) = LiveApi.post(URL, JSONObject().put("action", "register").put("session", s).put("token", token))
            if (code in 200..299) LiveApi.localSet("fcm_sent", "$token|${s.hashCode()}")
        }
    }

    /** Sign out: stop waking this phone for that account. */
    suspend fun unregister(session: String?) {
        val s = session ?: return
        runCatching {
            val t = kotlinx.coroutines.suspendCancellableCoroutine<String?> { c ->
                FirebaseMessaging.getInstance().token.addOnCompleteListener { c.resumeWith(Result.success(if (it.isSuccessful) it.result else null)) }
            } ?: return
            LiveApi.post(URL, JSONObject().put("action", "unregister").put("session", s).put("token", t))
        }
        LiveApi.localSet("fcm_sent", null)
    }
}
