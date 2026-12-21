package app.sway

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.sway.data.LiveApi
import app.sway.data.Photos
import app.sway.data.ProfileDetails
import app.sway.data.SwipeAction
import app.sway.ui.AppViewModel
import app.sway.ui.DeckState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.Collections

/**
 * Runs the real view model against a fake Supabase (gateway + auth) on localhost, so the live flows are checked
 * without touching production. Nothing here talks to the real server.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveFlowTest {
    private lateinit var server: HttpServer
    private val calls = Collections.synchronizedList(mutableListOf<JSONObject>())
    private var exists = true
    private var saved: JSONObject? = null
    private var receiptPending = false
    private var gold = false
    private var polarUp = true
    private val session = "c".repeat(64)
    private val uid = { i: Int -> "11111111-1111-1111-1111-11111111111$i" }
    private fun prof(i: Int, name: String) = JSONObject().put("id", uid(i)).put("name", name).put("distance", "3 km away").put("job", "Addis Ababa")
        .put("bio", "Hi").put("interests", JSONArray(listOf("Coffee"))).put("image", "https://x/$i.jpg").put("photos", JSONArray(listOf("https://x/$i.jpg")))

    private fun answer(path: String, b: JSONObject): Pair<Int, JSONObject> {
        if (path.endsWith("/auth/v1/otp")) return 200 to JSONObject()
        if (path.endsWith("/tebesa-card")) return when {
            b.optString("action") == "info" -> 200 to JSONObject().put("card", polarUp)
            !polarUp -> 503 to JSONObject().put("error", "not_configured")
            b.optString("session") != session -> 401 to JSONObject().put("error", "unauthorized")
            else -> 200 to JSONObject().put("url", "https://pay.paymegate.com/c/order-" + b.optString("plan"))
        }
        if (path.endsWith("/tebesa-social")) {   // daily rules: discover and swipe go through tebesa-social
            if (b.optString("session") != session) return 401 to JSONObject().put("error", "unauthorized")
            return 200 to when (b.optString("action")) {
                "discover" -> JSONObject().put("profiles", JSONArray().put(prof(3, "Selam, 24")).put(prof(4, "Liya, 27"))
                    .put(prof(5, "Far, 30").put("distance", "90 km away")).put(prof(6, "NoLoc, 29").put("distance", "Addis Ababa")))
                "swipe" -> JSONObject().put("ok", true).put("matched", b.optString("target") == uid(3))
                else -> JSONObject().put("ok", true)
            }
        }
        if (path.endsWith("/tebesa-location")) return if (b.optString("session") == session) 200 to JSONObject().put("ok", true) else 401 to JSONObject()
        if (path.endsWith("/auth/v1/verify")) return if (b.optString("token") == "123456") 200 to JSONObject().put("access_token", "tok") else 400 to JSONObject()
        val a = b.optString("action")
        if (a == "email_login") return 200 to JSONObject().put("ok", true).put("session", session)
        if (a == "session_end") return 200 to JSONObject().put("ok", true)
        if (a != "call") return 400 to JSONObject()
        if (b.optString("session") != session) return 401 to JSONObject().put("error", "unauthorized")
        val x = b.optString("api_action")
        return 200 to when (b.optString("fn") to x) {
            "rapid-processor" to "get" -> if (!exists) JSONObject().put("exists", false) else JSONObject().put("exists", true).put("profile", JSONObject()
                .put("gender", "Woman").put("interest", "Man").put("religion", "Muslim").put("photos", JSONArray(listOf("https://x/me.jpg")))
                .put("selectedInterests", JSONArray(listOf("Coffee"))).put("user", JSONObject().put("name", "Hana").put("dob", "1998-07-04").put("city", "Dire Dawa").put("bio", "Hello")))
            "rapid-processor" to "save" -> { saved = b.getJSONObject("profile"); exists = true; JSONObject().put("ok", true).put("photos", saved!!.getJSONArray("photos")) }
            "rapid-processor" to "status" -> JSONObject().put("gold", gold).put("likes", 2).put("ghost_mode", false).put("pending_receipt", receiptPending)
            "rapid-processor" to "receipt" -> {
                if (!b.optString("image").startsWith("data:image/jpeg;base64,") || b.optString("plan") !in setOf("daily", "weekly", "monthly"))
                    return 400 to JSONObject().put("error", "bad_image")
                if (receiptPending) return 409 to JSONObject().put("error", "already_pending")
                receiptPending = true; JSONObject().put("ok", true).put("payment", 1)
            }
            "rapid-processor" to "matches" -> JSONObject().put("matches", JSONArray().put(prof(1, "Abel, 28")))
            "rapid-processor" to "notifications" -> JSONObject().put("items", JSONArray().put(JSONObject().put("id", 1).put("type", "match").put("text", "New match with Abel").put("read", false).put("at", "2026-12-10T10:00:00Z")))
            "rapid-processor" to "likes" -> JSONObject().put("locked", true).put("count", 2)
            "rapid-processor" to "discover" -> JSONObject().put("profiles", JSONArray().put(prof(3, "Selam, 24")).put(prof(4, "Liya, 27"))
                .put(prof(5, "Far, 30").put("distance", "90 km away")).put(prof(6, "NoLoc, 29").put("distance", "Addis Ababa")))
            "rapid-processor" to "swipe" -> JSONObject().put("ok", true).put("matched", b.optString("target") == uid(3))
            "tebesa-chat" to "inbox" -> JSONObject().put("threads", JSONObject().put(uid(1), JSONObject().put("last", "selam").put("lastAt", "2026-12-10T10:00:00Z").put("lastFromMe", false).put("unread", 1))).put("peers", JSONObject())
            "tebesa-chat" to "history" -> JSONObject().put("messages", JSONArray().put(JSONObject().put("id", "m1").put("from", "them").put("text", "selam").put("ts", "2026-12-10T10:00:00Z").put("read", false)))
            "tebesa-chat" to "send" -> JSONObject().put("ok", true)
            "tebesa-chat" to "blocked" -> JSONObject().put("blocked", JSONArray())
            else -> JSONObject().put("ok", true)
        }
    }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val b = runCatching { JSONObject(ex.requestBody.bufferedReader().readText()) }.getOrDefault(JSONObject())
            calls += b.put("_path", ex.requestURI.path)
            val (code, j) = answer(ex.requestURI.path, b)
            val bytes = j.toString().toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong()); ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        LiveApi.SB_URL = "http://127.0.0.1:${server.address.port}"
    }
    @After fun stop() { server.stop(0) }

    private fun settle(ms: Long = 1500, until: () -> Boolean = { false }) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); if (until()) return; Thread.sleep(20) }
    }
    private fun api(name: String) = synchronized(calls) { calls.toList() }.filter { it.optString("api_action") == name || it.optString("action") == name }

    @Test fun signedInUserLoadsEverythingFromTheServer() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        LiveApi.init(app); LiveApi.session = session
        val vm = AppViewModel(app)
        settle(4000) { vm.state.value.onboarded && vm.state.value.matches.isNotEmpty() && vm.state.value.deck is DeckState.Ready && vm.state.value.notifications.isNotEmpty() }
        val s = vm.state.value
        assertTrue(s.onboarded); assertEquals("Hana", s.me.name); assertEquals("muslim", s.me.religion); assertEquals("dire_dawa", s.me.region)
        assertEquals("gender_woman", s.me.gender); assertEquals(listOf("https://x/me.jpg"), Photos.urls(s.me.seed))
        assertEquals("Abel", s.matches.single().profile.name)
        assertEquals(listOf("Selam", "Liya", "Far", "NoLoc"), (s.deck as DeckState.Ready).cards.map { it.name })
        assertEquals("New match with Abel", s.notifications.single().text)
        assertEquals(2, s.likesYou.size); assertEquals("selam", s.conversations[uid(1)]!!.last().text)
        assertTrue("no demo people", s.matches.none { it.profile.id.startsWith("p") })

        // Swipe right on Selam: the server says it's a match.
        vm.swipe((s.deck as DeckState.Ready).cards.first(), SwipeAction.Like)
        settle(3000) { vm.state.value.pendingMatch != null }
        assertEquals("like", api("swipe").last().optString("dir")); assertEquals("Selam", vm.state.value.pendingMatch?.name)

        // Chat: history, read receipt and send.
        vm.openMatch(uid(1)); settle(2000) { api("read").isNotEmpty() }
        assertTrue(api("history").isNotEmpty()); assertTrue(api("read").isNotEmpty())
        vm.send(uid(1), "hello there"); settle(2000) { api("send").isNotEmpty() && vm.state.value.conversations[uid(1)]!!.last().timeLabel == "now" }
        assertEquals("hello there", api("send").last().optString("text"))
        vm.closeChat()

        // Report and block go to tebesa-chat.
        vm.report(uid(1), "Fake profile or scam"); vm.block(uid(1)); settle(1500) { api("block").isNotEmpty() && api("report").isNotEmpty() }
        assertEquals("Fake profile or scam", api("report").last().optString("reason")); assertTrue(vm.state.value.matches.none { it.profile.id == uid(1) })

        // Payments: "I've paid" alone never fakes Plus in live mode; a Telebirr receipt goes to the team's review queue.
        vm.confirmCardPayment("week"); settle(200)
        assertFalse(vm.state.value.premium)
        val pic = java.io.File(app.cacheDir, "receipt.png")
        android.graphics.Bitmap.createBitmap(60, 120, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, pic.outputStream())
        vm.submitTelebirrReceipt("month", android.net.Uri.fromFile(pic)); settle(3000) { api("receipt").isNotEmpty() && vm.state.value.pendingPayment?.receipt != null }
        assertEquals("monthly", api("receipt").single().optString("plan")); assertNotNull(vm.state.value.pendingPayment); assertFalse(vm.state.value.premium)
        // A second receipt while one is under review: the server says so and the app keeps showing "Receipt sent".
        vm.submitCardReceipt("week", android.net.Uri.fromFile(pic)); settle(2000) { api("receipt").size == 2 && !vm.state.value.paying }
        assertNotNull(vm.state.value.pendingPayment); assertNull(vm.state.value.notice)
        // The admin approves: the next refresh turns Plus on and clears the pending receipt.
        receiptPending = false; gold = true; vm.refresh(); settle(2000) { vm.state.value.premium }
        assertTrue(vm.state.value.premium); assertNull(vm.state.value.pendingPayment)
        assertTrue(synchronized(calls) { calls.toList() }.none { it.optString("api_action") == "stars_invoice" })

        // Card through Paymegate, automatic: personal link, "I've paid" waits for the webhook to turn Plus on.
        gold = false; vm.refresh(); settle(1500) { !vm.state.value.premium }
        val url = runBlocking { vm.polarCheckoutUrl("week") }
        assertEquals("https://pay.paymegate.com/c/order-week", url)
        vm.confirmCardPayment("week"); settle(300)
        assertNotNull(vm.state.value.pendingPayment); assertFalse(vm.state.value.premium)
        vm.refresh(); settle(800)
        assertNotNull("a card payment keeps waiting across refreshes", vm.state.value.pendingPayment)
        gold = true; settle(5000) { vm.state.value.premium }
        assertTrue(vm.state.value.premium); assertNull(vm.state.value.pendingPayment)
        // When card payments aren't set up on the server, there's no personal link (the screen says so).
        polarUp = false; assertNull(runBlocking { vm.polarCheckoutUrl("week") })

        // Sign out ends the server session.
        vm.signOut(); settle(1500) { api("session_end").isNotEmpty() }
        assertTrue(api("session_end").isNotEmpty()); assertNull(LiveApi.session); assertFalse(vm.state.value.signedIn)
    }

    @Test fun newEmailAccountCreatesItsProfile() {
        exists = false
        val app = ApplicationProvider.getApplicationContext<Application>()
        LiveApi.init(app); LiveApi.session = null
        val vm = AppViewModel(app)
        runBlocking { assertTrue(vm.requestCode("new@tebesa.com")) }
        runBlocking { assertFalse(vm.verifyCode("new@tebesa.com", "111111")) }
        runBlocking { assertTrue(vm.verifyCode("new@tebesa.com", "123456")) }
        settle(1500) { !vm.state.value.booting }
        assertEquals(session, LiveApi.session); assertTrue(vm.state.value.signedIn); assertFalse(vm.state.value.onboarded)

        val photos = listOf(Photos.idFor(listOf("https://x/a.jpg")), Photos.idFor(listOf("https://x/b.jpg")))
        vm.completeOnboarding("Meron", 28, listOf("Coffee"), ProfileDetails("long_term", "ethiopian_orthodox", "ET", "amhara", "Books",
            photos, java.time.LocalDate.of(1998, 7, 4), gender = "gender_woman"))
        settle(3000) { saved != null && vm.state.value.deck is DeckState.Ready }
        val p = saved!!; val u = p.getJSONObject("user")
        assertEquals("Woman", p.getString("gender")); assertEquals("Man", p.getString("interest")); assertEquals("Ethiopian Orthodox", p.getString("religion"))
        assertEquals("Amhara Region", u.getString("city")); assertEquals("1998-07-04", u.getString("dob")); assertEquals("Meron", u.getString("name"))
        assertEquals(listOf("https://x/a.jpg", "https://x/b.jpg"), (0 until p.getJSONArray("photos").length()).map { p.getJSONArray("photos").getString(it) })
        assertTrue(vm.state.value.onboarded)
    }

    @Test fun distanceSharesARoughLocationAndFilters() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        val lm = app.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
        shadowOf(lm).setProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER, true)
        shadowOf(lm).simulateLocation(android.location.Location(android.location.LocationManager.NETWORK_PROVIDER).apply {
            latitude = 9.0312; longitude = 38.7469; time = System.currentTimeMillis() })
        LiveApi.init(app); LiveApi.session = session; LiveApi.localSet("loc_on", null)
        val vm = AppViewModel(app)
        settle(4000) { vm.state.value.deck is DeckState.Ready && vm.state.value.onboarded }
        vm.updateSettings { it.copy(useLocation = true, maxDistanceKm = 50f) }
        settle(4000) { calls.any { it.optString("_path").endsWith("/tebesa-location") } && (vm.state.value.deck as? DeckState.Ready)?.cards?.size == 3 }
        val set = calls.last { it.optString("_path").endsWith("/tebesa-location") }
        assertEquals("set", set.optString("action")); assertEquals(session, set.optString("session")); assertEquals(9.0312, set.optDouble("lat"), 1e-6)
        assertEquals(listOf("Selam", "Liya", "NoLoc"), (vm.state.value.deck as DeckState.Ready).cards.map { it.name })   // 90 km is outside 0-50
        assertNull(vm.state.value.notice)
        vm.updateSettings { it.copy(useLocation = false) }
        settle(3000) { calls.last { it.optString("_path").endsWith("/tebesa-location") }.optString("action") == "clear" && (vm.state.value.deck as? DeckState.Ready)?.cards?.size == 4 }
        assertEquals("clear", calls.last { it.optString("_path").endsWith("/tebesa-location") }.optString("action"))
        assertEquals(4, (vm.state.value.deck as DeckState.Ready).cards.size)
    }
}
