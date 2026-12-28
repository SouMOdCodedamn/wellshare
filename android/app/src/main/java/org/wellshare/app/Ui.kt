package org.wellshare.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * The app's look: WellShare's design tokens, one typeface (Inter), quiet cards with fine borders.
 * Small view helpers, so the app needs no layout XML and no extra libraries.
 */
class Ui(private val ctx: Context) {
    companion object {
        fun isDark(c: Context): Boolean = when (Prefs(c).appearance) {
            "dark" -> true
            "device" -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        fun theme(c: Context): Int = if (isDark(c)) R.style.AppThemeDark else R.style.AppTheme
    }

    val dark = isDark(ctx)
    private fun pick(light: Long, night: Long): Int = (if (dark) night else light).toInt()

    // Same colours as the mentor website: green = act and healthy, blue = phone use, amber and red = attention.
    val bg = pick(0xFFF6F8FB, 0xFF0B1220)
    val surface = pick(0xFFFFFFFF, 0xFF111B2C)
    val raised = pick(0xFFF1F4F9, 0xFF172438)
    val track = pick(0xFFE9EDF4, 0xFF1C2A40)
    val line = pick(0xFFE5EAF1, 0xFF26364B)
    val line2 = pick(0xFFD3DBE6, 0xFF34465F)
    val ink = pick(0xFF172337, 0xFFF1F5F9)
    val muted = pick(0xFF68778B, 0xFF94A3B8)
    val accent = pick(0xFF137A5D, 0xFF38B98B)
    val onAccent = pick(0xFFFFFFFF, 0xFF04150F)
    val accentWash = pick(0xFFE7F4EF, 0xFF16302F)
    val blue = pick(0xFF4F6BD6, 0xFF7C9CFF)
    val barSoft = pick(0xFFA8BAF7, 0xFF31578F)
    val good = pick(0xFF117255, 0xFF5BCFA5)
    val warn = pick(0xFF9A6200, 0xFFF5B84B)
    val warnBg = pick(0xFFFFF6E4, 0xFF2A2519)
    val error = pick(0xFFC93B3B, 0xFFF06464)
    val sos = pick(0xFFC93B3B, 0xFFF06464)
    val onSos = pick(0xFFFFFFFF, 0xFF2A0808)
    val sosWash = pick(0xFFFDF0F0, 0xFF241C2A)
    val sosLine = pick(0xFFF0CACA, 0xFF5E3440)

    private fun font(id: Int, fallback: Int): Typeface =
        try { ctx.resources.getFont(id) } catch (_: Exception) { Typeface.create(Typeface.DEFAULT, fallback) }
    val regular: Typeface by lazy { font(R.font.inter_regular, Typeface.NORMAL) }
    val medium: Typeface by lazy { font(R.font.inter_medium, Typeface.BOLD) }
    val semibold: Typeface by lazy { font(R.font.inter_semibold, Typeface.BOLD) }
    val bold: Typeface by lazy { font(R.font.inter_bold, Typeface.BOLD) }

    fun dp(v: Int): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    // ---------- layout ----------

    fun column(padding: Int = 0): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }

    fun row(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun gap(h: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }
    fun divider() = View(ctx).apply {
        setBackgroundColor(line)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
    }
    fun fullWidth() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    fun weight(w: Float = 1f) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w)

