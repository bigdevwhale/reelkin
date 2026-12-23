package app.reelkin.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.widget.RemoteViews
import androidx.core.content.res.ResourcesCompat
import app.reelkin.MainActivity
import app.reelkin.R
import app.reelkin.container
import app.reelkin.data.DAY
import app.reelkin.data.Genre
import app.reelkin.data.Seance
import app.reelkin.data.Seasons
import app.reelkin.data.Ticket
import app.reelkin.data.Title
import app.reelkin.domain.Cinema
import app.reelkin.domain.Mood
import app.reelkin.domain.Picker
import app.reelkin.domain.Stats
import app.reelkin.domain.Words
import app.reelkin.ru
import app.reelkin.ui.art.PetArt
import app.reelkin.ui.art.toBitmap
import app.reelkin.ui.poster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Reelkin on the home screen (#36): what's on the projector or being watched (#47), else the film watched last, big, with its poster – or, when there's been no film
 * for a while, one for tonight from the bill, a film from a year ago, or the cinema in numbers. A tap opens the app.
 * The pet from the booth sits in its corner (#46).
 */
class BoothWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        scope.launch { try { refresh(context) } finally { pending.finish() } }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = update(context)

    /** What the widget shows: an eyebrow, the title, a line under it, a quote or a reason, and the poster. */
    class Face(val eyebrow: String, val title: String, val meta: String, val note: String, val stars: Int, val poster: Bitmap?, val tint: Int)

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Redraws every widget; called when the app's cinema changes and every half hour by the launcher. */
        fun update(context: Context) { scope.launch { runCatching { refresh(context.applicationContext) } } }

        suspend fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, BoothWidget::class.java))
            if (ids.isEmpty()) return
            val c = withContext(Dispatchers.Main) { context.container.cinema() }
            val d = context.resources.displayMetrics.density
            for (id in ids) {
                val o = manager.getAppWidgetOptions(id)
                // portrait: as wide as the narrowest, as tall as the tallest
                val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 } ?: 320
                val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0).takeIf { it > 0 } ?: 160
                manager.updateAppWidget(id, views(context, c, context.ru, (w * d).roundToInt(), (h * d).roundToInt()))
            }
        }

        /** The widget's views for cinema [c], drawn [w]×[h] pixels. */
        fun views(context: Context, c: Cinema, ru: Boolean, w: Int, h: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_booth)
            // a launcher passes no more than a few screens' worth of bitmap: keep it well under
            val k = min(1f, 900f / maxOf(w, h))
            views.setImageViewBitmap(R.id.art, draw(context, c, ru, (w * k).roundToInt().coerceAtLeast(200), (h * k).roundToInt().coerceAtLeast(100)))
            val open = PendingIntent.getActivity(context, 3600,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.root, open)
            return views
        }

        /**
         * What to show now: what's on the projector (#47); the series or the film watched last; what was begun and not
         * finished; and only then something for tonight or to remember.
         */
        fun face(ctx: Context, c: Cinema, ru: Boolean): Face? {
            val today = day(c.now)
            c.s.seance?.takeIf { !it.on || it.played(c.now) < (it.minutes + FORGOTTEN) * 60_000L }?.let { return showing(ctx, c, it, ru) }
            val last = c.seats.lastOrNull()
            // a series being watched, when its last episode is fresher than the last film
            val ep = c.episodes.maxByOrNull { it.at }
            val series = ep?.takeIf { today - day(it.at) <= 14 }?.let { e -> c.running.firstOrNull { it.id == e.series } }?.takeIf { !Seasons.notOut(it, c.now) }
            if (series != null && ep.at > (last?.at ?: 0)) return goingOn(ctx, c, series, ru)
            if (last != null && today - day(last.at) <= 2) return watched(ctx, c, last, today - day(last.at), ru)
            c.begun.firstOrNull()?.let { return unfinished(ctx, it, ru) }
            series?.let { return goingOn(ctx, c, it, ru) }
            Picker.pick(c, 125, mood(c.now), emptySet(), ru)?.films?.firstOrNull()?.let { f -> return tonight(ctx, c, f, ru) }
            // a year ago, give or take a few days: a film worth remembering
            c.seats.filter { !it.season }.filter { kotlin.math.abs(today - 365 - day(it.at)) <= 4 }.maxByOrNull { it.stars }?.let { return yearAgo(ctx, it, ru) }
            c.seats.filter { !it.season && it.stars >= 5 }.takeIf { it.isNotEmpty() }?.let { best -> return again(ctx, best[(today % best.size).toInt()], ru) }
            return null
        }

        private fun day(ms: Long) = (ms + java.util.TimeZone.getDefault().getOffset(ms)).floorDiv(DAY)

        /** The evening's mood by the day: Friday a laugh, Sunday something cosy, and so on. */
        private fun mood(now: Long): Mood {
            val dow = java.util.Calendar.getInstance().apply { timeInMillis = now }.get(java.util.Calendar.DAY_OF_WEEK)
            return when (dow) { java.util.Calendar.FRIDAY -> Mood.LAUGH; java.util.Calendar.SATURDAY -> Mood.BEAUTY; java.util.Calendar.SUNDAY -> Mood.COSY
                java.util.Calendar.WEDNESDAY -> Mood.THINK; else -> Mood.COSY }
        }

        private fun art(ctx: Context, title: String, genre: Genre, cover: String?): Bitmap? = runCatching {
            app.reelkin.data.Covers.art(ctx, cover)?.full ?: poster(ctx, title, genre, cover, 60, 88).toBitmap()
        }.getOrNull()

        private fun meta(year: Int?, minutes: Int, country: String, ru: Boolean) =
            listOfNotNull(year?.toString(), minutes.takeIf { it > 0 }?.let { app.reelkin.ui.bill.dur(it.toLong(), ru) }, country.ifBlank { null }).joinToString(" · ")

        /** Minutes past its end after which a show left on the projector is taken for a forgotten one. */
        private const val FORGOTTEN = 360

        private fun showing(ctx: Context, c: Cinema, s: Seance, ru: Boolean): Face {
            val t = if (s.episode) c.title(s.titleId) else null
            val what = t?.let { if (ru) "сезон ${it.season}, серия ${it.episode + 1}" else "season ${it.season}, episode ${it.episode + 1}" }
            val min = (s.played(c.now) / 60_000).toInt()
            val note = when {
                !s.on -> if (ru) "Остановились на $min-й минуте." else "Stopped at minute $min."
                s.minutes <= 0 -> if (ru) "Свет погашен, плёнка крутится." else "Lights down, the reel is turning."
                else -> Words.ends(ctx, s.minutes, s.started).let { if (min >= s.minutes) (if (ru) "Закончилось в $it. Как тебе?" else "It ended at $it. How was it?") else if (ru) "Закончится в $it." else "Ends at $it." }
            }
            return Face(if (s.on) (if (ru) "Сейчас в будке" else "On the projector now") else if (ru) "Антракт" else "Interval", s.title,
                what ?: meta(s.year, s.minutes, s.country, ru), note, 0, art(ctx, s.title, s.genre, s.cover), s.genre.color)
        }

        private fun goingOn(ctx: Context, c: Cinema, t: Title, ru: Boolean) = Face(if (ru) "Смотрим сериал" else "Now watching", t.title,
            if (ru) "Сезон ${t.season} · серия ${t.episode + 1} из ${t.perSeason}" else "Season ${t.season} · episode ${t.episode + 1} of ${t.perSeason}",
            if (t.cliff) (if (ru) "Остановились на самом интересном!" else "It stopped at the worst moment!")
            else if (ru) "Следующая серия ждёт." else "The next episode is waiting.", 0, art(ctx, t.title, t.genre, t.cover), t.genre.color)

        private fun unfinished(ctx: Context, t: Title, ru: Boolean) = Face(if (ru) "Не досмотрели" else "Not finished", t.title, meta(t.year, t.minutes, t.country, ru),
            (t.minutes - t.frame).takeIf { t.minutes > 0 && it > 0 }?.let { left -> if (ru) "Осталось ${app.reelkin.ui.bill.dur(left.toLong(), true)}." else "${app.reelkin.ui.bill.dur(left.toLong(), false)} left." }
                ?: (if (ru) "Плёнка ждёт на том же кадре." else "The film waits on the same frame."), 0, art(ctx, t.title, t.genre, t.cover), t.genre.color)

        private fun watched(ctx: Context, c: Cinema, t: Ticket, ago: Long, ru: Boolean): Face {
            val company = when (t.company) { app.reelkin.data.Company.TWO -> if (ru) " вдвоём" else " for two"; app.reelkin.data.Company.MANY -> if (ru) " компанией" else " with friends"; else -> "" }
            val eyebrow = when (ago) { 0L -> if (ru) "Сегодня смотрели$company" else "Watched today$company"; 1L -> if (ru) "Вчера смотрели$company" else "Watched yesterday$company"
                else -> if (ru) "Позавчера смотрели$company" else "Watched two days ago$company" }
            val note = t.words.trim().takeIf { it.isNotEmpty() }?.let { "«$it»" }
                ?: c.pet?.takeIf { it.pet.hatched }?.let { p -> if (ru) "${c.name(p, true)} до сих пор под впечатлением." else "${c.name(p, false)} still can't stop thinking about it." }
                ?: ""
            return Face(eyebrow, t.title, meta(t.year, t.minutes, t.country, ru), note, t.stars, art(ctx, t.title, t.genre, t.cover), t.genre.color)
        }

        private fun tonight(ctx: Context, c: Cinema, f: Title, ru: Boolean): Face {
            val why = buildList {
                f.year?.let { y -> Cinema.decade(y).takeIf { it !in c.decades }?.let { d -> add(if (ru) "новые для тебя $d-е" else "the ${d}s, new to you") } }
                if (f.country.isNotBlank() && f.country !in c.countries) add(if (ru) "новый штамп: ${f.country}" else "a new stamp: ${f.country}")
                if (c.pet?.let { f.genre in app.reelkin.domain.Pets.genres(it.species) } == true) add(if (ru) "${c.name(c.pet, true)} такое любит" else "${c.name(c.pet, false)} loves these")
            }.joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { if (ru) "Давно ждёт в афише." else "It's been waiting on the bill." }
            return Face(if (ru) "На вечер · ${Words.genre(f.genre, true)}" else "For tonight · ${Words.genre(f.genre, false)}", f.title, meta(f.year, f.minutes, f.country, ru), why, 0, art(ctx, f.title, f.genre, f.cover), f.genre.color)
        }

        private fun yearAgo(ctx: Context, t: Ticket, ru: Boolean) = Face(if (ru) "Год назад смотрели" else "A year ago you watched", t.title, meta(t.year, t.minutes, t.country, ru),
            t.words.trim().takeIf { it.isNotEmpty() }?.let { "«$it»" } ?: (if (ru) "Помнишь, чем закончилось?" else "Remember how it ends?"), t.stars, art(ctx, t.title, t.genre, t.cover), t.genre.color)

        private fun again(ctx: Context, t: Ticket, ru: Boolean) = Face(if (ru) "Не пересмотреть ли?" else "Watch it again?", t.title, meta(t.year, t.minutes, t.country, ru),
            if (ru) "Ты поставил ему пять звёзд." else "You gave it five stars.", t.stars, art(ctx, t.title, t.genre, t.cover), t.genre.color)

        // ---------------------------------------------------------------- drawing

        private const val BG = 0xFF1C1119.toInt()
        private const val CREAM = 0xFFF3E6D0.toInt()
        private const val GOLD = 0xFFE8B850.toInt()
        private const val SOFT = 0xFFB9A7A0.toInt()

        fun draw(ctx: Context, c: Cinema, ru: Boolean, w: Int, h: Int): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(out)
            val u = h / 160f                                     // one «dp» of a 160-high widget
            val r = 22 * u
            val clip = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, android.graphics.Path.Direction.CW) }
            cv.clipPath(clip)
            cv.drawColor(BG)
            val f = face(ctx, c, ru)
            val font = { id: Int -> ResourcesCompat.getFont(ctx, id) ?: Typeface.DEFAULT }
            if (f == null) { empty(ctx, cv, c, ru, w, h, u, font); return out }
            if (w < h * 1.5f) { tall(cv, f, w, h, u, font); pet(cv, c, w, h, minOf(u, w / 160f), top = true); return out }

            // the poster, blurred and dimmed, fills the back; its colours tint the whole card
            f.poster?.let { p ->
                val tiny = Bitmap.createScaledBitmap(p, 6, 9, true)
                val wash = Bitmap.createScaledBitmap(tiny, w / 4 + 1, h / 4 + 1, true)
                cv.drawBitmap(wash, null, RectF(0f, -h * .3f, w.toFloat(), h * 1.3f), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 150 })
            } ?: cv.drawColor((f.tint and 0xFFFFFF) or 0x40000000)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(0x66140A12, 0xE6140A12.toInt(), 0xF2140A12.toInt()), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP) })

            // the poster itself, crisp, with a soft shadow
            val pad = 12 * u
            val ph = h - 2 * pad; val pw = ph * 2 / 3f
            val pr = RectF(pad, pad, pad + pw, pad + ph)
            cv.drawRoundRect(RectF(pr.left + 2 * u, pr.top + 4 * u, pr.right + 2 * u, pr.bottom + 4 * u), 10 * u, 10 * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88000000.toInt() })
            cv.save(); cv.clipPath(android.graphics.Path().apply { addRoundRect(pr, 10 * u, 10 * u, android.graphics.Path.Direction.CW) })
            f.poster?.let { p ->
                // cover the frame, cut to the middle; a small pixel poster stays crisp
                val s = maxOf(pw / p.width, ph / p.height); val dw = p.width * s; val dh = p.height * s
                cv.drawBitmap(p, null, RectF(pr.centerX() - dw / 2, pr.centerY() - dh / 2, pr.centerX() + dw / 2, pr.centerY() + dh / 2), Paint().apply { isFilterBitmap = p.width > 100 })
            } ?: cv.drawColor(f.tint or 0xFF000000.toInt())
            cv.restore()
            cv.drawRoundRect(pr, 10 * u, 10 * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = u; color = 0x33FFFFFF })

            // the words on the right
            val x = pr.right + 14 * u; val tw = (w - x - 14 * u).toInt().coerceAtLeast(10)
            var y = pad + 2 * u
            val eye = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.pt_sans_narrow_bold); textSize = 11 * u; color = GOLD; letterSpacing = .12f }
            cv.drawText(TextUtils.ellipsize(f.eyebrow.uppercase(), eye, tw.toFloat(), TextUtils.TruncateAt.END).toString(), x, y + 10 * u, eye)
            y += 18 * u
            val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.prata); color = CREAM }
            // the title as big as fits in two lines
            var size = 24 * u; var tl: StaticLayout
            while (true) {
                titleP.textSize = size
                tl = layout(f.title, titleP, tw, 2)
                if (size <= 15 * u || (tl.lineCount <= 2 && !ellipsized(tl))) break
                size -= u
            }
            cv.save(); cv.translate(x, y); tl.draw(cv); cv.restore()
            y += tl.height + 4 * u
            val metaP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.manrope_semibold); textSize = 11.5f * u; color = SOFT }
            var line = f.meta
            if (f.stars > 0) {
                val st = TextPaint(metaP).apply { color = GOLD }
                val stars = "★".repeat(f.stars.coerceAtMost(5))
                cv.drawText(stars, x, y + 11 * u, st)
                val sx = x + st.measureText("$stars  ")
                if (line.isNotEmpty()) cv.drawText(TextUtils.ellipsize(line, metaP, tw - (sx - x), TextUtils.TruncateAt.END).toString(), sx, y + 11 * u, metaP)
            } else if (line.isNotEmpty()) cv.drawText(TextUtils.ellipsize(line, metaP, tw.toFloat(), TextUtils.TruncateAt.END).toString(), x, y + 11 * u, metaP)
            y += 20 * u
            // the quote or the reason, as many lines as there's room for; the pet keeps its corner
            val room = ((h - pad - y) / (15 * u)).toInt()
            val petW = if (c.pet != null) (PET * u + 6 * u).toInt() else 0
            if (f.note.isNotEmpty() && room > 0) {
                val noteP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(font(R.font.manrope_regular), Typeface.ITALIC); textSize = 12 * u; color = CREAM; alpha = 215 }
                val nl = layout(f.note, noteP, (tw - petW).coerceAtLeast(10), room)
                cv.save(); cv.translate(x, y); nl.draw(cv); cv.restore()
            }
            pet(cv, c, w, h, u, top = false)
            return out
        }

        /** A square or tall widget: the poster fills it, the words lie over its lower part. */
        private fun tall(cv: Canvas, f: Face, w: Int, h: Int, u: Float, font: (Int) -> Typeface) {
            val u2 = minOf(u, w / 160f)
            f.poster?.let { p ->
                val s = maxOf(w.toFloat() / p.width, h.toFloat() / p.height); val dw = p.width * s; val dh = p.height * s
                // the poster's top part: that's where the faces and the titles are
                cv.drawBitmap(p, null, RectF((w - dw) / 2, 0f, (w + dw) / 2, dh), Paint().apply { isFilterBitmap = p.width > 100 })
            } ?: cv.drawColor(f.tint or 0xFF000000.toInt())
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = LinearGradient(0f, h * .12f, 0f, h.toFloat(), intArrayOf(0x00140A12, 0xE0140A12.toInt(), 0xFA140A12.toInt()), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP) })
            val x = 14 * u2; val tw = (w - 2 * x).toInt()
            val eye = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.pt_sans_narrow_bold); textSize = 10.5f * u2; color = GOLD; letterSpacing = .1f }
            val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.prata); color = CREAM }
            var size = 17 * u2; var tl: StaticLayout
            while (true) { titleP.textSize = size; tl = layout(f.title, titleP, tw, 2); if (size <= 12 * u2 || !ellipsized(tl)) break; size -= u2 }
            val metaP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.manrope_semibold); textSize = 11 * u2; color = SOFT }
            val bottom = h - 12 * u2
            // from the bottom up: the stars or the year, the title, the eyebrow
            // narrow: the year and the length, the country stays for the wide one
            val metaLine = (if (f.stars > 0) "★".repeat(f.stars.coerceAtMost(5)) + "  " else "") + f.meta.split(" · ").take(2).joinToString(" · ")
            cv.drawText(TextUtils.ellipsize(metaLine, metaP, tw.toFloat(), TextUtils.TruncateAt.END).toString(), x, bottom, metaP)
            if (f.stars > 0) cv.drawText("★".repeat(f.stars.coerceAtMost(5)), x, bottom, TextPaint(metaP).apply { color = GOLD })
            val ty = bottom - 16 * u2 - tl.height
            cv.save(); cv.translate(x, ty); tl.draw(cv); cv.restore()
            cv.drawText(TextUtils.ellipsize(f.eyebrow.uppercase(), eye, tw.toFloat(), TextUtils.TruncateAt.END).toString(), x, ty - 6 * u2, eye)
        }

        /** The pet's size in a 160-high widget's «dp». */
        private const val PET = 46f

        /** The pet from the booth in the bottom right corner – or the top right one over a tall poster (#46). */
        private fun pet(cv: Canvas, c: Cinema, w: Int, h: Int, u: Float, top: Boolean) {
            val p = c.pet ?: return
            val b = runCatching { PetArt.portrait(p.species, p.stage, p.pet.shiny, p.form).toBitmap() }.getOrNull() ?: return
            val s = PET * u
            val x = w - s - 8 * u; val y = if (top) 8 * u else h - s - 6 * u
            // a soft shadow under it, so it stands on the card rather than floats
            if (!top) cv.drawOval(RectF(x + s * .18f, y + s * .9f, x + s * .82f, y + s * 1.02f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 })
            cv.drawBitmap(b, null, fit(b, x, y, s), Paint().apply { isFilterBitmap = false })
        }

        /** Where [b] goes in an [s]-wide square at [x], [y]: its own shape kept (#50), standing on the bottom, in the middle. */
        fun fit(b: Bitmap, x: Float, y: Float, s: Float): RectF {
            val k = s / maxOf(b.width, b.height); val dw = b.width * k; val dh = b.height * k
            return RectF(x + (s - dw) / 2, y + s - dh, x + (s + dw) / 2, y + s)
        }

        /** Nothing to show yet: the pet and an invitation. */
        private fun empty(ctx: Context, cv: Canvas, c: Cinema, ru: Boolean, w: Int, h: Int, u: Float, font: (Int) -> Typeface) {
            val p = c.pet
            var x = 16 * u
            if (p != null) {
                val b = PetArt.portrait(p.species, p.stage, p.pet.shiny, p.form).toBitmap()
                val s = h - 40 * u
                cv.drawBitmap(b, null, fit(b, x, (h - s) / 2, s), Paint().apply { isFilterBitmap = false })
                x += s + 14 * u
            }
            val tw = (w - x - 16 * u).toInt().coerceAtLeast(10)
            val titleP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.prata); color = CREAM; textSize = 20 * u }
            val minutes = Stats.byDay(c).values.sum()
            val title = if (minutes > 0) (if (ru) "${Words.minutes(minutes, true)} кино" else "${Words.minutes(minutes, false)} of film")
                else if (ru) "Афиша пуста" else "The bill is empty"
            val sub = if (ru) "Добавь фильм – и я подберу что-нибудь на вечер." else "Add a film and I'll pick one for tonight."
            val tl = layout(title, titleP, tw, 2)
            val nl = layout(sub, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(R.font.manrope_regular); textSize = 12 * u; color = SOFT }, tw, 3)
            var y = (h - tl.height - nl.height - 6 * u) / 2
            cv.save(); cv.translate(x, y); tl.draw(cv); cv.restore(); y += tl.height + 6 * u
            cv.save(); cv.translate(x, y); nl.draw(cv); cv.restore()
        }

        private fun layout(text: String, p: TextPaint, w: Int, lines: Int): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, p, w).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.05f).setIncludePad(false).build()

        private fun ellipsized(l: StaticLayout) = (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 }
    }
}
