package app.reelkin.ui.art

import android.graphics.BitmapFactory
import app.reelkin.data.Form
import app.reelkin.data.Genre
import app.reelkin.data.Species
import app.reelkin.data.Stage
import app.reelkin.domain.Slot
import app.reelkin.domain.Thing
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

private operator fun IntArray.component1() = this[0]
private operator fun IntArray.component2() = this[1]
private operator fun IntArray.component3() = this[2]
private operator fun IntArray.component4() = this[3]

/** What the booth needs to know to draw itself. */
data class BoothLook(
    /** The pet in the booth; null when there's none yet. */
    val species: Species?,
    val stage: Stage = Stage.YOUNG,
    val shiny: Boolean = false,
    val form: Form? = null,
    /** 0 awake .. 1 drowsy after days without films. */
    val windup: Float = 0f,
    /** A can: how near it is to opening, 0..1. */
    val hatch: Float = 0f,
    /** The favourite film's poster on the wall, already in pixels. */
    val poster: Buf?,
    /** Colours of the last four films, for the stack of cans. */
    val cans: List<Int>,
    /** What stands on each place (#30). */
    val things: Map<Slot, Thing> = emptyMap(),
    val night: Boolean,
    /** The film on the projector, if any. */
    val seance: Genre?,
    /** The neon says ТИШЕ in Russian, HUSH in English. */
    val ru: Boolean = true,
    /** The wallpaper's picture, or the room's: room, room_green… room_roof. */
    val wall: String = "room",
    /** What the marquee says: the cinema's name. */
    val sign: String = "",
    /** Under the open sky: no bulb on a cord, the moon instead. */
    val outdoor: Boolean = false,
) {
    fun on(slot: Slot): Thing? = things[slot]
    val seat: Thing? get() = things[Slot.SEAT]
    /** A sign that glows: any neon or the marquee. */
    val lit: Boolean get() = things[Slot.SIGN] != null
}

enum class Spot { PET, PROJECTOR, POSTER, CANS, POPCORN, PORT, NONE }

/**
 * The booth's pictures, drawn ahead of time (tools/scene.py cuts them from Codex's drawings): the room, the projector,
 * the popcorn cart, the armchair, the poster's frame and the hall's stage, with where each stands.
 */
object Scenery {
    class Pic(val buf: Buf, val x: Int, val y: Int)

    private fun read(name: String): Buf? = runCatching {
        val bmp = Scenery::class.java.getResourceAsStream("/booth/$name.png")?.use { BitmapFactory.decodeStream(it) } ?: return null
        val b = Buf(bmp.width / Buf.FINE, bmp.height / Buf.FINE, Buf.FINE)
        bmp.getPixels(b.d, 0, b.fw, 0, 0, b.fw, b.fh)
        bmp.recycle()
        b
    }.getOrNull()

    /** name → numbers, from booth.txt; reels come twice, so they're kept in order. */
    val table: List<Pair<String, IntArray>> by lazy {
        (Scenery::class.java.getResourceAsStream("/booth/booth.txt")?.bufferedReader()?.use { it.readText() }.orEmpty()).lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { l -> val p = l.trim().split(Regex("\\s+")); p[0] to p.drop(1).map { it.toInt() }.toIntArray() }
    }
    fun at(name: String): IntArray? = table.firstOrNull { it.first == name }?.second

    private val pics = HashMap<String, Pic?>()
    fun pic(name: String): Pic? = synchronized(pics) {
        pics.getOrPut(name) { read(name)?.let { b -> val p = at(name); Pic(b, p?.getOrNull(0) ?: 0, p?.getOrNull(1) ?: 0) } }
    }
    /** The poster's window in the frame: x, y, w, h. */
    val poster: IntArray by lazy { at("poster") ?: intArrayOf(91, 15, 22, 34) }
    private val rooms = HashMap<String, Buf?>()
    fun room(file: String): Buf? = synchronized(rooms) { rooms.getOrPut(file) { read(file) ?: if (file != "room") read("room") else null } }
    /** Where the port is on a wallpaper, in art pixels: x, y, w, h. */
    fun port(file: String): IntArray = (if (file == "room") at("port") else at("port_" + file.removePrefix("room_"))) ?: at("port") ?: intArrayOf(160, 48, 9, 11)
    val stage: Buf? by lazy { read("stage") }

