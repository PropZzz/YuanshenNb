@file:Suppress("DEPRECATION")
package app.shixu.widget

import android.app.*
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import androidx.core.graphics.createBitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.ColorUtils
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.notifications.ShixuNotificationHelper
import app.shixu.feature.focus.FocusTimerMode
import app.shixu.feature.focus.FocusTimerState
import androidx.core.graphics.toColorInt
import androidx.compose.ui.graphics.toArgb
import app.shixu.feature.schedule.resolvedAccent
import android.net.Uri
import android.os.*
import android.view.View
import android.widget.*
import app.shixu.R
import app.shixu.app.MainActivity
import app.shixu.feature.capture.QuickCaptureActivity
import app.shixu.core.network.generated.models.ScheduleCategory
import java.time.LocalDate
import kotlinx.coroutines.*

internal const val WIDGET_DATE = "app.shixu.widget.date"
internal const val WIDGET_ITEM = "app.shixu.widget.item"
internal const val WIDGET_OWNER = "app.shixu.widget.owner"
private const val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

private fun Intent.key(key: String) = setData(Uri.Builder().scheme("shixu-widget").authority("local").appendPath(key).build())
private fun RemoteViews.show(id: Int, visible: Boolean) = setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
private fun RemoteViews.tint(id: Int, color: Int) = setInt(id, "setColorFilter", color)
private fun RemoteViews.text(id: Int, value: String, color: Int) {
    setTextViewText(id, value)
    setTextColor(id, color)
}
private fun RemoteViews.strongText(id: Int, value: String, color: Int) {
    val styled = android.text.SpannableString(value)
    if (value.isNotEmpty()) styled.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, value.length, 0)
    setTextViewText(id, styled)
    setTextColor(id, color)
}

private fun RemoteViews.size(id: Int, sp: Float) = setTextViewTextSize(id, android.util.TypedValue.COMPLEX_UNIT_SP, sp)
private fun Context.views(layout: Int) = RemoteViews(packageName, layout)

