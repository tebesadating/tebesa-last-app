package app.sway.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Live (Supabase) or demo (built-in sample data). Change it here only. */
object AppConfig {
    const val LIVE = true
}

class ApiError(val code: String, val status: Int = 0, val data: JSONObject? = null) : Exception(code)

/**
 * The same backend the current Mini App and website use (Supabase Edge Functions), reached the same way as
 * tebesa-web on Android: a revocable session from `tebesa-gateway` (email code or Telegram 4-digit login), then
 * every call goes through the gateway as {action:"call", session, fn, api_action, ...}.
 * Payments: Telebirr and card (Polar) receipts go to the admin review queue with rapid-processor "receipt".
 */
object LiveApi {
    /** Only tests change this (to a local fake server). */
    @androidx.annotation.VisibleForTesting var SB_URL = "https://wisemrodjophhzcnkmst.supabase.co"
    private const val SB_KEY = "sb_publishable_lfGEMbXwTAxXBTATVFnFxA_SItmRBs2"   // public key, same as tebesa-web
    private val GATEWAY get() = "$SB_URL/functions/v1/tebesa-gateway"
    private const val PREFS = "tebesa_live"
    const val TG_BOT = "tebesadating_bot"
    const val TG_LOGIN_APP = "login"

    private lateinit var appContext: Context
    fun init(context: Context) { appContext = context.applicationContext }
    private val prefs get() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var session: String?
        get() = prefs.getString("session", null)?.takeIf { Regex("[a-f0-9]{64}").matches(it) }
        set(v) { prefs.edit().apply { if (v == null) remove("session") else putString("session", v) }.apply() }
    /** Things the server does not store yet; kept on this phone. */
    fun localGet(key: String): String? = prefs.getString("local_$key", null)
    fun localSet(key: String, v: String?) = prefs.edit().apply { if (v == null) remove("local_$key") else putString("local_$key", v) }.apply()

    /** Called when the server says the session is no longer valid. */
    var onSignedOut: (() -> Unit)? = null