    /** [name]'s picture gilded: its shades mapped onto gold, the dark outline kept. For the golden projector. */
    fun gold(name: String): Pic? {
        synchronized(pics) { if (pics.containsKey("gold:$name")) return pics["gold:$name"] }
        val p = pic(name) ?: return null
        val o = p.buf; val b = Buf(o.w, o.h, o.s)
        val dark = hex(0x4A2A0C); val mid = hex(0xD09A28); val light = hex(0xFFF0B0)
        for (i in o.d.indices) {
            val c = o.d[i]; if (c ushr 24 == 0) continue
            val l = (.3 * Buf.ch(c, 16) + .59 * Buf.ch(c, 8) + .11 * Buf.ch(c, 0)) / 255.0
            b.d[i] = if (l < .1) c else { val k = (l * 1.7).coerceIn(0.0, 1.0).toFloat(); if (k < .5f) mix(dark, mid, k * 2) else mix(mid, light, (k - .5f) * 2) }
        }
        return Pic(b, p.x, p.y).also { synchronized(pics) { pics["gold:$name"] = it } }
    }
}

/**
 * The projectionist's booth: a projector with two turning reels, the stack of film cans, a bulb on a cord,
 * the port into the hall, the favourite's poster and the pet. Lit by the bulb in the evening, by the projector's
 * beam during a film and by almost nothing at night. Drawn [Buf.FINE] times finer than its art pixels.
 */
class BoothScene {
    private val bg = Buf(W, H, F)
    private var bgKey: Any? = null
    private val pet = Buf(PetArt.W, PetArt.H, F)
    private val lights = HashMap<String, FloatArray>()

    // the pet's walk and moods
    var x = 112.0; private var tx = 112.0; private var dir = 1; private var walk = false
    private var hop = 0.0; private var vy = 0.0; private var next = 0.0
    private var blinkUntil = 0.0; private var nextBlink = 5.0
    private var mood = Mood.IDLE; private var moodUntil = 0.0
    private var ang = 0.0
    private var hatchAt = -1.0
    var hatching = false; private set
    private var onHatched: (() -> Unit)? = null

    private class Z(var x: Double, var y: Double, var a: Double)
    private class Spark(var x: Double, var y: Double, val vx: Double, var vy: Double, var a: Double, val l: Double, val c: Int)
    private class Mote(var t: Double, val o: Double, val v: Double)
    private val zz = ArrayList<Z>()
    private val sparks = ArrayList<Spark>()
    private val motes = List(16) { Mote(Random.nextDouble(), Random.nextDouble() - .5, .02 + Random.nextDouble() * .04) }
    private var now = 0.0
    private var port = intArrayOf(160, 48, 9, 11)
    private val portC get() = port[0] + port[2] / 2.0 to port[1] + port[3] / 2.0

    fun hop(v: Double = 26.0) { if (hop == 0.0) { vy = v; hop = .01 } }
    fun mood(m: Mood, sec: Double = 2.5) { mood = m; moodUntil = now + sec }
    fun burst(n: Int = 24) {
        val cols = intArrayOf(hex(0xFFF4C0), hex(0xE8B840), hex(0xFF7AA8), hex(0xFFFFFF))
        repeat(n) { i -> val a = Random.nextDouble() * 6.28; val v = 20 + Random.nextDouble() * 40; sparks += Spark(x, 110.0, cos(a) * v, sin(a) * v - 20, 0.0, .6 + Random.nextDouble() * .6, cols[i % 4]) }
    }
    /** Plays the can opening; [done] runs when the pet is out. */
    fun hatch(done: () -> Unit) { if (!hatching) { hatching = true; hatchAt = now; onHatched = done } }

    fun hit(px: Double, py: Double, look: BoothLook): Spot = when {
        abs(px - x) < 20 && py > 84 && py < 142 -> Spot.PET
        px < 66 && py > 20 && py < 140 -> Spot.PROJECTOR
        px in POSTER_X - 4.0..POSTER_X + 28.0 && py in 8.0..54.0 -> Spot.POSTER
        px > 68 && px < 94 && py > 112 -> Spot.CANS
        look.on(Slot.SNACK) != null && px > 128 && px < 158 && py > 90 -> Spot.POPCORN
        px > 156 -> Spot.PORT
        else -> Spot.NONE
    }