    private fun round(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1).coerceAtLeast(1), stroke)
    }
    fun ripple(content: Drawable?, radius: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf((accent and 0x00FFFFFF) or 0x24000000), content, round(Color.WHITE, radius))

    /** The standard card. */
    fun card(): LinearLayout = column(16).apply { background = round(surface, 14, line) }

    /** The one card per screen that may carry a gentle tint. */
    fun hero(): LinearLayout = column(20).apply {
        background = GradientDrawable(GradientDrawable.Orientation.BL_TR, intArrayOf(pick(0xFFF3FAF7, 0xFF11222C), surface, pick(0xFFF0F3FE, 0xFF192643))).apply {
            cornerRadius = dp(16).toFloat(); setStroke(dp(1).coerceAtLeast(1), line)
        }
    }

    fun sosCard(): LinearLayout = column(14).apply { background = round(sosWash, 16, sosLine) }

    /** A quiet box inside a page, for steps and explanations. */
    fun panel(): LinearLayout = column(16).apply { background = round(raised, 12, line) }

    /** A small round state light. */
    fun dot(color: Int) = View(ctx).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
    }

    /** The app's own icon if it is installed, otherwise its first letter. */
    fun appIcon(pkg: String, name: String, size: Int = 34): View {
        val at = LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginEnd = dp(12) }
        val d = try { ctx.packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }
        return if (d != null) ImageView(ctx).apply { setImageDrawable(d); layoutParams = at; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        else label(name.take(1).uppercase(), 14f, blue, semibold).apply { gravity = Gravity.CENTER; background = round(raised, 10, line); setPadding(0, 0, 0, 0); layoutParams = at }
    }

    /** A line icon in a soft square, for settings. */
    fun iconTile(res: Int, color: Int = ink): View = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER
        background = round(raised, 10, line)
        addView(icon(res, color, 19))
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) }
    }

    // ---------- text ----------

    fun title(s: String) = label(s, 25f, ink, bold).apply { letterSpacing = -0.02f; setLineSpacing(0f, 1.08f) }
    fun heading(s: String) = label(s, 16f, ink, semibold)
    fun body(s: String) = label(s, 15f, ink).apply { setLineSpacing(0f, 1.22f) }
    fun small(s: String, color: Int = muted) = label(s, 13.5f, color).apply { setLineSpacing(0f, 1.18f) }
    fun big(s: String) = label(s, 44f, ink, bold).apply { letterSpacing = -0.03f }

    fun label(s: String, sizeSp: Float, color: Int, face: Typeface = regular) = TextView(ctx).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = face
        includeFontPadding = false
        fontFeatureSettings = "tnum"
        setPadding(0, dp(2), 0, dp(2))
    }

    // ---------- things to tap ----------

    fun button(s: String, primary: Boolean = true, onClick: () -> Unit) = Button(ctx).apply {
        text = s
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = medium
        setTextColor(if (primary) onAccent else ink)
        background = ripple(if (primary) round(accent, 10) else round(surface, 10, line2), 10)
        minHeight = dp(50); minimumHeight = dp(50)
        setPadding(dp(18), 0, dp(18), 0)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    fun sosButton(s: String, height: Int = 60, onClick: () -> Unit) = button(s) { onClick() }.apply {
        setTextColor(onSos)
        typeface = semibold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (height >= 60) 18f else 15.5f)
        background = ripple(round(sos, 12), 12)
        minHeight = dp(height); minimumHeight = dp(height)
    }

    /** Text that acts like a button. */
    fun link(s: String, color: Int = accent, onClick: () -> Unit) = label(s, 15f, color, medium).apply {
        setPadding(dp(10), dp(11), dp(10), dp(11))
        background = ripple(null, 8)
        setOnClickListener { onClick() }
    }

    fun icon(res: Int, color: Int, size: Int = 24) = ImageView(ctx).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** One line of a list: title, detail below it, and something on the right. */
    fun item(title: String, detail: String? = null, detailColor: Int = muted, left: View? = null, right: View? = null, onClick: (() -> Unit)? = null): LinearLayout =
        row().apply {
            minimumHeight = dp(56)
            setPadding(0, dp(10), 0, dp(10))
            if (left != null) addView(left)
            addView(column().apply {
                addView(label(title, 15.5f, ink, medium))
                if (!detail.isNullOrEmpty()) addView(small(detail, detailColor))
            }, weight())
            if (right != null) addView(right)
            if (onClick != null) {
                if (right == null) addView(icon(R.drawable.ic_chevron, muted, 18))
                background = ripple(null, 8)
                setOnClickListener { onClick() }
            }
        }

    /** A choice that can be on or off, like "15 min". */
    fun choice(s: String, on: Boolean, onClick: () -> Unit) = button(s, primary = on) { onClick() }.apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        minHeight = dp(44); minimumHeight = dp(44); minWidth = 0; minimumWidth = 0
        setPadding(dp(6), 0, dp(6), 0)
        isSelected = on
    }

    /** Something needs attention, with an optional action. */
    fun banner(text: String, action: String? = null, onClick: (() -> Unit)? = null): LinearLayout = column().apply {
        background = round(warnBg, 12, line)
        setPadding(dp(14), dp(12), dp(14), if (action != null) dp(4) else dp(12))
        addView(label(text, 14.5f, ink).apply { setLineSpacing(0f, 1.2f) })
        if (action != null && onClick != null) addView(link(action, warn, onClick).apply { setPadding(0, dp(9), dp(10), dp(9)) })
    }

    fun input(hint: String, caps: Boolean = false, maxLength: Int = 80, sentences: Boolean = false) = EditText(ctx).apply {
        this.hint = hint
        setTextColor(ink)
        setHintTextColor(muted)
        typeface = regular
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        isSingleLine = true
        filters = arrayOf<InputFilter>(InputFilter.LengthFilter(maxLength))
        inputType = InputType.TYPE_CLASS_TEXT or when {
            caps -> InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            sentences -> InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            else -> InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = round(surface, 10, line2)
    }

    fun passwordInput(hint: String) = input(hint).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        typeface = regular // the password type switches to a typewriter font
    }

    // ---------- small charts ----------

    /** A thin progress line, value 0..1. */
    fun meter(fraction: Float, color: Int = blue): View = object : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val r = height / 2f
            p.color = track
            c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
            if (fraction <= 0f) return
            p.color = color
            val w = (width * fraction.coerceIn(0f, 1f)).coerceAtLeast(height.toFloat())
            c.drawRoundRect(RectF(0f, 0f, w, height.toFloat()), r, r, p)
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)) }

    fun steps(done: Int, total: Int): View = row().apply {
        for (i in 1..total) {
            addView(View(ctx).apply { background = round(if (i <= done) accent else track, 2) },
                LinearLayout.LayoutParams(0, dp(4), 1f).apply { if (i < total) marginEnd = dp(5) })
        }
    }
}