    internal suspend fun post(url: String, body: JSONObject, auth: Boolean = true, timeoutMs: Int = 20000): Pair<Int, JSONObject> = withContext(Dispatchers.IO) {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = timeoutMs; readTimeout = timeoutMs; doOutput = true
            setRequestProperty("Content-Type", "application/json"); setRequestProperty("apikey", SB_KEY)
            if (auth) setRequestProperty("Authorization", "Bearer $SB_KEY")
        }
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to (runCatching { JSONObject(text) }.getOrNull() ?: JSONObject())
        } catch (e: java.net.SocketTimeoutException) { throw ApiError("timeout") }
        catch (e: java.io.IOException) { throw ApiError("network_error") }
        finally { c.disconnect() }
    }

    /** A call to rapid-processor / tebesa-chat / tebesa-photos through the gateway. */
    suspend fun call(fn: String, action: String, extra: JSONObject = JSONObject(), timeoutMs: Int = 20000): JSONObject {
        val s = session ?: run { onSignedOut?.invoke(); throw ApiError("unauthorized", 401) }
        val body = JSONObject(extra.toString()).put("action", "call").put("session", s).put("fn", fn).put("api_action", action)
        val (code, j) = post(GATEWAY, body, timeoutMs = timeoutMs)
        if (code == 401) { session = null; onSignedOut?.invoke(); throw ApiError("unauthorized", 401) }
        if (code >= 400) throw ApiError(j.optString("error").ifBlank { "http_$code" }, code)
        return j
    }
    suspend fun app(action: String, extra: JSONObject = JSONObject()) = call("rapid-processor", action, extra)
    suspend fun chat(action: String, extra: JSONObject = JSONObject()) = call("tebesa-chat", action, extra)
    /** Unmatch, super likes, read receipts / online privacy, "online now" (tebesa-social; takes the session directly). */
    suspend fun social(action: String, extra: JSONObject = JSONObject()): JSONObject {
        val s = session ?: run { onSignedOut?.invoke(); throw ApiError("unauthorized", 401) }
        val (code, j) = post("$SB_URL/functions/v1/tebesa-social", JSONObject(extra.toString()).put("action", action).put("session", s))
        if (code == 401) { session = null; onSignedOut?.invoke(); throw ApiError("unauthorized", 401) }
        if (code >= 400) throw ApiError(j.optString("error").ifBlank { "http_$code" }, code, j)
        return j
    }

    // ---- sign-in -----------------------------------------------------------------------------
    /** Supabase Auth emails a 6-digit code. Returns null when sent, otherwise a message. */
    suspend fun sendEmailCode(email: String): String? {
        val (code, _) = post("$SB_URL/auth/v1/otp", JSONObject().put("email", email.lowercase()).put("create_user", true), auth = false)
        return when { code in 200..299 -> null; code == 429 -> "Please wait a minute before asking for a new code."; else -> "Could not send the code. Please check the email address." }
    }
    private suspend fun checkEmailCode(email: String, token: String): String? {
        val (code, j) = post("$SB_URL/auth/v1/verify", JSONObject().put("type", "email").put("email", email.lowercase()).put("token", token), auth = false)
        return if (code in 200..299) j.optString("access_token").ifBlank { null } else null
    }
    /** Email code -> Tebesa session. */
    suspend fun emailLogin(email: String, token: String): Boolean {
        val access = checkEmailCode(email, token) ?: return false
        val (_, j) = post(GATEWAY, JSONObject().put("action", "email_login").put("access_token", access).put("device", "android"))
        val s = j.optString("session"); if (!j.optBoolean("ok") || s.isBlank()) return false
        session = s; return true
    }
    /** Adds an email to the account that is signed in now. Returns null when done, otherwise a message. */
    suspend fun linkEmail(email: String, token: String): String? {
        val access = checkEmailCode(email, token) ?: return "That code is wrong or has expired."
        val (_, j) = post(GATEWAY, JSONObject().put("action", "email_link").put("access_token", access).put("session", session ?: ""))
        if (j.optBoolean("ok")) return null
        return when (j.optString("error")) {
            "email_in_use" -> "This email already belongs to another Tebesa account."
            "already_linked" -> "This account already has a different email."
            else -> "Could not add the email. Please try again."
        }
    }
    /** Telegram: a secret verifier stays on the phone; the public token goes to Telegram with a 4-digit code. */
    class TelegramLogin(val verifier: String, val code: String, val url: String, val startedAt: Long = System.currentTimeMillis())
    fun startTelegramLogin(): TelegramLogin {
        val verifier = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val token = sha256(verifier).take(48)
        val code = (token.take(8).toLong(16) % 10000).toString().padStart(4, '0')
        return TelegramLogin(verifier, code, "https://t.me/$TG_BOT/$TG_LOGIN_APP?startapp=$token")
    }
    /** true when the person finished in Telegram and a session was stored. */
    suspend fun pollTelegramLogin(t: TelegramLogin): Boolean {
        val (_, j) = post(GATEWAY, JSONObject().put("action", "login_poll").put("verifier", t.verifier).put("device", "android"))
        val s = j.optString("session"); if (!j.optBoolean("ok") || s.isBlank()) return false
        session = s; return true
    }
    suspend fun signOut() {
        val s = session ?: return
        session = null
        runCatching { post(GATEWAY, JSONObject().put("action", "session_end").put("session", s)) }
    }
    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    // ---- location (new function tebesa-location; takes the gateway session directly) ----
    /** Saves a rough position. Returns null when saved, otherwise a message. */
    suspend fun sendLocation(lat: Double, lng: Double): String? {
        val (code, j) = post("$SB_URL/functions/v1/tebesa-location", JSONObject().put("action", "set").put("session", session ?: "").put("lat", lat).put("lng", lng))
        if (code == 401) { session = null; onSignedOut?.invoke(); return "Please sign in again." }
        return when { code in 200..299 -> null; code == 404 -> "Distance is not switched on on the server yet."; else -> errorText(ApiError(j.optString("error").ifBlank { "http_$code" })) }
    }
    suspend fun clearLocation() { runCatching { post("$SB_URL/functions/v1/tebesa-location", JSONObject().put("action", "clear").put("session", session ?: "")) } }
    /** The phone's last known rough position (network first), or null when location is off. Needs ACCESS_COARSE_LOCATION. */
    @android.annotation.SuppressLint("MissingPermission")
    suspend fun phoneLocation(): Pair<Double, Double>? = withContext(Dispatchers.Main) {
        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        if (androidx.core.content.ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.ACCESS_COARSE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return@withContext null
        val providers = listOf(android.location.LocationManager.NETWORK_PROVIDER, android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.PASSIVE_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val recent = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 6 * 3600_000 }.maxByOrNull { it.time }
        if (recent != null) return@withContext recent.latitude to recent.longitude
        val provider = providers.firstOrNull() ?: return@withContext null
        if (android.os.Build.VERSION.SDK_INT < 30) {
            return@withContext providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }?.let { it.latitude to it.longitude }
        }
        kotlinx.coroutines.withTimeoutOrNull(15_000) {
            kotlinx.coroutines.suspendCancellableCoroutine<Pair<Double, Double>?> { cont ->
                val cancel = android.os.CancellationSignal(); cont.invokeOnCancellation { cancel.cancel() }
                lm.getCurrentLocation(provider, cancel, appContext.mainExecutor) { loc -> if (cont.isActive) cont.resumeWith(Result.success(loc?.let { it.latitude to it.longitude })) }
            }
        }
    }

    // ---- photos ------------------------------------------------------------------------------
    /** A picked picture as a JPEG data URL, at most [max] pixels on the long side. */
    private fun jpegDataUrl(uri: Uri, max: Int, quality: Int): String {
        val cr = appContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1; while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= max) sample *= 2
        val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw ApiError("bad_image")
        val scale = minOf(1f, max.toFloat() / maxOf(bmp.width, bmp.height))
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream(); small.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Shrinks a picked photo and uploads it (tebesa-photos). Returns the photo's link. */
    suspend fun uploadPhoto(uri: Uri): String = withContext(Dispatchers.IO) {
        val dataUrl = jpegDataUrl(uri, 1000, 80)
        val j = call("tebesa-photos", "upload", JSONObject().put("image", dataUrl), timeoutMs = 90000)
        j.optString("url").ifBlank { throw ApiError("upload_failed") }
    }

    // ---- payments ----------------------------------------------------------------------------
    /** Server plan ids for the app's plans. */
    val PLAN = mapOf("day" to "daily", "week" to "weekly", "month" to "monthly")

    /**
     * Card (Paymegate): a personal checkout link from the tebesa-card function (its order carries this payment's id,
     * so Paymegate's signed webhook turns Plus on by itself). Null when no link can be made.
     */
    suspend fun cardAvailable(): Boolean = runCatching {
        val (code, j) = post("$SB_URL/functions/v1/tebesa-card", JSONObject().put("action", "info"), timeoutMs = 10000)
        code in 200..299 && j.optBoolean("card", false)
    }.getOrDefault(false)

    suspend fun polarCheckout(planId: String): String? = runCatching {
        val (code, j) = post("$SB_URL/functions/v1/tebesa-card", JSONObject().put("action", "checkout").put("plan", planId).put("session", session ?: ""), timeoutMs = 15000)
        if (code in 200..299) j.optString("url").takeIf { it.startsWith("https://") } else null
    }.getOrNull()

    /** Sends a Telebirr or card receipt for the team to check (rapid-processor "receipt"). */
    suspend fun submitReceipt(planId: String, uri: Uri) = withContext(Dispatchers.IO) {
        val image = jpegDataUrl(uri, 1400, 85)
        app("receipt", JSONObject().put("plan", PLAN[planId] ?: "weekly").put("image", image))
    }

    // ---- what the database stores (English labels, same values as tebesa-web) ----------------
    val GENDER = mapOf("gender_woman" to "Woman", "gender_man" to "Man")
    val SHOW = mapOf(ShowMe.Women to "Woman", ShowMe.Men to "Man", ShowMe.Everyone to "Everyone")
    val REGION = mapOf("addis_ababa" to "Addis Ababa", "afar" to "Afar Region", "amhara" to "Amhara Region", "benishangul_gumuz" to "Benishangul-Gumuz Region",
        "central_ethiopia" to "Central Ethiopia Regional State", "dire_dawa" to "Dire Dawa", "gambela" to "Gambela Region", "harari" to "Harari Region",
        "oromia" to "Oromia Region", "sidama" to "Sidama Region", "somali" to "Somali Region", "south_ethiopia" to "South Ethiopia Regional State",
        "south_west_ethiopia" to "South West Ethiopia Peoples' Region", "tigray" to "Tigray Region")
    val RELIGION = mapOf("ethiopian_orthodox" to "Ethiopian Orthodox", "protestant" to "Protestant", "catholic" to "Catholic", "muslim" to "Muslim",
        "seventh_day_adventist" to "Seventh-day Adventist", "jehovahs_witness" to "Jehovah's Witness", "other_christian" to "Other Christian",
        "traditional" to "Traditional/Indigenous belief", "none" to "No religion", "prefer_not_to_say" to "Prefer not to say")
    fun <K> codeOf(map: Map<K, String>, label: String?): K? = map.entries.firstOrNull { it.value == label }?.key
    fun countryName(code: String): String = java.util.Locale("", code).getDisplayCountry(java.util.Locale.ENGLISH)

    fun errorText(e: Throwable): String = when ((e as? ApiError)?.code) {
        "name_required" -> "Your name needs at least 2 letters."
        "invalid_birthday" -> "Please check your date of birth."
        "must_be_18" -> "You need to be 18 or older."
        "invalid_gender" -> "Please choose Woman or Man."
        "network_error" -> "No internet connection. Please try again."
        "timeout" -> "Tebesa is slow to answer. Please try again."
        "rate_limited" -> "Too many tries. Please wait a minute."
        "already_pending" -> "You already have a receipt under review. We'll turn on Plus soon."
        "bad_image" -> "That picture can't be used. Please upload a clear screenshot."
        "image_too_large" -> "That picture is too big. Please use a screenshot."
        "bad_plan" -> "That plan isn't available. Please choose another one."
        "account_restricted" -> "Your account is restricted. Contact ${PaymentConfig.TELEGRAM_SUPPORT}."
        "unauthorized" -> "Please sign in again."
        "gold_required" -> "This is a Tebesa Plus feature."
        "swipe_limit" -> "You've used today's free swipes."
        "upgrade_required" -> "Match first to keep chatting."
        "prematch_limit" -> "You've used today's messages before matching."
        "blocked" -> "You can't message this person."
        "not_matched" -> "You need to match first."
        "not_found" -> "This profile is no longer available."
        "already_matched" -> "You already matched. Use Unmatch instead."
        "too_long" -> "That message is too long."
        "unmatched" -> "You're no longer matched with this person."
        "super_limit" -> "You've used today's super likes. Tebesa Plus gives you 5 a day."
        else -> "Something went wrong (${e.message}). Please try again."
    }
}