    /** Draws the moment [t] seconds in; [dt] moves the pet and the reels. */
    fun draw(b: Buf, look: BoothLook, t: Double, dt: Double) {
        now = t
        port = Scenery.port(look.wall)
        val key = listOf(look.poster, look.cans, look.things, look.wall, look.outdoor, look.ru)
        if (key != bgKey) { drawBg(look); bgKey = key }
        b.copyFrom(bg)
        if (look.seance != null) ang += dt * 4.2
        val reels = Scenery.table.filter { it.first == "reel" }.map { it.second }
        if (reels.size == 2) for ((k, r) in reels.withIndex()) reel(b, r[0].toDouble(), r[1].toDouble(), r[2].toDouble(), if (k == 0) ang else ang * 1.27 + .4)
        else { reel(b, 26.0, 36.0, 14.0, ang); reel(b, 52.0, 46.0, 11.0, ang * 1.27 + .4) }
        val chair = look.seat != null && !hatching
        update(look, t, dt)
        val gy = if (chair && !walk && abs(x - CHAIR_X) < 2) sitAt(look.seat) else 141
        if (look.species == null || look.stage == Stage.EGG || hatching) drawCan(b, look, t, gy) else {
            val m = when {
                moodUntil > t -> mood
                look.seance != null -> Mood.WATCH
                look.night || look.windup >= .8f -> Mood.SLEEP
                else -> Mood.IDLE
            }
            PetArt.draw(pet, Pose(look.species, look.stage, look.shiny, look.form, t, m, t < blinkUntil,
                hop + if (walk && hop == 0.0) abs(sin(t * 12)) * 1.5 else 0.0, look.windup))
            val px = (x - PetArt.W / 2.0).roundToInt()
            if (dir < 0 && walk) blitFlipped(b, pet, px, gy - PetArt.H) else b.blit(pet, px, gy - PetArt.H)
            if (m == Mood.SLEEP && Random.nextDouble() < dt * .8) zz += Z(x + 12, gy - 50.0, 0.0)
        }
        val mode = when { look.seance != null -> "seance"; look.night -> "night"; else -> "eve" }
        light(b, lightMap(mode, look.lit, look.outdoor))
        glow(b, look, t, mode)
        zz.removeAll { z -> z.a += dt; z.a >= 3 }
        for (z in zz) {
            val zx = (z.x + z.a * 4 + sin(z.a * 3) * 2).roundToInt(); val zy = (z.y - z.a * 8).roundToInt(); val c = if (z.a < 2.2) hex(0xE8DCF8) else hex(0x8A7AA0)
            b.rect(zx, zy, 3, 1, c); b.p(zx + 1, zy + 1, c); b.rect(zx, zy + 2, 3, 1, c)
        }
        sparks.removeAll { s -> s.a += dt; s.a >= s.l }
        for (s in sparks) { s.x += s.vx * dt; s.y += s.vy * dt; s.vy += 40 * dt; b.dot(s.x, s.y, s.c) }
    }

    private fun update(look: BoothLook, t: Double, dt: Double) {
        val chair = look.seat != null
        when {
            look.species == null || look.stage == Stage.EGG -> tx = CHAIR_X
            look.seance != null -> tx = if (chair) CHAIR_X else 118.0
            chair && t > next && Random.nextDouble() < .6 -> { tx = CHAIR_X; next = t + 8 + Random.nextDouble() * 8 }
            look.night -> tx = x
            t > next -> { tx = 96 + Random.nextDouble() * 30; next = t + 4 + Random.nextDouble() * 6 }
        }
        val dx = tx - x
        walk = abs(dx) > .5 && look.species != null && look.stage != Stage.EGG && !hatching
        if (walk) { x += sign(dx) * min(abs(dx), dt * 14); dir = sign(dx).toInt() }
        if (hop > 0) { vy -= dt * 130; hop = max(0.0, hop + vy * dt); if (hop == 0.0) vy = 0.0 }
        if (t > nextBlink) { blinkUntil = t + .13; nextBlink = t + 2 + Random.nextDouble() * 3.5 }
    }