internal class WidgetViews(
    private val context: Context,
    private val id: Int,
    private val kind: Kind,
    val options: Options,
    val data: DayState,
    val session: String,
    dimensions: Bundle,
    private val online: Boolean,
) {
    private val night = when (options.theme) {
        1 -> false
        2 -> true
        else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }
    private val ink = (if (night) "#F4FBFA" else "#102C2C").toColorInt()
    private val secondary = (if (night) "#B9CFCE" else "#516868").toColorInt()
    private val accent = (when (options.accent) {
        1 -> if (night) "#7DD3FC" else "#036594"
        2 -> if (night) "#C4B5FD" else "#6748A6"
        else -> if (night) "#2DD4BF" else "#0E4D4A"
    }).toColorInt()
    private val paper = if (night) 0x132024 else 0xFFFFFF
    private val highlight = when (options.accent) {
        1 -> 0xFF96DFFF.toInt()
        2 -> 0xFFD8C5FF.toInt()
        else -> 0xFF58E4CD.toInt()
    }
    private val focusSurface = when (options.accent) {
        1 -> if (night) R.drawable.widget_blue_dark else R.drawable.widget_blue_light
        2 -> if (night) R.drawable.widget_iris_dark else R.drawable.widget_iris_light
        else -> if (night) R.drawable.widget_pine_dark else R.drawable.widget_pine_light
    }
    private val owner = session.substringBefore(':')
    private val port = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
    private val height = dimensions.getInt(if (port) "appWidgetMaxHeight" else "appWidgetMinHeight", 310)
    private val width = dimensions.getInt(if (port) "appWidgetMinWidth" else "appWidgetMaxWidth", 290)
    private val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    private val compact = options.compact || height < (if (kind == Kind.Month) 355 else 148) * scale
    private val narrow = width < (if (kind == Kind.Overview) 155 else 265) * scale
    private val date = data.date
    private val key = "$id/$session/$date/${options.hashCode()}"
    private fun open(item: Entry? = null, capture: Boolean = false): PendingIntent {
        val intent = Intent(context, if (capture) QuickCaptureActivity::class.java else MainActivity::class.java)
            .key("$key/$capture/${item?.item?.id}")
            .putExtra(WIDGET_DATE, (if (item != null && item == data.tomorrow) date.plusDays(1) else date).toString()).putExtra(WIDGET_OWNER, owner)
            .putExtra(WIDGET_ITEM, item?.item?.id?.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!capture) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, id, intent, flags)
    }

    private fun choose(day: LocalDate?) = PendingIntent.getBroadcast(context, id,
        Intent(context, WidgetEvents::class.java).key("$key/select/$day").setAction("app.shixu.widget.SELECT")
            .putExtra("id", id).putExtra("owner", session).putExtra("date", day?.toString()), flags)

    private fun title(e: Entry) = if (options.privateTitles) "日程安排" else e.item.title
    private fun RemoteViews.card() {
        tint(R.id.widget_paper, ColorUtils.blendARGB(paper or Color.BLACK, accent, if (night) .035f else .018f))
        setInt(R.id.widget_paper, "setImageAlpha", options.opacity.coerceIn(72, 100) * 255 / 100)
        setOnClickPendingIntent(R.id.widget_card, open())
        setOnClickPendingIntent(R.id.widget_date, open())
        show(R.id.widget_add, options.add)
        tint(R.id.widget_add, accent)
        setOnClickPendingIntent(R.id.widget_add, open(capture = true))
        show(R.id.widget_progress, options.progress && data.total > 0)
        if (options.progress && data.total > 0) {
            val ticks = if (kind == Kind.Overview) 24 else 48
            val ruler = createBitmap(ticks * 12, 16)
            val canvas = Canvas(ruler)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val end = ticks * data.finished.toFloat() / data.total
            repeat(ticks) { index ->
                val x = index * 12f
                paint.color = ColorUtils.setAlphaComponent(accent, if (night) 60 else 44)
                canvas.drawRoundRect(x, 0f, x + 7f, 16f, 3f, 3f, paint)
                if (index < end) {
                    paint.color = accent
                    canvas.drawRoundRect(x, 0f, x + 7f * (end - index).coerceAtMost(1f), 16f, 3f, 3f, paint)
                }
            }
            setImageViewBitmap(R.id.widget_progress, ruler)
            setContentDescription(R.id.widget_progress, "已完成 ${data.finished} 项，共 ${data.total} 项")
        }
        val count = when {
            data.total == 0 -> ""
            kind == Kind.Today || kind == Kind.Spotlight -> "${data.finished}/${data.total}"
            data.remaining == 0 -> "已完成"
            narrow -> "${data.finished}/${data.total}"
            else -> "已完成 ${data.finished}/${data.total}"
        }
        text(R.id.widget_count, count, accent)
        show(R.id.widget_count, options.progress || data.remaining == 0)
    }

    private fun control(reset: Boolean, running: Boolean) = PendingIntent.getBroadcast(context, id,
        Intent(context, WidgetEvents::class.java).key("$key/control/$reset/$running")
            .setAction("app.shixu.widget.CONTROL").putExtra("id", id).putExtra("owner", session)
            .putExtra("running", running).putExtra("reset", reset), flags)

    private fun wellbeing(timer: FocusTimerState, energy: EnergyTodayResponse?, cached: Boolean) =
        context.views(R.layout.widget_wellbeing).apply {
            val focus = kind == Kind.Focus
            val route = if (focus) "focus" else "energy"
            val intent = Intent(context, MainActivity::class.java).key("$key/$route")
                .putExtra(ShixuNotificationHelper.EXTRA_NAV_ROUTE, route)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            setOnClickPendingIntent(R.id.widget_card, PendingIntent.getActivity(context, id, intent, flags))
            if (focus) setImageViewResource(R.id.widget_paper, focusSurface)

            setImageViewResource(R.id.widget_symbol, if (focus) R.drawable.widget_timer else R.drawable.widget_bolt)
            tint(R.id.widget_symbol, if (focus) highlight else accent)
            setInt(R.id.widget_paper, "setImageAlpha", options.opacity.coerceIn(72, 100) * 255 / 100)
            if (focus) {
                val small = options.compact || width < 125 * scale || height < 128
                val density = context.resources.displayMetrics.density
                val inset = ((if (small) 10 else 16) * density).toInt()
                val vertical = if (small) 6 else (height / 10).coerceIn(10, 16)
                setViewPadding(R.id.widget_body, inset, (vertical * density).toInt(), inset,
                    (vertical / 2 * density).toInt())
                size(R.id.widget_heading, if (small) 13f else 15f)
                size(R.id.widget_toggle, if (small) 14f else 15f)
            } else {
                energyStyle(context, width, height, options.compact || width < 125 * scale, night, accent)
            }
            // The launcher measures the actual space. Native auto-size also handles H:mm:ss.
            show(R.id.widget_clock, focus && timer.isRunning)
            show(R.id.widget_metric, !focus || !timer.isRunning)
            show(R.id.widget_buttons, focus)
            show(R.id.widget_source, !focus)
            show(R.id.widget_curve, !focus && (energy?.hourlyCurve?.size ?: 0) > 1 && height >= 110 * scale)
            if (focus) {
                val down = timer.mode == FocusTimerMode.POMODORO
                val seconds = timer.displaySeconds
                val complete = down && seconds == 0L && !timer.isRunning
                text(R.id.widget_heading, when {
                    complete -> "专注完成"
                    down -> "专注计时"
                    else -> "正向计时"
                }, 0xFFE0F4F2.toInt())
                val display = if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
                    else "%02d:%02d".format(seconds / 60, seconds % 60)
                text(R.id.widget_metric, display, 0xFFF4FBFA.toInt())
                val anchor = if (down) timer.deadlineAtEpochMs else timer.startedAtEpochMs
                setTextColor(R.id.widget_clock, 0xFFF4FBFA.toInt())
                setChronometerCountDown(R.id.widget_clock, down)
                setChronometer(R.id.widget_clock, SystemClock.elapsedRealtime() +
                    ((anchor ?: System.currentTimeMillis()) - System.currentTimeMillis()), null, timer.isRunning)
                text(R.id.widget_toggle, when {
                    timer.isRunning -> "暂停"
                    !complete && seconds != (if (down) timer.targetSeconds else 0L) -> "继续"
                    else -> "开始"
                }, 0xFF052220.toInt())
                tint(R.id.widget_button_fill, highlight)
                tint(R.id.widget_reset, 0xFFE0F4F2.toInt())
                setOnClickPendingIntent(R.id.widget_toggle, control(false, timer.isRunning))
                setOnClickPendingIntent(R.id.widget_reset, control(true, timer.isRunning))
            } else {
                text(R.id.widget_heading, "今日精力", accent)
                text(R.id.widget_metric, energy?.score?.toString() ?: "—", ink)
                val source = when (energy?.dataFreshness) {
                    DataFreshness.live_wearable -> "穿戴数据"
                    DataFreshness.recent_wearable -> "近期穿戴"
                    DataFreshness.replay_demo -> "演示回放"
                    DataFreshness.baseline_only -> "作息估算"
                    null -> "暂无今日数据"
                }
                text(R.id.widget_source, if (cached && energy != null) "缓存 · $source" else source, secondary)
                val points = energy?.hourlyCurve.orEmpty().sortedBy { it.hourStartAt }
                if (points.size > 1) {
                    val peak = points.maxBy { it.score }
                    val bitmap = energyChart(points.map { it.hourStartAt.toEpochSecond() to it.score }, accent)
                    setContentDescription(R.id.widget_curve, "精力峰值 ${peak.hourStartAt.format(clockFormat)}，${peak.score} 分")
                    setImageViewBitmap(R.id.widget_curve, bitmap)
                }
            }
        }

    fun render(timer: FocusTimerState, energy: EnergyTodayResponse?, cached: Boolean): RemoteViews {
        if (kind == Kind.Energy || kind == Kind.Focus) return wellbeing(timer, energy, cached)
        if (kind == Kind.Overview) return overview()
        if (kind == Kind.Spotlight) return spotlightCard()
        return context.views(R.layout.widget_agenda).apply {
            card()
            val month = kind == Kind.Month
            show(R.id.widget_month, month)
            show(R.id.widget_prev, month)
            show(R.id.widget_next, month)
            show(R.id.widget_back, month)
            val label = when {
                month -> "${date.year}年${date.monthValue}月"
                kind == Kind.Today -> date.label().replace("  星期", " 周")
                narrow -> date.label().replace("星期", "周")
                else -> date.label()
            }
            val todayCard = kind == Kind.Today
            show(R.id.widget_date, !todayCard)
            show(R.id.widget_today_date, todayCard)
            if (todayCard) {
                strongText(R.id.widget_today_date, label, accent)
                setOnClickPendingIntent(R.id.widget_today_date, open())
            } else {
                strongText(R.id.widget_date, label, accent)
            }
            if (!todayCard) size(R.id.widget_date, when {
                width < 240 * scale -> 14f
                narrow -> 16f
                else -> 18f
            })
            size(R.id.widget_count, if (narrow) 11f else 12f)
            if (month) {
                show(R.id.widget_count, false)
                text(R.id.widget_back, "今天", accent)
                tint(R.id.widget_prev, accent)
                tint(R.id.widget_next, accent)
                setOnClickPendingIntent(R.id.widget_prev, choose(date.minusMonths(1)))
                setOnClickPendingIntent(R.id.widget_next, choose(date.plusMonths(1)))
                setOnClickPendingIntent(R.id.widget_back, choose(null))
                drawMonth()
            }
            val empty = data.rows.isEmpty()
            show(R.id.widget_empty, empty)
            text(R.id.widget_empty, data.message, secondary)
            setOnClickPendingIntent(R.id.widget_empty, open())
            show(R.id.widget_list, !empty)
            val adapter = Intent(context, ScheduleRows::class.java).key("$key/$night/$compact/$narrow/$height")
                .putExtra("id", id).putExtra("owner", session).putExtra("options", options.hashCode().toString())
            setRemoteAdapter(R.id.widget_list, adapter)
            // Collection rows use a single explicit mutable template. The host can only fill in row fields.
            val template = Intent(context, RowActionActivity::class.java).key("$key/row")
                .putExtra("id", id).putExtra("owner", session).putExtra("day", date.toString())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            setPendingIntentTemplate(R.id.widget_list, PendingIntent.getActivity(context, id, template, PendingIntent.FLAG_UPDATE_CURRENT or mutable))
        }
    }

    private fun overview() = context.views(R.layout.widget_overview).apply {
        card()
        val e = data.next
        // A standard 2x2 host is narrow even when it has room for the full type scale.
        val small = options.compact || height < 126 * scale || width < 120 * scale
        val density = context.resources.displayMetrics.density
        val gap = ((if (small) 3 else if (height < 145 * scale) 5 else 8) * density).toInt()
        setViewPadding(R.id.widget_count, 0, 0, 0, gap)
        setViewPadding(R.id.widget_title, 0, gap / 2, 0, 0)
        val short = "${date.dayOfMonth}  周${"一二三四五六日"[date.dayOfWeek.value - 1]}"
        strongText(R.id.widget_date, if (width < 175 * scale) short else date.label().replace("星期","周"), ink)
        size(R.id.widget_date, if (small) 13f else 15f)
        show(R.id.widget_count, e != null)
        show(R.id.widget_time, e != null)
        strongText(R.id.widget_count, if (data.remaining > 0) "剩余 ${data.remaining} 项" else data.message, accent)
        size(R.id.widget_count, if (small || data.remaining >= 100) 16f else 20f)
        show(R.id.widget_title, e != null)
        show(R.id.widget_empty, e == null)
        text(R.id.widget_empty, data.message, secondary)
        size(R.id.widget_title, if (small) 13f else 15f)
        strongText(R.id.widget_title, e?.let(::title).orEmpty(), ink)
        val stamp = e?.let { it.time(date) }.orEmpty()
        val suffix = when {
            e == null -> ""
            e.live -> if (options.countdown && !narrow) e.relative() else "进行中"
            options.countdown -> e.relative()
            else -> ""
        }
        val time = android.text.SpannableString("$stamp  $suffix")
        if (stamp.isNotEmpty()) time.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, stamp.length, 0)
        if (suffix.isNotEmpty()) time.setSpan(android.text.style.RelativeSizeSpan(.72f), stamp.length, time.length, 0)
        setTextViewText(R.id.widget_time, time)
        setTextColor(R.id.widget_time, accent)
        size(R.id.widget_time, if (small) 15f else 18f)
        if (e != null) {
            setOnClickPendingIntent(R.id.widget_title, open(e))
            setOnClickPendingIntent(R.id.widget_time, open(e))
        }
    }

    private fun spotlightCard() = context.views(R.layout.widget_spotlight).apply {
        card()
        val slots = data.spotlight()
        val (previous, main, following) = slots
        val done = data.total > 0 && data.remaining == 0
        val gap = slots.gapMinutes()?.takeIf { options.countdown }
        val tomorrow = data.tomorrow
        strongText(R.id.widget_date, date.label().replace("  星期", " 周"), accent)
        val small = options.compact || height < 135 * scale
        show(R.id.spot_previous, !done && !slots.pinMainToTop)
        show(R.id.spot_active, !done)
        show(R.id.spot_following, !done && (!slots.pinMainToTop || following != null))
        show(R.id.spot_finished, done)
        show(R.id.spot_tomorrow, done)
        if (gap != null || done) {
            val icon = createBitmap(96, 96)
            val canvas = Canvas(icon)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.color = ColorUtils.setAlphaComponent(if (night) accent else 0xff18b879.toInt(), 40)
            if (done) canvas.drawCircle(48f, 48f, 47f, paint)
            paint.color = accent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 6f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            if (!done) canvas.drawCircle(48f, 48f, 42f, paint)
            canvas.drawPath(Path().apply {
                if (done) { moveTo(27f, 49f); lineTo(42f, 63f); lineTo(69f, 33f) }
                else { moveTo(48f, 23f); lineTo(48f, 48f); lineTo(66f, 58f) }
            }, paint)
            setImageViewBitmap(if (done) R.id.spot_done else R.id.spot_clock, icon)
        }
        if (done) {
            val inset = ((width * .11f - 11f).coerceIn(5f, 24f) * context.resources.displayMetrics.density).toInt()
            setViewPadding(R.id.spot_finished, inset, 0, 0, 0)
            text(R.id.widget_count, "${data.finished} / ${data.total}", accent)
            strongText(R.id.spot_finished_title, data.message, ink)
            text(R.id.spot_finished_detail, "${data.finished} 项日程全部完成", secondary)
            setOnClickPendingIntent(R.id.spot_finished, open())
            tint(R.id.spot_divider, ColorUtils.setAlphaComponent(accent, 40))
            text(R.id.spot_day_label, if (tomorrow == null) "明天暂无安排" else "明天", secondary)
            show(R.id.spot_next_time, tomorrow != null)
            show(R.id.spot_arrow, tomorrow != null)
            tint(R.id.spot_arrow, secondary)
            text(R.id.spot_next_time, tomorrow?.time(date.plusDays(1)).orEmpty(), accent)
            strongText(R.id.spot_preview, tomorrow?.let(::title).orEmpty(), ink)
            setOnClickPendingIntent(R.id.spot_tomorrow, open(tomorrow))
            return@apply
        }
        fun sideRow(view: Int, label: String, entry: Entry?) {
            val line = entry?.let { "$label   ${it.time(date)}   ${title(it)}" }.orEmpty()
            text(view, line, secondary)
            setOnClickPendingIntent(view, open(entry))
        }
        sideRow(R.id.spot_previous, "已完成", previous)
        sideRow(R.id.spot_following, "随后", following)
        val separateTime = main != null && gap == null && width >= 238 * scale
        show(R.id.spot_time, separateTime)
        text(R.id.spot_time, main?.time(date).orEmpty(), accent)
        size(R.id.widget_title, if (small || narrow) 15f else 17f)
        show(R.id.widget_bar, main != null && options.colors && gap == null)
        show(R.id.widget_check, main != null && gap == null)
        show(R.id.spot_clock, gap != null)
        val heading = when {
            gap != null -> if (gap < 60) "空闲 $gap 分钟" else "空闲 ${gap / 60} 小时" +
                if (gap % 60 == 0L) "" else " ${gap % 60} 分"
            main != null -> title(main)
            else -> data.message
        }
        val status = when {
            main == null -> ""
            gap != null -> "${main.time(date)}  ${title(main)}"
            main.record.isConflict -> "同步冲突"
            main.overdue -> "已逾期"
            main.live -> if (options.countdown) "进行中 · ${main.relative()}" else "进行中"
            options.countdown -> "${main.relative()}开始"
            else -> "下一项"
        }
        val detail = if (!separateTime && main != null && gap == null) "${main.time(date)}  $status" else status
        text(R.id.widget_detail, detail, if (gap != null) secondary else accent)
        show(R.id.widget_detail, detail.isNotEmpty())
        strongText(R.id.widget_title, heading, ink)
        val inset = if (options.colors && main != null && gap == null) 0 else (10 * context.resources.displayMetrics.density).toInt()
        setViewPadding(R.id.spot_main, inset, 0, 0, 0)
        run {
            val surface = createBitmap((width - 22).coerceIn(140, 500) * 2, 96)
            val canvas = Canvas(surface)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val edge = surface.width.toFloat()
            val shape = Path().apply { addRoundRect(0f, 4f, edge, 96f, 18f, 18f, Path.Direction.CW) }
            paint.color = ColorUtils.blendARGB(paper or Color.BLACK, accent, if (night) .14f else .06f)
            canvas.drawPath(shape, paint)
            if (main?.live == true && options.progress) {
                val x = edge * main.elapsedFraction()
                canvas.save()
                canvas.clipPath(shape)
                paint.color = ColorUtils.setAlphaComponent(if (night) accent else 0xff18b879.toInt(), 35)
                canvas.drawRect(0f, 4f, x, 96f, paint)
                canvas.restore()
            }
            setImageViewBitmap(R.id.spot_surface, surface)
        }
        setOnClickPendingIntent(R.id.spot_main, open(main))
        if (main != null && gap == null) {
            tint(R.id.widget_bar, main.markerColor(options.colors, night, accent, secondary))
            val allowed = !main.record.isConflict && (main.item.meetingProposalId == null || online)
            tint(R.id.widget_check, if (allowed) accent else secondary)
            setContentDescription(R.id.widget_check, if (allowed) "完成 ${title(main)}" else "查看详情")
            val action = Intent(context, RowActionActivity::class.java)
                .key("$key/complete/${main.item.id}/${main.item.updatedAt}")
                .putExtra("id", id).putExtra("owner", session).putExtra("item", main.item.id.toString())
                .putExtra("version", main.item.updatedAt.toString()).putExtra("complete", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY)
            setOnClickPendingIntent(R.id.widget_check, if (allowed)
                PendingIntent.getActivity(context, id, action, flags) else open(main))
        }
    }

    private fun RemoteViews.drawMonth() {
        val cells = monthCells(date)
        val mini = height < 275 && cells.size == 42
        val small = options.compact || height < 135 * scale + cells.size / 7 * 30
        // Reserve 4dp for the event dot inside each fixed-height week.
        val numberSize = when {
            mini -> 11f
            small -> 12f
            else -> 14f
        }
        size(R.id.widget_selected, if (narrow || small) 12f else 13f)
        size(R.id.widget_back, if (narrow) 12f else 13f)
        intArrayOf(R.id.widget_mon, R.id.widget_tue, R.id.widget_wed, R.id.widget_thu,
            R.id.widget_fri, R.id.widget_sat, R.id.widget_sun).forEach { setTextColor(it, secondary) }
        text(R.id.widget_selected, date.label() + "  ·  " + when {
            data.finished == data.total && data.total > 0 -> "已全部完成"
            options.progress -> "已完成 ${data.finished}/${data.total}"
            else -> "${data.total} 项安排"
        }, accent)
        setOnClickPendingIntent(R.id.widget_selected, open())
        removeAllViews(R.id.widget_grid)
        cells.chunked(7).forEach { week ->
            val row = context.views(when {
                mini -> R.layout.widget_week_mini
                small -> R.layout.widget_week_small
                else -> R.layout.widget_week
            })
            week.forEachIndexed { index, day ->
                val cell = context.views(R.layout.widget_day)
                val selected = day == date
                val today = day == data.today
                cell.text(R.id.widget_number, day?.dayOfMonth?.toString().orEmpty(),
                    if (today) (if (night) Color.BLACK else Color.WHITE) else if (selected) accent else ink)
                cell.size(R.id.widget_number, numberSize.coerceAtMost((if (mini) 12f else if (small) 14f else 17f) / scale))
                cell.show(R.id.widget_ring, today || selected)
                cell.setImageViewResource(R.id.widget_ring, if (today) R.drawable.widget_dot else R.drawable.widget_ring)
                cell.tint(R.id.widget_ring, accent)
                cell.show(R.id.widget_mark, day in data.marked)
                cell.tint(R.id.widget_mark, accent)
                if (day != null) {
                    cell.setContentDescription(R.id.widget_cell, day.label() + (if (selected) "，已选" else "") +
                        (if (day in data.marked) "，有日程" else ""))
                    cell.setOnClickPendingIntent(R.id.widget_cell, choose(day))
                }
                row.removeAllViews(columns[index])
                row.addView(columns[index], cell)
            }
            addView(R.id.widget_grid, row)
        }
    }

    fun row(index: Int): RemoteViews? {
        val e = data.rows.getOrNull(index) ?: return null
        val timeline = kind == Kind.Timeline
        val tone = e.markerColor(options.colors, night, accent, secondary)
        val click = Intent().putExtra("item", e.item.id.toString()).putExtra("version", e.item.updatedAt.toString())
        return context.views(R.layout.widget_row).apply {
            // The Today header, progress strip and outer padding occupy 60dp.
            // Divide the remaining space into whole rows without shrinking the check target.
            val pad = when {
                compact -> 0
                kind == Kind.Today && height in 148..240 && scale <= 1.1f -> {
                    val available = height - (if (options.progress && data.total > 0) 60 else 52)
                    val rows = (available / 46).coerceAtLeast(2)
                    ((available / rows - 44) / 2).coerceIn(0, 10)
                }
                timeline -> 2
                else -> 1
            }
            val px = (context.resources.displayMetrics.density * pad).toInt()
            val inset = if (timeline) 0 else (3 * context.resources.displayMetrics.density).toInt()
            setViewPadding(R.id.widget_row, inset, px, 0, px)
            val muted = if (e.done) secondary else ink
            text(R.id.widget_time, e.time(date), if (e.live) accent else secondary)
            text(R.id.widget_title, title(e), if (e.live) accent else muted)
            val tight = options.compact || narrow
            size(R.id.widget_title, if (tight) 14f else 15f)
            size(R.id.widget_detail, if (tight || (timeline && width < 320 * scale)) 11f else 12f)
            if (e.live) {
                val stamp = android.text.SpannableString(e.time(date))
                stamp.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, stamp.length, 0)
                setTextViewText(R.id.widget_time, stamp)
            }
            show(R.id.widget_row_surface, e.live)
            if (e.live) {
                val fill = if (night) ColorUtils.blendARGB(0xFF132024.toInt(), accent, .16f)
                    else ColorUtils.blendARGB(Color.WHITE, accent, .12f)
                tint(R.id.widget_row_surface, fill)
            }
            show(R.id.widget_bar, !timeline && options.colors)
            if (e.done) {
                val completed = android.text.SpannableString(title(e))
                completed.setSpan(android.text.style.StrikethroughSpan(), 0, completed.length, 0)
                setTextViewText(R.id.widget_title, completed)
            }
            tint(R.id.widget_bar, tone)
            show(R.id.widget_axis, timeline)
            tint(R.id.widget_node, tone)
            setImageViewResource(R.id.widget_node, if (e.live) R.drawable.widget_live else R.drawable.widget_dot)
            setImageViewResource(R.id.widget_check, if (e.done) R.drawable.widget_checked else R.drawable.widget_ring)
            val allowed = !e.done && !e.record.isConflict && (e.item.meetingProposalId == null || online)
            tint(R.id.widget_check, if (allowed) accent else secondary)
            setContentDescription(R.id.widget_check, when {
                allowed -> "完成 ${title(e)}"
                e.done -> "已完成"
                else -> "查看详情"
            })
            val detail = when {
                e.record.isConflict -> "同步冲突 · 请在日历中处理"
                e.live -> "进行中" + (if (timeline) "  ${e.start.format(clockFormat)}–${e.end.format(clockFormat)}" else "") +
                    (if (options.countdown) "  ${e.relative()}" else "")
                e.record.isPendingSync -> "待同步"
                e.overdue -> "已逾期"
                e.start.toLocalDate() != e.lastDay -> "跨天 · 至 ${e.end.monthValue}月${e.end.dayOfMonth}日 ${e.end.format(clockFormat)}"
                else -> ""
            }
            val rowDetail = if (kind == Kind.Today && width < 225 * scale && e.live &&
                options.countdown && !e.record.isConflict) e.relative() else detail
            text(R.id.widget_detail, rowDetail, when {
                e.record.isConflict || e.overdue -> if (night) 0xFFFF98AA.toInt() else 0xFFB22443.toInt()
                e.live -> accent
                else -> secondary
            })
            show(R.id.widget_detail, detail.isNotEmpty())
            setOnClickFillInIntent(R.id.widget_row, click)
            setOnClickFillInIntent(R.id.widget_check, Intent(click).putExtra("complete", allowed))
        }
    }

    companion object {
        private val columns = intArrayOf(R.id.col0,R.id.col1,R.id.col2,R.id.col3,R.id.col4,R.id.col5,R.id.col6)
        fun message(context: Context, id: Int, label: String, retry: Boolean = false): RemoteViews =
            context.views(R.layout.widget_state).apply {
                setTextViewText(R.id.widget_status, label)
                val pi = if (retry) PendingIntent.getBroadcast(context, id,
                    Intent(context, WidgetEvents::class.java).setAction("app.shixu.widget.RETRY"), flags)
                else PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
                setOnClickPendingIntent(R.id.widget_card, pi)
            }
    }
}

