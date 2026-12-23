package com.mckogan.playtime

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.mckogan.playtime.Ui.add
import com.mckogan.playtime.Ui.dp

/**
 * The kids' screen. Also shown on top of a game when nobody has picked their name yet
 * ("Who's playing?") or when the playing kid's time has run out ("Time's up").
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private var reason: String? = null
    private var blockedGame: String? = null
    private var blockedKidId: String? = null
    private var createdDark = false
    private var mathQuestion: MathPuzzle.Question? = null
    private var mathAnswer = ""
    /** One entry per answered question in the current session of 10. */
    private val mathResults = mutableListOf<Boolean>()

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        createdDark = Ui.dark
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars on every Android version; the bars get our colors.
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        store = Store(this)
        if (!store.onboarded) {
            startActivity(Intent(this, WelcomeActivity::class.java))
            finish()
            return
        }
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // The theme was changed in the parent area: redraw this screen in it.
        if (Ui.isDark(this) != createdDark) {
            recreate()
            return
        }
        Ui.dark = createdDark
        GuardService.start(this)
        GuardService.instance?.hideCover()
        Sync.start(this)
        Sync.flush(this)
        render()
    }

    private fun handleIntent(intent: Intent) {
        if (intent.action == ACTION_PAUSE) {
            store.pause()
            reason = null
            blockedGame = null
        } else if (intent.action == ACTION_END_PARENT) {
            store.parentPlayingUntil = 0L
            reason = null
            blockedGame = null
        } else {
            reason = intent.getStringExtra(EXTRA_REASON)
            blockedGame = intent.getStringExtra(EXTRA_GAME)
            blockedKidId = intent.getStringExtra(EXTRA_KID)
        }
    }

    @Deprecated("Activity.onBackPressed is fine for a no-AndroidX app")
    override fun onBackPressed() {
        // Never "back" into a game that was just blocked.
        if (reason != null) goHome() else super.onBackPressed()
    }

    private fun render() {
        M3.styleWindow(this)
        val root = Ui.column(this).apply { setPaddingRelative(dp(16), dp(8), dp(16), dp(24)) }
        val active = store.activeKid()

        val (title, subtitle) = when (reason) {
            REASON_WHO -> getString(R.string.who_title) to getString(R.string.who_subtitle)
            REASON_HOURS -> GuardService.hoursClosedText(this, store) to getString(R.string.hours_subtitle)
            REASON_RESTRICTED -> getString(R.string.restricted_title, appName(blockedGame)) to getString(R.string.restricted_subtitle)
            REASON_TIME_UP -> {
                val name = store.kid(blockedKidId)?.name
                (name?.let { getString(R.string.time_up_name, it) } ?: getString(R.string.time_up_title)) to
                    getString(R.string.time_up_subtitle)
            }
            else -> getString(R.string.home_title) to
                (active?.let { getString(R.string.kid_is_playing, it.name) } ?: getString(R.string.tap_to_play))
        }
        // After the time is up, the kid can solve questions to earn more (see earnPanel).
        val earnKid = store.kid(blockedKidId)?.takeIf { reason == REASON_TIME_UP && store.gamesAllowedNow() }
        if (earnKid != null) {
            header(root, title, subtitle, refresh = false)
            earnPanel(root, earnKid)
            show(root)
            return
        }

        header(root, title, subtitle, refresh = true)

        if (!GuardService.isReady(this)) {
            root.add(banner(R.drawable.ic_error, getString(R.string.setup_needed), M3.errorContainer, M3.onErrorContainer), topMarginDp = 16)
        }
        if (!store.gamesAllowedNow() && reason != REASON_HOURS) {
            root.add(
                banner(R.drawable.ic_schedule, GuardService.hoursClosedText(this, store), M3.secondaryContainer, M3.onSecondaryContainer),
                topMarginDp = 16,
            )
        }
        if (store.parentPlaying()) {
            root.add(banner(
                R.drawable.ic_lock, Ui.parentPlayingText(this, store), M3.primaryContainer, M3.onPrimaryContainer,
                getString(R.string.parent_playing_end),
            ) {
                store.parentPlayingUntil = 0L
                render()
            }, topMarginDp = 16)
        }

        // Kids as tiles, two per row; an odd last tile keeps half the width so all tiles match.
        for ((i, pair) in store.kids().chunked(2).withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in 0 until 2) {
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (j > 0) marginStart = dp(10)
                }
                val kid = pair.getOrNull(j)
                row.addView(if (kid != null) kidCard(kid, active) else View(this), lp)
            }
            root.add(row, topMarginDp = if (i == 0) 16 else 10)
        }

        // A game was opened and no one is playing yet: a parent can just play it (fingerprint, no time).
        val game = blockedGame
        // Outside game hours a parent can play a kids' game (no time limit, until the screen turns off).
        if (game != null && (reason == REASON_WHO || reason == REASON_HOURS || reason == REASON_RESTRICTED)) {
            root.add(M3.button(this, getString(R.string.parent_plays_now), M3.Style.OUTLINED, R.drawable.ic_lock, 16f, 52) {
                startActivityForResult(
                    Intent(this, PinActivity::class.java).putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_VERIFY),
                    REQUEST_PARENT,
                )
            }, topMarginDp = 16)
        }

        if (active != null && blockedGame == null) gamePicker(root)

        val parents = Ui.row(this).apply { gravity = Gravity.CENTER }
        parents.addView(M3.button(this, getString(R.string.parents_entry), M3.Style.TEXT, R.drawable.ic_lock) {
            startActivity(
                Intent(this@MainActivity, PinActivity::class.java)
                    .putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_PARENT)
            )
        })
        root.add(parents, topMarginDp = 24)
        show(root)
    }

    /** Puts [root] on screen, scrolling, with room for the status and navigation bars. */
    private fun show(root: LinearLayout) {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(M3.surface)
            addView(root)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener { v, insets ->
                v.setPadding(0, M3.topInset(insets), 0, M3.bottomInset(insets))
                insets
            }
        }
        setContentView(scroll)
    }

    /** Big title and a line under it; the refresh button sits at the end. */
    private fun header(root: LinearLayout, title: String, subtitle: String, refresh: Boolean) {
        val row = Ui.row(this).apply { gravity = Gravity.TOP }
        val texts = Ui.column(this)
        texts.addView(M3.text(this, title, 28f))
        texts.addView(
            M3.text(this, subtitle, 16f, M3.onSurfaceVariant),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // Refresh: the time on this screen only updates when it is drawn again.
        if (refresh) {
            row.addView(M3.iconButton(this, R.drawable.ic_refresh, getString(R.string.refresh_time)) { button ->
                Sync.flush(this)
                Ui.tick(this)
                Ui.bounce(button)
                Toast.makeText(this, getString(R.string.refresh_done), Toast.LENGTH_SHORT).show()
                window.decorView.postDelayed({ render() }, 150)
            })
        }
        root.add(row, topMarginDp = 16)
    }

    /** A colored notice: icon, message, and an optional text button. */
    private fun banner(iconRes: Int, message: String, bg: Int, fg: Int, action: String? = null, onAction: (() -> Unit)? = null): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = M3.shape(this@MainActivity, bg, 16)
            setPaddingRelative(dp(16), dp(16), dp(8), dp(if (action != null) 8 else 16))
        }
        box.addView(M3.icon(this, iconRes, fg).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
        })
        val texts = Ui.column(this)
        texts.addView(M3.text(this, message, 15f, fg, medium = true))
        if (action != null && onAction != null) {
            texts.addView(M3.button(this, action, M3.Style.TEXT, onClick = onAction), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.END })
        }
        box.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return box
    }

    /** Centered text, for the time-up panels. */
    private fun centered(value: String, sizeSp: Float, color: Int = M3.onSurface, bold: Boolean = false) =
        M3.text(this, value, sizeSp, color, bold = bold).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }

    /** A big button for kids: full width, 56dp tall. */
    private fun bigButton(label: String, style: M3.Style, iconRes: Int? = null, onClick: () -> Unit) =
        M3.button(this, label, style, iconRes, 18f, 56, onClick)

    /** After the time is up: a session of 10 questions. Each right answer is 30 seconds, given when the session ends. */
    private fun earnPanel(root: LinearLayout, kid: Kid) {
        if (store.extraMethod == Store.EXTRA_METHOD_MINUTES) return minutesPanel(root, kid)
        restoreMath(kid)
        val card = M3.card(this)
        val sessions = store.sessionsToday(kid.id)
        val left = store.remainingMs(kid)
        val total = Store.MATH_SESSION_QUESTIONS
        card.add(centered(getString(R.string.earn_title), 20f, bold = true))
        card.add(
            centered(getString(R.string.earn_sessions_today, sessions, store.mathSessionsPerDay), 15f, M3.onSurfaceVariant),
            topMarginDp = 4,
        )
        if (left > 0) {
            card.add(bigButton(getString(R.string.earn_play, Ui.formatClock(left)), M3.Style.FILLED, R.drawable.ic_play) {
                reason = null
                blockedGame = null
                mathResults.clear()
                mathQuestion = null
                store.saveMathSession(kid.id, null)
                render()
            }, topMarginDp = 12)
        }
        when {
            mathResults.size >= total -> {
                val right = mathResults.count { it }
                card.add(
                    centered(getString(R.string.earn_session_result, right, total, Ui.formatClock(right * Store.MATH_STEP_MS)), 20f, bold = true),
                    topMarginDp = 16,
                )
                card.add(dotsRow(), topMarginDp = 12)
                if (left <= 0 && sessions < store.mathSessionsPerDay) {
                    card.add(bigButton(getString(R.string.earn_next), M3.Style.TONAL) {
                        mathResults.clear()
                        mathQuestion = MathPuzzle.make(kid.mathLevel)
                        persistMath(kid)
                        render()
                    }, topMarginDp = 12)
                }
            }
            sessions >= store.mathSessionsPerDay -> {
                card.add(centered(getString(R.string.earn_done_today), 18f), topMarginDp = 16)
            }
            else -> {
                val q = mathQuestion ?: MathPuzzle.make(kid.mathLevel).also { mathQuestion = it }
                if (store.voiceReminders && !store.mathIntroPlayed(kid.id)) {
                    store.markMathIntroPlayed(kid.id)
                    Voice.playMathIntro(this)
                }
                card.add(dotsRow(), topMarginDp = 12)
                card.add(centered(getString(R.string.earn_question, mathResults.size + 1, total), 15f, M3.onSurfaceVariant), topMarginDp = 4)
                // Numbers always read left to right, also in Hebrew.
                card.add(centered(q.text, 40f, bold = true).apply {
                    textDirection = android.view.View.TEXT_DIRECTION_LTR
                }, topMarginDp = 12)
                val options = q.options
                if (options != null) {
                    card.add(optionsGrid(kid, options), topMarginDp = 12)
                } else {
                    card.add(centered(mathAnswer.ifEmpty { " " }, 32f, M3.primary, bold = true).apply {
                        textDirection = android.view.View.TEXT_DIRECTION_LTR
                    }, topMarginDp = 8)
                    card.add(Ui.keypad(this) { key -> pressMath(key) }, topMarginDp = 12, fill = false)
                    card.add(bigButton(getString(R.string.earn_check), M3.Style.FILLED, R.drawable.ic_check) { answerMath(kid, mathAnswer) }, topMarginDp = 8)
                }
            }
        }
        root.add(card, topMarginDp = 16)
    }

    /** The simple method: +3 minutes, once a day, with no questions. */
    private fun minutesPanel(root: LinearLayout, kid: Kid) {
        val card = M3.card(this)
        val left = store.remainingMs(kid)
        if (left > 0) {
            card.add(bigButton(getString(R.string.earn_play, Ui.formatClock(left)), M3.Style.FILLED, R.drawable.ic_play) {
                reason = null
                blockedGame = null
                render()
            }, topMarginDp = 4)
        } else if (store.extraMinutesTakenToday(kid.id)) {
            card.add(centered(getString(R.string.extra_done), 18f), topMarginDp = 8)
        } else {
            card.add(bigButton(getString(R.string.extra_play), M3.Style.FILLED, R.drawable.ic_play) {
                store.markExtraMinutesTaken(kid.id)
                store.giveMs(kid.id, Store.EXTRA_MINUTES_ONCE * Store.MINUTE_MS)
                Sync.flush(this)
                reason = null
                blockedGame = null
                render()
            }, topMarginDp = 8)
        }
        root.add(card, topMarginDp = 16)
    }

    /** Keeps the session in progress, so a screen lock or restart doesn't start it over. */
    private fun persistMath(kid: Kid) {
        val session = JSONObject().put("day", store.today()).put("results", JSONArray(mathResults))
        mathQuestion?.let { q ->
            session.put("text", q.text).put("answer", q.answer)
            q.options?.let { session.put("options", JSONArray(it)) }
        }
        store.saveMathSession(kid.id, session)
    }

    /** Picks up a session that was in progress before the screen locked or the app restarted. */
    private fun restoreMath(kid: Kid) {
        if (mathResults.isNotEmpty() || mathQuestion != null) return
        val session = store.mathSession(kid.id) ?: return
        if (session.optString("day") != store.today()) {
            store.saveMathSession(kid.id, null)
            return
        }
        val results = session.optJSONArray("results") ?: return
        for (i in 0 until results.length()) mathResults.add(results.getBoolean(i))
        if (session.has("text")) {
            val options = session.optJSONArray("options")?.let { a -> List(a.length()) { a.getString(it) } }
            mathQuestion = MathPuzzle.Question(session.getString("text"), session.getString("answer"), options)
        }
    }

    /** Ten circles: green for a right answer, red for a wrong one, grey for questions not yet answered. */
    private fun dotsRow(): LinearLayout {
        val row = Ui.row(this)
        row.gravity = Gravity.CENTER
        for (i in 0 until Store.MATH_SESSION_QUESTIONS) {
            val color = when (mathResults.getOrNull(i)) {
                true -> M3.success
                false -> M3.error
                null -> M3.outlineVariant
            }
            row.addView(Ui.text(this, "●", 20f, color, center = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    private fun pressMath(key: String) {
        mathAnswer = if (key == "⌫") mathAnswer.dropLast(1) else (mathAnswer + key).take(4)
        render()
    }

    /** Picture questions: four answers, two per row. */
    private fun optionsGrid(kid: Kid, options: List<String>): LinearLayout {
        val grid = Ui.column(this)
        for (pair in options.chunked(2)) {
            val row = Ui.row(this)
            pair.forEachIndexed { i, option ->
                row.addView(
                    M3.button(this, option, M3.Style.TONAL, null, 28f, 64) { answerMath(kid, option) },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i > 0) marginStart = dp(8)
                    },
                )
            }
            grid.add(row, topMarginDp = 8)
        }
        return grid
    }

    /** A wrong answer doesn't count. The session ends after 10 questions and its time is given then. */
    private fun answerMath(kid: Kid, given: String) {
        val q = mathQuestion ?: return
        if (given.isEmpty()) return
        val right = given == q.answer || given.toIntOrNull() != null && given.toIntOrNull() == q.answer.toIntOrNull()
        mathAnswer = ""
        mathResults.add(right)
        if (right) Ui.tick(this) else Voice.buzz(this)
        val kind = MathPuzzle.kind(q)
        store.recordMathAnswer(kid.id, kind, right)
        val done = mathResults.size >= Store.MATH_SESSION_QUESTIONS
        val earned = if (done) mathResults.count { it } * Store.MATH_STEP_MS else 0L
        if (earned > 0) store.recordMathEarned(kid.id, earned)
        Sync.pushMath(this, kid.id, kind, right, earned)
        if (done) {
            store.finishSession(kid.id, earned)
            Sync.flush(this)
        } else {
            mathQuestion = MathPuzzle.make(kid.mathLevel)
        }
        persistMath(kid)
        render()
    }

    /** One kid as a tile: photo, name, time left (big), a bar in their color, and Play (or Pause while playing). */
    private fun kidCard(kid: Kid, active: Kid?): LinearLayout {
        val remaining = store.remainingMs(kid)
        val total = store.allowanceMinutes(kid) * Store.MINUTE_MS
        val playing = active?.id == kid.id
        val done = remaining <= 0
        val card = M3.card(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(16), dp(12), dp(12))
        }

        card.addView(Ui.kidAvatar(this, kid, if (done) M3.outline else Ui.kid(kid.color), 72))
        card.add(centered(kid.name, 18f, bold = true), topMarginDp = 8)
        val tag = when {
            playing -> M3.chip(this, getString(R.string.chip_playing), M3.successContainer, M3.onSuccessContainer, dot = M3.success)
            done -> M3.chip(this, getString(R.string.chip_done), M3.surfaceContainerHighest, M3.onSurfaceVariant)
            else -> null
        }
        // Every tile keeps room for the tag, so the tiles' Play buttons line up.
        card.addView(tag ?: View(this), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(24)).apply {
            topMargin = dp(4)
        })

        if (!done) {
            // The clock reads left to right, also in Hebrew.
            card.add(centered(Ui.formatClock(remaining), 34f).apply { textDirection = View.TEXT_DIRECTION_LTR }, topMarginDp = 2)
            card.add(centered(getString(R.string.left_today), 12f, M3.onSurfaceVariant))
            card.addView(
                M3.progress(this, if (total > 0) remaining.toFloat() / total else 0f, Ui.kid(kid.color)),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(10) },
            )
        }

        when {
            playing -> card.add(M3.button(this, getString(R.string.pause), M3.Style.TONAL, R.drawable.ic_pause, 16f, 48) {
                store.pause()
                render()
            }, topMarginDp = 12)
            !done -> {
                card.add(M3.button(this, getString(R.string.play_button), M3.Style.FILLED, R.drawable.ic_play, 16f, 48) { play(kid) }, topMarginDp = 12)
                // Tapping anywhere on the tile also means "I want to play".
                card.setOnClickListener { play(kid) }
            }
            else -> card.alpha = 0.6f
        }
        return card
    }

    /** Tapping a name first asks "is it really you?" (if the parent turned that on). */
    private fun play(kid: Kid) {
        if (!store.gamesAllowedNow() && !store.parentPlaying()) {
            Toast.makeText(this, GuardService.hoursClosedText(this, store), Toast.LENGTH_LONG).show()
            return
        }
        if (store.lockModeFor(kid) == Store.LOCK_OFF) {
            startPlaying(kid)
        } else {
            startActivityForResult(
                Intent(this, KidCheckActivity::class.java).putExtra(KidCheckActivity.EXTRA_KID, kid.id),
                REQUEST_KID_CHECK,
            )
        }
    }

    @Deprecated("Activity.onActivityResult is fine for a no-AndroidX app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PARENT && resultCode == RESULT_OK) {
            store.startParentPlayingUntilScreenOff()
            val game = blockedGame
            reason = null
            blockedGame = null
            if (game != null && launch(game)) return
            render()
            return
        }
        if (requestCode != REQUEST_KID_CHECK || resultCode != RESULT_OK) return
        store.kid(data?.getStringExtra(KidCheckActivity.EXTRA_KID))?.let { startPlaying(it) }
    }

    private fun startPlaying(kid: Kid) {
        store.setActive(kid.id)
        val game = blockedGame
        reason = null
        blockedGame = null
        if (game != null && !store.blockedAsRestricted(game) && launch(game)) return
        render()
    }

    private fun appName(pkg: String?): String =
        pkg?.let { runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString() }.getOrNull() } ?: ""

    private fun gamePicker(root: LinearLayout) {
        val games = store.sortByRecentUse(
            store.games().filterNot { store.blockedAsRestricted(it) }.mapNotNull { pkg ->
                runCatching {
                    val info = packageManager.getApplicationInfo(pkg, 0)
                    Triple(pkg, packageManager.getApplicationLabel(info).toString(), packageManager.getApplicationIcon(info))
                }.getOrNull()
            },
            { it.first },
            { it.second },
        )

        if (games.isEmpty()) {
            root.add(centered(getString(R.string.no_games_ask_parent), 16f, M3.onSurfaceVariant), topMarginDp = 20)
            return
        }
        root.add(M3.text(this, getString(R.string.pick_game), 14f, M3.primary, bold = true).apply {
            setPaddingRelative(dp(4), 0, 0, 0)
        }, topMarginDp = 24)
        val list = M3.card(this).apply { setPadding(0, dp(8), 0, dp(8)) }
        for ((pkg, label, icon) in games) {
            val iconView = ImageView(this).apply {
                setImageDrawable(icon)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            }
            list.addView(M3.listItem(this, null, label, leading = iconView) { launch(pkg) })
        }
        root.add(list, topMarginDp = 8)
    }

    private fun launch(pkg: String): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    private fun goHome() {
        startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        reason = null
        blockedGame = null
    }

    companion object {
        const val ACTION_PAUSE = "com.mckogan.playtime.PAUSE"
        const val ACTION_END_PARENT = "com.mckogan.playtime.END_PARENT"
        const val EXTRA_REASON = "reason"
        const val EXTRA_GAME = "game"
        const val EXTRA_KID = "kid"
        const val REASON_WHO = "who"
        const val REASON_TIME_UP = "time_up"
        const val REASON_HOURS = "hours"
        const val REASON_RESTRICTED = "restricted"
        private const val REQUEST_KID_CHECK = 1
        private const val REQUEST_PARENT = 2
    }
}