    private fun drawCan(b: Buf, look: BoothLook, t: Double, gy: Int) {
        val sp = look.species
        if (sp == null) { Icons.can(b, CHAIR_X, 135.0, hex(0xB8243E)); return }
        val px = (CHAIR_X - PetArt.W / 2.0).roundToInt()
        if (!hatching) {
            PetArt.draw(pet, Pose(sp, Stage.EGG, t = t, hatch = look.hatch))
            b.blit(pet, px, 141 - PetArt.H)
            return
        }
        val ht = t - hatchAt
        if (ht < 2.5) {
            PetArt.draw(pet, Pose(sp, Stage.EGG, t = t, hatch = 1f))
            b.blit(pet, px, 141 - PetArt.H)
        } else {
            val lt = ht - 2.5
            PetArt.draw(pet, Pose(sp, Stage.BABY, look.shiny, t = t, mood = Mood.HAPPY, hop = max(0.0, sin(lt * 6) * 4)))
            b.blit(pet, px, 141 - PetArt.H)
            if (lt < 1.2) { val ly = 128 - lt * 80 + lt * lt * 60; val lx = CHAIR_X + lt * 30; b.el(lx, ly, 12.0, 2.0, hex(0xB0B6C0)); b.el(lx, ly, 5.0, 1.0, hex(0x868C96)) }
            if (lt < .05) burst(36)
        }
        if (ht > 4.2) { hatching = false; x = CHAIR_X; tx = CHAIR_X; onHatched?.invoke(); onHatched = null }
    }

    private fun blitFlipped(b: Buf, o: Buf, x: Int, y: Int) {
        for (j in 0 until o.fh) for (i in 0 until o.fw) {
            val c = o.d[j * o.fw + (o.fw - 1 - i)]
            if (c ushr 24 != 0) b.pf(x * F + i, y * F + j, c)
        }
    }

    /** A reel drawn on the fine grid, so its spokes turn smoothly. */
    private fun reel(b: Buf, cx: Double, cy: Double, r: Double, a: Double) {
        val s = F.toDouble()
        val n = ((r + 1) * 2 * s).toInt() + 2
        val t = Buf(n, n)
        val c = n / 2.0; val R = r * s
        fun disc(rr: Double, col: Int) = t.el(c, c, rr, rr, col)
        disc(R, hex(0x1E1E24)); disc(R - s, hex(0x8A909A)); disc(R * .78, hex(0x3A2A22))
        val hole = (if (r > 12) 2.5 else 2.0) * s
        for (i in 0 until 3) { val an = a + i * 2.094; t.el(c + cos(an) * R * .5, c + sin(an) * R * .5, hole, hole, hex(0x120A10)) }
        for (i in 0 until 3) {
            val an = a + i * 2.094 + 1.047
            for (w in -1..0) t.ln(c + w, c, c + w + cos(an) * (R - 2 * s), c + sin(an) * (R - 2 * s), hex(0xB8C0CA))
        }
        disc(2 * s, hex(0xDCE0E8)); disc(s * .6, hex(0x3A3A40))
        var an = -2.7; while (an < -.5) { t.dot(c + cos(an) * (R - s), c + sin(an) * (R - s), hex(0xD8E0E8)); an += .03 }
        val ox = ((cx - r - 1) * s).roundToInt() - 1; val oy = ((cy - r - 1) * s).roundToInt() - 1
        for (j in 0 until n) for (i in 0 until n) { val col = t.d[j * n + i]; if (col ushr 24 != 0) b.pf(ox + i, oy + j, col) }
    }

