package app.sway.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.sway.MainActivity
import app.sway.R
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Phone notifications for new matches, likes, messages and Tebesa Plus news.
 *
 * Android checks the server in the background about every 15 minutes (WorkManager; Android may wait
 * longer when the battery saver is on) and shows what is new since the last check. Nothing is shown
 * while the app is open, and the first check after signing in only remembers what is already there.
 * The choices in Settings > Notifications (matches / messages / likes) are respected.
 */
object Push {
    private const val WORK = "tebesa-push"
    const val CHANNEL = "tebesa_activity"
    /** True while the app is on screen (set by MainActivity). */
    @Volatile var visible = false

    fun schedule(ctx: Context) {
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val wm = runCatching { WorkManager.getInstance(ctx) }.getOrNull() ?: return   // not available (tests)
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PushWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
        // Remember what is already there right away, so the first background check only shows new things.
        wm.enqueueUniqueWork("$WORK-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<PushWorker>().setConstraints(net).build())
    }

    fun cancel(ctx: Context) {
        runCatching { WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }
        LiveApi.localSet("push_n", null); LiveApi.localSet("push_t", null)
        NotificationManagerCompat.from(ctx).cancelAll()
    }

    /** Settings > Notifications, kept on the phone. */
    fun loadPrefs(): NotificationPrefs {
        val v = LiveApi.localGet("notif_prefs") ?: return NotificationPrefs()
        val on = v.split(",").toSet()
        return NotificationPrefs(matches = "m" in on, messages = "s" in on, likes = "l" in on, tips = "t" in on)
    }
    fun savePrefs(p: NotificationPrefs) = LiveApi.localSet("notif_prefs",
        listOfNotNull("m".takeIf { p.matches }, "s".takeIf { p.messages }, "l".takeIf { p.likes }, "t".takeIf { p.tips }, "x").joinToString(","))

    private fun canNotify(ctx: Context): Boolean =
        NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** Strings in the language chosen in the app (the background has no Activity). */
    private fun localized(ctx: Context): Context {
        val lang = LanguageStore(ctx).load() ?: return ctx
        val config = Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang.code)) }
        return ctx.createConfigurationContext(config)
    }

    private fun channel(ctx: Context, r: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, r.getString(R.string.notifications), NotificationManager.IMPORTANCE_HIGH))
    }

    @android.annotation.SuppressLint("MissingPermission")   // checked in canNotify()
    private fun show(ctx: Context, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_tebesa).setColor(0xFF5B4CF0.toInt())
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        NotificationManagerCompat.from(ctx).notify(id, n)
    }

    /** One check: compare with what we saw last time and show what is new. */
    suspend fun check(ctx: Context) {
        val items = LiveApi.app("notifications").optJSONArray("items").objects()
        val threads = LiveApi.chat("inbox").optJSONObject("threads") ?: JSONObject()
        val first = LiveApi.localGet("push_n") == null
        val lastN = LiveApi.localGet("push_n")?.toLongOrNull() ?: 0L
        val seenT = runCatching { JSONObject(LiveApi.localGet("push_t") ?: "{}") }.getOrDefault(JSONObject())
        val newT = JSONObject()
        val newItems = items.filter { it.optLong("id") > lastN && !it.optBoolean("read") }
        val newChats = mutableListOf<Pair<String, JSONObject>>()
        threads.keys().forEach { peer ->
            val t = threads.getJSONObject(peer); val at = t.optString("lastAt"); newT.put(peer, at)
            if (t.optInt("unread") > 0 && !t.optBoolean("lastFromMe") && at > seenT.optString(peer, "")) newChats += peer to t
        }
        val show = !first && !visible && canNotify(ctx)
        if (show) {
            val r = localized(ctx); channel(ctx, r)
            val prefs = loadPrefs()
            val nameOf = { j: JSONObject -> if (j.isNull("name")) null else j.optString("name").ifBlank { null } }
            if (prefs.messages && newChats.isNotEmpty()) {
                // Names of the people writing (matches; people who wrote before matching are in the inbox "peers").
                val names = HashMap<String, String>()
                runCatching { LiveApi.app("matches") }.getOrNull()?.optJSONArray("matches").objects()
                    .forEach { m -> names[m.optString("id")] = m.optString("name").substringBefore(",") }
                newChats.forEach { (peer, t) ->
                    show(ctx, peer.hashCode(), names[peer] ?: People.map[peer]?.name ?: r.getString(R.string.app_name), t.optString("last"))
                }
            }
            val likes = newItems.filter { it.optString("type") == "like" }
            if (prefs.likes && likes.isNotEmpty()) {
                val text = if (likes.size > 1) r.getString(R.string.notif_likes_title, likes.size)
                    else nameOf(likes[0])?.let { r.getString(R.string.notif_like_name, it) } ?: r.getString(R.string.notif_like_someone)
                show(ctx, 1001, r.getString(R.string.app_name), text)
            }
            newItems.filter { it.optString("type") == "match" }.takeIf { prefs.matches }?.forEach { m ->
                show(ctx, 2000 + m.optInt("id") % 100000, r.getString(R.string.notif_match_title), r.getString(R.string.notif_match_body, nameOf(m) ?: ""))
            }
            // Tebesa Plus switched on, payment news and messages from the Tebesa team: always.
            newItems.filter { it.optString("type") !in setOf("like", "match") && !it.isNull("text") && it.optString("text").isNotBlank() }.forEach { n ->
                show(ctx, 3000 + n.optInt("id") % 100000, r.getString(R.string.app_name), n.optString("text"))
            }
        }
        val maxN = (items.maxOfOrNull { it.optLong("id") } ?: 0L).coerceAtLeast(lastN)
        LiveApi.localSet("push_n", maxN.toString()); LiveApi.localSet("push_t", newT.toString())
    }
}

class PushWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        LiveApi.init(applicationContext)
        if (!AppConfig.LIVE || LiveApi.session == null) return Result.success()
        return try { Push.check(applicationContext); Result.success() }
        catch (e: ApiError) { if (e.code == "unauthorized") Result.success() else Result.retry() }
        catch (e: Exception) { Result.retry() }
    }
}