/** Today from midnight to midnight: when the phone is quiet, and where we are now. */
class DayLine(ctx: Context, private val ui: Ui, schedules: List<Schedule>, private val now: LocalDateTime) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ui.regular
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, ctx.resources.displayMetrics)
    }
    private val spans: List<Pair<Int, Int>>

    init {
        val day = now.dayOfWeek.value
        val yesterday = if (day == 1) 7 else day - 1
        val out = ArrayList<Pair<Int, Int>>()
        for (s in schedules) {
            if (s.start < s.end) { if (day in s.days) out.add(s.start to s.end) }
            else {
                if (yesterday in s.days && s.end > 0) out.add(0 to s.end)
                if (day in s.days) out.add(s.start to 1440)
            }
        }
        spans = out
        contentDescription = if (schedules.isEmpty()) "No quiet hours today" else
            "Quiet hours: " + schedules.joinToString { "${it.name}, ${Format.clock(it.start)} to ${Format.clock(it.end)}" }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), ui.dp(46))

    override fun onDraw(c: Canvas) {
        val h = ui.dp(22).toFloat()
        val r = ui.dp(5).toFloat()
        fun x(min: Int) = width * min / 1440f
        p.color = ui.track
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), h), r, r, p)
        val nowMin = now.hour * 60 + now.minute
        for ((a, b) in spans) {
            p.color = if (nowMin in a until b) ui.accent else ui.barSoft
            c.drawRoundRect(RectF(x(a), 0f, x(b), h), r, r, p)
        }
        p.color = if (spans.any { nowMin in it.first until it.second }) ui.ink else ui.accent
        val nx = x(nowMin).coerceIn(ui.dp(2).toFloat(), width - ui.dp(2).toFloat())
        c.drawRect(nx - ui.dp(1), 0f, nx + ui.dp(1), h, p)
        txt.color = ui.muted
        val ty = h + ui.dp(17)
        for (m in listOf(0, 360, 720, 1080, 1440)) {
            txt.textAlign = when (m) { 0 -> Paint.Align.LEFT; 1440 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText(Format.hour(m % 1440), x(m), ty, txt)
        }
    }
}