    private fun drawBg(look: BoothLook) {
        val b = bg; b.clear()
        val room = Scenery.room(look.wall)
        if (room != null) b.blit(room, 0, 0) else {
            b.rect(0, 0, W, 120, hex(0x3A2436)); b.rect(0, 86, W, 34, hex(0x4A2C1C)); b.rect(0, 120, W, 30, hex(0x5A3620))
        }
        // the favourite's poster, behind its frame
        // Exactly in the frame's window, as tools/scene.py measured it; the frame's rim covers the edges.
        val (wx, wy, ww, wh) = Scenery.poster
        if (look.poster != null) b.blitScaled(look.poster, wx, wy, ww, wh) else b.rect(wx, wy, ww, wh, hex(0x2A1A26))
        Scenery.pic("frame")?.let { b.blit(it.buf, it.x, it.y) }
        // the bulb on its cord; none under the sky
        if (!look.outdoor) { b.line(76, 0, 76, 11, hex(0x140A10)); b.rect(74, 11, 5, 3, hex(0x4A4048)); b.ell(76, 16, 2, 2, hex(0xE8D8A0)) }
        fun sprite(slot: Slot) { look.on(slot)?.sprite?.let { Scenery.pic(it) }?.let { b.blit(it.buf, it.x, it.y) } }
        sprite(Slot.CLOCK); sprite(Slot.RUG); sprite(Slot.PLANT)
        if (look.on(Slot.LIGHTS) == Thing.FLAGS) flags(b)
        (if (look.on(Slot.PROJECTOR) == Thing.GOLD_PROJECTOR) Scenery.gold("projector") else Scenery.pic("projector"))?.let { b.blit(it.buf, it.x, it.y) }
        // the cans, last films on top
        val stack = Scenery.pic("cans")
        if (stack != null) b.blit(stack.buf, stack.x, stack.y) else {
            val cols = (List(4) { hex(0x6A5A62) } + look.cans).takeLast(4)
            for (k in 0 until 4) Icons.can(b, 80.0 + if (k % 2 == 1) 1 else -1, 136.0 - k * 5, cols[k])
        }
        sprite(Slot.SEAT); sprite(Slot.SNACK)
        when (val sign = look.on(Slot.SIGN)) {
            Thing.MARQUEE -> marqueeBox(b)
            null -> {}
            else -> { neon(b, sign, hex(0x5A2A44), look.ru); if (sign != Thing.NEON_STAR) { b.rect(123, 23, 23, 1, hex(0x2A1A22)); b.rect(123, 32, 23, 1, hex(0x2A1A22)) } }
        }
    }

    /** The neon's letters (or its star) in [c]. */
    private fun neon(b: Buf, sign: Thing, c: Int, ru: Boolean) {
        val glyphs = when (sign) {
            Thing.NEON_KINO -> if (ru) KINO else FILM
            Thing.NEON_STAR -> listOf(STAR)
            else -> if (ru) NEON else HUSH
        }
        val top = if (sign == Thing.NEON_STAR) 23 else 26
        var x = if (sign == Thing.NEON_STAR) 130 else 126
        for (g in glyphs) { g.forEachIndexed { y, row -> row.forEachIndexed { i, ch -> if (ch == '1') b.p(x + i, top + y, c) } }; x += g[0].length + 1 }
    }

    /** The wire the lights hang on, on the fine grid. */
    private fun wire(b: Buf) {
        for (fx in 2 * F until 156 * F) { val x = fx / F.toDouble(); b.pf(fx, (wireY(x) * F).roundToInt(), hex(0x24141C)) }
    }
    private fun wireY(x: Double) = 4 + 4 * sin(Math.PI * ((x % 52) / 52.0))

    /** Bunting on the wire where the lights would hang: little cloth flags, no glow. */
    private fun flags(b: Buf) {
        val cs = intArrayOf(hex(0xD8463E), hex(0xF0C048), hex(0x3E9AC8), hex(0x6AB85A), hex(0xE8E0D0))
        wire(b)
        for ((k, x) in (5 until 154 step 7).withIndex()) {
            val y = wireY(x.toDouble()).roundToInt() + 1
            val c = cs[k % cs.size]; val d = mix(c, hex(0x140810), .35f)
            for (j in 0 until 5) { val half = (5 - j) / 2; for (i in -half..half) b.p(x + i, y + j, if (i == -half) d else c) }
        }
    }

    /** The marquee's box: a dark board in a brass rim on two little brackets. */
    private fun marqueeBox(b: Buf) {
        b.rect(MQ_X - 1, MQ_Y - 1, MQ_W + 2, MQ_H + 2, hex(0x2A1408)); b.rect(MQ_X, MQ_Y, MQ_W, MQ_H, hex(0x8A6420)); b.rect(MQ_X + 2, MQ_Y + 2, MQ_W - 4, MQ_H - 4, hex(0x120A0E))
    }