class ScheduleRows : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = object : RemoteViewsFactory {
        private val id = intent.getIntExtra("id", -1)
        private val owner = intent.getStringExtra("owner").orEmpty()
        private val key = intent.getStringExtra("options").orEmpty()
        @Volatile private var views: WidgetViews? = null
        override fun onCreate() = Unit
        override fun onDestroy() { views = null }
        override fun onDataSetChanged() {
            views = runCatching {
                runBlocking(Dispatchers.IO) { widgets().list(id, owner, key) }
            }.onFailure { widgets().failure(id) }.getOrNull()
        }
        private fun current() = views?.takeIf { widgets().valid(id, owner, it.options) }
        override fun getCount() = current()?.data?.rows?.size ?: 0
        override fun getViewAt(position: Int) = current()?.row(position)
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = current()?.data?.rows?.getOrNull(position)?.item?.id?.leastSignificantBits ?: position.toLong()
        override fun hasStableIds() = true
    }
}

// A collection has one click template. This non-exported, invisible activity dispatches only two row actions.
class RowActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val owner = intent.getStringExtra("owner").orEmpty()
        val item = intent.getStringExtra("item")
        if (item != null && savedInstanceState == null) {
            if (intent.getBooleanExtra("complete", false)) {
                widgets().enqueueCompletion(intent.getIntExtra("id", -1), owner, item, intent.getStringExtra("version").orEmpty())
            } else {
                startActivity(Intent(this, MainActivity::class.java)
                    .putExtra(WIDGET_OWNER, owner.substringBefore(':')).putExtra(WIDGET_ITEM, item)
                    .putExtra(WIDGET_DATE, intent.getStringExtra("day"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        }
        finish()
    }
}

// Keep gallery and launcher proportions in sync even on compact 2x2 grids.
private fun RemoteViews.energyStyle(context: Context, width: Int, height: Int,
                                    compact: Boolean, night: Boolean, accent: Int) {
    val density = context.resources.displayMetrics.density
    fun px(dp: Int) = (dp * density + .5f).toInt()
    val short = compact || height < 128
    val side = px(if (compact) 10 else (width / 10).coerceIn(11, 18))
    val top = px(if (short) 8 else (height / 12).coerceIn(11, 16))
    val bottom = px(if (short) 9 else (height / 10).coerceIn(13, 18))
    setViewPadding(R.id.widget_body, side, top, side, bottom)
    setViewPadding(R.id.widget_source, 0, px(if (short) 4 else 8), 0, 0)
    size(R.id.widget_heading, if (short) 13f else 15f)
    size(R.id.widget_source, if (short) 11f else 12f)
    val background = when {
        night -> ColorUtils.blendARGB(0xFF132024.toInt(), accent, .08f)
        accent == 0xFF0E4D4A.toInt() -> 0xFFEDF7F6.toInt()
        else -> ColorUtils.blendARGB(Color.WHITE, accent, .065f)
    }
    tint(R.id.widget_paper, background)
}

private fun energyChart(points: List<Pair<Long, Long>>, accent: Int): android.graphics.Bitmap {
    val bitmap = createBitmap(320, 104)
    val path = Path()
    val first = points.first().first
    val span = (points.last().first - first).coerceAtLeast(1L)
    val peak = points.maxBy { it.second }
    fun x(time: Long) = 10f + 300f * (time - first) / span
    // Keep a minimum span so small fluctuations do not look like large swings.
    val high = peak.second.coerceIn(0, 100)
    val low = points.minOf { it.second }.coerceIn(0, 100)
    val range = (high - low).coerceAtLeast(60)
    val floor = ((high + low - range) / 2).coerceIn(0, 100 - range)
    fun y(score: Long) = 92f - 80f * (score.coerceIn(0, 100) - floor) / range
    points.forEachIndexed { index, point ->
        val px = x(point.first)
        if (index == 0) path.moveTo(px, y(point.second)) else path.lineTo(px, y(point.second))
    }
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawPath(path, paint)
    paint.style = Paint.Style.FILL
    canvas.drawCircle(x(peak.first), y(peak.second), 8f, paint)
    path.lineTo(310f, 104f)
    path.lineTo(10f, 104f)
    paint.color = ColorUtils.setAlphaComponent(accent, 26)
    canvas.drawPath(path, paint)
    return bitmap
}

// Use the desktop layout with inert sample data. No account access or timer actions.
internal fun Context.wellbeingPreview(kind: Kind): View {
    val focus = kind == Kind.Focus
    val accent = 0xFF0E4D4A.toInt()
    val mint = 0xFF58E4CD.toInt()
    return views(R.layout.widget_wellbeing).apply {
        val pad = (16 * resources.displayMetrics.density).toInt()
        setViewPadding(R.id.widget_body, pad, pad, pad, if (focus) pad / 2 else pad)
        if (focus) setImageViewResource(R.id.widget_paper, R.drawable.widget_pine_light)
        else energyStyle(this@wellbeingPreview, 164, 164, false, false, accent)
        setImageViewResource(R.id.widget_symbol, if (focus) R.drawable.widget_timer else R.drawable.widget_bolt)
        tint(R.id.widget_symbol, if (focus) mint else accent)
        text(R.id.widget_heading, kind.title, if (focus) 0xFFE0F4F2.toInt() else accent)
        size(R.id.widget_heading, 15f)
        if (focus) size(R.id.widget_toggle, 15f)
        show(R.id.widget_clock, false)
        show(R.id.widget_buttons, focus)
        show(R.id.widget_source, !focus)
        show(R.id.widget_curve, !focus)
        if (focus) {
            text(R.id.widget_metric, "25:00", 0xFFF4FBFA.toInt())
            text(R.id.widget_toggle, "开始", 0xFF052220.toInt())
            tint(R.id.widget_button_fill, mint)
            tint(R.id.widget_reset, 0xFFE0F4F2.toInt())
        } else {
            text(R.id.widget_metric, "82", 0xFF102C2C.toInt())
            text(R.id.widget_source, "穿戴数据", 0xFF516868.toInt())
            val sample = listOf(33L, 39L, 61L, 82L, 70L, 51L, 55L, 69L, 57L, 44L, 36L)
            setImageViewBitmap(R.id.widget_curve, energyChart(sample.mapIndexed { i, score -> i.toLong() to score }, accent))
        }
    }.apply(this, null)
}

// The row background signals activity independently of the category marker.
internal fun Entry.markerColor(colors: Boolean, night: Boolean, accent: Int, secondary: Int): Int = when {
    done -> secondary
    !colors -> accent
    item.category == ScheduleCategory.urgent -> if (night) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
    else -> item.presentation?.attributeTag?.resolvedAccent(night)?.toArgb() ?: when (item.category) {
        ScheduleCategory.meeting -> if (night) 0xFF38BDF8.toInt() else 0xFF0284C7.toInt()
        ScheduleCategory.recovery -> if (night) 0xFF34D399.toInt() else 0xFF059669.toInt()
        else -> accent
    }
}