/**
 * Real photos. The screens identify pictures by an Int "seed" (positive = generated demo portrait).
 * A real photo set gets a negative seed that maps to its links, so the screens did not have to change.
 */
object Photos {
    private val lists = ConcurrentHashMap<Int, List<String>>()
    private val ids = ConcurrentHashMap<String, Int>()
    private val next = AtomicInteger(-1000)
    fun idFor(urls: List<String>): Int {
        if (urls.isEmpty()) return 7
        val key = urls.joinToString("\n")
        return ids.getOrPut(key) { next.getAndDecrement().also { lists[it] = urls } }
    }
    fun urls(seed: Int): List<String> = lists[seed].orEmpty()
    /** One seed per photo (for the photo grid). */
    fun singles(seed: Int): List<Int> = urls(seed).map { idFor(listOf(it)) }
    /** Joins per-photo seeds back into one set. */
    fun combine(seeds: List<Int>): Int = idFor(seeds.flatMap { urls(it) })
}

/** Everyone the app has seen from the server, so any screen can find a person by id. */
object People {
    val map = ConcurrentHashMap<String, Profile>()
    fun find(id: String): Profile? = map[id] ?: SampleData.profiles.firstOrNull { it.id == id }
    /** A server profile ({id, name:"Hana, 26", distance, job, bio, interests, image, photos}) -> Profile. */
    fun from(j: JSONObject, likesYou: Boolean = false): Profile {
        val id = j.optString("id")
        val parts = j.optString("name").split(", ")
        val km = Regex("^(\\d+) km away$").find(j.optString("distance"))?.groupValues?.get(1)?.toIntOrNull()
        val photos = j.optJSONArray("photos").strings().ifEmpty { listOfNotNull(j.optString("image").ifBlank { null }) }
        val old = map[id]
        val p = Profile(
            id = id, name = parts.getOrNull(0)?.ifBlank { null } ?: old?.name ?: "Tebesa member",
            age = parts.getOrNull(1)?.toIntOrNull() ?: old?.age ?: 0,
            job = j.optString("job").ifBlank { old?.job ?: "" }, school = null,
            distanceKm = km ?: -1, bio = j.optString("bio").ifBlank { old?.bio ?: "" },
            interests = j.optJSONArray("interests").strings().ifEmpty { old?.interests.orEmpty() }, prompts = emptyList(),
            photoCount = photos.size.coerceAtLeast(1), seed = if (photos.isEmpty()) (old?.seed ?: 7) else Photos.idFor(photos),
            likesYou = likesYou || old?.likesYou == true, place = if (km == null) j.optString("distance").ifBlank { null } else null,
            matchPct = if (j.has("match")) j.optInt("match") else old?.matchPct,
        )
        map[id] = p
        return p
    }
}

fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).ifBlank { null } }
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