    private val marqueeText = HashMap<String, Pair<BooleanArray, Int>>()
    /** [text] as lit fine pixels, [MQ_H] - 4 art pixels tall: a mask and its width. */
    private fun textMask(text: String): Pair<BooleanArray, Int> = marqueeText.getOrPut(text) {
        val h = (MQ_H - 4) * F
        val paint = android.graphics.Paint().apply {
            isAntiAlias = false; textSize = h * 1.0f; color = android.graphics.Color.WHITE
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        val w = max(1, kotlin.math.ceil(paint.measureText(text)).toInt())
        val bmp = androidx.core.graphics.createBitmap(w, h)
        // capitals fill the board: their baseline on its bottom
        android.graphics.Canvas(bmp).drawText(text, 0f, h - 1f, paint)
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h); bmp.recycle()
        BooleanArray(w * h) { (px[it] ushr 24) > 128 } to w
    }

    /** The marquee lit: running bulbs round the rim and the name crawling across. */
    private fun marquee(b: Buf, look: BoothLook, t: Double) {
        val bulbs = ArrayList<Pair<Int, Int>>()
        for (x in MQ_X + 1 until MQ_X + MQ_W step 3) { bulbs += x to MQ_Y; bulbs += x to MQ_Y + MQ_H - 1 }
        for (y in MQ_Y + 3 until MQ_Y + MQ_H - 2 step 3) { bulbs += MQ_X to y; bulbs += MQ_X + MQ_W - 1 to y }
        val step = (t * 4).toInt()
        for ((i, p) in bulbs.withIndex()) b.p(p.first, p.second, if ((i + step) % 3 == 0) hex(0x8A6420) else hex(0xFFE8A0))
        val text = (look.sign.ifBlank { if (look.ru) "КИНО" else "CINEMA" }).uppercase() + "  ·  "
        val (mask, w) = textMask(text)
        val h = (MQ_H - 4) * F
        val x0 = (MQ_X + 2) * F; val y0 = (MQ_Y + 2) * F; val vw = (MQ_W - 4) * F
        val off = (t * 10 * F).toInt() % w
        for (fx in 0 until vw) {
            val col = (fx + off) % w
            for (fy in 0 until h) if (mask[fy * w + col]) b.pf(x0 + fx, y0 + fy, hex(0xFFC840))
        }
    }

    /** How high the pet sits on [seat]: the cushion of each. */
    private fun sitAt(seat: Thing?): Int = when (seat) { Thing.SOFA -> 127; Thing.BEANBAG -> 125; else -> 128 }

    /** How lit each fine pixel is, dithered on the fine grid. */
    private fun lightMap(mode: String, neon: Boolean, outdoor: Boolean): FloatArray = lights.getOrPut("$mode$neon$outdoor${port.joinToString()}") {
        val fw = W * F; val fh = H * F
        val L = FloatArray(fw * fh)
        val amb = when (mode) { "eve" -> if (outdoor) .78 else .74; "seance" -> .24; else -> .19 }   // the evening room is lit well enough to see (#43)
        val (lx, ly) = LENS; val (px, py) = portC
        for (fy in 0 until fh) for (fx in 0 until fw) {
            val x = (fx + .5) / F; val y = (fy + .5) / F
            var l = amb
            if (mode == "eve") l += if (outdoor) .3 * (1 - y / 150.0) else .8 * max(0.0, 1 - hypot(x - 76.0, (y - 16) * 1.1) / 150).pow(1.1)
            if (mode == "seance") {
                l += .55 * max(0.0, 1 - hypot(x - 22.0, y - 70.0) / 38).pow(1.5)
                if (x > lx) { val tt = (x - lx) / (px - lx); val yc = ly + (py - ly) * tt; l += .4 * max(0.0, 1 - abs(y - yc) / (9 + 16 * tt)) }
                l += .45 * max(0.0, 1 - hypot(x - px, y - py) / 30).pow(1.3)
            }
            if (neon && mode != "eve") l += .35 * max(0.0, 1 - hypot(x - 136.0, y - 28.0) / 34).pow(1.4)
            val v = min(1.12, l) * 12; val f = kotlin.math.floor(v)
            L[fy * fw + fx] = ((f + if (dith(fx, fy, v - f)) 1 else 0) / 12).toFloat()
        }
        L
    }

