package com.mckogan.playtime

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import java.util.UUID

data class Kid(
    val id: String,
    val name: String,
    val dailyMinutes: Int,
    val color: Int,
    /** Secret animal for the "secret picture" protection, or null. */
    val secretPicture: String? = null,
    /** "salt:hash" of the kid's secret number, or null. */
    val secretNumber: String? = null,
    /** Small square JPEG of the kid's face, Base64, or null (shows the first letter instead). */
    val photo: String? = null,
    /** A parent's one-day change to the allowance: it applies on [adjustDay] only. */
    val adjustDay: String? = null,
    val adjustMinutes: Int = 0,
    /** Math questions for earning time: 1 = up to 200, 2 = up to 400 (both + − ×), 3 = up to 100 (+ −). */
    val mathLevel: Int = 1,
    /** "Is it really you?" for this kid (a LOCK_ value), or null to use the family's older shared choice. */
    val lockMode: String? = null,
)

/** All app state, kept in SharedPreferences so it survives restarts. */
class Store(context: Context) {

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("playtime", Context.MODE_PRIVATE)

    init {
        // Decided once: phones that were set up before the Welcome screen existed skip it.
        if (!prefs.contains(KEY_ONBOARDED)) {
            prefs.edit().putBoolean(KEY_ONBOARDED, prefs.contains(KEY_KIDS) || prefs.contains(KEY_PIN_HASH)).apply()
        }
    }

