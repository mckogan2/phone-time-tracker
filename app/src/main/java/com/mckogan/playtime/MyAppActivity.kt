package com.mckogan.playtime

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.mckogan.playtime.Ui.add
import com.mckogan.playtime.Ui.dp

/**
 * Friction for the parent's own apps (e.g. Instagram), on top of the app when it opens:
 *  - first open: "Who's using it?" → Parent (fingerprint/PIN) → 1–30 minutes;
 *  - when that time is up: "Want more?" → Yes → a 30-second wait you can't skip → choose again.
 * "Close" always goes back to the home screen. No hard limits.
 */
class MyAppActivity : Activity() {

    private lateinit var store: Store
    private lateinit var pkg: String
    private lateinit var appName: String
    private val handler = Handler(Looper.getMainLooper())
    private var waitingForParent = false
    private var step = Step.NONE
    private var animator: ValueAnimator? = null
    /** The fact on screen. It stays when the minutes appear, so it can be read to the end. */
    private var shownFact: Facts.Fact? = null

    private enum class Step { NONE, WHO, CHOOSE, MORE, COUNTDOWN }

    override fun onCreate(savedInstanceState: Bundle?) {
        Ui.applyTheme(this)
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars on every Android version; the bars get our colors.
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        store = Store(this)
        pkg = intent.getStringExtra(EXTRA_APP) ?: return finish()
        appName = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        when {
            !intent.getBooleanExtra(EXTRA_MORE, false) -> askWho()
            // Already said "yes" and started the wait earlier: carry on with it.
            store.myAppWaitStart(pkg) > 0 -> countdown()
            else -> askMore()
        }
        // Get a fact ready in case the 30-second wait comes.
        Facts.refill(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val newPkg = intent.getStringExtra(EXTRA_APP) ?: return
        // Repeat request for the app already on screen (the guard can lag): keep the current step.
        if (newPkg == pkg && step != Step.NONE) return
        setIntent(intent)
        stopCountdown()
        shownFact = null
        pkg = newPkg
        appName = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        when {
            !intent.getBooleanExtra(EXTRA_MORE, false) -> askWho()
            // Already said "yes" and started the wait earlier: carry on with it.
            store.myAppWaitStart(pkg) > 0 -> countdown()
            else -> askMore()
        }
    }

    override fun onResume() {
        super.onResume()
        visibleFor = pkg
        resumed = true
        visibleAt = SystemClock.elapsedRealtime()
        GuardService.instance?.hideCover()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        visibleAt = SystemClock.elapsedRealtime()
    }

    override fun onStop() {
        super.onStop()
        // Walking away mid-countdown stops the ring; the wait itself keeps counting by the clock.
        if (!waitingForParent) {
            stopCountdown()
            if (!isFinishing) finish()
        }
    }

    @Deprecated("Activity.onBackPressed is fine for a no-AndroidX app")
    override fun onBackPressed() = close()

    @Deprecated("Activity.onActivityResult is fine for a no-AndroidX app")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PARENT) return
        waitingForParent = false
        if (resultCode == RESULT_OK) chooseTime()
    }

    /** The app's icon and name at the top, then [build]'s content; same look as the rest of the app. */
    private fun screen(newStep: Step, build: LinearLayout.() -> Unit) {
        step = newStep
        M3.styleWindow(this)
        val root = Ui.column(this, 24).apply { gravity = Gravity.CENTER_HORIZONTAL }
        runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()?.let { icon ->
            root.add(ImageView(this).apply {
                setImageDrawable(icon)
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
            }, topMarginDp = 32, fill = false)
        }
        root.add(centered(appName, 24f), topMarginDp = 16)
        root.build()
        // Scrolls on small screens (longer facts).
        val scroll = ScrollView(this).apply {
            setBackgroundColor(M3.surface)
            isFillViewport = true
            clipToPadding = false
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

    private fun centered(value: String, sizeSp: Float, color: Int = M3.onSurface, bold: Boolean = false) =
        M3.text(this, value, sizeSp, color, bold = bold).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }

    /** The question under the app's name. */
    private fun LinearLayout.question(text: String) = add(centered(text, 18f, M3.onSurfaceVariant), topMarginDp = 8)

    /** A full-width 56dp button. */
    private fun LinearLayout.action(label: String, style: M3.Style, iconRes: Int? = null, topDp: Int = 12, onClick: () -> Unit) =
        add(M3.button(this@MyAppActivity, label, style, iconRes, 18f, 56, onClick), topMarginDp = topDp)

    /**
     * First open. Only on the parent's list: straight to the parent check (fingerprint/PIN), then minutes.
     * Also a kids' game: "Parent or kid?" first; a kid goes to the kids' names and plays on their time.
     */
    private fun askWho() {
        val shared = pkg in store.games()
        screen(Step.WHO) {
            question(getString(R.string.myapp_who))
            action(getString(R.string.myapp_parent), M3.Style.FILLED, R.drawable.ic_lock, topDp = 32) { checkParent() }
            if (shared) action(getString(R.string.myapp_kid), M3.Style.TONAL, R.drawable.ic_kids) { kidPlays() }
            action(getString(R.string.myapp_close), M3.Style.TEXT) { close() }
        }
        // The parent's own app: no question, the check pops up by itself (the screen stays as a fallback).
        if (!shared) checkParent()
    }

    private fun checkParent() {
        if (waitingForParent) return
        waitingForParent = true
        startActivityForResult(
            Intent(this, PinActivity::class.java).putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_VERIFY),
            REQUEST_PARENT,
        )
    }

    /** A kid wants this app as a game: the kids' names, then it opens on that kid's time. */
    private fun kidPlays() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_REASON, MainActivity.REASON_WHO)
                .putExtra(MainActivity.EXTRA_GAME, pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        )
        finish()
    }

    private fun chooseTime(): Unit = screen(Step.CHOOSE) {
        question(getString(R.string.myapp_how_long))
        // Two rows of three: 1 3 5 / 10 15 30 minutes.
        for ((r, minutesRow) in TIME_OPTIONS.chunked(3).withIndex()) {
            val row = Ui.row(this@MyAppActivity)
            for ((i, minutes) in minutesRow.withIndex()) {
                row.addView(
                    M3.button(this@MyAppActivity, getString(R.string.minutes_short, minutes), M3.Style.TONAL, null, 20f, 64) { start(minutes) }
                        .apply { setPaddingRelative(dp(8), 0, dp(8), 0) },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i > 0) marginStart = dp(10)
                    },
                )
            }
            add(row, topMarginDp = if (r == 0) 32 else 10)
        }
        action(getString(R.string.myapp_close), M3.Style.TEXT, topDp = 16) { close() }
        factCard { chooseTime() }
    }

    /** Time's up: more costs a 30-second pause. */
    private fun askMore() = screen(Step.MORE) {
        question(getString(R.string.myapp_time_up))
        // Closing is the easy, filled choice; more is quieter and costs the wait.
        action(getString(R.string.myapp_close), M3.Style.FILLED, topDp = 32) { close() }
        action(getString(R.string.myapp_more), M3.Style.OUTLINED, R.drawable.ic_schedule) { countdown() }
    }

    /** 30 seconds you can't skip: a ring fills up while the seconds count down. */
    private fun countdown() {
        stopCountdown()
        // One wait between two sessions: it started the first time "yes" was tapped, and counts by the
        // clock even while away (reading the Wikipedia article, say). Done already → straight to minutes.
        val now = System.currentTimeMillis()
        val started = store.myAppWaitStart(pkg).takeIf { it in 1..now } ?: now.also {
            store.setMyAppWaitStart(pkg, it)
            store.recordMoreAsked()
        }
        val waitMs = COUNTDOWN_S * 1000L
        val elapsed = now - started
        if (elapsed >= waitMs) {
            chooseTime()
            return
        }
        val startFraction = elapsed.toFloat() / waitMs
        screen(Step.COUNTDOWN) {
            question(getString(R.string.myapp_breathe))
            val ringSize = dp(180)
            val ring = RingView(this@MyAppActivity)
            val number = centered(COUNTDOWN_S.toString(), 56f, M3.primary)
            val box = FrameLayout(this@MyAppActivity).apply {
                addView(ring, FrameLayout.LayoutParams(ringSize, ringSize))
                addView(number, FrameLayout.LayoutParams(ringSize, ringSize).apply { gravity = Gravity.CENTER })
            }
            addView(box, LinearLayout.LayoutParams(ringSize, ringSize).apply {
                topMargin = dp(24)
                gravity = Gravity.CENTER_HORIZONTAL
            })
            // Something worth reading while waiting (if one is ready).
            if (shownFact == null) shownFact = Facts.next(this@MyAppActivity)
            // No fact ready: say which step failed, so it can be fixed.
            if (shownFact == null) {
                Facts.problem(this@MyAppActivity)?.let {
                    add(centered(getString(R.string.fact_problem, it), 12f, M3.onSurfaceVariant), topMarginDp = 24)
                }
            }
            factCard { countdown() }
            action(getString(R.string.myapp_close), M3.Style.FILLED, topDp = 24) { close() }

            ring.progress = startFraction
            number.text = (COUNTDOWN_S - (startFraction * COUNTDOWN_S).toInt()).coerceAtLeast(1).toString()
            animator = ValueAnimator.ofFloat(startFraction, 1f).apply {
                duration = waitMs - elapsed
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    ring.progress = f
                    number.text = (COUNTDOWN_S - (f * COUNTDOWN_S).toInt()).coerceAtLeast(1).toString()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled && !isFinishing) chooseTime()
                    }
                })
                start()
            }
        }
    }

    /**
     * The fact in a card: its emoji and text, a link to the article, and Another fact to swap it
     * for the next prepared one. [redraw] draws the current screen again with the new fact.
     */
    private fun LinearLayout.factCard(redraw: () -> Unit) {
        val fact = shownFact ?: return
        val card = M3.card(this@MyAppActivity)
        if (fact.emoji.isNotEmpty()) card.add(M3.text(this@MyAppActivity, fact.emoji, 28f))
        card.add(M3.text(this@MyAppActivity, fact.text, 17f).apply { setLineSpacing(0f, 1.15f) }, topMarginDp = 6)
        val actions = Ui.row(this@MyAppActivity)
        if (fact.title.isNotEmpty()) {
            // Tap to read the whole article (this also leaves the wait, like Close).
            actions.addView(
                M3.button(this@MyAppActivity, getString(R.string.fact_source, fact.title), M3.Style.TEXT) { openArticle(fact) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        } else {
            actions.addView(View(this@MyAppActivity), LinearLayout.LayoutParams(0, 1, 1f))
        }
        actions.addView(M3.button(this@MyAppActivity, getString(R.string.fact_next), M3.Style.TONAL) {
            val next = Facts.next(this@MyAppActivity)
            if (next == null) {
                android.widget.Toast.makeText(this@MyAppActivity, R.string.fact_none, android.widget.Toast.LENGTH_SHORT).show()
            } else {
                shownFact = next
                redraw()
            }
        })
        card.add(actions, topMarginDp = 8)
        add(card, topMarginDp = 24)
    }

    private fun openArticle(fact: Facts.Fact) {
        val url = fact.url.ifEmpty {
            val lang = if (resources.configuration.locales[0].language in setOf("iw", "he")) "he" else "en"
            "https://$lang.m.wikipedia.org/wiki/" + Uri.encode(fact.title.replace(' ', '_'))
        }
        store.endMyApp(pkg)
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        finish()
    }

    private fun stopCountdown() {
        animator?.cancel()
        animator = null
    }

    /** A light ring with an arc in the primary color that grows clockwise as [progress] goes 0 → 1. */
    private class RingView(context: Context) : View(context) {
        var progress = 0f
            set(value) {
                field = value
                invalidate()
            }
        private val stroke = 14 * context.resources.displayMetrics.density
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = M3.surfaceContainerHighest
        }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = M3.primary
        }
        private val bounds = RectF()

        override fun onDraw(canvas: Canvas) {
            val half = stroke / 2
            bounds.set(half, half, width - half, height - half)
            canvas.drawOval(bounds, track)
            canvas.drawArc(bounds, -90f, 360f * progress, false, arc)
        }
    }

    private fun start(minutes: Int) {
        store.startMyApp(pkg, minutes)
        store.recordMyApp(pkg, minutes)
        packageManager.getLaunchIntentForPackage(pkg)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    private fun close() {
        shownFact = null
        store.endMyApp(pkg)
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onDestroy() {
        stopCountdown()
        handler.removeCallbacksAndMessages(null)
        if (visibleFor == pkg && !resumed) visibleFor = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var visibleFor: String? = null
        @Volatile private var resumed = false
        @Volatile private var visibleAt = 0L

        /**
         * True while this screen is up for [pkg] (or was a moment ago). Android reports the
         * front app with a delay, so the guard must not open this screen again on top of itself.
         */
        fun isShowing(pkg: String): Boolean =
            visibleFor == pkg && (resumed || SystemClock.elapsedRealtime() - visibleAt < LAG_GRACE_MS)

        private const val LAG_GRACE_MS = 5_000L

        const val EXTRA_APP = "app"
        const val EXTRA_MORE = "more"
        private const val REQUEST_PARENT = 1
        private const val COUNTDOWN_S = 30
        private val TIME_OPTIONS = listOf(1, 3, 5, 10, 15, 30)
    }
}