    private fun light(b: Buf, L: FloatArray) {
        val d = b.d
        for (i in d.indices) {
            val l = L[i]; val c = d[i]
            val r = Buf.ch(c, 16); val g = Buf.ch(c, 8); val bl = Buf.ch(c, 0)
            d[i] = if (l >= 1f) rgb((r * l).toInt(), (g * l).toInt(), (bl * l).toInt())
            else rgb((r * l + 12 * (1 - l)).toInt(), (g * l + 6 * (1 - l)).toInt(), (bl * l + 20 * (1 - l)).toInt())
        }
    }

    private fun glow(b: Buf, look: BoothLook, t: Double, mode: String) {
        if (look.on(Slot.LIGHTS) == Thing.LANTERNS) lanterns(b, t)
        if (look.on(Slot.LIGHTS) == Thing.GARLAND) {
            val cs = intArrayOf(hex(0xFF5A6A), hex(0xFFD84A), hex(0x6AD0FF), hex(0x8AFF7A))
            // The wire on the fine grid, the bulbs a little rounder.
            for (fx in 2 * F until 156 * F) {
                val x = fx / F.toDouble()
                val y = 4 + 4 * sin(Math.PI * ((x % 52) / 52.0))
                b.pf(fx, (y * F).roundToInt(), hex(0x24141C))
            }
            for (x in 4 until 156 step 8) {
                val y = 4 + 4 * sin(Math.PI * ((x % 52) / 52.0))
                val i = (x shr 3) % 4
                val on = if (mode == "night") ((t * 1.5).toInt() + i) % 4 == 0 else ((t * 2).toInt() + i) % 4 != 0
                val c = if (on) cs[i] else mix(cs[i], hex(0x140810), .6f)
                val fx = x * F; val fy = (y * F).roundToInt() + 1
                for (j in 0 until 5) for (k in 0 until 4) if (!(j == 4 && (k == 0 || k == 3))) b.pf(fx + k - 1, fy + j, c)
                if (on) { b.pf(fx, fy + 1, hex(0xFFFFFF)); for (j in -2..6) for (k in -3..5) if (b.getF(fx + k, fy + j) != 0) b.pf(fx + k, fy + j, cs[i], .12f) }
            }
        }
        when (val sign = look.on(Slot.SIGN)) {
            Thing.MARQUEE -> marquee(b, look, t)
            null -> {}
            else -> neon(b, sign, if ((t * 7).toInt() % 37 == 0) hex(0x5A2A44) else when (sign) { Thing.NEON_STAR -> hex(0xFFE07A); Thing.NEON_KINO -> hex(0x7AE8FF); else -> hex(0xFF7AB0) }, look.ru)
        }
        if (mode == "eve" && !look.outdoor) { b.ell(76, 16, 2, 2, hex(0xFFF8D0)); b.p(75, 15, hex(0xFFFFFF)) }
        if (look.seance != null) {
            val fl = .82 + .18 * sin(t * 37) * sin(t * 13)
            val fw = W * F
            val beam = beam(portC)
            for (i in beam.indices) { val a = beam[i]; if (a > 0f) { val x = i % fw; val y = i / fw; if (dith(x, y, a * fl)) b.pf(x, y, if (a > .45f) hex(0xFFF8DC) else hex(0xF0DCA0)) } }
            val (lx, ly) = LENS; val (px, py) = portC
            for (m in motes) {
                m.t += m.v * .09; if (m.t > 1) m.t = 0.0
                val x = lx + 4 + m.t * (px - lx - 6); val t2 = (x - lx) / (px - lx); val y = ly + (py - ly) * t2 + m.o * (3 + 6 * t2) + sin(t * 2 + m.v * 100)
                b.pf((x * F).roundToInt(), (y * F).roundToInt(), hex(0xFFFFFF))
            }
            b.rect(port[0], port[1], port[2], port[3], mix(hex(look.seance.color.toLong()), hex(0xFFFFFF), (.25 + .35 * abs(sin(t * 3.1))).toFloat()))
        }
    }

