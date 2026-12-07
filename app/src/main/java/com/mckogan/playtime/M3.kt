package com.mckogan.playtime

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import com.mckogan.playtime.Ui.dp

/**
 * Material 3 parts for the parent screens, drawn in code (the app has no design library): color roles
 * built from the app's orange (light and dark), top bar, bottom navigation, cards, list items, switches,
 * radio buttons, segmented buttons, buttons, chips, a progress bar and a bottom sheet.
 * The kids' screens keep their own playful look (see [Ui]).
 */
object M3 {
    private fun pick(light: Long, dark: Long) = (if (Ui.dark) dark else light).toInt()

    val primary get() = pick(0xFF9A4524, 0xFFFFB59B)
    val onPrimary get() = pick(0xFFFFFFFF, 0xFF5D1900)
    val primaryContainer get() = pick(0xFFFFDBCF, 0xFF7B2E10)
    val onPrimaryContainer get() = pick(0xFF3A0A00, 0xFFFFDBCF)
    val secondaryContainer get() = pick(0xFFF6DED5, 0xFF5D4036)
    val onSecondaryContainer get() = pick(0xFF2C160E, 0xFFFFDBCF)
    val surface get() = pick(0xFFFFF8F6, 0xFF1A110E)
    val surfaceContainerLow get() = pick(0xFFFFF1EC, 0xFF231A16)
    val surfaceContainer get() = pick(0xFFFCEAE4, 0xFF271E1A)
    val surfaceContainerHighest get() = pick(0xFFF1DED8, 0xFF3D322E)
    val onSurface get() = pick(0xFF231A16, 0xFFF1DFD9)
    val onSurfaceVariant get() = pick(0xFF53433E, 0xFFD8C2BB)
    val outline get() = pick(0xFF85736D, 0xFFA08D86)
    val outlineVariant get() = pick(0xFFD8C2BB, 0xFF53433E)
    val error get() = pick(0xFFBA1A1A, 0xFFFFB4AB)
    val errorContainer get() = pick(0xFFFFDAD6, 0xFF93000A)
    val onErrorContainer get() = pick(0xFF410002, 0xFFFFDAD6)
    val success get() = pick(0xFF1E6B35, 0xFF8DD89A)
    val successContainer get() = pick(0xFFB6F2BF, 0xFF00531F)
    val onSuccessContainer get() = pick(0xFF00210B, 0xFFA9F4B4)

    private val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    fun shape(context: Context, color: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = context.dp(radiusDp).toFloat()
        if (stroke != null) setStroke(context.dp(1), stroke)
    }

    private fun oval(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    /** [content] (or nothing) with the standard press ripple. */
    fun ripple(context: Context, content: Drawable?, radiusDp: Int = 0): RippleDrawable {
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = context.dp(radiusDp).toFloat()
        }
        return RippleDrawable(ColorStateList.valueOf(withAlpha(onSurface, 0x1F)), content, mask)
    }

    fun text(context: Context, value: CharSequence, sizeSp: Float, color: Int = onSurface, medium: Boolean = false, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            typeface = when {
                bold -> Typeface.DEFAULT_BOLD
                medium -> MEDIUM
                else -> Typeface.DEFAULT
            }
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }

    fun icon(context: Context, res: Int, color: Int = onSurfaceVariant, sizeDp: Int = 24) = ImageView(context).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(context.dp(sizeDp), context.dp(sizeDp))
    }

    fun iconButton(context: Context, res: Int, description: String, color: Int = onSurfaceVariant, onClick: (View) -> Unit) =
        ImageView(context).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(color)
            val p = context.dp(12)
            setPadding(p, p, p, p)
            background = RippleDrawable(ColorStateList.valueOf(withAlpha(onSurface, 0x1F)), null, null)
            contentDescription = description
            setOnClickListener { onClick(this) }
            layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
        }

    /** Small top app bar: navigation icon (close or back) and the title. */
    fun topBar(context: Context, title: String, navIcon: Int, navDescription: String, onNav: () -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(64)
            setPaddingRelative(context.dp(4), 0, context.dp(16), 0)
            addView(iconButton(context, navIcon, navDescription, onSurface) { onNav() })
            addView(
                text(context, title, 22f).apply {
                    setPaddingRelative(context.dp(4), 0, 0, 0)
                    maxLines = 1
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

    class NavItem(val id: String, val icon: Int, val label: String)

    /** Bottom navigation bar: icon in a pill indicator when selected, label underneath. */
    fun navBar(context: Context, items: List<NavItem>, selected: String?, onSelect: (String) -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(surfaceContainer)
            for (item in items) {
                val on = item.id == selected
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, context.dp(12), 0, context.dp(16))
                    setOnClickListener { onSelect(item.id) }
                }
                val indicator = FrameLayout(context).apply { if (on) background = shape(context, secondaryContainer, 16) }
                indicator.addView(
                    icon(context, item.icon, if (on) onSecondaryContainer else onSurfaceVariant),
                    FrameLayout.LayoutParams(context.dp(24), context.dp(24), Gravity.CENTER),
                )
                cell.addView(indicator, LinearLayout.LayoutParams(context.dp(64), context.dp(32)))
                cell.addView(
                    text(context, item.label, 12f, if (on) onSurface else onSurfaceVariant, medium = !on, bold = on).apply {
                        gravity = Gravity.CENTER
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = context.dp(4)
                    },
                )
                addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }

    /** Filled card. */
    fun card(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(context, surfaceContainer, 16)
        val p = context.dp(16)
        setPadding(p, p, p, p)
    }

    /** Section heading in the primary color, with an optional text button at the end. */
    fun subheader(context: Context, title: String, action: String? = null, onAction: (() -> Unit)? = null) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(context.dp(16), context.dp(16), context.dp(if (action != null) 4 else 16), context.dp(4))
            addView(text(context, title, 14f, primary, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (action != null && onAction != null) addView(button(context, action, Style.TEXT, onClick = onAction))
        }

    /**
     * One list row: a leading icon (or [leading] view, or an empty [inset] to line up with icon rows),
     * the headline and optional supporting line, and an optional [trailing] control or value.
     */
    fun listItem(
        context: Context,
        iconRes: Int?,
        headline: String,
        supporting: String? = null,
        trailing: View? = null,
        leading: View? = null,
        inset: Boolean = false,
        onClick: (() -> Unit)? = null,
    ) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(if (supporting != null) 72 else 56)
        setPaddingRelative(context.dp(16), context.dp(8), context.dp(if (trailing != null) 16 else 24), context.dp(8))
        val lead: View? = leading ?: iconRes?.let { icon(context, it) }
        if (lead != null) {
            val lp = (lead.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = context.dp(16)
            addView(lead, lp)
        } else if (inset) {
            addView(View(context), LinearLayout.LayoutParams(context.dp(40), 1))
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(context, headline, 16f))
        if (supporting != null) {
            texts.addView(
                text(context, supporting, 14f, onSurfaceVariant),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(2)
                },
            )
        }
        addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (trailing != null) {
            val lp = (trailing.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.marginStart = context.dp(16)
            addView(trailing, lp)
        }
        if (onClick != null) {
            background = ripple(context, null)
            setOnClickListener { onClick() }
        }
    }

    fun addDivider(parent: LinearLayout) {
        val context = parent.context
        parent.addView(
            View(context).apply { setBackgroundColor(outlineVariant) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1)).apply {
                topMargin = context.dp(8)
                bottomMargin = context.dp(8)
            },
        )
    }

    fun switch(context: Context, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(context).apply {
        isChecked = checked
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(onPrimary, outline))
        trackTintList = ColorStateList(states, intArrayOf(primary, surfaceContainerHighest))
        trackTintMode = PorterDuff.Mode.SRC
        setOnCheckedChangeListener { _, on -> onChange(on) }
    }

    /** A radio button that only shows the state; the whole row is what gets tapped. */
    fun radio(context: Context, selected: Boolean) = RadioButton(context).apply {
        isChecked = selected
        isClickable = false
        isFocusable = false
        buttonTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(primary, onSurfaceVariant),
        )
    }

    /** Segmented buttons: 2 to 5 choices side by side, the selected one filled with a check. */
    fun segmented(context: Context, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(context, Color.TRANSPARENT, 20, outline)
            clipToOutline = true
            val p = context.dp(1)
            setPadding(p, p, p, p)
            labels.forEachIndexed { i, label ->
                if (i > 0) {
                    addView(
                        View(context).apply { setBackgroundColor(outline) },
                        LinearLayout.LayoutParams(context.dp(1), LinearLayout.LayoutParams.MATCH_PARENT),
                    )
                }
                val on = i == selected
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    if (on) setBackgroundColor(secondaryContainer)
                    setOnClickListener { onSelect(i) }
                }
                if (on) {
                    cell.addView(icon(context, R.drawable.ic_check, onSecondaryContainer, 18).apply {
                        (layoutParams as LinearLayout.LayoutParams).marginEnd = context.dp(6)
                    })
                }
                cell.addView(text(context, label, 14f, if (on) onSecondaryContainer else onSurface, bold = true))
                addView(cell, LinearLayout.LayoutParams(0, context.dp(40), 1f))
            }
        }

    enum class Style { FILLED, TONAL, TEXT, OUTLINED }

    fun button(context: Context, label: String, style: Style, iconRes: Int? = null, onClick: () -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = context.dp(40)
            val (bg, fg) = when (style) {
                Style.FILLED -> primary to onPrimary
                Style.TONAL -> secondaryContainer to onSecondaryContainer
                Style.TEXT, Style.OUTLINED -> Color.TRANSPARENT to primary
            }
            val side = context.dp(if (style == Style.TEXT) 12 else 24)
            setPaddingRelative(if (iconRes != null && style != Style.TEXT) context.dp(16) else side, 0, side, 0)
            background = ripple(context, shape(context, bg, 20, if (style == Style.OUTLINED) outline else null), 20)
            if (iconRes != null) {
                addView(icon(context, iconRes, fg, 18).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = context.dp(8)
                })
            }
            addView(text(context, label, 14f, fg, bold = true))
            setOnClickListener { onClick() }
        }

    fun extendedFab(context: Context, iconRes: Int, label: String, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(56)
        setPaddingRelative(context.dp(16), 0, context.dp(20), 0)
        background = ripple(context, shape(context, primaryContainer, 16), 16)
        elevation = context.dp(6).toFloat()
        addView(icon(context, iconRes, onPrimaryContainer).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = context.dp(12)
        })
        addView(text(context, label, 15f, onPrimaryContainer, bold = true))
        setOnClickListener { onClick() }
    }

    fun chip(context: Context, label: String, bg: Int, fg: Int, dot: Int? = null, stroke: Int? = null) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(if (stroke != null) 32 else 24)
            setPaddingRelative(context.dp(8), 0, context.dp(10), 0)
            background = shape(context, bg, 8, stroke)
            if (dot != null) {
                addView(View(context).apply { background = oval(dot) }, LinearLayout.LayoutParams(context.dp(8), context.dp(8)).apply {
                    marginEnd = context.dp(6)
                })
            }
            addView(text(context, label, 12f, fg, bold = true))
        }

    /** Linear progress bar, [fraction] 0..1 filled from the start side. Give it a height of 6dp. */
    fun progress(context: Context, fraction: Float) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = shape(context, surfaceContainerHighest, 3)
        clipToOutline = true
        val f = fraction.coerceIn(0f, 1f)
        addView(View(context).apply { background = shape(context, primary, 3) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, f))
        addView(View(context), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - f))
    }

    /** A quiet information box with an info icon. */
    fun note(context: Context, message: String) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = shape(context, surfaceContainer, 12)
        setPaddingRelative(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        addView(icon(context, R.drawable.ic_info).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = context.dp(12)
        })
        addView(text(context, message, 14f, onSurfaceVariant), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    /** Modal bottom sheet with a drag handle. [build] fills the sheet below the handle (child 0). */
    fun bottomSheet(activity: Activity, build: (sheet: LinearLayout, dialog: Dialog) -> Unit): Dialog {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = activity.dp(28).toFloat()
        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(surfaceContainerLow)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(0, 0, 0, activity.dp(24))
        }
        sheet.addView(
            View(activity).apply { background = shape(activity, withAlpha(onSurfaceVariant, 0x66), 2) },
            LinearLayout.LayoutParams(activity.dp(32), activity.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = activity.dp(16)
                bottomMargin = activity.dp(8)
            },
        )
        build(sheet, dialog)
        dialog.setContentView(sheet)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.32f)
            decorView.setPadding(0, 0, 0, 0)
        }
        dialog.show()
        return dialog
    }

    /** Status and navigation bar colors and icon contrast for these screens. */
    @Suppress("DEPRECATION")
    fun styleWindow(activity: Activity) {
        val window = activity.window
        window.statusBarColor = surface
        window.navigationBarColor = surfaceContainer
        val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val flags = window.decorView.systemUiVisibility
        window.decorView.systemUiVisibility = if (Ui.dark) flags and light.inv() else flags or light
    }

    @Suppress("DEPRECATION")
    fun topInset(insets: WindowInsets) = insets.systemWindowInsetTop

    @Suppress("DEPRECATION")
    fun bottomInset(insets: WindowInsets) = insets.systemWindowInsetBottom
}