/**
 * One bar per day, today last. The chosen day is highlighted, and tapping a day calls onPick with its index.
 * Every day is its own view, so the whole column can be tapped and screen readers can reach each day.
 */
class WeekChart(ctx: Context, ui: Ui, days: List<DayUsage>, chosen: Int, onPick: (Int) -> Unit) : LinearLayout(ctx) {
    init {
        val max = (days.maxOfOrNull { it.screenSec } ?: 0L).coerceAtLeast(60L)
        clipChildren = false // with large text a value may be a little wider than its column
        days.forEachIndexed { i, d ->
            addView(DayBar(ctx, ui, d, d.screenSec.toFloat() / max, i == chosen).apply { setOnClickListener { onPick(i) } },
                LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec((170 * resources.displayMetrics.density).toInt(), MeasureSpec.EXACTLY))
}

/** One day in the week chart: its screen time, the bar and the weekday. `share` is 0..1 of the longest day. */
private class DayBar(ctx: Context, private val ui: Ui, day: DayUsage, private val share: Float, private val on: Boolean) : View(ctx) {
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (on) ui.blue else ui.barSoft }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, ctx.resources.displayMetrics)
        typeface = if (on) ui.medium else ui.regular
        color = if (on) ui.ink else ui.muted
    }
    private val value = Format.short(day.screenSec)
    private val name = day.day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())

    init {
        background = ui.ripple(null, 8)
        isSelected = on
        contentDescription = "${Format.date(day.day)}, ${Format.duration(day.screenSec)}"
    }

    override fun onDraw(c: Canvas) {
        val base = height - ui.dp(24).toFloat()
        val h = (base - ui.dp(20)) * share
        val cx = width / 2f
        val half = (width * 0.31f).coerceAtMost(ui.dp(17).toFloat())
        val r = ui.dp(5).toFloat()
        if (share > 0f) c.drawRoundRect(RectF(cx - half, base - h, cx + half, base), r, r, bar)
        c.drawText(value, cx, base - h - ui.dp(6), txt)
        c.drawText(name, cx, base + ui.dp(18), txt)
    }
}

object Format {
    fun duration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "$m min"
        }
    }

    fun short(sec: Long): String {
        val h = sec / 3600.0
        return if (h >= 1) String.format(Locale.US, "%.1fh", h) else "${sec / 60}m"
    }

    /** "Thursday, 24 December", or "Thu, 24 Dec" when short. */
    fun date(d: LocalDate, short: Boolean = false): String =
        d.format(DateTimeFormatter.ofPattern(if (short) "EEE, d MMM" else "EEEE, d MMMM", Locale.getDefault()))

    /** Minutes after midnight as the phone writes time: "11:00 pm" or "23:00". */
    fun clock(min: Int): String =
        LocalTime.of((min / 60) % 24, min % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

    fun hour(min: Int): String = when (min) { 0 -> "12 am"; 720 -> "12 pm"; else -> if (min < 720) "${min / 60} am" else "${min / 60 - 12} pm" }

    fun days(d: Set<Int>): String {
        val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        return when (d) {
            (1..7).toSet() -> "Every day"
            (1..5).toSet() -> "Weekdays"
            setOf(6, 7) -> "Weekends"
            setOf(1, 2, 3, 4, 7) -> "Sun to Thu"
            else -> d.sorted().joinToString { names[it - 1] }
        }
    }
}
