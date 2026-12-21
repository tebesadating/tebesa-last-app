package app.sway.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import app.sway.R
import app.sway.data.AppLanguage
import app.sway.data.LanguageStore
import androidx.lifecycle.viewModelScope
import app.sway.data.AppConfig
import app.sway.data.ageFrom
import app.sway.data.PendingPayment
import app.sway.data.PaymentConfig
import app.sway.data.PayMethod
import app.sway.data.Countries
import app.sway.data.ApiError
import app.sway.data.AppNotification
import app.sway.data.DemoRepository
import app.sway.data.DiscoverySettings
import app.sway.data.LiveApi
import app.sway.data.Match
import app.sway.data.Message
import app.sway.data.NotificationPrefs
import app.sway.data.People
import app.sway.data.Photos
import app.sway.data.Profile
import app.sway.data.ProfileDetails
import app.sway.data.SampleData
import app.sway.data.ShowMe
import app.sway.data.SwayRepository
import app.sway.data.SwipeAction
import app.sway.data.objects
import app.sway.data.strings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

sealed interface DeckState {
    data object Loading : DeckState
    data object Error : DeckState
    data class Ready(val cards: List<Profile>) : DeckState
}

data class UiState(
    val signedIn: Boolean = false,
    val onboarded: Boolean = false,
    val me: Profile = SampleData.me,
    val deck: DeckState = DeckState.Loading,
    val lastSwiped: Pair<Profile, SwipeAction>? = null,
    val matches: List<Match> = emptyList(),
    val conversations: Map<String, List<Message>> = emptyMap(),
    val typing: Set<String> = emptySet(),
    val likesYou: List<Profile> = if (AppConfig.LIVE) emptyList() else SampleData.profiles.filter { it.likesYou },
    val pendingMatch: Profile? = null,
    val premium: Boolean = false,
    /** When Tebesa Plus ends (ISO time from the server), shown to members instead of "Upgrade" / "Get Plus". */
    val plusUntil: String? = null,
    /** This account is a Tebesa admin (from the server's status); shows the Admin panel button. */
    val isAdmin: Boolean = false,
    /** Set when Tebesa Plus just switched on (or got longer): the "You got Tebesa Plus" pop-up shows this end date. */
    val plusCelebration: String? = null,
    val stars: Int = if (AppConfig.LIVE) 1 else 3,          // super likes left today (live: from tebesa-social)
    /** People who super liked me and I haven't answered yet (live). Shown to free members too. */
    val superLikers: List<Profile> = emptyList(),
    /** Free members (live): how many people liked me + tiny blurred thumbnails (data: URLs) from tebesa-social "likes_preview". */
    val likesPreviewCount: Int? = null,
    val likesPreview: List<String?> = emptyList(),
    /** Matches who are online now and let others see it (live). */
    val online: Set<String> = emptySet(),
    /** Other people's heights from the server (live); 0 = asked, none set. */
    val heights: Map<String, Int> = emptyMap(),
    /** Bumped when card details (religion, place) arrive, so open profiles redraw. */
    val detailsVersion: Int = 0,
    val settings: DiscoverySettings = if (AppConfig.LIVE) DiscoverySettings(maxDistanceKm = 160f) else DiscoverySettings(),
    val notificationPrefs: NotificationPrefs = NotificationPrefs(),
    val notifications: List<AppNotification> = if (AppConfig.LIVE) emptyList() else initialNotifications(),
    val simulateOffline: Boolean = false,
    val darkMode: Boolean? = null,
    val language: AppLanguage? = null,
    // Privacy & account
    val ghostMode: Boolean = false,
    val readReceipts: Boolean = true,
    val onlineStatus: Boolean = true,
    val blocked: List<Profile> = emptyList(),
    val linkedEmail: String? = null,
    // Messages sent before matching (Tebesa Plus: PRE_MATCH_DAILY a day)
    val preMatchSent: Int = 0,
    val preMatchDay: java.time.LocalDate? = null,
    val pendingPayment: PendingPayment? = null,
    /** A receipt is being uploaded (live). */
    val paying: Boolean = false,
    // Live mode
    val booting: Boolean = false,
    /** A short message to show in a dialog (errors, "not connected yet"). */
    val notice: String? = null,
) {
    fun isMatched(id: String) = matches.any { it.profile.id == id }
    /** They wrote to me first (no match): anyone may answer, free or Plus (tebesa-chat allows it). */
    fun theyWrote(id: String) = !isMatched(id) && conversations[id].orEmpty().any { !it.fromMe }
    fun preMatchLeft(): Int =
        if (!premium) 0 else PRE_MATCH_DAILY - (if (preMatchDay == java.time.LocalDate.now()) preMatchSent else 0)
}

const val PRE_MATCH_DAILY = 3

