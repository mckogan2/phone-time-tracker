package com.mckogan.playtime

import android.text.Editable
import android.graphics.Color
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mckogan.playtime.Ui.add
import com.mckogan.playtime.Ui.dp

/**
 * Parent controls, in the Material 3 look (see [M3]): a top bar, a bottom navigation bar for Kids,
 * Games, Activity and Settings, cards for the kids, and Android-style settings lists.
 * Only reachable through the PIN pad, and closes as soon as it leaves the screen.
 */
class ParentActivity : Activity() {

    private lateinit var store: Store

    /** True while we sent the parent to a system screen on purpose, so we don't close ourselves. */
    private var keepOpen = false
    private var stoppedAt = 0L

    /** Which tab is open (null = pick one on first render). */
    private var tab: String? = null
    /** Which Settings page is open (null = the Settings home). */
    private var settingsPage: String? = null
    /** True while the full-screen "which games are allowed" picker is open (Games tab). */
    private var gamesPicker = false

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars on every Android version; the bars get our colors.
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        store = Store(this)
        tab = savedInstanceState?.getString(STATE_TAB)
        settingsPage = savedInstanceState?.getString(STATE_PAGE)?.takeIf { it in PAGES }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, tab)
        outState.putString(STATE_PAGE, settingsPage)
    }

    override fun onRestart() {
        super.onRestart()
        // Coming back long after visiting a system screen: ask for the PIN again.
        if (System.currentTimeMillis() - stoppedAt > Store.SETTINGS_UNLOCK_MS) finish()
    }

    override fun onResume() {
        super.onResume()
        keepOpen = false
        GuardService.start(this)
        Sync.start(this)
        if (!isFinishing) render()
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = System.currentTimeMillis()
        // Screen off, Home, or another app: lock the parent area again.
        if (!keepOpen && !isChangingConfigurations) finish()
    }

    @Deprecated("Activity.onBackPressed is fine for a no-AndroidX app")
    override fun onBackPressed() {
        // Back closes the games picker or a settings page before it closes the parent area.
        when {
            tab == TAB_GAMES && gamesPicker -> { gamesPicker = false; render() }
            tab == TAB_SETTINGS && settingsPage != null -> { settingsPage = null; render() }
            else -> super.onBackPressed()
        }
    }

    // ---- Frame: top bar, content, bottom navigation ----

    private fun render() {
        M3.styleWindow(this)
        val guardOn = GuardService.isReady(this)
        if (tab == null) tab = if (guardOn) TAB_KIDS else TAB_SETTINGS
        val current = tab ?: TAB_KIDS
        val page = if (current == TAB_SETTINGS) settingsPage else null

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(if (current == TAB_KIDS) 96 else 24))
        }
        when (current) {
            TAB_KIDS -> kidsTab(content, guardOn)
            TAB_GAMES -> if (gamesPicker) gamesPickerPage(content) else gamesTab(content)
            TAB_STATS -> statsTab(content)
            else -> settingsTab(content, guardOn)
        }

        val top = if (current == TAB_GAMES && gamesPicker) {
            M3.topBar(this, getString(R.string.allowed_games_pick), R.drawable.ic_arrow_back, getString(R.string.cd_back)) {
                gamesPicker = false
                render()
            }
        } else if (page != null) {
            M3.topBar(this, pageTitle(page), R.drawable.ic_arrow_back, getString(R.string.cd_back)) {
                settingsPage = null
                render()
            }
        } else {
            val title = getString(
                when (current) {
                    TAB_KIDS -> R.string.parent_title
                    TAB_GAMES -> R.string.tab_games
                    TAB_STATS -> R.string.nav_activity
                    else -> R.string.tab_settings
                }
            )
            M3.topBar(this, title, R.drawable.ic_close, getString(R.string.cd_close)) { finish() }
        }

        val body = FrameLayout(this)
        body.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        if (current == TAB_KIDS) {
            body.addView(
                M3.extendedFab(this, R.drawable.ic_person_add, getString(R.string.add_kid_fab)) { editKid(null) },
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply {
                    val m = dp(16)
                    setMargins(m, m, m, m)
                },
            )
        }

        val nav = M3.navBar(
            this,
            listOf(
                M3.NavItem(TAB_KIDS, R.drawable.ic_kids, getString(R.string.tab_kids)),
                M3.NavItem(TAB_GAMES, R.drawable.ic_games, getString(R.string.tab_games)),
                M3.NavItem(TAB_STATS, R.drawable.ic_chart, getString(R.string.nav_activity)),
                M3.NavItem(TAB_SETTINGS, R.drawable.ic_settings, getString(R.string.tab_settings)),
            ),
            current,
        ) { id ->
            tab = id
            settingsPage = null
            gamesPicker = false
            render()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(M3.surface)
        }
        root.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                v.setPadding(0, M3.topInset(insets), 0, 0)
                nav.setPadding(0, 0, 0, M3.bottomInset(insets))
                insets
            }
        }
        setContentView(root)
    }

    /** Adds [view] with the standard 16dp side margins. */
    private fun addInset(parent: LinearLayout, view: View, topDp: Int = 8, wrap: Boolean = false) {
        parent.addView(view, LinearLayout.LayoutParams(if (wrap) WRAP else MATCH, WRAP).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            topMargin = dp(topDp)
        })
    }

    /** A short explanation line under the top bar or a heading. */
    private fun intro(message: String) = M3.text(this, message, 14f, M3.onSurfaceVariant).apply {
        setPaddingRelative(dp(16), dp(4), dp(16), dp(8))
    }

    // ---- Kids ----

    private fun kidsTab(root: LinearLayout, guardOn: Boolean) {
        if (!guardOn) addInset(root, attentionCard(), 4)
        val kids = store.kids()
        if (kids.isEmpty()) root.addView(intro(getString(R.string.no_kids_yet)))
        val active = store.activeKid()
        // Kids as tiles, two per row (like the kids' screen); an odd last tile keeps half the width.
        for ((i, pair) in kids.chunked(2).withIndex()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in 0 until 2) {
                val lp = LinearLayout.LayoutParams(0, MATCH, 1f).apply { if (j > 0) marginStart = dp(10) }
                val kid = pair.getOrNull(j)
                row.addView(if (kid != null) kidCard(kid, active?.id == kid.id) else View(this), lp)
            }
            addInset(root, row, if (i == 0) 8 else 10)
        }
    }

    /** Shown when the guard can't work yet: what's wrong, and a button to fix it. */
    private fun attentionCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = M3.shape(this@ParentActivity, M3.errorContainer, 16)
            setPaddingRelative(dp(16), dp(16), dp(8), dp(8))
        }
        card.addView(M3.icon(this, R.drawable.ic_error, M3.onErrorContainer).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
        })
        val texts = Ui.column(this)
        texts.addView(M3.text(this, getString(R.string.attention_title), 16f, M3.onErrorContainer, bold = true))
        texts.addView(M3.text(this, getString(R.string.attention_body), 14f, M3.onErrorContainer))
        texts.addView(
            M3.button(this, getString(R.string.attention_action), M3.Style.TEXT) {
                tab = TAB_SETTINGS
                settingsPage = PAGE_PERMISSIONS
                render()
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END },
        )
        card.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        return card
    }

    /**
     * One kid as a tile: photo, name, tag, minutes left (big) with a bar, then Today and Tomorrow
     * with − and + right there. Edit, reset and remove are in the ⋮ menu at the top corner.
     */
    private fun kidCard(kid: Kid, playing: Boolean): View {
        val remaining = store.remainingMs(kid)
        val leftMin = ((remaining.coerceAtLeast(0L) + 59_999) / 60_000).toInt()
        val usedMin = (store.usedMs(kid.id).coerceAtLeast(0L) / 60_000).toInt()
        val totalMin = usedMin + leftMin

        val tile = FrameLayout(this).apply { background = M3.shape(this@ParentActivity, M3.surfaceContainer, 16) }
        val column = Ui.column(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(16), dp(12), dp(12))
        }
        column.addView(Ui.kidAvatar(this, kid, Ui.kid(kid.color), 64).apply { setOnClickListener { choosePhoto(kid) } })
        column.add(centered(kid.name, 18f, bold = true), topMarginDp = 8)
        val tag = when {
            playing -> M3.chip(this, getString(R.string.chip_playing), M3.successContainer, M3.onSuccessContainer, dot = M3.success)
            remaining <= 0 -> M3.chip(this, getString(R.string.chip_done), M3.surfaceContainerHighest, M3.onSurfaceVariant)
            else -> null
        }
        // Every tile keeps room for the tag, so the tiles line up.
        column.addView(tag ?: View(this), LinearLayout.LayoutParams(WRAP, dp(24)).apply { topMargin = dp(4) })

        val big = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        big.addView(M3.text(this, leftMin.toString(), 34f))
        big.addView(M3.text(this, getString(R.string.unit_min), 15f, M3.onSurfaceVariant).apply {
            setPaddingRelative(dp(4), 0, 0, 0)
        })
        column.addView(big, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(2) })
        column.add(centered(getString(R.string.left_today), 12f, M3.onSurfaceVariant))
        column.addView(
            M3.progress(this, if (totalMin > 0) usedMin.toFloat() / totalMin else 0f),
            LinearLayout.LayoutParams(MATCH, dp(6)).apply { topMargin = dp(10) },
        )
        if (store.missingSecret(kid)) column.add(centered(getString(R.string.no_secret_set), 12f, M3.error), topMarginDp = 6)

        // Today and tomorrow, adjustable right here: 5 minutes a tap, applied at once.
        column.add(stepper(
            getString(R.string.stepper_today), leftMin,
            { view -> changeToday(kid, view, -STEP_MINUTES) },
            { view -> changeToday(kid, view, STEP_MINUTES) },
        ), topMarginDp = 14)
        column.add(stepper(
            getString(R.string.stepper_tomorrow), store.allowanceMinutes(kid, store.tomorrowDay()),
            { view -> changeTomorrow(kid, view, -STEP_MINUTES) },
            { view -> changeTomorrow(kid, view, STEP_MINUTES) },
        ), topMarginDp = 8)

        tile.addView(column, FrameLayout.LayoutParams(MATCH, WRAP))
        tile.addView(
            M3.iconButton(this, R.drawable.ic_more_vert, getString(R.string.cd_more)) { anchor -> kidMenu(anchor, kid, playing) },
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END),
        )
        return tile
    }

    /** A day's label, then its minutes between − and +. Fits half the screen width. */
    private fun stepper(label: String, minutes: Int, onMinus: (View) -> Unit, onPlus: (View) -> Unit): LinearLayout {
        val box = Ui.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        box.add(centered(label, 13f, M3.onSurfaceVariant))
        val row = Ui.row(this).apply { gravity = Gravity.CENTER }
        row.addView(roundButton(R.drawable.ic_remove, getString(R.string.cd_less), 36, onMinus))
        row.addView(
            centered(getString(R.string.minutes_short, minutes), 15f).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(dp(64), WRAP),
        )
        row.addView(roundButton(R.drawable.ic_add, getString(R.string.cd_more_time), 36, onPlus))
        box.add(row, topMarginDp = 4)
        return box
    }

    private fun centered(value: String, sizeSp: Float, color: Int = M3.onSurface, bold: Boolean = false) =
        M3.text(this, value, sizeSp, color, bold = bold).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }

    /** Today's time: the change is applied at once; a tick and a bounce confirm it, then the card redraws. */
    private fun changeToday(kid: Kid, view: View, minutes: Int) {
        store.addBonus(kid.id, minutes)
        Sync.flush(this)
        confirm(view)
    }

    /** Tomorrow only: take time off (or give it) for the next day, e.g. after a bad afternoon. */
    private fun changeTomorrow(kid: Kid, view: View, minutes: Int) {
        store.changeTomorrow(kid.id, minutes)
        confirm(view)
    }

    private fun confirm(view: View) {
        Ui.tick(this)
        Ui.bounce(view)
        // Redraw after the bounce has played, so the press is visible first.
        window.decorView.postDelayed({ render() }, 150)
    }

    private fun kidMenu(anchor: View, kid: Kid, playing: Boolean) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_EDIT, 0, R.string.edit)
        popup.menu.add(0, MENU_RESET, 1, if (playing) R.string.stop_now else R.string.reset_today)
        popup.menu.add(0, MENU_REMOVE, 2, R.string.remove)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_EDIT -> editKid(kid)
                MENU_RESET -> {
                    if (playing) store.pause() else store.resetToday(kid.id)
                    render()
                }
                MENU_REMOVE -> confirmRemove(kid)
            }
            true
        }
        popup.show()
    }

    /** A round tonal button with an icon (the − and + on a kid's card). */
    private fun roundButton(iconRes: Int, description: String, sizeDp: Int, onClick: (View) -> Unit): View = FrameLayout(this).apply {
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(M3.secondaryContainer)
        }
        background = M3.ripple(this@ParentActivity, circle, sizeDp / 2)
        contentDescription = description
        setOnClickListener { onClick(this) }
        addView(
            M3.icon(this@ParentActivity, iconRes, M3.onSecondaryContainer),
            FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER),
        )
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    // ---- Games ----

    private fun gamesTab(root: LinearLayout) {
        // Allowed games count against the daily time; restricted ones are blocked unless the switch is on (until midnight).
        val allowSwitch = M3.switch(this, store.allowRestricted) {
            store.allowRestricted = it
            render()
        }
        root.addView(M3.listItem(this, R.drawable.ic_lock, getString(R.string.allow_restricted_title), getString(R.string.allow_restricted_sub), trailing = allowSwitch) {
            allowSwitch.toggle()
        })

        // Allowed games as a grid of icons, a dashed "Add game" tile, then one row with the number of blocked games.
        val games = store.games()
        val allowed = store.allowedGames()
        val allowedNow = store.sortByRecentUse(games.filter { it in allowed }.map { it to label(it) }, { it.first }, { it.second })
        root.addView(M3.subheader(this, getString(R.string.allowed_games)))
        val tiles = allowedNow.map { (pkg, name) ->
            gameTile(appIcon(pkg, 56), name, M3.onSurface) {
                AlertDialog.Builder(this)
                    .setMessage(getString(R.string.block_game_q, name))
                    .setPositiveButton(R.string.block_game) { _, _ ->
                        store.setAllowedGames(store.allowedGames() - pkg)
                        render()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }.also { tile -> tile.setOnClickListener { Toast.makeText(this, R.string.long_press_to_block, Toast.LENGTH_SHORT).show() } }
        } + gameTile(addTileIcon(), getString(R.string.add_game), M3.primary, null).apply {
            setOnClickListener { gamesPicker = true; render() }
        }
        for (rowTiles in tiles.chunked(4)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPaddingRelative(dp(12), dp(4), dp(12), dp(8)) }
            for (i in 0 until 4) row.addView(rowTiles.getOrNull(i) ?: View(this), LinearLayout.LayoutParams(0, WRAP, 1f))
            root.addView(row)
        }
        root.addView(intro(getString(if (allowedNow.isEmpty()) R.string.no_allowed_games else R.string.long_press_to_block)))

        val blocked = games.count { it !in allowed }
        val count = M3.text(this, blocked.toString(), 22f, M3.error, bold = true)
        val blockedRow = M3.listItem(this, null, getString(R.string.restricted_games), getString(R.string.restricted_hint),
            trailing = count, leading = M3.icon(this, R.drawable.ic_block, M3.error)) {
            gamesPicker = true
            render()
        }
        root.addView(M3.card(this).apply { setPadding(0, 0, 0, 0); addView(blockedRow) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(16), dp(8), dp(16), dp(8)) })

        M3.addDivider(root)
        val auto = M3.switch(this, store.autoGames) {
            store.autoGames = it
            render()
        }
        root.addView(M3.listItem(this, R.drawable.ic_search, getString(R.string.auto_games_title), getString(R.string.auto_games_sub), trailing = auto) {
            auto.toggle()
        })

        root.addView(M3.subheader(this, getString(R.string.timed_games), getString(R.string.edit)) { chooseGames() })
        val timed = store.sortByRecentUse(store.games().map { it to label(it) }, { it.first }, { it.second })
        if (timed.isEmpty()) root.addView(intro(getString(R.string.no_games_timed)))
        for ((pkg, name) in timed) root.addView(M3.listItem(this, null, name, leading = appIcon(pkg)))

        // Allowed hours: games are blocked outside them, even with time left.
        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.section_hours)))
        val hours = M3.switch(this, store.hoursEnabled) {
            store.hoursEnabled = it
            render()
        }
        root.addView(M3.listItem(this, R.drawable.ic_schedule, getString(R.string.hours_title), getString(R.string.hours_sub), trailing = hours) {
            hours.toggle()
        })
        if (store.hoursEnabled) {
            root.addView(M3.listItem(this, null, getString(R.string.row_from), trailing = valueText(Ui.formatTimeOfDay(this, store.hoursFrom)), inset = true) {
                pickTime(store.hoursFrom) { store.hoursFrom = it }
            })
            root.addView(M3.listItem(this, null, getString(R.string.row_to), trailing = valueText(Ui.formatTimeOfDay(this, store.hoursTo)), inset = true) {
                pickTime(store.hoursTo) { store.hoursTo = it }
            })
        }

        // The parent's own apps (this phone only): "who's using? → 15/30 → want more?" friction.
        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.section_my_apps), getString(R.string.edit)) { chooseMyApps() })
        val mine = store.sortByRecentUse(store.myApps().map { it to label(it) }, { it.first }, { it.second })
        if (mine.isEmpty()) root.addView(intro(getString(R.string.none_yet)))
        for ((pkg, name) in mine) root.addView(M3.listItem(this, null, name, leading = appIcon(pkg)))
    }

    private fun valueText(value: String) = M3.text(this, value, 15f, M3.onSurfaceVariant)

    private fun appIcon(pkg: String, sizeDp: Int = 40): View = ImageView(this).apply {
        runCatching { setImageDrawable(packageManager.getApplicationIcon(pkg)) }
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    // ---- Activity (stats) ----

    /** Parent-only stats: the last 7 days of kids' time, top games, and my apps. Loads from the cloud if synced. */
    private fun statsTab(root: LinearLayout) {
        val box = Ui.column(this, 16)
        box.add(Ui.text(this, getString(R.string.stats_loading), 16f, M3.onSurfaceVariant, center = true), topMarginDp = 16)
        root.addView(box)
        Stats.load(this) { week ->
            if (isFinishing || tab != TAB_STATS) return@load
            box.removeAllViews()
            fillStats(box, week)
        }
    }

    private fun fillStats(box: LinearLayout, week: Stats.Week) {
        if (!Stats.hasAnything(week)) {
            box.add(Ui.text(this, getString(R.string.stats_no_data), 16f, Ui.MUTED, center = true), topMarginDp = 16)
            return
        }
        if (!week.family) box.add(Ui.text(this, getString(R.string.stats_local), 14f, Ui.MUTED, center = true), topMarginDp = 8)

        box.add(section(getString(R.string.stats_daily)), topMarginDp = 16)
        dailyChart(box, week)

        box.add(section(getString(R.string.stats_games)), topMarginDp = 24)
        for (kid in store.kids()) gameBars(box, kid, week.games[kid.id].orEmpty())

        box.add(section(getString(R.string.stats_math)), topMarginDp = 24)
        mathStats(box, week)

        box.add(section(getString(R.string.stats_my_apps)), topMarginDp = 24)
        if (week.myApps.isEmpty()) box.add(Ui.text(this, getString(R.string.stats_none), 15f, Ui.MUTED), topMarginDp = 8)
        for ((pkg, minutes) in week.myApps) {
            val line = Ui.row(this)
            line.addView(Ui.text(this, label(pkg), 16f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Ui.text(this, getString(R.string.minutes_short, minutes), 16f, bold = true))
            box.add(line, topMarginDp = 8)
        }

        box.add(section(getString(R.string.stats_extra)), topMarginDp = 24)
        box.add(Ui.text(this, getString(R.string.stats_extra_taken, week.extraYes), 16f), topMarginDp = 8)
        box.add(Ui.text(this, getString(R.string.stats_extra_declined, week.extraNo), 16f), topMarginDp = 6)
        box.add(Ui.text(this, getString(R.string.stats_more_asked, week.moreAsked), 16f), topMarginDp = 6)
        box.add(Ui.text(this, getString(R.string.stats_this_phone), 13f, Ui.MUTED), topMarginDp = 8)
    }

    /** One column per day for each kid, in their colors. All kids share one scale, so they compare fairly. */
    private fun dailyChart(box: LinearLayout, week: Stats.Week) {
        val max = week.daily.values.flatten().maxOrNull()?.coerceAtLeast(1L) ?: 1L
        for (kid in store.kids()) {
            val values = week.daily[kid.id] ?: continue
            box.add(Ui.text(this, kid.name, 18f, Ui.kid(kid.color), bold = true), topMarginDp = 12)
            val chart = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }
            val labels = Ui.row(this)
            for ((i, ms) in values.withIndex()) {
                val column = Ui.column(this).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL }
                val minutes = (ms + 59_999) / 60_000
                column.addView(Ui.text(this, if (ms > 0) minutes.toString() else "", 11f, Ui.MUTED, center = true))
                val bar = View(this).apply { background = Ui.rounded(Ui.kid(kid.color), 6, this@ParentActivity) }
                val height = if (ms <= 0) dp(2) else (dp(110) * ms / max).toInt().coerceAtLeast(dp(4))
                column.addView(bar, LinearLayout.LayoutParams(dp(20), height))
                chart.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                labels.addView(
                    Ui.text(this, Stats.weekday(week.days[i]), 12f, Ui.MUTED, center = true),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )
            }
            box.add(chart, topMarginDp = 8)
            box.add(labels, topMarginDp = 4)
        }
    }

    /**
     * Each kid's math for the week: one line per day with answers (weekday, a green and red bar, "7 ✓ 3 ✗",
     * time earned), then the week by kind ("Subtraction: 4 of 9 right").
     */
    private fun mathStats(box: LinearLayout, week: Stats.Week) {
        val anyone = week.math.values.any { days -> days.any { it.total > 0 } }
        if (!anyone) {
            box.add(Ui.text(this, getString(R.string.stats_math_none), 15f, Ui.MUTED), topMarginDp = 8)
            return
        }
        for (kid in store.kids()) {
            val days = week.math[kid.id] ?: continue
            if (days.none { it.total > 0 }) continue
            box.add(Ui.text(this, kid.name, 16f, Ui.kid(kid.color), bold = true), topMarginDp = 12)
            val max = days.maxOf { it.total }.coerceAtLeast(1)
            for ((i, d) in days.withIndex()) {
                if (d.total == 0) continue
                val line = Ui.row(this).apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(Ui.text(this, Stats.weekday(week.days[i]), 13f, Ui.MUTED), LinearLayout.LayoutParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT))
                // The bar's length is the day's answers (compared with the busiest day); green part right, red part wrong.
                val track = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
                val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                if (d.right > 0) bar.addView(View(this).apply { background = Ui.rounded(M3.success, 4, this@ParentActivity) },
                    LinearLayout.LayoutParams(0, dp(12), d.right.toFloat()))
                if (d.wrong > 0) bar.addView(View(this).apply { background = Ui.rounded(M3.error, 4, this@ParentActivity) },
                    LinearLayout.LayoutParams(0, dp(12), d.wrong.toFloat()))
                track.addView(bar, LinearLayout.LayoutParams(0, dp(12), d.total.toFloat()))
                if (max > d.total) track.addView(View(this), LinearLayout.LayoutParams(0, dp(12), (max - d.total).toFloat()))
                line.addView(track, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val earned = if (d.earnedMs > 0) "  +" + Ui.formatClock(d.earnedMs) else ""
                line.addView(Ui.text(this, getString(R.string.stats_math_day, d.right, d.wrong) + earned, 13f).apply {
                    setPadding(dp(8), 0, 0, 0)
                })
                box.add(line, topMarginDp = 6)
            }
            for (kind in MathPuzzle.KINDS) {
                val right = days.sumOf { it.byKind[kind]?.first ?: 0 }
                val total = right + days.sumOf { it.byKind[kind]?.second ?: 0 }
                if (total == 0) continue
                box.add(Ui.text(this, getString(R.string.stats_math_kind, kindName(kind), right, total), 14f, M3.onSurfaceVariant), topMarginDp = 4)
            }
        }
    }

    private fun kindName(kind: String) = getString(when (kind) {
        MathPuzzle.KIND_ADD -> R.string.math_kind_add
        MathPuzzle.KIND_SUB -> R.string.math_kind_sub
        MathPuzzle.KIND_MUL -> R.string.math_kind_mul
        else -> R.string.math_kind_pic
    })

    /** A kid's top games for the week as horizontal bars, in their color. */
    private fun gameBars(box: LinearLayout, kid: Kid, games: List<Pair<String, Long>>) {
        if (games.isEmpty()) return
        val rows = Stats.topGames(games)
        val max = rows.maxOf { it.second }.coerceAtLeast(1L)
        box.add(Ui.text(this, kid.name, 16f, Ui.kid(kid.color), bold = true), topMarginDp = 12)
        for ((pkg, ms) in rows) {
            val line = Ui.row(this)
            val name = if (pkg.isEmpty()) getString(R.string.stats_other) else label(pkg)
            line.addView(Ui.text(this, name, 15f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(Ui.text(this, Ui.formatMinutes(this, ms), 14f, Ui.MUTED))
            box.add(line, topMarginDp = 6)
            box.add(Ui.progress(this, ms.toFloat() / max, Ui.kid(kid.color)), topMarginDp = 4)
        }
    }

    private fun section(title: String) = M3.text(this, title, 14f, M3.primary, bold = true)

    // ---- Settings ----

    private fun settingsTab(root: LinearLayout, guardOn: Boolean) {
        val usage = GuardService.hasUsageAccess(this)
        val overlay = GuardService.canOverlay(this)
        val notif = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val battery = getSystemService(PowerManager::class.java)!!.isIgnoringBatteryOptimizations(packageName)
        val allSet = usage && overlay && notif && battery

        when (settingsPage) {
            PAGE_PERMISSIONS -> permissionsPage(root, guardOn, usage, overlay, notif, battery)
            PAGE_SYNC -> addSyncSection(root)
            PAGE_PHONE -> phonePage(root)
            PAGE_EXTRA -> extraPage(root)
            PAGE_UPDATE -> updatePage(root)
            PAGE_PROTECTION -> protectionPage(root)
            else -> settingsHome(root, guardOn, allSet)
        }
    }

    private fun pageTitle(page: String): String = getString(
        when (page) {
            PAGE_PERMISSIONS -> R.string.section_permissions
            PAGE_SYNC -> R.string.section_sync
            PAGE_PHONE -> R.string.page_phone
            PAGE_EXTRA -> R.string.row_extra
            PAGE_UPDATE -> R.string.section_update
            PAGE_PROTECTION -> R.string.page_protection
            else -> R.string.tab_settings
        }
    )

    private fun openPage(page: String) {
        settingsPage = page
        render()
    }

    /** Settings home: one health card, an optional suggestion, then Android-style grouped lists. */
    private fun settingsHome(root: LinearLayout, guardOn: Boolean, allSet: Boolean) {
        val synced = store.familyId != null
        val phones = Sync.phoneCount
        val ok = guardOn && allSet && synced

        // Health: one sentence instead of four chips. Tapping it opens what needs fixing.
        val parts = listOf(
            getString(if (guardOn) R.string.health_guard_on else R.string.health_guard_off),
            when {
                !synced -> getString(R.string.health_not_synced)
                phones > 0 -> getString(R.string.health_synced, phones)
                else -> getString(R.string.health_synced_unknown)
            },
            getString(if (allSet) R.string.health_perms_ok else R.string.health_perms_missing),
        ).joinToString(" · ")
        val fg = if (ok) M3.onSuccessContainer else M3.onErrorContainer
        val health = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = M3.ripple(this@ParentActivity, M3.shape(this@ParentActivity, if (ok) M3.successContainer else M3.errorContainer, 16), 16)
            setPaddingRelative(dp(16), dp(16), dp(16), dp(16))
            if (!ok) setOnClickListener { openPage(if (!allSet || !guardOn) PAGE_PERMISSIONS else PAGE_SYNC) }
        }
        health.addView(M3.icon(this, if (ok) R.drawable.ic_check_circle else R.drawable.ic_error, fg).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(14)
        })
        val healthTexts = Ui.column(this)
        healthTexts.addView(M3.text(this, getString(if (ok) R.string.health_ok else R.string.health_attention), 16f, fg, bold = true))
        healthTexts.addView(M3.text(this, parts, 14f, fg), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })
        health.addView(healthTexts, LinearLayout.LayoutParams(0, WRAP, 1f))
        addInset(root, health, 4)

        // A suggestion, only while the phone's Settings app isn't locked.
        if (!store.protectSettings) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = M3.shape(this@ParentActivity, M3.surface, 16, M3.outlineVariant)
                setPaddingRelative(dp(16), dp(12), dp(8), dp(4))
            }
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(M3.icon(this, R.drawable.ic_lock).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
            })
            val texts = Ui.column(this)
            texts.addView(M3.text(this, getString(R.string.suggest_pin_title), 15f, bold = true))
            texts.addView(M3.text(this, getString(R.string.suggest_pin_body), 14f, M3.onSurfaceVariant))
            line.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
            card.addView(line)
            card.addView(
                M3.button(this, getString(R.string.suggest_pin_action), M3.Style.TEXT) {
                    store.protectSettings = true
                    render()
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.END },
            )
            addInset(root, card, 8)
        }

        root.addView(M3.subheader(this, getString(R.string.group_kids_time)))
        val modes = store.kids().map { store.lockModeFor(it) }.distinct()
        val checkSummary = if (modes.size == 1) getString(lockLabel(modes[0])) else getString(R.string.lock_per_kid)
        root.addView(M3.listItem(this, R.drawable.ic_face, getString(R.string.page_protection), checkSummary) {
            openPage(PAGE_PROTECTION)
        })
        val extraSummary = if (store.extraMethod == Store.EXTRA_METHOD_MINUTES) {
            getString(R.string.extra_minutes_long)
        } else {
            getString(R.string.extra_summary_questions, store.mathSessionsPerDay)
        }
        root.addView(M3.listItem(this, R.drawable.ic_calculate, getString(R.string.row_extra), extraSummary) { openPage(PAGE_EXTRA) })

        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.group_family)))
        val syncSummary = when {
            !synced -> getString(R.string.value_not_connected)
            phones > 0 -> getString(R.string.sync_summary_phones, phones)
            else -> getString(R.string.value_connected)
        }
        root.addView(M3.listItem(this, R.drawable.ic_sync, getString(R.string.section_sync), syncSummary) { openPage(PAGE_SYNC) })

        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.group_security)))
        val lock = M3.switch(this, store.protectSettings) {
            store.protectSettings = it
            render()
        }
        root.addView(M3.listItem(this, R.drawable.ic_lock, getString(R.string.lock_settings_short), getString(R.string.lock_settings_sub), trailing = lock) {
            lock.toggle()
        })
        val finger = M3.switch(this, store.useFingerprint) { store.useFingerprint = it }
        root.addView(M3.listItem(this, null, getString(R.string.use_fingerprint), trailing = finger, inset = true) { finger.toggle() })
        root.addView(M3.listItem(this, null, getString(R.string.change_pin), inset = true) {
            keepOpen = true
            startActivity(Intent(this, PinActivity::class.java).putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_CHANGE))
        })

        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.group_sound_display)))
        val voice = M3.switch(this, store.voiceReminders) { store.voiceReminders = it }
        root.addView(M3.listItem(this, R.drawable.ic_volume, getString(R.string.row_voice), getString(R.string.voice_sub), trailing = voice) {
            voice.toggle()
        })
        root.addView(M3.listItem(this, null, getString(R.string.voice_try_row), inset = true) { Voice.play(this, 5) })
        root.addView(M3.listItem(this, R.drawable.ic_theme, getString(R.string.row_theme), themeLabel(store.theme)) { chooseTheme() })

        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.group_phone)))
        root.addView(M3.listItem(
            this, R.drawable.ic_shield, getString(R.string.section_permissions),
            getString(if (allSet) R.string.value_all_set else R.string.value_needs_setup),
        ) { openPage(PAGE_PERMISSIONS) })
        root.addView(M3.listItem(this, R.drawable.ic_phone, getString(R.string.page_phone)) { openPage(PAGE_PHONE) })
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        root.addView(M3.listItem(this, R.drawable.ic_update, getString(R.string.section_update), getString(R.string.version_label, version)) {
            openPage(PAGE_UPDATE)
        })
    }

    private fun lockLabel(mode: String) = when (mode) {
        Store.LOCK_PICTURE -> R.string.lock_picture
        Store.LOCK_NUMBER -> R.string.lock_number
        Store.LOCK_PARENT -> R.string.lock_parent
        else -> R.string.lock_off
    }

    /** "Is it really you?" after a kid taps their name, set for each kid. Tap a kid to change theirs. */
    private fun protectionPage(root: LinearLayout) {
        root.addView(intro(getString(R.string.protection_hint)))
        for (kid in store.kids()) {
            root.addView(M3.listItem(
                this, null, kid.name, getString(lockLabel(store.lockModeFor(kid))),
                leading = Ui.kidAvatar(this, kid, Ui.kid(kid.color), 40),
            ) { chooseLockMode(kid) })
        }
    }

    private fun chooseLockMode(kid: Kid) {
        val current = LOCK_MODES.indexOf(store.lockModeFor(kid)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.lock_for_kid, kid.name))
            .setSingleChoiceItems(LOCK_MODES.map { getString(lockLabel(it)) }.toTypedArray(), current) { dialog, which ->
                dialog.dismiss()
                store.setKidLockMode(kid.id, LOCK_MODES[which])
                render()
                // A secret animal or number that isn't set yet: open the kid's editor to set it.
                store.kid(kid.id)?.let { updated -> if (store.missingSecret(updated)) editKid(updated) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** What a kid gets when their time runs out, and how many solving rounds a day. */
    private fun extraPage(root: LinearLayout) {
        root.addView(intro(getString(R.string.extra_intro)))
        val questions = store.extraMethod != Store.EXTRA_METHOD_MINUTES
        root.addView(M3.listItem(
            this, null, getString(R.string.extra_questions_title), getString(R.string.extra_questions_sub),
            trailing = M3.radio(this, questions),
        ) {
            store.extraMethod = Store.EXTRA_METHOD_QUESTIONS
            render()
        })
        root.addView(M3.listItem(
            this, null, getString(R.string.extra_minutes_title), getString(R.string.extra_minutes_sub),
            trailing = M3.radio(this, !questions),
        ) {
            store.extraMethod = Store.EXTRA_METHOD_MINUTES
            render()
        })
        if (!questions) return

        M3.addDivider(root)
        root.addView(M3.subheader(this, getString(R.string.row_math_sessions)))
        addInset(root, M3.segmented(this, (1..5).map { it.toString() }, store.mathSessionsPerDay - 1) { i ->
            store.mathSessionsPerDay = i + 1
            render()
        }, 4)
        val maxMinutes = store.mathSessionsPerDay * Store.MATH_SESSION_QUESTIONS * Store.MATH_STEP_MS / 60_000
        addInset(root, M3.note(this, getString(R.string.extra_max_note, maxMinutes)), 16)
    }

    private fun permissionsPage(root: LinearLayout, guardOn: Boolean, usage: Boolean, overlay: Boolean, notif: Boolean, battery: Boolean) {
        root.addView(intro(getString(if (guardOn) R.string.guard_on else R.string.guard_off)))
        permissionItem(root, R.string.perm_usage, R.string.perm_usage_hint, usage) {
            openSystem(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        permissionItem(root, R.string.perm_overlay, R.string.perm_overlay_hint, overlay) {
            openSystem(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        permissionItem(root, R.string.perm_notif, R.string.perm_notif_hint, notif) {
            openSystem(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        permissionItem(root, R.string.perm_battery, R.string.perm_battery_hint, battery) {
            openSystem(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
    }

    /** A permission row: a green check when it's on, otherwise a Turn on button (the row opens it too). */
    private fun permissionItem(root: LinearLayout, title: Int, hint: Int, granted: Boolean, turnOn: () -> Unit) {
        val trailing: View = if (granted) {
            M3.icon(this, R.drawable.ic_check_circle, M3.success)
        } else {
            M3.button(this, getString(R.string.turn_on), M3.Style.TONAL, onClick = turnOn)
        }
        root.addView(M3.listItem(this, null, getString(title), getString(hint), trailing = trailing, onClick = if (granted) null else turnOn))
    }

    private fun phonePage(root: LinearLayout) {
        root.addView(M3.listItem(this, R.drawable.ic_settings, getString(R.string.open_settings)) {
            openSystem(Intent(Settings.ACTION_SETTINGS))
        })
        if (Build.VERSION.SDK_INT >= 33) {
            root.addView(M3.listItem(this, R.drawable.ic_language, getString(R.string.language)) {
                openSystem(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:$packageName")))
            })
        }
    }

    // Update: downloads the newest PlayTime.apk in the browser; tapping it installs over this version.
    private fun updatePage(root: LinearLayout) {
        val version = packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        root.addView(M3.listItem(this, R.drawable.ic_update, getString(R.string.version_label, version)))
        addInset(root, M3.button(this, getString(R.string.update_app), M3.Style.FILLED) {
            openSystem(Intent(Intent.ACTION_VIEW, Uri.parse(UPDATE_URL)))
        }, 8, wrap = true)
        root.addView(intro(getString(R.string.update_hint)).apply { setPaddingRelative(dp(16), dp(12), dp(16), dp(8)) })
    }

    private fun addSyncSection(root: LinearLayout) {
        if (!Sync.isConfigured(this)) {
            root.addView(intro(getString(R.string.sync_not_available)))
            return
        }
        if (!Sync.isInFamily(this)) {
            root.addView(intro(getString(R.string.sync_intro)))
            addInset(root, M3.button(this, getString(R.string.sync_create), M3.Style.FILLED) { createFamily() }, 8, wrap = true)
            addInset(root, M3.button(this, getString(R.string.sync_join), M3.Style.OUTLINED) { joinFamily() }, 8, wrap = true)
            return
        }
        val phones = Sync.phoneCount
        root.addView(M3.listItem(
            this, R.drawable.ic_sync, getString(R.string.section_sync),
            if (phones > 0) getString(R.string.sync_summary_phones, phones) else getString(R.string.value_connected),
        ))
        root.addView(M3.listItem(this, R.drawable.ic_person_add, getString(R.string.sync_add_phone)) {
            toast(R.string.sync_working)
            Sync.newJoinCode(this, { showCode(it) }, { toast(R.string.sync_failed) })
        })
        root.addView(M3.listItem(this, R.drawable.ic_logout, getString(R.string.sync_leave)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.sync_leave_title)
                .setMessage(R.string.sync_leave_message)
                .setPositiveButton(R.string.sync_leave) { _, _ ->
                    Sync.leaveFamily(this)
                    render()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        })
    }

    private fun createFamily() {
        toast(R.string.sync_working)
        Sync.createFamily(this, { code ->
            if (!isFinishing) {
                render()
                showCode(code)
            }
        }, { toast(R.string.sync_failed) })
    }

    private fun showCode(code: String) {
        if (!isFinishing) Ui.showFamilyCode(this, code)
    }

    private fun joinFamily() {
        val input = EditText(this).apply {
            hint = getString(R.string.sync_code_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(Sync.CODE_LENGTH + 2))
            textDirection = View.TEXT_DIRECTION_LTR
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.sync_join)
            .setMessage(R.string.sync_join_message)
            .setView(Ui.column(this, 20).apply { addView(input) })
            .setPositiveButton(R.string.sync_join_button) { _, _ ->
                val code = input.text.toString().replace(" ", "")
                toast(R.string.sync_working)
                Sync.joinFamily(this, code, {
                    toast(R.string.sync_joined)
                    if (!isFinishing) render()
                }, { toast(R.string.sync_bad_code) })
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun pickTime(minutes: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(this, { _, hour, minute ->
            onPicked(hour * 60 + minute)
            render()
        }, minutes / 60, minutes % 60, android.text.format.DateFormat.is24HourFormat(this)).show()
    }

    // ---- Kid photo ----

    private var photoKidId: String? = null

    private fun choosePhoto(kid: Kid) {
        if (kid.photo != null) {
            AlertDialog.Builder(this)
                .setTitle(kid.name)
                .setItems(arrayOf(getString(R.string.photo_change), getString(R.string.photo_remove))) { _, which ->
                    if (which == 0) openPhotoPicker(kid) else {
                        store.setPhoto(kid.id, null)
                        render()
                    }
                }
                .show()
        } else {
            openPhotoPicker(kid)
        }
    }

    private fun openPhotoPicker(kid: Kid) {
        photoKidId = kid.id
        keepOpen = true
        // Android 13+ has a photo picker that needs no permission; older phones use the gallery.
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            Intent(MediaStore.ACTION_PICK_IMAGES)
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        }
        runCatching { startActivityForResult(intent, REQUEST_PHOTO) }.onFailure { keepOpen = false }
    }

    @Deprecated("Activity.onActivityResult is fine for a no-AndroidX app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PHOTO) return
        val kidId = photoKidId ?: return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        val photo = Photos.fromUri(this, uri)
        if (photo == null) {
            toast(R.string.photo_failed)
        } else {
            store.setPhoto(kidId, photo)
        }
    }

    // ---- Kid edit dialog ----

    private fun editKid(kid: Kid?) {
        val name = EditText(this).apply {
            hint = getString(R.string.name_hint)
            setText(kid?.name ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val minutes = EditText(this).apply {
            hint = getString(R.string.minutes_hint)
            setText((kid?.dailyMinutes ?: Store.DEFAULT_MINUTES).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        // Math level for earning time: a 5-year-old and a 7-year-old need different numbers.
        // Easiest first. The ids are the stored level numbers.
        val levels = RadioGroup(this)
        levels.addView(RadioButton(this).apply { id = MathPuzzle.LEVEL_100; text = getString(R.string.math_level_3); textSize = 16f })
        levels.addView(RadioButton(this).apply { id = 1; text = getString(R.string.math_level_1); textSize = 16f })
        levels.addView(RadioButton(this).apply { id = 2; text = getString(R.string.math_level_2); textSize = 16f })
        levels.check((kid?.mathLevel ?: 1).takeIf { it in 1..3 } ?: 1)
        val form = Ui.column(this, 20).apply {
            addView(name)
            addView(minutes)
            addView(Ui.text(this@ParentActivity, getString(R.string.row_math_level), 16f, bold = true).apply {
                setPadding(0, dp(12), 0, 0)
            })
            addView(levels)
        }
        val mode = kid?.let { store.lockModeFor(it) } ?: store.kidLockMode
        var picture = kid?.secretPicture
        val number = EditText(this).apply {
            hint = getString(if (kid?.secretNumber != null) R.string.secret_number_keep else R.string.secret_number_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(Store.KID_NUMBER_LENGTH))
        }
        if (mode == Store.LOCK_PICTURE) {
            form.add(Ui.text(this, getString(R.string.secret_picture_label), 16f, bold = true), topMarginDp = 12)
            val grid = GridLayout(this).apply { columnCount = 6 }
            val cells = mutableListOf<TextView>()
            fun paint() = cells.forEach {
                it.background = Ui.rounded(Ui.fill(if (it.text == picture) Ui.ACCENT else Ui.TRACK), 12, this)
            }
            for (animal in Store.SECRET_PICTURES) {
                val cell = Ui.text(this, animal, 26f, center = true).apply {
                    Ui.pressable(this@ParentActivity, this)
                    setOnClickListener {
                        picture = animal
                        paint()
                        Ui.bounce(this)
                    }
                }
                cells += cell
                grid.addView(cell, GridLayout.LayoutParams().apply {
                    width = dp(44)
                    height = dp(44)
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            paint()
            form.add(grid, topMarginDp = 6, fill = false)
        }
        if (mode == Store.LOCK_NUMBER) form.add(number, topMarginDp = 12)
        AlertDialog.Builder(this)
            .setTitle(if (kid == null) getString(R.string.add_child_title) else getString(R.string.edit_title, kid.name))
            .setView(form)
            .setPositiveButton(R.string.save) { _, _ ->
                val n = name.text.toString().trim()
                val m = minutes.text.toString().toIntOrNull()?.coerceIn(0, 24 * 60)
                if (n.isNotEmpty() && m != null) {
                    val level = levels.checkedRadioButtonId.takeIf { it in 1..3 } ?: 1
                    val id = if (kid == null) store.addKid(n, m, level) else kid.id.also { store.updateKid(it, n, m, level) }
                    if (mode == Store.LOCK_PICTURE && picture != kid?.secretPicture) store.setSecretPicture(id, picture)
                    val code = number.text.toString()
                    if (mode == Store.LOCK_NUMBER && code.length == Store.KID_NUMBER_LENGTH) store.setSecretNumber(id, code)
                }
                render()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmRemove(kid: Kid) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.remove_title, kid.name))
            .setPositiveButton(R.string.remove) { _, _ ->
                store.removeKid(kid.id)
                render()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- Choosing apps ----

    private fun chooseGames() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .filter { it != packageName }
            .distinct()
            .map { it to label(it) }
        val detected = store.detectedGames(refresh = true)
        val before = store.games()
        // Games first, then everything else; within each, recently used first, then A–Z.
        val sorted = store.sortByRecentUse(apps, { it.first }, { it.second }).sortedBy { it.first !in detected }
        val checked = sorted.map { it.first in before }.toBooleanArray()
        val names = sorted.map { (if (it.first in detected) "🤖 " else "") + it.second }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.which_apps))
            .setMultiChoiceItems(names, checked) { _, i, isChecked -> checked[i] = isChecked }
            .setPositiveButton(R.string.save) { _, _ ->
                sorted.forEachIndexed { i, (pkg, _) ->
                    if (checked[i] != (pkg in before)) store.setGameChoice(pkg, checked[i])
                }
                render()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** One game in the allowed grid: its icon with the name under it. [onLongPress] removes it. */
    private fun gameTile(icon: View, name: String, color: Int, onLongPress: (() -> Unit)?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(2), dp(6), dp(2), dp(6))
        background = M3.ripple(this@ParentActivity, null, 12)
        addView(icon)
        addView(M3.text(this@ParentActivity, name, 12f, color).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            maxLines = 2
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        if (onLongPress != null) setOnLongClickListener { onLongPress(); true }
    }

    private fun addTileIcon() = FrameLayout(this).apply {
        background = M3.shape(this@ParentActivity, Color.TRANSPARENT, 14, M3.outline)
        addView(M3.icon(this@ParentActivity, R.drawable.ic_add, M3.primary), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
    }

    /**
     * Full-screen picker: every game with an "Allowed" or "Blocked" tag, allowed first, with a search box.
     * Tapping a game flips it right away; the list stays as it is so the search isn't lost.
     */
    private fun gamesPickerPage(root: LinearLayout) {
        val allowed = store.allowedGames()
        val games = store.sortByRecentUse(store.games().map { it to label(it) }, { it.first }, { it.second })
            .sortedBy { it.first !in allowed }
        val search = EditText(this).apply {
            hint = getString(R.string.search_game)
            setSingleLine()
            background = M3.shape(this@ParentActivity, M3.surfaceContainerHighest, 26)
            setPaddingRelative(dp(20), 0, dp(20), 0)
            setTextColor(M3.onSurface)
            setHintTextColor(M3.onSurfaceVariant)
        }
        root.addView(search, LinearLayout.LayoutParams(MATCH, dp(52)).apply { setMargins(dp(16), dp(4), dp(16), dp(8)) })
        if (games.isEmpty()) root.addView(intro(getString(R.string.no_games_timed)))
        val rows = mutableListOf<Pair<String, View>>()
        for ((pkg, name) in games) {
            val tag = FrameLayout(this)
            fun showTag() {
                tag.removeAllViews()
                val on = pkg in store.allowedGames()
                tag.addView(if (on) M3.chip(this, getString(R.string.tag_allowed), M3.successContainer, M3.onSuccessContainer)
                    else M3.chip(this, getString(R.string.tag_blocked), M3.errorContainer, M3.onErrorContainer))
            }
            showTag()
            val row = M3.listItem(this, null, name, trailing = tag, leading = appIcon(pkg)) {
                val now = store.allowedGames()
                store.setAllowedGames(if (pkg in now) now - pkg else now + pkg)
                showTag()
            }
            rows += name.lowercase() to row
            root.addView(row)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                for ((name, row) in rows) row.visibility = if (q.isEmpty() || q in name) View.VISIBLE else View.GONE
            }
        })
    }

    private fun chooseMyApps() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName }
            .filter { it != packageName }
            .distinct()
            .map { it to label(it) }
        val sorted = store.sortByRecentUse(apps, { it.first }, { it.second })
        val selected = store.myApps().toMutableSet()
        val checked = sorted.map { it.first in selected }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.my_apps_choose)
            .setMultiChoiceItems(sorted.map { it.second }.toTypedArray(), checked) { _, i, isChecked ->
                if (isChecked) selected += sorted[i].first else selected -= sorted[i].first
            }
            .setPositiveButton(R.string.save) { _, _ ->
                store.setMyApps(selected)
                render()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun label(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg.substringAfterLast('.')) // Not installed on this phone: short package name.

    /** Opens a system screen; the Settings lock is lifted for 5 minutes so the parent isn't blocked. */
    private fun openSystem(intent: Intent) {
        keepOpen = true
        store.unlockSettings()
        startActivity(intent)
    }

    private fun themeLabel(theme: String) = getString(
        when (theme) {
            Ui.THEME_LIGHT -> R.string.theme_light
            Ui.THEME_DARK -> R.string.theme_dark
            else -> R.string.theme_system
        }
    )

    /** Follow phone / Light / Dark. Redraws this screen in the new colors right away. */
    private fun chooseTheme() {
        AlertDialog.Builder(this)
            .setSingleChoiceItems(THEMES.map { themeLabel(it) }.toTypedArray(), THEMES.indexOf(store.theme)) { dialog, which ->
                dialog.dismiss()
                if (THEMES[which] == store.theme) return@setSingleChoiceItems
                store.theme = THEMES[which]
                keepOpen = true
                recreate()
            }
            .show()
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val TAB_KIDS = "kids"
        private const val TAB_GAMES = "games"
        private const val TAB_SETTINGS = "settings"
        private const val TAB_STATS = "stats"
        private const val STATE_TAB = "tab"
        private const val STATE_PAGE = "settings_page"
        private const val PAGE_PERMISSIONS = "permissions"
        private const val PAGE_SYNC = "sync"
        private const val PAGE_PHONE = "phone"
        private const val PAGE_UPDATE = "update"
        private const val PAGE_EXTRA = "extra"
        private const val PAGE_PROTECTION = "protection"
        private val LOCK_MODES = listOf(Store.LOCK_OFF, Store.LOCK_PICTURE, Store.LOCK_NUMBER, Store.LOCK_PARENT)
        private val PAGES = setOf(PAGE_PERMISSIONS, PAGE_SYNC, PAGE_PHONE, PAGE_UPDATE, PAGE_EXTRA, PAGE_PROTECTION)
        private const val MENU_EDIT = 1
        private const val MENU_RESET = 2
        private const val MENU_REMOVE = 3
        /** Each − or + on a kid's card. */
        private const val STEP_MINUTES = 5
        private val THEMES = listOf(Ui.THEME_SYSTEM, Ui.THEME_LIGHT, Ui.THEME_DARK)
        private const val REQUEST_PHOTO = 7

        /** The newest APK, published by CI to the public releases-only repository. */
        private const val UPDATE_URL =
            "https://github.com/mckogan2/play-time-releases/releases/latest/download/PlayTime.apk"
    }
}