    /** False until the first-run setup (new family or join) is finished. */
    var onboarded: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDED, value).apply()

    // ---- Kids ----

    fun kids(): List<Kid> {
        val arr = JSONArray(prefs.getString(KEY_KIDS, "[]"))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Kid(
                o.getString("id"),
                o.getString("name"),
                o.getInt("minutes"),
                o.getInt("color"),
                o.optString("picture").ifEmpty { null },
                o.optString("number").ifEmpty { null },
                o.optString("photo").ifEmpty { null },
                o.optString("adjDay").ifEmpty { null },
                o.optInt("adjMin"),
                o.optInt("math", 1),
                o.optString("lock").ifEmpty { null },
            )
        }
    }

    fun kid(id: String?): Kid? = id?.let { kidId -> kids().firstOrNull { it.id == kidId } }

    private fun saveKids(kids: List<Kid>) {
        val arr = JSONArray()
        kids.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("minutes", it.dailyMinutes)
                    .put("color", it.color)
                    .put("picture", it.secretPicture ?: "")
                    .put("number", it.secretNumber ?: "")
                    .put("photo", it.photo ?: "")
                    .put("adjDay", it.adjustDay ?: "")
                    .put("adjMin", it.adjustMinutes)
                    .put("math", it.mathLevel)
                    .put("lock", it.lockMode ?: "")
            )
        }
        prefs.edit().putString(KEY_KIDS, arr.toString()).apply()
        sharedChanged()
    }

    /** Adds a child and returns their new ID. */
    fun addKid(name: String, minutes: Int, mathLevel: Int = 1): String {
        val kids = kids()
        val id = newId()
        saveKids(kids + Kid(id, name, minutes, KID_COLORS[kids.size % KID_COLORS.size], mathLevel = mathLevel))
        return id
    }

    fun updateKid(id: String, name: String, minutes: Int, mathLevel: Int) {
        saveKids(kids().map { if (it.id == id) it.copy(name = name, dailyMinutes = minutes, mathLevel = mathLevel) else it })
    }

    fun removeKid(id: String) {
        if (activeKidId() == id) pause()
        saveKids(kids().filterNot { it.id == id })
        prefs.edit().remove(usedKey(id)).remove(dayKey(id)).remove(sharedKey(id)).apply()
    }

    fun setPhoto(kidId: String, photo: String?) {
        saveKids(kids().map { if (it.id == kidId) it.copy(photo = photo) else it })
    }

    // ---- Allowed game hours (shared by the family) ----

    var hoursEnabled: Boolean
        get() = prefs.getBoolean(KEY_HOURS_ON, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HOURS_ON, value).apply()
            sharedChanged()
        }

    /** Minutes after midnight when games open, e.g. 600 = 10:00. */
    var hoursFrom: Int
        get() = prefs.getInt(KEY_HOURS_FROM, DEFAULT_HOURS_FROM)
        set(value) {
            prefs.edit().putInt(KEY_HOURS_FROM, value).apply()
            sharedChanged()
        }

    /** Minutes after midnight when games close, e.g. 1170 = 19:30. */
    var hoursTo: Int
        get() = prefs.getInt(KEY_HOURS_TO, DEFAULT_HOURS_TO)
        set(value) {
            prefs.edit().putInt(KEY_HOURS_TO, value).apply()
            sharedChanged()
        }

    /** False outside the allowed hours (if the parent turned them on). */
    fun gamesAllowedNow(): Boolean {
        if (!hoursEnabled) return true
        val now = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        val from = hoursFrom
        val to = hoursTo
        return if (from <= to) now in from until to else now >= from || now < to
    }

    /** True if it's before today's opening time (otherwise games are closed for the night). */
    fun beforeOpening(): Boolean {
        val now = java.time.LocalTime.now().let { it.hour * 60 + it.minute }
        return hoursFrom <= hoursTo && now < hoursFrom
    }

    // ---- "Who's playing" protection ----

    /** When time runs out: [EXTRA_METHOD_QUESTIONS] (solve questions) or [EXTRA_METHOD_MINUTES] (+3 minutes once a day). */
    var extraMethod: String
        get() = prefs.getString(KEY_EXTRA_METHOD, EXTRA_METHOD_QUESTIONS) ?: EXTRA_METHOD_QUESTIONS
        set(value) {
            prefs.edit().putString(KEY_EXTRA_METHOD, value).apply()
            sharedChanged()
        }

    fun extraMinutesTakenToday(kidId: String): Boolean = prefs.getString("extra_taken_$kidId", null) == today()

    fun markExtraMinutesTaken(kidId: String) = prefs.edit().putString("extra_taken_$kidId", today()).apply()

    /** How many solving sessions a kid can do each day, 1 to 5. Set by a parent; synced to all phones. */
    var mathSessionsPerDay: Int
        get() = prefs.getInt(KEY_MATH_SESSIONS, MATH_SESSIONS_PER_DAY_DEFAULT).coerceIn(1, 5)
        set(value) {
            prefs.edit().putInt(KEY_MATH_SESSIONS, value.coerceIn(1, 5)).apply()
            sharedChanged()
        }

    /** The solving session in progress for a kid, kept so a screen lock doesn't start it over. */
    fun mathSession(kidId: String): JSONObject? =
        prefs.getString("math_session_$kidId", null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    fun saveMathSession(kidId: String, session: JSONObject?) {
        val e = prefs.edit()
        if (session == null) e.remove("math_session_$kidId") else e.putString("math_session_$kidId", session.toString())
        e.apply()
    }

    var kidLockMode: String
        get() = prefs.getString(KEY_KID_LOCK, LOCK_OFF) ?: LOCK_OFF
        set(value) {
            prefs.edit().putString(KEY_KID_LOCK, value).apply()
            sharedChanged()
        }

    fun setSecretPicture(kidId: String, picture: String?) {
        saveKids(kids().map { if (it.id == kidId) it.copy(secretPicture = picture) else it })
    }

    fun setSecretNumber(kidId: String, number: String?) {
        val stored = number?.let {
            val salt = ByteArray(8).also { b -> SecureRandom().nextBytes(b) }.toHex()
            "$salt:${hash(salt, it)}"
        }
        saveKids(kids().map { if (it.id == kidId) it.copy(secretNumber = stored) else it })
    }

    fun checkSecretNumber(kid: Kid, number: String): Boolean {
        val (salt, h) = kid.secretNumber?.split(':', limit = 2)?.takeIf { it.size == 2 } ?: return false
        return hash(salt, number) == h
    }

    /** True if the current protection mode needs a secret this kid doesn't have yet. */
    /** This kid's check: their own choice, or the family's shared one for kids set up before it was per kid. */
    fun lockModeFor(kid: Kid): String = kid.lockMode ?: kidLockMode

    fun setKidLockMode(kidId: String, mode: String) {
        saveKids(kids().map { if (it.id == kidId) it.copy(lockMode = mode) else it })
    }

    fun missingSecret(kid: Kid): Boolean = when (lockModeFor(kid)) {
        LOCK_PICTURE -> kid.secretPicture == null
        LOCK_NUMBER -> kid.secretNumber == null
        else -> false
    }

    fun kidLockedUntil(kidId: String): Long = prefs.getLong("kidlock_$kidId", 0L)

    /** Counts a wrong answer; after [KID_MAX_FAILURES] the kid waits [KID_LOCKOUT_MS]. */
    fun kidFailed(kidId: String) {
        val failures = prefs.getInt("kidfail_$kidId", 0) + 1
        if (failures >= KID_MAX_FAILURES) {
            prefs.edit().putInt("kidfail_$kidId", 0)
                .putLong("kidlock_$kidId", System.currentTimeMillis() + KID_LOCKOUT_MS).apply()
        } else {
            prefs.edit().putInt("kidfail_$kidId", failures).apply()
        }
    }

    fun kidPassed(kidId: String) {
        prefs.edit().putInt("kidfail_$kidId", 0).apply()
    }

    // ---- Daily time ----
    // Used today = this phone's own counter + other family phones' counters (from sync)
    //            + adjustments (+15 min bonuses, resets). Everything from an earlier day counts as zero.

    /** Milliseconds used today, on all family phones. */
    fun usedMs(kidId: String): Long = myUsedMs(kidId) + othersUsedMs(kidId) + adjustMs(kidId)

    /** Milliseconds counted on this phone today. */
    fun myUsedMs(kidId: String): Long =
        if (prefs.getString(dayKey(kidId), null) == today()) prefs.getLong(usedKey(kidId), 0L) else 0L

    private fun shared(kidId: String): JSONObject? =
        prefs.getString(sharedKey(kidId), null)?.let { JSONObject(it) }?.takeIf { it.optString("day") == today() }

    private fun othersUsedMs(kidId: String): Long = shared(kidId)?.optLong("others") ?: 0L

    private fun adjustMs(kidId: String): Long = shared(kidId)?.optLong("adjust") ?: 0L

    private fun saveShared(kidId: String, others: Long, adjust: Long) {
        val o = JSONObject().put("day", today()).put("others", others).put("adjust", adjust)
        prefs.edit().putString(sharedKey(kidId), o.toString()).apply()
    }

    /** The allowance for [day]: the daily minutes, plus a parent's change for that day only. */
    fun allowanceMinutes(kid: Kid, day: String = today()): Int =
        kid.dailyMinutes + if (kid.adjustDay == day) kid.adjustMinutes else 0

    fun tomorrowDay(): String = LocalDate.now().plusDays(1).toString()

    /** Adds (or takes away) [minutes] from tomorrow's allowance. Tomorrow only; never below zero. */
    fun changeTomorrow(kidId: String, minutes: Int) {
        val kid = kid(kidId) ?: return
        val day = tomorrowDay()
        val current = if (kid.adjustDay == day) kid.adjustMinutes else 0
        val next = (current + minutes).coerceAtLeast(-kid.dailyMinutes)
        saveKids(kids().map { if (it.id == kidId) it.copy(adjustDay = day, adjustMinutes = next) else it })
    }

    fun remainingMs(kid: Kid): Long = allowanceMinutes(kid) * MINUTE_MS - usedMs(kid.id)

    fun addUsed(kidId: String, ms: Long, pkg: String? = null) {
        val e = prefs.edit()
            .putLong(usedKey(kidId), myUsedMs(kidId) + ms)
            .putString(dayKey(kidId), today())
        if (pkg != null) {
            val mine = myGames()
            val kid = mine.optJSONObject(kidId) ?: JSONObject().also { mine.put(kidId, it) }
            kid.put(pkg, kid.optLong(pkg) + ms)
            e.putString(KEY_MY_GAMES, JSONObject().put("day", today()).put("kids", mine).toString())
        }
        bumpHistory { day ->
            val kids = day.optJSONObject("kids") ?: JSONObject().also { day.put("kids", it) }
            kids.put(kidId, kids.optLong(kidId) + ms)
            if (pkg != null) {
                val games = day.optJSONObject("games") ?: JSONObject().also { day.put("games", it) }
                val perGame = games.optJSONObject(kidId) ?: JSONObject().also { games.put(kidId, it) }
                perGame.put(pkg, perGame.optLong(pkg) + ms)
            }
        }
        e.apply()
    }

    // ---- Stats history (this phone): per day, for the parents' Stats tab ----

    private fun bumpHistory(update: (JSONObject) -> Unit) {
        val all = prefs.getString(KEY_HISTORY, null)?.let { JSONObject(it) } ?: JSONObject()
        val day = all.optJSONObject(today()) ?: JSONObject().also { all.put(today(), it) }
        update(day)
        val oldest = LocalDate.now().minusDays(HISTORY_DAYS).toString()
        all.keys().asSequence().filter { it < oldest }.toList().forEach { all.remove(it) }
        prefs.edit().putString(KEY_HISTORY, all.toString()).apply()
    }

    /** This phone's history for [day]: kids (ms), games (kid -> pkg -> ms), myApps (pkg -> min), extra counts. */
    fun historyDay(day: String): JSONObject =
        prefs.getString(KEY_HISTORY, null)?.let { JSONObject(it).optJSONObject(day) } ?: JSONObject()

    /** A "my app" session started with [minutes] chosen. */
    fun recordMyApp(pkg: String, minutes: Int) = bumpHistory { day ->
        val apps = day.optJSONObject("myApps") ?: JSONObject().also { day.put("myApps", it) }
        apps.put(pkg, apps.optInt(pkg) + minutes)
    }

    /** The "3 more minutes?" offer: taken (yes) or not. */
    fun recordExtra(taken: Boolean) = bumpHistory { day ->
        val key = if (taken) "extraYes" else "extraNo"
        day.put(key, day.optInt(key) + 1)
    }

    /** A math answer: kept per kid and kind as {math: {kidId: {"addR": n, "addW": n, …}}}. */
    fun recordMathAnswer(kidId: String, kind: String, right: Boolean) = bumpHistory { day ->
        val kid = mathHistory(day, kidId)
        val key = kind + if (right) "R" else "W"
        kid.put(key, kid.optInt(key) + 1)
    }

    /** Time earned by solving, per kid: {math: {kidId: {"earnedMs": ms}}}. */
    fun recordMathEarned(kidId: String, ms: Long) = bumpHistory { day ->
        val kid = mathHistory(day, kidId)
        kid.put("earnedMs", kid.optLong("earnedMs") + ms)
    }

    private fun mathHistory(day: JSONObject, kidId: String): JSONObject {
        val math = day.optJSONObject("math") ?: JSONObject().also { day.put("math", it) }
        return math.optJSONObject(kidId) ?: JSONObject().also { math.put(kidId, it) }
    }

    /** "Want more?" was asked for one of my apps (the wait started). */
    fun recordMoreAsked() = bumpHistory { day -> day.put("moreAsked", day.optInt("moreAsked") + 1) }

    // ---- Per-game time today (for the daily summary) ----

    /** {kidId: {pkg: ms}} counted on this phone today. */
    fun myGames(): JSONObject = dayJson(KEY_MY_GAMES)

    private fun dayJson(key: String): JSONObject {
        val o = prefs.getString(key, null)?.let { JSONObject(it) } ?: return JSONObject()
        return if (o.optString("day") == today()) o.optJSONObject("kids") ?: JSONObject() else JSONObject()
    }

    /** Sync: other phones' per-game time today, {kidId: {pkg: ms}}. */
    fun applyRemoteGames(day: String, games: JSONObject) {
        if (day == today()) prefs.edit().putString(KEY_OTHER_GAMES, JSONObject().put("day", day).put("kids", games).toString()).apply()
    }

    /** Minutes per game for [kidId] today on all family phones, most played first. */
    fun gamesToday(kidId: String): List<Pair<String, Long>> {
        val total = mutableMapOf<String, Long>()
        for (source in listOf(myGames(), dayJson(KEY_OTHER_GAMES))) {
            val kid = source.optJSONObject(kidId) ?: continue
            for (pkg in kid.keys()) total[pkg] = (total[pkg] ?: 0L) + kid.optLong(pkg)
        }
        return total.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key to it.value }
    }

    // ---- Fingerprint (this phone only) ----

    var useFingerprint: Boolean
        get() = prefs.getBoolean(KEY_FINGERPRINT, true)
        set(value) = prefs.edit().putBoolean(KEY_FINGERPRINT, value).apply()

    /** Spoken reminders at 10, 5 and 1 minutes left. This phone only. */
    var voiceReminders: Boolean
        get() = prefs.getBoolean(KEY_VOICE, true)
        set(value) = prefs.edit().putBoolean(KEY_VOICE, value).apply()

    /** Whether a parent-screen section is open on this phone. */
    fun sectionOpen(key: String, defaultOpen: Boolean): Boolean = prefs.getBoolean("ui_open_$key", defaultOpen)

    fun setSectionOpen(key: String, open: Boolean) = prefs.edit().putBoolean("ui_open_$key", open).apply()

    /** Light, dark, or follow the phone ([Ui.THEME_SYSTEM]). This phone only. */
    var theme: String
        get() = prefs.getString(KEY_THEME, null) ?: Ui.THEME_SYSTEM
        set(value) = prefs.edit().putString(KEY_THEME, value).apply()

    // ---- My apps: the parent's own apps that ask "how long?" before opening (this phone only) ----

    fun myApps(): Set<String> = prefs.getStringSet(KEY_MY_APPS, emptySet())!!.toSet()

    fun setMyApps(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_MY_APPS, packages.toSet()).apply()
    }

    /**
     * When the current session for [pkg] ends (wall clock, ms). The clock runs whether or not
     * the app is on screen: "15 minutes" means 15 real minutes from when they were chosen.
     */
    fun myAppUntil(pkg: String): Long = prefs.getLong("myapp_until_$pkg", 0L)

    fun startMyApp(pkg: String, minutes: Int) {
        prefs.edit()
            .putLong("myapp_until_$pkg", System.currentTimeMillis() + minutes * MINUTE_MS)
            .remove("myapp_cooldown_$pkg")
            .remove("myapp_wait_$pkg")
            .apply()
    }

    /**
     * After time runs out inside the app, reopening it (from recents, the icon, anywhere) within
     * [MY_APP_COOLDOWN_MS] still asks "want more?" with the 30-second wait instead of starting fresh.
     */
    /** "Want more?" (with the wait) on the next open, until 10 minutes after [from] (when the time ran out). */
    fun startMyAppCooldown(pkg: String, from: Long = System.currentTimeMillis()) {
        prefs.edit().putLong("myapp_cooldown_$pkg", from + MY_APP_COOLDOWN_MS).apply()
    }

    fun inMyAppCooldown(pkg: String): Boolean = System.currentTimeMillis() < prefs.getLong("myapp_cooldown_$pkg", 0L)

    /**
     * When the 30-second "want more?" wait began (0 = not yet). One wait between two sessions:
     * leaving in the middle and coming back continues it, by the clock.
     */
    fun myAppWaitStart(pkg: String): Long = prefs.getLong("myapp_wait_$pkg", 0L)

    fun setMyAppWaitStart(pkg: String, at: Long) {
        prefs.edit().putLong("myapp_wait_$pkg", at).apply()
    }

    fun myAppActive(pkg: String): Boolean = System.currentTimeMillis() < myAppUntil(pkg)

    /** Ends the session now ("Close" or "End now"). The next open asks "who's using it?". */
    fun endMyApp(pkg: String) {
        prefs.edit().remove("myapp_until_$pkg").apply()
    }

    // ---- Parent playing (this phone only) ----

    var parentPlayingUntil: Long
        get() = prefs.getLong(KEY_PARENT_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_PARENT_UNTIL, value).putBoolean(KEY_PARENT_SCREEN, false).apply()

    fun parentPlaying(): Boolean = System.currentTimeMillis() < parentPlayingUntil

    /** Parent playing with no time chosen: lasts until the screen turns off. */
    val parentUntilScreenOff: Boolean get() = prefs.getBoolean(KEY_PARENT_SCREEN, false)

    fun startParentPlayingUntilScreenOff() {
        prefs.edit()
            .putLong(KEY_PARENT_UNTIL, System.currentTimeMillis() + PARENT_SCREEN_MAX_MS)
            .putBoolean(KEY_PARENT_SCREEN, true)
            .apply()
    }

    // ---- Floating bubble position (this phone only) ----

    var bubbleX: Int
        get() = prefs.getInt(KEY_BUBBLE_X, -1)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_X, value).apply()

    var bubbleY: Int
        get() = prefs.getInt(KEY_BUBBLE_Y, -1)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_Y, value).apply()

    private fun adjust(kidId: String, deltaMs: Long) {
        saveShared(kidId, othersUsedMs(kidId), adjustMs(kidId) + deltaMs)
        onAdjust?.invoke(kidId, today(), deltaMs)
    }

    /** Solving sessions (10 questions each) finished today, on this phone. */
    fun sessionsToday(kidId: String): Int =
        if (prefs.getString(sessionDayKey(kidId), null) == today()) prefs.getInt(sessionCountKey(kidId), 0) else 0

    /** A finished session: its earned time is given now, and it counts toward today's sessions. */
    fun finishSession(kidId: String, ms: Long) {
        prefs.edit()
            .putInt(sessionCountKey(kidId), sessionsToday(kidId) + 1)
            .putString(sessionDayKey(kidId), today())
            .apply()
        giveMs(kidId, ms)
    }

    /** Gives [ms] of time for today (from solved questions). */
    fun giveMs(kidId: String, ms: Long) = adjust(kidId, -ms)

    /** Gives [minutes] (or takes them away when negative). Taking away stops at zero: the balance never goes below 0. */
    fun addBonus(kidId: String, minutes: Int) {
        val kid = kid(kidId) ?: return
        val change = minutes * MINUTE_MS
        val allowed = if (change < 0) change.coerceAtLeast(-remainingMs(kid).coerceAtLeast(0L)) else change
        if (allowed != 0L) adjust(kidId, -allowed)
    }

    fun resetToday(kidId: String) = adjust(kidId, -usedMs(kidId))

    /** Sync: the other phones' counters and the shared adjustment for [day]. */
    fun applyRemoteUsage(kidId: String, day: String, othersMs: Long, adjustMs: Long) {
        if (day == today()) saveShared(kidId, othersMs, adjustMs)
    }

    // ---- Who is playing ----

    fun activeKidId(): String? = prefs.getString(KEY_ACTIVE, null)

    fun activeKid(): Kid? = kid(activeKidId())

    /** Wall-clock time when the current kid was selected. */
    fun activeSince(): Long = prefs.getLong(KEY_ACTIVE_SINCE, 0L)

    fun setActive(kidId: String) {
        prefs.edit()
            .putString(KEY_ACTIVE, kidId)
            .putLong(KEY_ACTIVE_SINCE, System.currentTimeMillis())
            .apply()
    }

    fun pause() {
        prefs.edit().remove(KEY_ACTIVE).remove(KEY_ACTIVE_SINCE).apply()
    }

    // ---- Games ----
    // Timed games = (apps marked as games, if auto is on) + apps the parent added - apps the parent removed.

    fun games(): Set<String> {
        val auto = if (autoGames) detectedGames() else emptySet()
        return auto - excludedGames() + addedGames()
    }

    var autoGames: Boolean
        get() = prefs.getBoolean(KEY_AUTO_GAMES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_GAMES, value).apply()
            sharedChanged()
        }

    // Allowed games count against the daily time. Every other game is restricted: blocked, unless a parent
    // turned on "Allow restricted games" for today (then they count against the time too). New games start restricted.

    fun allowedGames(): Set<String> = prefs.getStringSet(KEY_ALLOWED_GAMES, emptySet())!!.toSet()

    fun setAllowedGames(pkgs: Set<String>) {
        prefs.edit().putStringSet(KEY_ALLOWED_GAMES, pkgs).apply()
        sharedChanged()
    }

    fun isRestricted(pkg: String?): Boolean = pkg != null && pkg in games() && pkg !in allowedGames()

    /** True while the parents' switch is on. It turns itself off at midnight (it is stored as the day it was set). */
    var allowRestricted: Boolean
        get() = prefs.getString(KEY_RESTRICTED_DAY, null) == today()
        set(value) {
            prefs.edit().apply { if (value) putString(KEY_RESTRICTED_DAY, today()) else remove(KEY_RESTRICTED_DAY) }.apply()
            sharedChanged()
        }

    /** How the parents treat an app: counts against the time, blocked, or not limited at all (not a game). */
    enum class AppState { ALLOWED, BLOCKED, FREE }

    fun appState(pkg: String): AppState = when {
        pkg !in games() -> AppState.FREE
        pkg in allowedGames() -> AppState.ALLOWED
        else -> AppState.BLOCKED
    }

    /** Sets one app's state: whether it is a game at all, and if so whether it is allowed. One sync for both. */
    fun setAppState(pkg: String, state: AppState) {
        val added = addedGames().toMutableSet()
        val excluded = excludedGames().toMutableSet()
        val autoGame = autoGames && pkg in detectedGames()
        added -= pkg
        excluded -= pkg
        val game = state != AppState.FREE
        if (game && !autoGame) added += pkg
        if (!game && autoGame) excluded += pkg
        val allowed = allowedGames().toMutableSet()
        if (state == AppState.ALLOWED) allowed += pkg else allowed -= pkg
        prefs.edit()
            .putStringSet(KEY_GAMES, added)
            .putStringSet(KEY_EXCLUDED_GAMES, excluded)
            .putStringSet(KEY_ALLOWED_GAMES, allowed)
            .apply()
        sharedChanged()
    }

    /** A restricted game that can't be played right now. */
    fun blockedAsRestricted(pkg: String?): Boolean = isRestricted(pkg) && !allowRestricted

    private fun addedGames(): Set<String> = prefs.getStringSet(KEY_GAMES, emptySet())!!.toSet()

    private fun excludedGames(): Set<String> = prefs.getStringSet(KEY_EXCLUDED_GAMES, emptySet())!!.toSet()

    /** True if the app's developer marked it as a game. */
    @Suppress("DEPRECATION") // FLAG_IS_GAME is the older way some games still use.
    fun isMarkedGame(pkg: String): Boolean {
        val info = runCatching { appContext.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return false
        return info.category == ApplicationInfo.CATEGORY_GAME || info.flags and ApplicationInfo.FLAG_IS_GAME != 0
    }

    /** Installed apps marked as games. Cached for a minute because the guard asks every second. */
    fun detectedGames(refresh: Boolean = false): Set<String> {
        val now = SystemClock.elapsedRealtime()
        if (!refresh) detectedCache?.let { if (now - detectedAt < DETECT_CACHE_MS) return it }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = appContext.packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .filter { it != appContext.packageName && isMarkedGame(it) }
            .toSet()
        detectedCache = found
        detectedAt = now
        return found
    }

    /**
     * Apps used in the last [RECENT_DAYS] days first (most recent on top), then the rest A–Z.
     * Uses Android's own "last used" times (Usage access); without it the list is just A–Z.
     */
    fun <T> sortByRecentUse(items: List<T>, pkg: (T) -> String, label: (T) -> String): List<T> {
        val lastUsed = lastUsedTimes()
        return items.sortedWith(compareByDescending<T> { lastUsed[pkg(it)] ?: 0L }.thenBy { label(it).lowercase() })
    }

    private fun lastUsedTimes(): Map<String, Long> {
        val usage = appContext.getSystemService(UsageStatsManager::class.java) ?: return emptyMap()
        val now = System.currentTimeMillis()
        val since = now - RECENT_DAYS * 24 * 60 * MINUTE_MS
        val stats = runCatching { usage.queryAndAggregateUsageStats(since, now) }.getOrNull() ?: return emptyMap()
        return stats.mapValues { it.value.lastTimeUsed }.filterValues { it >= since }
    }

    // ---- Parent PIN ----

    fun hasPin(): Boolean = prefs.contains(KEY_PIN_HASH)

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()
        prefs.edit().putString(KEY_PIN_SALT, salt).putString(KEY_PIN_HASH, hash(salt, pin)).apply()
        sharedChanged()
    }

    fun checkPin(pin: String): Boolean {
        val salt = prefs.getString(KEY_PIN_SALT, null) ?: return false
        return hash(salt, pin) == prefs.getString(KEY_PIN_HASH, null)
    }

    var pinLockedUntil: Long
        get() = prefs.getLong(KEY_PIN_LOCKED_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_PIN_LOCKED_UNTIL, value).apply()

    var pinFailures: Int
        get() = prefs.getInt(KEY_PIN_FAILURES, 0)
        set(value) = prefs.edit().putInt(KEY_PIN_FAILURES, value).apply()

    // ---- Settings lock ----

    var protectSettings: Boolean
        get() = prefs.getBoolean(KEY_PROTECT_SETTINGS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PROTECT_SETTINGS, value).apply()
            sharedChanged()
        }

    fun settingsUnlocked(): Boolean = System.currentTimeMillis() < prefs.getLong(KEY_SETTINGS_UNTIL, 0L)

    fun unlockSettings() {
        prefs.edit()
            .putLong(KEY_SETTINGS_UNTIL, System.currentTimeMillis() + SETTINGS_UNLOCK_MS)
            .apply()
    }

    // ---- Family sync ----

    /** This phone's random ID inside a family. */
    val phoneId: String
        get() = prefs.getString(KEY_PHONE_ID, null) ?: newId().also { prefs.edit().putString(KEY_PHONE_ID, it).apply() }

    var familyId: String?
        get() = prefs.getString(KEY_FAMILY_ID, null)
        set(value) = prefs.edit().putString(KEY_FAMILY_ID, value).apply()

    /** When the shared settings last changed on this phone (or were taken from another phone). */
    val settingsUpdatedAt: Long
        get() = prefs.getLong(KEY_SETTINGS_UPDATED, 0L)

    /** Everything family phones share, as plain values for the online copy. */
    fun sharedSettings(): Map<String, Any?> = mapOf(
        "kids" to prefs.getString(KEY_KIDS, "[]"),
        "autoGames" to autoGames,
        "addedGames" to addedGames().toList(),
        "excludedGames" to excludedGames().toList(),
        "allowedGames" to allowedGames().toList(),
        "allowRestrictedDay" to (prefs.getString(KEY_RESTRICTED_DAY, null) ?: ""),
        "kidLockMode" to kidLockMode,
        "extraMethod" to extraMethod,
        "mathSessionsPerDay" to mathSessionsPerDay,
        "pinHash" to prefs.getString(KEY_PIN_HASH, null),
        "pinSalt" to prefs.getString(KEY_PIN_SALT, null),
        "protectSettings" to protectSettings,
        "hoursEnabled" to hoursEnabled,
        "hoursFrom" to hoursFrom,
        "hoursTo" to hoursTo,
        "updatedAt" to settingsUpdatedAt,
    )

    /** Takes the settings saved by another family phone. */
    fun applySharedSettings(data: Map<String, Any?>) {
        val e = prefs.edit()
        (data["kids"] as? String)?.let { e.putString(KEY_KIDS, it) }
        (data["autoGames"] as? Boolean)?.let { e.putBoolean(KEY_AUTO_GAMES, it) }
        (data["addedGames"] as? List<*>)?.let { e.putStringSet(KEY_GAMES, it.filterIsInstance<String>().toSet()) }
        (data["excludedGames"] as? List<*>)?.let { e.putStringSet(KEY_EXCLUDED_GAMES, it.filterIsInstance<String>().toSet()) }
        (data["allowedGames"] as? List<*>)?.let { e.putStringSet(KEY_ALLOWED_GAMES, it.filterIsInstance<String>().toSet()) }
        (data["allowRestrictedDay"] as? String)?.let { if (it.isEmpty()) e.remove(KEY_RESTRICTED_DAY) else e.putString(KEY_RESTRICTED_DAY, it) }
        (data["kidLockMode"] as? String)?.let { e.putString(KEY_KID_LOCK, it) }
        (data["extraMethod"] as? String)?.let { e.putString(KEY_EXTRA_METHOD, it) }
        (data["mathSessionsPerDay"] as? Number)?.let { e.putInt(KEY_MATH_SESSIONS, it.toInt().coerceIn(1, 5)) }
        val pinHash = data["pinHash"] as? String
        val pinSalt = data["pinSalt"] as? String
        if (pinHash != null && pinSalt != null) e.putString(KEY_PIN_HASH, pinHash).putString(KEY_PIN_SALT, pinSalt)
        (data["protectSettings"] as? Boolean)?.let { e.putBoolean(KEY_PROTECT_SETTINGS, it) }
        (data["hoursEnabled"] as? Boolean)?.let { e.putBoolean(KEY_HOURS_ON, it) }
        (data["hoursFrom"] as? Number)?.let { e.putInt(KEY_HOURS_FROM, it.toInt()) }
        (data["hoursTo"] as? Number)?.let { e.putInt(KEY_HOURS_TO, it.toInt()) }
        (data["updatedAt"] as? Number)?.let { e.putLong(KEY_SETTINGS_UPDATED, it.toLong()) }
        e.apply()
    }

    private fun sharedChanged() {
        prefs.edit().putLong(KEY_SETTINGS_UPDATED, System.currentTimeMillis()).apply()
        onSharedChange?.invoke()
    }

    private fun sharedKey(id: String) = "shared_$id"
    /** Whether the spoken instructions for the questions were already played to this kid on this phone. */
    fun mathIntroPlayed(kidId: String): Boolean = prefs.getBoolean("math_intro_$kidId", false)

    fun markMathIntroPlayed(kidId: String) = prefs.edit().putBoolean("math_intro_$kidId", true).apply()

    private fun sessionCountKey(id: String) = "math_sessions_$id"
    private fun sessionDayKey(id: String) = "math_sessions_day_$id"
    private fun usedKey(id: String) = "used_$id"
    private fun dayKey(id: String) = "day_$id"
    fun today(): String = LocalDate.now().toString()
    private fun newId() = UUID.randomUUID().toString()

    private fun hash(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray()).toHex()

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    companion object {
        const val MINUTE_MS = 60_000L

        /** Each right answer in a session gives this much time. A session is 10 questions, 2 sessions a day. */
        const val MATH_STEP_MS = 30_000L
        const val MATH_SESSION_QUESTIONS = 10
        const val MATH_SESSIONS_PER_DAY_DEFAULT = 1
        const val DEFAULT_MINUTES = 45
        const val SETTINGS_UNLOCK_MS = 5 * MINUTE_MS
        const val MY_APP_COOLDOWN_MS = 10 * MINUTE_MS
        private const val RECENT_DAYS = 14L

        const val LOCK_OFF = "off"
        const val LOCK_PICTURE = "picture"
        const val LOCK_NUMBER = "number"
        const val LOCK_PARENT = "parent"
        const val KID_NUMBER_LENGTH = 3
        private const val KID_MAX_FAILURES = 3
        private const val KID_LOCKOUT_MS = 30_000L

        /** Animals a kid can pick as their secret picture. */
        val SECRET_PICTURES = listOf(
            "🦁", "🐸", "🐵", "🐼", "🐯", "🐶", "🐱", "🐰", "🦄", "🐢", "🐙", "🦋",
            "🐻", "🦊", "🐨", "🐮", "🐷", "🐧", "🐘", "🦒", "🐬", "🐝", "🐞", "🦓",
        )

        /** Called after a shared setting changes on this phone (set by family sync). */
        @Volatile var onSharedChange: (() -> Unit)? = null

        /** Called after +15 min / reset on this phone: (kidId, day, deltaMs). Set by family sync. */
        @Volatile var onAdjust: ((String, String, Long) -> Unit)? = null

        val KID_COLORS = intArrayOf(
            0xFF4F7CFF.toInt(), // blue
            0xFF2EB872.toInt(), // green
            0xFFB45CE6.toInt(), // purple
            0xFFFF8A3D.toInt(), // orange
        )

        private const val KEY_KIDS = "kids"
        private const val KEY_ACTIVE = "active_kid"
        private const val KEY_ACTIVE_SINCE = "active_since"
        private const val KEY_GAMES = "games"
        private const val KEY_ONBOARDED = "onboarded"
        private const val KEY_FINGERPRINT = "use_fingerprint"
        private const val KEY_VOICE = "voice_reminders"
        private const val KEY_THEME = "theme"
        private const val KEY_HISTORY = "history"
        private const val HISTORY_DAYS = 14L
        private const val KEY_MY_APPS = "my_apps"
        private const val KEY_HOURS_ON = "hours_on"
        private const val KEY_HOURS_FROM = "hours_from"
        private const val KEY_HOURS_TO = "hours_to"
        const val DEFAULT_HOURS_FROM = 10 * 60
        const val DEFAULT_HOURS_TO = 19 * 60 + 30
        private const val KEY_MY_GAMES = "my_games"
        private const val KEY_OTHER_GAMES = "other_games"
        private const val KEY_PARENT_UNTIL = "parent_until"
        private const val KEY_PARENT_SCREEN = "parent_until_screen_off"
        /** Safety cap for "until the screen turns off". */
        private const val PARENT_SCREEN_MAX_MS = 6 * 60 * MINUTE_MS
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
        private const val KEY_EXCLUDED_GAMES = "excluded_games"
        private const val KEY_ALLOWED_GAMES = "allowed_games"
        private const val KEY_RESTRICTED_DAY = "allow_restricted_day"
        private const val KEY_AUTO_GAMES = "auto_games"
        private const val DETECT_CACHE_MS = 60_000L

        @Volatile private var detectedCache: Set<String>? = null
        @Volatile private var detectedAt = 0L
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_FAILURES = "pin_failures"
        private const val KEY_PIN_LOCKED_UNTIL = "pin_locked_until"
        private const val KEY_PROTECT_SETTINGS = "protect_settings"
        private const val KEY_SETTINGS_UNTIL = "settings_until"
        private const val KEY_KID_LOCK = "kid_lock_mode"
        private const val KEY_EXTRA_METHOD = "extra_method"
        private const val KEY_MATH_SESSIONS = "math_sessions_per_day"
        const val EXTRA_METHOD_QUESTIONS = "questions"
        const val EXTRA_METHOD_MINUTES = "minutes"
        /** Minutes given by the "+3 minutes" method, once a day. */
        const val EXTRA_MINUTES_ONCE = 3
        private const val KEY_PHONE_ID = "phone_id"
        private const val KEY_FAMILY_ID = "family_id"
        private const val KEY_SETTINGS_UPDATED = "settings_updated"
    }
}