    /** Paper lanterns on the wire, swaying a little, lit from inside. */
    private fun lanterns(b: Buf, t: Double) {
        val cs = intArrayOf(hex(0xFF8A3A), hex(0xF04848), hex(0xFFC848), hex(0xFF6A9A))
        wire(b)
        for ((k, x) in (10 until 150 step 18).withIndex()) {
            val y = wireY(x.toDouble())
            val cx = x + sin(t * 1.3 + k) * .6; val cy = y + 6
            val c = cs[k % cs.size]
            for (j in -9..9) for (i in -9..9) {
                val d = hypot(i.toDouble(), j * 1.2)
                if (d in 4.5..9.0) { val fx = ((cx + i) * F).roundToInt(); val fy = ((cy + j) * F).roundToInt(); if (dith(fx, fy, .3 * (1 - d / 9))) b.pf(fx, fy, c, .6f) }
            }
            b.line(x, y.roundToInt(), cx.roundToInt(), (cy - 3).roundToInt(), hex(0x24141C))
            b.el(cx, cy, 4.0, 3.2, mix(c, hex(0x2A1010), .25f))
            b.el(cx, cy, 3.4, 2.6, c)
            b.el(cx - .5, cy - .3, 1.8, 1.4, mix(c, hex(0xFFF4C0), .6f))
            b.rect(cx.roundToInt() - 1, (cy - 3.6).roundToInt(), 3, 1, hex(0x3A2418)); b.rect(cx.roundToInt() - 1, (cy + 3.2).roundToInt(), 3, 1, hex(0x3A2418))
        }
    }

    companion object {
        /** The marquee's box on the wall, in art pixels. */
        private const val MQ_X = 121
        private const val MQ_Y = 20
        private const val MQ_W = 36
        private const val MQ_H = 13
        private val KINO = listOf(listOf("1001", "1010", "1100", "1010", "1001"), listOf("1001", "1011", "1101", "1001", "1001"),
            listOf("1001", "1001", "1111", "1001", "1001"), listOf("0110", "1001", "1001", "1001", "0110"))
        private val FILM = listOf(listOf("111", "100", "110", "100", "100"), listOf("111", "010", "010", "010", "111"),
            listOf("100", "100", "100", "100", "111"), listOf("10001", "11011", "10101", "10001", "10001"))
        private val STAR = listOf("000010000", "000101000", "111000111", "100000001", "010000010", "001000100", "010010010", "010101010", "011000110")
        const val W = 174
        const val H = 150
        const val F = Buf.FINE
        const val CHAIR_X = 113.0
        const val POSTER_X = 92
        private val NEON = listOf(listOf("111", "010", "010", "010", "010"), listOf("1001", "1011", "1101", "1001", "1001"),
            listOf("10101", "10101", "10101", "10101", "11111"), listOf("111", "100", "110", "100", "111"))
        private val HUSH = listOf(listOf("101", "101", "111", "101", "101"), listOf("101", "101", "101", "101", "111"),
            listOf("111", "100", "111", "001", "111"), listOf("101", "101", "111", "101", "101"))
        /** Where the beam leaves the lens and where it goes in the port, in art pixels. */
        private val LENS: Pair<Double, Double> by lazy { Scenery.at("lens")?.let { it[0].toDouble() to it[1].toDouble() } ?: (66.0 to 72.0) }
        private val beams = HashMap<Pair<Double, Double>, FloatArray>()
        /** The projector's beam from the lens to the port, how bright each fine pixel is. */
        private fun beam(to: Pair<Double, Double>): FloatArray = synchronized(beams) { beams.getOrPut(to) {
            val fw = W * F; val fh = H * F
            val (lx, ly) = LENS; val (px, py) = to
            FloatArray(fw * fh).also { B ->
                for (fx in (lx * F).toInt() until (px * F).toInt()) {
                    val x = fx / F.toDouble()
                    val t = (x - lx) / (px - lx); val yc = ly + (py - ly) * t; val hw = 1.5 + 4 * t
                    for (fy in ((yc - hw - 1) * F).toInt()..((yc + hw + 1) * F).toInt()) {
                        if (fy !in 0 until fh) continue
                        val d = abs(fy / F.toDouble() - yc)
                        if (d <= hw + .5) B[fy * fw + fx] = (.62 * (1 - d / (hw + 1.5)) * (1 - .35 * t)).toFloat()
                    }
                }
            }
        } }
    }
}