private fun initialNotifications() = listOf(
    AppNotification(1, R.string.notif_likes_title, R.string.notif_likes_body, "2h", AppNotification.Kind.Like, true, titleArg = 4),
    AppNotification(2, R.string.notif_tip_title, R.string.notif_tip_body, "1d", AppNotification.Kind.System, true),
    AppNotification(3, R.string.notif_welcome_title, R.string.notif_welcome_body, "2d", AppNotification.Kind.System, false),
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo: SwayRepository = DemoRepository()
    private val languageStore = LanguageStore(app)
    private val _state = MutableStateFlow(UiState(language = languageStore.load()))
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var msgId = 1000L
    private val live = AppConfig.LIVE
    private var refreshJob: Job? = null
    private var chatJob: Job? = null

    init {
        if (live) {
            LiveApi.init(app)
            LiveApi.onSignedOut = { viewModelScope.launch { signOutLocal() } }
            loadLocalPrefs()
            viewModelScope.launch { PaymentConfig.CARD_PAYMENTS = LiveApi.cardAvailable() }
            if (LiveApi.session != null) viewModelScope.launch { boot() }
        } else {
            // Seed one existing conversation so the inbox is not empty on first look.
            val seeded = SampleData.profiles.first { it.id == "p8" }
            _state.update {
                it.copy(
                    matches = listOf(Match(seeded, isNew = false, matchedRes = R.string.matched_days_ago, matchedArg = 3)),
                    conversations = mapOf(
                        seeded.id to listOf(
                            Message(1, false, "Hey! Your bike looks like it's seen some miles 🚲", "Mon"),
                            Message(2, true, "It has! Mostly to bakeries though.", "Mon"),
                            Message(3, false, "Respect. Favourite one?", "Mon", read = false),
                        )
                    ),
                )
            }
        }
    }

    /** Daily rules (admin panel -> Rules): messages when today's swipes or likes are used up. */
    private suspend fun limitText(plus: Boolean, max: Int?): String {
        val r = getApplication<Application>()
        if (!plus) return r.getString(app.sway.R.string.swipes_out)
        val n = max ?: runCatching { LiveApi.social("limits").optInt("swipes_max") }.getOrNull() ?: 0
        return r.getString(app.sway.R.string.swipe_limit_plus, n)
    }
    private fun likeLimitText(e: ApiError): String {
        val r = getApplication<Application>(); val max = e.data?.optInt("max") ?: 0
        return if (e.data?.optBoolean("plus") == true) r.getString(app.sway.R.string.like_limit_plus, max)
            else r.getString(app.sway.R.string.like_limit_free, max)
    }
    private fun notice(e: Throwable) { if ((e as? ApiError)?.code != "unauthorized") _state.update { it.copy(notice = LiveApi.errorText(e)) } }
    fun dismissNotice() = _state.update { it.copy(notice = null) }

    // --- Auth -------------------------------------------------------------------------------
    /** Live: emails a sign-in code (or, for a Telegram "@name" in demo mode, pretends to). */
    suspend fun requestCode(target: String): Boolean {
        if (!live) return repo.requestCode(target)
        return runCatching { LiveApi.sendEmailCode(target) }.fold({ msg -> if (msg != null) _state.update { it.copy(notice = msg) }; msg == null }, { notice(it); false })
    }
    suspend fun verifyCode(target: String, code: String): Boolean {
        if (!live) {
            val ok = repo.verifyCode(target, code)
            if (ok) _state.update { it.copy(signedIn = true) }
            return ok
        }
        val ok = runCatching { LiveApi.emailLogin(target, code) }.getOrElse { notice(it); return false }
        if (!ok) { _state.update { it.copy(notice = getApplication<Application>().getString(app.sway.R.string.code_wrong)) }; return false }
        boot(); return true
    }
    suspend fun signInWithEmail(email: String, password: String): Boolean {
        val ok = repo.signInWithEmail(email, password)
        if (ok) _state.update { it.copy(signedIn = true) }
        return ok
    }
    fun startTelegramLogin() = LiveApi.startTelegramLogin()
    suspend fun pollTelegramLogin(t: LiveApi.TelegramLogin): Boolean { if (!LiveApi.pollTelegramLogin(t)) return false; boot(); return true }
    /** Waits until the start-up profile check has finished (live). */
    suspend fun awaitBoot() { if (live) _state.first { !it.booting } }

    /** Signing in to an existing account skips the profile setup and opens the app with the saved profile. */
    fun finishSignIn() {
        _state.update { it.copy(signedIn = true, onboarded = true) }
        loadDeck()
    }

    fun completeOnboarding(name: String, age: Int, interests: List<String>, details: ProfileDetails) {
        val seeds = details.photoSeeds
        val me = _state.value.me.copy(
            name = name.ifBlank { _state.value.me.name }, age = age, interests = if (live) interests else interests.ifEmpty { _state.value.me.interests },
            relationshipGoal = details.relationshipGoal, religion = details.religion,
            countryCode = details.countryCode, region = details.region,
            bio = details.bio.ifBlank { if (live) "" else _state.value.me.bio },
            seed = if (seeds.any { it < 0 }) Photos.combine(seeds) else seeds.firstOrNull() ?: _state.value.me.seed,
            photoCount = seeds.size.coerceAtLeast(1),
            birthDate = details.birthDate, gender = details.gender ?: _state.value.me.gender,
            job = if (live) "" else _state.value.me.job, school = if (live) null else _state.value.me.school,
        )
        if (!live) { _state.update { it.copy(onboarded = true, me = me) }; loadDeck(); return }
        // No "show me" step in onboarding: default to the other gender, like tebesa-web.
        val show = if (me.gender == "gender_man") ShowMe.Women else ShowMe.Men
        _state.update { it.copy(onboarded = true, me = me, settings = it.settings.copy(showMe = show)) }
        viewModelScope.launch {
            runCatching { saveProfile(me) }.onFailure { notice(it); _state.update { s -> s.copy(onboarded = false) }; return@launch }
            saveLocalPrefs(); afterSignIn()
        }
    }

    fun signOut() {
        if (live) { val s = LiveApi.session; viewModelScope.launch { app.sway.data.FcmTokens.unregister(s); LiveApi.signOut() } }
        signOutLocal()
    }
    private fun signOutLocal() {
        refreshJob?.cancel(); chatJob?.cancel()
        if (live) app.sway.data.Push.cancel(getApplication())
        _state.value = UiState(language = _state.value.language, darkMode = _state.value.darkMode)
    }

    fun setLanguage(lang: AppLanguage) { languageStore.save(lang); _state.update { it.copy(language = lang) } }

    // --- Live: loading the account ------------------------------------------------------------
    private suspend fun boot() {
        _state.update { it.copy(booting = true) }
        try {
            val got = LiveApi.app("get")
            if (got.optBoolean("exists")) {
                _state.update { it.copy(signedIn = true, onboarded = true, me = meFrom(got.optJSONObject("profile") ?: JSONObject())) }
                afterSignIn()
            } else _state.update { it.copy(signedIn = true, onboarded = false) }
        } catch (e: Exception) { notice(e) }
        finally { _state.update { it.copy(booting = false) } }
    }
    private fun afterSignIn() {
        loadDeck(); refresh(); loadBlocked()
        app.sway.data.Push.schedule(getApplication())          // phone notifications (background check)
        app.sway.data.FcmTokens.register(getApplication())     // instant notifications (Firebase wakes the check)
        // Location on: refresh the saved (rough) position at most every 6 hours.
        if (_state.value.settings.useLocation && System.currentTimeMillis() - (LiveApi.localGet("loc_at")?.toLongOrNull() ?: 0L) > 6 * 3600_000L)
            viewModelScope.launch { if (sendLocation()) loadDeck() }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch { while (isActive) { delay(20_000); refresh() } }
    }
    private fun meFrom(pr: JSONObject): Profile {
        val u = pr.optJSONObject("user") ?: JSONObject()
        val birth = runCatching { java.time.LocalDate.parse(u.optString("dob").take(10)) }.getOrNull()
        val region = LiveApi.codeOf(LiveApi.REGION, u.optString("city"))
        val country = if (region != null) Countries.ETHIOPIA
            else u.optString("city").ifBlank { null }?.let { c -> java.util.Locale.getISOCountries().firstOrNull { LiveApi.countryName(it) == c } }
        LiveApi.codeOf(LiveApi.SHOW, pr.optString("interest"))?.let { s -> _state.update { it.copy(settings = it.settings.copy(showMe = s)) } }
        val photos = pr.optJSONArray("photos").strings()
        return Profile(
            id = "me", name = u.optString("name"), age = birth?.let { ageFrom(it) } ?: 0, job = LiveApi.localGet("job").orEmpty(),
            school = u.optString("educationLevel").ifBlank { null }, distanceKm = 0, bio = u.optString("bio"),
            interests = pr.optJSONArray("selectedInterests").strings(), prompts = emptyList(),
            photoCount = photos.size.coerceAtLeast(1), seed = Photos.idFor(photos),
            relationshipGoal = LiveApi.localGet("goal"), religion = LiveApi.codeOf(LiveApi.RELIGION, pr.optString("religion")),
            countryCode = country, region = region, birthDate = birth, gender = LiveApi.codeOf(LiveApi.GENDER, pr.optString("gender")),
        )
    }
    private suspend fun saveProfile(me: Profile) {
        val user = JSONObject().put("name", me.name.trim()).put("dob", me.birthDate?.toString() ?: "")
            .put("city", if (me.countryCode == Countries.ETHIOPIA) LiveApi.REGION[me.region] ?: "" else me.countryCode?.let(LiveApi::countryName) ?: "")
            .put("bio", me.bio.trim()).put("educationLevel", me.school.orEmpty())
        val profile = JSONObject().put("language", _state.value.language?.code ?: "en").put("gender", LiveApi.GENDER[me.gender] ?: "")
            .put("interest", LiveApi.SHOW[_state.value.settings.showMe] ?: "Everyone").put("goal", me.relationshipGoal ?: "")
            .put("religion", LiveApi.RELIGION[me.religion] ?: "").put("photos", JSONArray(if (me.seed < 0) Photos.urls(me.seed) else emptyList()))
            .put("selectedInterests", JSONArray(me.interests)).put("user", user)
        val out = LiveApi.app("save", JSONObject().put("profile", profile))
        val saved = out.optJSONArray("photos").strings()
        _state.update { it.copy(me = me.copy(seed = Photos.idFor(saved), photoCount = saved.size.coerceAtLeast(1))) }
        LiveApi.localSet("goal", me.relationshipGoal); LiveApi.localSet("job", me.job.ifBlank { null })
        if (privacyLoaded && me.heightCm != serverHeight) {
            val h = LiveApi.social("profile_set", JSONObject().put("height", me.heightCm ?: JSONObject.NULL))
            serverHeight = if (h.isNull("height")) null else h.optInt("height").takeIf { it > 0 }
        }
    }
    private fun filters(): JSONObject {
        val s = _state.value.settings
        return JSONObject().put("city", if (s.global || s.region == null) "" else LiveApi.REGION[s.region] ?: "")
            .put("religions", JSONArray(s.religions.mapNotNull { LiveApi.RELIGION[it] }))
            .put("ageMin", s.ageMin.toInt()).put("ageMax", if (s.ageMax >= 60f) 99 else s.ageMax.toInt())
    }
    /** Status, matches, inbox, notifications and likes, all at once. */
    fun refresh() {
        if (!live || LiveApi.session == null) return
        viewModelScope.launch {
            val status = runCatching { LiveApi.app("status") }.getOrNull()
            val matches = runCatching { LiveApi.app("matches") }.getOrNull()
            val inbox = runCatching { LiveApi.chat("inbox") }.getOrNull()
            val notifs = runCatching { LiveApi.app("notifications") }.getOrNull()
            val likes = runCatching { LiveApi.app("likes") }.getOrNull()
            val celebrate = status?.let { plusCheck(it) }
            _state.update { st ->
                var s = st
                if (celebrate != null) s = s.copy(plusCelebration = celebrate)
                if (status != null) {
                    s = s.copy(isAdmin = status.optBoolean("is_admin"))
                    val gold = status.optBoolean("gold")
                    // A receipt under review shows as "Receipt sent"; approved -> Plus, rejected -> back to the plans.
                    val p = s.pendingPayment
                    val pending = when {
                        gold -> null
                        status.optBoolean("pending_receipt") -> p ?: PendingPayment("week", PayMethod.Telebirr)
                        // A card payment through the automatic link waits for Polar's webhook (up to 15 minutes).
                        p != null && p.method == PayMethod.Card && p.receipt == null && System.currentTimeMillis() - p.submittedAt < 15 * 60_000 -> p
                        else -> null
                    }
                    s = s.copy(premium = gold, plusUntil = if (gold && !status.isNull("until")) status.optString("until").ifBlank { null } else null,
                        ghostMode = status.optBoolean("ghost_mode"), pendingPayment = pending)
                }
                if (matches != null) {
                    val old = s.matches.associateBy { it.profile.id }
                    s = s.copy(matches = matches.optJSONArray("matches").objects().map { j -> val p = People.from(j)
                        Match(p, isNew = old[p.id]?.isNew ?: (s.conversations[p.id].isNullOrEmpty()), matchedRes = R.string.matched_now) })
                }
                if (inbox != null) {
                    inbox.optJSONObject("peers")?.let { peers -> peers.keys().forEach { k -> peers.optJSONObject(k)?.let { if (People.map[k] == null) People.from(it) } } }
                    val threads = inbox.optJSONObject("threads") ?: JSONObject()
                    val conv = s.conversations.toMutableMap()
                    threads.keys().forEach { id ->
                        val t = threads.getJSONObject(id); val unread = t.optInt("unread")
                        val have = conv[id]
                        val last = t.optString("last")
                        if (have.isNullOrEmpty() || (have.last().text != last && unread > 0))
                            conv[id] = (have.orEmpty().filter { it.id >= 0 } + Message(-1, t.optBoolean("lastFromMe"), last, ago(t.optString("lastAt")), read = unread == 0)).takeLast(100)
                    }
                    s = s.copy(conversations = conv)
                }
                if (notifs != null) s = s.copy(notifications = notifs.optJSONArray("items").objects().mapIndexed { i, n ->
                    // Likes and matches are saved without text on the server (JSON null): use the app's own words, never "null".
                    val text = if (n.isNull("text")) null else n.optString("text").ifBlank { null }
                    val name = if (n.isNull("name")) null else n.optString("name").ifBlank { null }
                    val type = n.optString("type")
                    val kind = when (type) { "like" -> AppNotification.Kind.Like; "match" -> AppNotification.Kind.Match; else -> AppNotification.Kind.System }
                    val at = runCatching { java.time.Instant.parse(n.optString("at")).toEpochMilli() }.getOrNull()
                    when {
                        text != null -> AppNotification(n.optInt("id", i), R.string.notifications, R.string.notifications, ago(n.optString("at")), kind, !n.optBoolean("read"), text = text, atMs = at)
                        type == "like" -> AppNotification(n.optInt("id", i), if (name != null) R.string.notif_like_name else R.string.notif_like_someone,
                            if (name != null) R.string.notif_like_body else R.string.notif_likes_body, ago(n.optString("at")), kind, !n.optBoolean("read"), titleArg = name, atMs = at)
                        type == "match" -> AppNotification(n.optInt("id", i), R.string.notif_match_title, R.string.notif_match_body, ago(n.optString("at")), kind,
                            !n.optBoolean("read"), bodyArg = name ?: "", atMs = at)
                        else -> AppNotification(n.optInt("id", i), R.string.notifications, R.string.notifications, ago(n.optString("at")), kind, !n.optBoolean("read"), text = "", atMs = at)
                    } })
                if (likes != null) s = s.copy(likesYou = if (likes.optBoolean("locked"))
                    // Free members only learn how many people like them: blurred placeholders.
                    List(likes.optInt("count").coerceAtMost(24)) { i -> Profile("locked$i", "", 0, "", null, -1, "", emptyList(), emptyList(), 1, 11 + i * 13) }
                    else likes.optJSONArray("profiles").objects().map { People.from(it, likesYou = true) })
                s
            }
            refreshSocial()
        }
    }
    private var privacyLoaded = false
    /** "You got Tebesa Plus" once for each new Plus (or a longer one): a fresh "Plus is active until" notice from the
     *  last 2 days, or an end date later than the last one shown. Returns the end date to show, or null. */
    /**
     * "You got Tebesa Plus" pop-up: only asks the server when this Plus end date is new on this phone; the server
     * (tebesa-social "plus_popup", users.plus_seen_until) says "show" once per purchase on any device, so signing in
     * again never brings it back.
     */
    private suspend fun plusCheck(status: JSONObject): String? {
        if (!status.optBoolean("gold") || status.isNull("until")) return null
        val key = status.optString("until").ifBlank { return null }.take(19)
        if (LiveApi.localGet("plus_seen") == key) return null
        val r = runCatching { LiveApi.social("plus_popup") }.getOrNull() ?: return null
        LiveApi.localSet("plus_seen", key)
        return if (r.optBoolean("show")) r.optString("until").ifBlank { status.optString("until") } else null
    }
    fun dismissPlusCelebration() { _state.update { it.copy(plusCelebration = null) } }
    /** Height as saved on the server (tebesa-social); the main profile function doesn't know about it. */
    private var serverHeight: Int? = null
    private val detailsAsked = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    /** Religion, place and height for cards (tebesa-social "details"; the deck itself doesn't send religion). */
    fun loadCardDetails(ids: List<String>) {
        if (!live) return
        val want = ids.filter { it != "me" && detailsAsked.add(it) }.take(100)
        if (want.isEmpty()) return
        viewModelScope.launch {
            runCatching { LiveApi.social("details", JSONObject().put("ids", JSONArray(want))) }.onFailure { detailsAsked.removeAll(want.toSet()) }.onSuccess { j ->
                val all = j.optJSONObject("details") ?: return@onSuccess
                val patched = mutableMapOf<String, Profile>()
                for (id in want) {
                    val d = all.optJSONObject(id) ?: continue
                    val p = People.map[id] ?: continue
                    val city = d.optString("city")
                    val region = LiveApi.codeOf(LiveApi.REGION, city)
                    val country = if (region != null) app.sway.data.Countries.ETHIOPIA
                        else java.util.Locale.getISOCountries().firstOrNull { city.isNotBlank() && LiveApi.countryName(it) == city }
                    val known = region != null || country != null
                    val np = p.copy(religion = LiveApi.codeOf(LiveApi.RELIGION, d.optString("religion")), region = region, countryCode = country,
                        heightCm = if (d.isNull("height")) p.heightCm else d.optInt("height").takeIf { it > 0 } ?: p.heightCm,
                        place = if (known && p.place == city) null else p.place, job = if (known && p.job == city) "" else p.job)
                    People.map[id] = np; patched[id] = np
                }
                if (patched.isNotEmpty()) _state.update { st ->
                    st.copy(deck = (st.deck as? DeckState.Ready)?.let { r -> DeckState.Ready(r.cards.map { patched[it.id] ?: it }) } ?: st.deck,
                        detailsVersion = st.detailsVersion + 1)
                }
            }
        }
    }
    /** Asks the server once for a person's height and shows it on their profile. */
    fun loadHeight(id: String) {
        loadCardDetails(listOf(id))
        if (!live || id == "me" || id in _state.value.heights) return
        _state.update { it.copy(heights = it.heights + (id to 0)) }
        viewModelScope.launch {
            runCatching { LiveApi.social("heights", JSONObject().put("ids", JSONArray(listOf(id)))) }.onSuccess { j ->
                val h = j.optJSONObject("heights")?.optInt(id, 0) ?: 0
                if (h > 0) _state.update { it.copy(heights = it.heights + (id to h)) }
            }
        }
    }
    /** Super likes, online status and the saved privacy choices (tebesa-social). Failures keep the screens as they are. */
    private suspend fun refreshSocial() {
        if (!privacyLoaded) runCatching { LiveApi.social("privacy_get") }.onSuccess { j ->
            privacyLoaded = true
            serverHeight = if (j.isNull("height")) null else j.optInt("height").takeIf { it > 0 }
            _state.update { it.copy(readReceipts = j.optBoolean("read_receipts", true), onlineStatus = j.optBoolean("show_online", true),
                me = it.me.copy(heightCm = serverHeight)) }
            saveLocalPrefs()
        }
        if (!_state.value.premium) runCatching { LiveApi.social("likes_preview") }.onSuccess { j ->
            val prev = j.optJSONArray("previews").objects().map { p -> if (p.isNull("blur")) null else p.optString("blur").ifBlank { null } }
            _state.update { it.copy(likesPreviewCount = j.optInt("count"), likesPreview = prev) }
        }
        runCatching { LiveApi.social("supers") }.onSuccess { j ->
            val list = j.optJSONArray("profiles").objects().map { People.from(it, likesYou = true) }
            _state.update { it.copy(superLikers = list, stars = j.optInt("left", it.stars)) }
        }
        val ids = (_state.value.matches.map { it.profile.id } + _state.value.conversations.keys).distinct().take(100)
        if (ids.isNotEmpty()) runCatching { LiveApi.social("presence", JSONObject().put("ids", JSONArray(ids))) }.onSuccess { j ->
            val on = j.optJSONObject("online") ?: JSONObject()
            _state.update { it.copy(online = ids.filter { id -> on.optBoolean(id) }.toSet()) }
        }
    }
    private fun loadBlocked() = viewModelScope.launch {
        runCatching { LiveApi.chat("blocked") }.onSuccess { out ->
            _state.update { it.copy(blocked = out.optJSONArray("blocked").objects().map { b ->
                People.from(JSONObject().put("id", b.optString("id")).put("name", b.optString("name")).put("image", b.optString("image"))) }) }
        }
    }
    private fun ago(iso: String): String {
        val t = runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrNull() ?: return ""
        val m = (System.currentTimeMillis() - t) / 60000
        return when { m < 1 -> "now"; m < 60 -> "${m}m"; m < 1440 -> "${m / 60}h"; else -> "${m / 1440}d" }
    }
    private fun loadLocalPrefs() {
        _state.update { it.copy(notificationPrefs = app.sway.data.Push.loadPrefs(), readReceipts = LiveApi.localGet("receipts") != "0", onlineStatus = LiveApi.localGet("online") != "0", linkedEmail = LiveApi.localGet("email"),
            settings = it.settings.copy(useLocation = LiveApi.localGet("loc_on") == "1",
                minDistanceKm = LiveApi.localGet("km_min")?.toFloatOrNull() ?: 0f, maxDistanceKm = LiveApi.localGet("km_max")?.toFloatOrNull() ?: 160f)) }
    }

    // --- Live: distance ---------------------------------------------------------------------
    /** Keeps people inside the chosen distance. People without a location (no km) are still shown, with their city. */
    private fun kmOk(p: Profile): Boolean {
        val s = _state.value.settings
        if (!s.useLocation || p.distanceKm < 0) return true
        return p.distanceKm >= s.minDistanceKm.toInt() && (s.maxDistanceKm >= 160f || p.distanceKm <= s.maxDistanceKm.toInt())
    }
    private var distanceJob: Job? = null
    /** Sends the phone's rough position to tebesa-location. Returns false (and shows why) when it can't. */
    private suspend fun sendLocation(): Boolean {
        val pos = runCatching { LiveApi.phoneLocation() }.getOrNull()
        if (pos == null) { _state.update { it.copy(notice = getApplication<Application>().getString(app.sway.R.string.loc_denied_app)) }; return false }
        val msg = runCatching { LiveApi.sendLocation(pos.first, pos.second) }.getOrElse { LiveApi.errorText(it) }
        if (msg != null) { _state.update { it.copy(notice = msg) }; return false }
        LiveApi.localSet("loc_at", System.currentTimeMillis().toString()); return true
    }
    private fun distanceChanged(before: DiscoverySettings, now: DiscoverySettings) {
        LiveApi.localSet("loc_on", if (now.useLocation) "1" else "0")
        LiveApi.localSet("km_min", now.minDistanceKm.toString()); LiveApi.localSet("km_max", now.maxDistanceKm.toString())
        distanceJob?.cancel()
        distanceJob = viewModelScope.launch {
            if (now.useLocation && !before.useLocation) {
                if (!sendLocation()) { _state.update { it.copy(settings = it.settings.copy(useLocation = false)) }; LiveApi.localSet("loc_on", "0"); return@launch }
            } else if (!now.useLocation && before.useLocation) { LiveApi.clearLocation(); LiveApi.localSet("loc_at", null) }
            delay(400); loadDeck()
        }
    }
    /** Called when the person allowed location on the permission screen. */
    fun locationAllowed() { if (live && !_state.value.settings.useLocation) updateSettings { it.copy(useLocation = true) } }
    private fun saveLocalPrefs() {
        val s = _state.value
        LiveApi.localSet("receipts", if (s.readReceipts) "1" else "0"); LiveApi.localSet("online", if (s.onlineStatus) "1" else "0")
    }

    // --- Deck -------------------------------------------------------------------------------
    fun loadDeck() {
        _state.update { it.copy(deck = DeckState.Loading) }
        viewModelScope.launch {
            delay(150)
            if (live) {
                // tebesa-social applies the daily rules (admin panel -> Rules) and stops the deck at today's allowance.
                runCatching { LiveApi.social("discover", JSONObject().put("filters", filters())) }
                    .onSuccess { out ->
                        val cards = out.optJSONArray("profiles").objects().map { People.from(it) }.filter(::kmOk)
                        _state.update { it.copy(deck = DeckState.Ready(cards)) }
                        loadCardDetails(cards.map { it.id })
                        if (out.optBoolean("limitReached")) { val msg = limitText(out.optBoolean("plus"), null); _state.update { it.copy(notice = msg) } }
                    }
                    .onFailure { _state.update { s -> s.copy(deck = DeckState.Error) } }
                return@launch
            }
            if (_state.value.simulateOffline) { delay(600); _state.update { it.copy(deck = DeckState.Error) }; return@launch }
            val seen = _state.value.matches.map { it.profile.id }.toSet()
            val cards = repo.loadDeck(_state.value.settings).filterNot { it.id in seen }
            _state.update { it.copy(deck = DeckState.Ready(cards)) }
        }
    }

    fun swipe(profile: Profile, action: SwipeAction) {
        val s = _state.value
        if (action == SwipeAction.Star && s.stars <= 0) { if (live) notice(ApiError("super_limit")); return } // limited per day (1 free, 5 with Plus)
        _state.update { st ->
            val deck = (st.deck as? DeckState.Ready)?.cards?.filterNot { it.id == profile.id } ?: emptyList()
            st.copy(
                deck = DeckState.Ready(deck),
                lastSwiped = profile to action,
                stars = if (action == SwipeAction.Star) st.stars - 1 else st.stars,
                likesYou = st.likesYou.filterNot { it.id == profile.id },
                superLikers = st.superLikers.filterNot { it.id == profile.id },
            )
        }
        viewModelScope.launch {
            val matched = if (!live) repo.sendLike(profile, action) else
                runCatching {
                    if (action == SwipeAction.Star) LiveApi.social("superlike", JSONObject().put("target", profile.id))
                        .also { out -> _state.update { st -> st.copy(stars = out.optInt("left", st.stars)) } }.optBoolean("matched")
                    else LiveApi.social("swipe", JSONObject().put("target", profile.id).put("dir", if (action == SwipeAction.Pass) "pass" else "like")).optBoolean("matched")
                }
                    .getOrElse { e ->
                        if (action == SwipeAction.Star) _state.update { st -> st.copy(stars = if ((e as? ApiError)?.code == "super_limit") 0 else st.stars + 1) }
                        val ae = e as? ApiError
                        if (ae?.code != "swipe_limit")   // put the card back so nothing is lost (after like_limit they can still pass)
                            _state.update { st -> st.copy(deck = DeckState.Ready(listOf(profile) + ((st.deck as? DeckState.Ready)?.cards ?: emptyList())), lastSwiped = null) }
                        when (ae?.code) {
                            "like_limit" -> _state.update { it.copy(notice = likeLimitText(ae)) }
                            "swipe_limit" -> { val msg = limitText(ae.data?.optBoolean("plus") == true, ae.data?.optInt("max")); _state.update { it.copy(notice = msg) } }
                            else -> notice(e)
                        }
                        false
                    }
            if (matched) {
                _state.update {
                    it.copy(
                        pendingMatch = profile,
                        matches = listOf(Match(profile, true, R.string.matched_now)) + it.matches.filterNot { m -> m.profile.id == profile.id },
                        notifications = if (live) it.notifications else listOf(AppNotification((it.notifications.maxOfOrNull { n -> n.id } ?: 0) + 1,
                            R.string.notif_match_title, R.string.notif_match_body, "now", AppNotification.Kind.Match, true, bodyArg = profile.name)) + it.notifications,
                    )
                }
                if (live) refresh()
            }
            if (live && ((_state.value.deck as? DeckState.Ready)?.cards?.size ?: 0) < 3) {
                runCatching { LiveApi.social("discover", JSONObject().put("filters", filters())) }.onSuccess { out ->
                    _state.update { st -> val have = (st.deck as? DeckState.Ready)?.cards.orEmpty(); val ids = have.map { it.id }.toSet()
                        st.copy(deck = DeckState.Ready(have + out.optJSONArray("profiles").objects().map { People.from(it) }.filter(::kmOk).filterNot { it.id in ids || it.id == profile.id })) }
                    loadCardDetails((_state.value.deck as? DeckState.Ready)?.cards.orEmpty().map { it.id })
                }
            }
        }
    }

    /** Rewind is a Plus feature. Returns false if the user needs to upgrade. */
    fun rewind(): Boolean {
        val s = _state.value
        val last = s.lastSwiped ?: return true
        if (!s.premium) return false
        if (live) {
            _state.update { it.copy(lastSwiped = null) }
            viewModelScope.launch {
                runCatching { LiveApi.app("rewind", JSONObject().put("target", last.first.id)) }
                    .onSuccess { out -> val p = out.optJSONObject("profile")?.let { People.from(it) } ?: last.first
                        _state.update { it.copy(deck = DeckState.Ready(listOf(p) + ((it.deck as? DeckState.Ready)?.cards ?: emptyList()))) } }
                    .onFailure { notice(it) }
            }
            return true
        }
        _state.update {
            val cards = (it.deck as? DeckState.Ready)?.cards ?: emptyList()
            it.copy(deck = DeckState.Ready(listOf(last.first) + cards), lastSwiped = null,
                matches = it.matches.filterNot { m -> m.profile.id == last.first.id && m.isNew })
        }
        return true
    }

    fun dismissMatch() = _state.update { it.copy(pendingMatch = null) }

    // --- Chat -------------------------------------------------------------------------------
    fun openMatch(id: String) {
        _state.update { st ->
            st.copy(matches = st.matches.map { if (it.profile.id == id) it.copy(isNew = false) else it },
                conversations = st.conversations[id]?.let { msgs -> st.conversations + (id to msgs.map { m -> m.copy(read = true) }) } ?: st.conversations)
        }
        if (!live) return
        chatJob?.cancel()
        chatJob = viewModelScope.launch {
            while (isActive) {
                try {
                    val out = LiveApi.chat("history", JSONObject().put("target", id))
                    val list = out.optJSONArray("messages").objects()
                    val msgs = list.mapIndexed { i, m -> Message(m.optString("id").hashCode().toLong().let { if (it < 0) -it else it } + i, m.optString("from") == "me",
                        m.optString("text"), ago(m.optString("ts")), seen = m.optString("from") == "me" && m.optBoolean("read")) }
                    val peerOnline = out.optJSONObject("peer")?.optBoolean("online") == true
                    _state.update { st -> val sending = st.conversations[id].orEmpty().filter { it.timeLabel == "…" }
                        st.copy(conversations = st.conversations + (id to msgs + sending), online = if (peerOnline) st.online + id else st.online - id) }
                    if (list.any { it.optString("from") == "them" && !it.optBoolean("read") }) runCatching { LiveApi.chat("read", JSONObject().put("target", id)) }
                } catch (e: ApiError) {
                    if (e.code in setOf("not_matched", "blocked", "not_found", "unmatched")) {
                        if (e.code == "unmatched") _state.update { st -> st.copy(matches = st.matches.filterNot { it.profile.id == id }, conversations = st.conversations - id) }
                        notice(e); return@launch
                    }
                } catch (e: Exception) { }
                delay(5000)
            }
        }
    }
    /** Stops checking a chat for new messages (the chat screen was closed). */
    fun closeChat() { chatJob?.cancel() }

    fun send(id: String, text: String) {
        if (text.isBlank()) return
        if (live) { liveSend(id, text.trim()); return }
        val mine = Message(++msgId, true, text.trim(), "now")
        _state.update { st ->
            st.copy(conversations = st.conversations + (id to (st.conversations[id].orEmpty() + mine)),
                matches = st.matches.map { if (it.profile.id == id) it.copy(isNew = false) else it })
        }
        viewModelScope.launch {
            delay(900)
            _state.update { it.copy(typing = it.typing + id) }
            delay(1600)
            val reply = Message(++msgId, false, SampleData.autoReplies[(msgId % SampleData.autoReplies.size).toInt()], "now")
            _state.update { st ->
                st.copy(typing = st.typing - id, conversations = st.conversations + (id to (st.conversations[id].orEmpty() + reply)))
            }
        }
    }
    private fun liveSend(id: String, text: String) {
        val mine = Message(++msgId, true, text, "…")       // "…" = still sending
        _state.update { st -> st.copy(conversations = st.conversations + (id to (st.conversations[id].orEmpty().filter { it.id >= 0 } + mine)),
            matches = st.matches.map { if (it.profile.id == id) it.copy(isNew = false) else it }) }
        viewModelScope.launch {
            runCatching { LiveApi.chat("send", JSONObject().put("target", id).put("text", text)) }
                .onSuccess { _state.update { st -> st.copy(conversations = st.conversations + (id to st.conversations[id].orEmpty().map { if (it === mine) it.copy(timeLabel = "now") else it })) } }
                .onFailure { e -> _state.update { st -> st.copy(conversations = st.conversations + (id to st.conversations[id].orEmpty().filterNot { it === mine })) }; notice(e) }
        }
    }

    /**
     * Message someone you haven't matched with. Tebesa Plus only, [PRE_MATCH_DAILY] a day.
     * Returns false when the user can't send (not Plus, or out of messages for today).
     */
    fun sendBeforeMatch(id: String, text: String): Boolean {
        val st = _state.value
        if (text.isBlank() || st.isMatched(id) || st.theyWrote(id)) { send(id, text); return true }
        if (st.preMatchLeft() <= 0) return false
        if (live) { liveSend(id, text.trim()); return true }      // the server counts the real number
        val today = java.time.LocalDate.now()
        val mine = Message(++msgId, true, text.trim(), "now")
        _state.update {
            it.copy(conversations = it.conversations + (id to (it.conversations[id].orEmpty() + mine)),
                preMatchSent = (if (it.preMatchDay == today) it.preMatchSent else 0) + 1, preMatchDay = today)
        }
        return true
    }

    /** Removes the messages but keeps the match (it moves back to "New matches"). */
    fun deleteChat(id: String) {
        _state.update { st -> st.copy(conversations = st.conversations - id, typing = st.typing - id) }
        if (live) viewModelScope.launch { runCatching { LiveApi.chat("clear", JSONObject().put("target", id)) }.onFailure { notice(it) } }
    }

    fun unmatch(id: String) {
        _state.update { st -> st.copy(matches = st.matches.filterNot { it.profile.id == id }, conversations = st.conversations - id) }
        // On the server: the match goes and the chat is hidden for both people. Older way if tebesa-social can't be reached.
        if (live) viewModelScope.launch {
            runCatching { LiveApi.social("unmatch", JSONObject().put("target", id)) }
                .recoverCatching { LiveApi.app("swipe", JSONObject().put("target", id).put("dir", "pass")) }
                .onFailure { notice(it) }
            refresh()
        }
    }

    fun report(id: String, reason: String) {
        if (live) viewModelScope.launch { runCatching { LiveApi.chat("report", JSONObject().put("target", id).put("reason", reason)) }.onFailure { notice(it) } }
    }

    // --- Settings / premium -----------------------------------------------------------------
    fun updateSettings(transform: (DiscoverySettings) -> DiscoverySettings) {
        val before = _state.value.settings
        _state.update { it.copy(settings = transform(it.settings)) }
        val now = _state.value.settings
        if (live && (before.useLocation != now.useLocation || before.minDistanceKm != now.minDistanceKm || before.maxDistanceKm != now.maxDistanceKm)) distanceChanged(before, now)
        // "Show me" is saved on the profile on the server.
        if (live && before.showMe != _state.value.settings.showMe && _state.value.onboarded)
            viewModelScope.launch { runCatching { saveProfile(_state.value.me) }.onFailure { notice(it) } }
    }
    fun updateNotificationPrefs(transform: (NotificationPrefs) -> NotificationPrefs) {
        _state.update { it.copy(notificationPrefs = transform(it.notificationPrefs)) }
        if (live) app.sway.data.Push.savePrefs(_state.value.notificationPrefs)
    }
    fun setSimulateOffline(v: Boolean) = _state.update { it.copy(simulateOffline = v) }
    fun setDarkMode(v: Boolean?) = _state.update { it.copy(darkMode = v) }
    fun activatePremium() = _state.update { it.copy(premium = true) }

    /**
     * Telebirr, and card payments in live mode: the user uploads the receipt and the team checks it in the admin
     * panel (rapid-processor "receipt"). Plus turns on when it's approved; [refresh] picks that up.
     * Demo: verification is simulated after a few seconds.
     */
    fun submitTelebirrReceipt(planId: String, receipt: android.net.Uri) = submitReceipt(planId, receipt, PayMethod.Telebirr)
    fun submitCardReceipt(planId: String, receipt: android.net.Uri) = submitReceipt(planId, receipt, PayMethod.Card)

    private fun submitReceipt(planId: String, receipt: android.net.Uri, method: PayMethod) {
        if (!live) { startPending(PendingPayment(planId, method, receipt)); return }
        if (_state.value.paying) return
        _state.update { it.copy(paying = true) }
        viewModelScope.launch {
            runCatching { LiveApi.submitReceipt(planId, receipt) }
                .onSuccess { _state.update { it.copy(paying = false, pendingPayment = PendingPayment(planId, method, receipt)) } }
                .onFailure { e ->
                    if ((e as? ApiError)?.code == "already_pending") _state.update { it.copy(paying = false, pendingPayment = PendingPayment(planId, method, receipt)) }
                    else { _state.update { it.copy(paying = false) }; notice(e) }
                }
        }
    }

    /** Card (Polar), live: the personal checkout link, or null (then the receipt upload is used). */
    suspend fun polarCheckoutUrl(planId: String): String? = if (live) LiveApi.polarCheckout(planId) else null

    /**
     * Card (Polar), "I've paid". Demo: the confirmation is simulated. Live (automatic link): shows "Checking your
     * payment" and asks the server for Plus every few seconds for about two minutes; Polar's webhook turns it on.
     */
    fun confirmCardPayment(planId: String) {
        if (!live) { startPending(PendingPayment(planId, PayMethod.Card)); return }
        val pay = PendingPayment(planId, PayMethod.Card)
        _state.update { it.copy(pendingPayment = pay) }
        viewModelScope.launch {
            repeat(40) {
                val st = runCatching { LiveApi.app("status") }.getOrNull()
                if (st?.optBoolean("gold") == true) { _state.update { it.copy(premium = true, pendingPayment = null) }; return@launch }
                delay(3000)
            }
        }
    }

    private fun startPending(payment: PendingPayment) {
        _state.update { it.copy(pendingPayment = payment) }
        viewModelScope.launch {
            delay(8000)
            if (_state.value.pendingPayment != payment) return@launch
            _state.update {
                it.copy(premium = true, pendingPayment = null, notifications = listOf(
                    AppNotification((it.notifications.maxOfOrNull { n -> n.id } ?: 0) + 1, R.string.plus_active_title, R.string.plus_active_body,
                        "now", AppNotification.Kind.System, true)
                ) + it.notifications)
            }
        }
    }
    fun markNotificationsRead() {
        val any = _state.value.notifications.any { it.unread }
        _state.update { st -> st.copy(notifications = st.notifications.map { it.copy(unread = false) }) }
        if (live && any) viewModelScope.launch { runCatching { LiveApi.app("notifications_read") } }
    }
    fun updateMe(transform: (Profile) -> Profile) {
        val before = _state.value.me
        _state.update { it.copy(me = transform(it.me)) }
        if (live) viewModelScope.launch {
            runCatching { saveProfile(_state.value.me) }.onFailure { notice(it); _state.update { s -> s.copy(me = before) } }
        }
    }

    // --- Privacy & account ------------------------------------------------------------------
    /** Ghost Mode is a Tebesa Plus feature; returns false when the user needs to upgrade first. */
    fun setGhostMode(on: Boolean): Boolean {
        if (on && !_state.value.premium) return false
        _state.update { it.copy(ghostMode = on) }
        if (live) viewModelScope.launch {
            runCatching { LiveApi.app("ghost_mode", JSONObject().put("on", on)) }
                .onSuccess { out -> _state.update { it.copy(ghostMode = out.optBoolean("ghost_mode")) } }
                .onFailure { notice(it); _state.update { s -> s.copy(ghostMode = !on) } }
        }
        return true
    }
    // Read receipts and online status have no server setting yet: kept on this phone.
    fun setReadReceipts(on: Boolean) { _state.update { it.copy(readReceipts = on) }; if (live) { saveLocalPrefs(); savePrivacy(JSONObject().put("read_receipts", on)) } }
    fun setOnlineStatus(on: Boolean) { _state.update { it.copy(onlineStatus = on) }; if (live) { saveLocalPrefs(); savePrivacy(JSONObject().put("show_online", on)) } }
    private fun savePrivacy(patch: JSONObject) = viewModelScope.launch {
        runCatching { LiveApi.social("privacy_set", patch) }
            .onSuccess { j -> _state.update { it.copy(readReceipts = j.optBoolean("read_receipts", it.readReceipts), onlineStatus = j.optBoolean("show_online", it.onlineStatus)) }; saveLocalPrefs() }
            .onFailure { notice(it) }
    }
    fun block(id: String) {
        _state.update { st ->
            val p = People.find(id) ?: return@update st
            st.copy(blocked = (st.blocked + p).distinctBy { it.id }, matches = st.matches.filterNot { it.profile.id == id },
                conversations = st.conversations - id, likesYou = st.likesYou.filterNot { it.id == id },
                deck = (st.deck as? DeckState.Ready)?.let { d -> DeckState.Ready(d.cards.filterNot { it.id == id }) } ?: st.deck)
        }
        if (live) viewModelScope.launch { runCatching { LiveApi.chat("block", JSONObject().put("target", id)) }.onFailure { notice(it) } }
    }
    fun unblock(id: String) {
        _state.update { st -> st.copy(blocked = st.blocked.filterNot { it.id == id }) }
        if (live) viewModelScope.launch { runCatching { LiveApi.chat("unblock", JSONObject().put("target", id)) }.onFailure { notice(it) }; loadDeck() }
    }
    suspend fun sendEmailLinkCode(email: String) = if (live) requestCode(email) else repo.requestCode(email)
    suspend fun confirmEmailLink(email: String, code: String): Boolean {
        if (live) {
            val msg = runCatching { LiveApi.linkEmail(email, code) }.getOrElse { notice(it); return false }
            if (msg != null) { _state.update { it.copy(notice = msg) }; return false }
            LiveApi.localSet("email", email.lowercase()); _state.update { it.copy(linkedEmail = email.lowercase()) }; return true
        }
        val ok = repo.verifyCode(email, code)
        if (ok) _state.update { it.copy(linkedEmail = email) }
        return ok
    }
    /** Demo: clears the session. Live: deletes the account on the server (delete_account), then signs out. */
    fun deleteAccount(reason: String?) {
        if (!live) { signOut(); return }
        viewModelScope.launch {
            runCatching { LiveApi.app("delete_account", JSONObject().put("confirm", true).put("reason", reason ?: "")) }
                .onSuccess { LiveApi.session = null; listOf("goal", "job", "email", "receipts", "online").forEach { LiveApi.localSet(it, null) }; signOutLocal() }
                .onFailure { notice(it) }
        }
    }
}
