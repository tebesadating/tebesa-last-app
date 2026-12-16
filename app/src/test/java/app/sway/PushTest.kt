package app.sway

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import app.sway.data.LiveApi
import app.sway.data.NotificationPrefs
import app.sway.data.Push
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/** Phone notifications: the background check against a fake server on localhost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PushTest {
    private lateinit var server: HttpServer
    private val session = "d".repeat(64)
    private val items = JSONArray()
    private var threads = JSONObject()
    private val abel = "11111111-1111-1111-1111-111111111111"

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val b = runCatching { JSONObject(ex.requestBody.bufferedReader().readText()) }.getOrDefault(JSONObject())
            val j = if (b.optString("session") != session) null else when (b.optString("fn") to b.optString("api_action")) {
                "rapid-processor" to "notifications" -> JSONObject().put("items", items)
                "rapid-processor" to "matches" -> JSONObject().put("matches", JSONArray().put(JSONObject().put("id", abel).put("name", "Abel, 28")))
                "tebesa-chat" to "inbox" -> JSONObject().put("threads", threads)
                else -> JSONObject()
            }
            val bytes = (j ?: JSONObject().put("error", "unauthorized")).toString().toByteArray()
            ex.sendResponseHeaders(if (j == null) 401 else 200, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        LiveApi.SB_URL = "http://127.0.0.1:${server.address.port}"
    }
    @After fun stop() { server.stop(0) }

    private fun note(id: Int, type: String, name: String? = null, text: String? = null) =
        JSONObject().put("id", id).put("type", type).put("read", false).put("at", "2026-12-16T10:00:00Z")
            .put("name", name ?: JSONObject.NULL).put("text", text ?: JSONObject.NULL)

    @Test fun showsOnlyWhatIsNewAndFollowsTheSettings() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        LiveApi.init(app); LiveApi.session = session; LiveApi.localSet("push_n", null); LiveApi.localSet("push_t", null)
        Push.visible = false; Push.savePrefs(NotificationPrefs())
        val nm = app.getSystemService(NotificationManager::class.java)
        val shown = { shadowOf(nm).allNotifications.map { it.extras.getString("android.title") + " | " + it.extras.getCharSequence("android.text") } }

        // Old things are only remembered on the first check.
        items.put(note(1, "like")); threads = JSONObject().put(abel, JSONObject().put("last", "old").put("lastAt", "2026-12-16T09:00:00Z").put("lastFromMe", false).put("unread", 1))
        Push.check(app)
        assertEquals(emptyList<String>(), shown())

        // New like, a new match, a new message and Tebesa Plus switched on.
        items.put(note(2, "like")).put(note(3, "match", name = "Abel")).put(note(4, "gold", text = "Tebesa Plus is on until 20 Dec"))
        threads = JSONObject().put(abel, JSONObject().put("last", "Selam! 👋").put("lastAt", "2026-12-16T10:05:00Z").put("lastFromMe", false).put("unread", 2))
        Push.check(app)
        val s = shown()
        assertTrue(s.toString(), "Abel | Selam! 👋" in s)
        assertTrue(s.toString(), "Tebesa | Someone liked you" in s)
        assertTrue(s.toString(), "New match! | You and Abel liked each other." in s)
        assertTrue(s.toString(), "Tebesa | Tebesa Plus is on until 20 Dec" in s)
        assertEquals(4, s.size)

        // Nothing new: nothing more. Likes switched off: a new like is not shown.
        nm.cancelAll(); Push.check(app); assertEquals(emptyList<String>(), shown())
        Push.savePrefs(NotificationPrefs(likes = false)); items.put(note(5, "like")); Push.check(app)
        assertEquals(emptyList<String>(), shown())

        // While the app is open nothing is shown.
        Push.savePrefs(NotificationPrefs()); Push.visible = true; items.put(note(6, "match", name = "Abel")); Push.check(app)
        assertEquals(emptyList<String>(), shown()); Push.visible = false
    }
}
