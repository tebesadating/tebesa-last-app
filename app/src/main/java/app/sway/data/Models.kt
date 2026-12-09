package app.sway.data

data class Profile(
    val id: String,
    val name: String,
    val age: Int,
    val job: String,
    val school: String?,
    val distanceKm: Int,
    val bio: String,
    val interests: List<String>,
    val prompts: List<Pair<String, String>>,
    val photoCount: Int,
    val seed: Int,
    val verified: Boolean = false,
    val lookingFor: String = "Something long-term",
    val heightCm: Int? = null,
    val pronouns: String? = null,
    val likesYou: Boolean = false,
    // Codes from ProfileOptions.kt (RelationshipGoal, Religion, Countries, EthiopiaRegion)
    val relationshipGoal: String? = null,
    val religion: String? = null,
    val countryCode: String? = null,
    val region: String? = null,
    val birthDate: java.time.LocalDate? = null,
)

/** Answers from the "Complete your profile" onboarding step. */
data class ProfileDetails(
    val relationshipGoal: String, val religion: String, val countryCode: String, val region: String?,
    val bio: String, val photoSeeds: List<Int>, val birthDate: java.time.LocalDate? = null,
)

/** Whole years between [birth] and today. */
fun ageFrom(birth: java.time.LocalDate): Int = java.time.Period.between(birth, java.time.LocalDate.now()).years

data class Message(
    val id: Long,
    val fromMe: Boolean,
    val text: String,
    val timeLabel: String,
    val read: Boolean = true,
)

data class Match(
    val profile: Profile,
    val isNew: Boolean,
    val matchedRes: Int,
    val matchedArg: Int? = null,
)

data class AppNotification(
    val id: Int,
    val titleRes: Int,
    val bodyRes: Int,
    val timeLabel: String,
    val kind: Kind,
    val unread: Boolean,
    val titleArg: Any? = null,
    val bodyArg: Any? = null,
) {
    enum class Kind { Match, Like, Message, System }
}

enum class ShowMe(val labelRes: Int) { Women(app.sway.R.string.show_women), Men(app.sway.R.string.show_men), Everyone(app.sway.R.string.show_everyone) }

data class DiscoverySettings(
    val maxDistanceKm: Float = 40f,
    val ageMin: Float = 22f,
    val ageMax: Float = 36f,
    val showMe: ShowMe = ShowMe.Everyone,
    val global: Boolean = false,          // Location reach: false = Ethiopia, true = Worldwide
    val onlyVerified: Boolean = false,
    val region: String? = null,           // EthiopiaRegion code, null = all regions
    val religions: Set<String> = emptySet(), // Religion codes, empty = every religion
)

data class NotificationPrefs(
    val matches: Boolean = true,
    val messages: Boolean = true,
    val likes: Boolean = true,
    val tips: Boolean = false,
)

/** Where users send Telebirr payments. Change these here only. */
object PaymentConfig {
    const val TELEBIRR_NUMBER = "0981151541"
    const val TELEGRAM_SUPPORT = "@tebesaadmin"
}

/** A Telebirr receipt waiting for the team to verify it. */
data class PendingPayment(val planId: String, val receipt: android.net.Uri, val submittedAt: Long = System.currentTimeMillis())

/** A Tebesa Plus pass: one-time payment in Ethiopian Birr for [days] of Plus. */
data class Plan(val id: String, val days: Int, val unitRes: Int, val periodRes: Int, val priceBirr: Int, val badgeRes: Int?)

enum class SwipeAction { Like, Pass, Star }
