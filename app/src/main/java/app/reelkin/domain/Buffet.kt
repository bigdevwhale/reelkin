package app.reelkin.domain

import app.reelkin.data.Settings
import app.reelkin.data.Ticket

/** A place in the booth: it shows one thing at a time (#30), so the room never fills up with junk. */
enum class Slot { LIGHTS, SEAT, SIGN, SNACK, RUG, PLANT, CLOCK, PROJECTOR }

/**
 * Things for the booth, bought with popcorn. The first seven are the ones of 2.x, each the first thing of its place;
 * [sprite] is its picture in resources/booth, null for what's drawn in code. A thing bought stays yours: taking it
 * away only puts it back in the cupboard.
 */
enum class Thing(val price: Int, val slot: Slot, val sprite: String? = null) {
    GARLAND(40, Slot.LIGHTS), CHAIR(60, Slot.SEAT, "chair"), NEON(50, Slot.SIGN), POPCORN(80, Slot.SNACK, "popcorn"),
    RUG(70, Slot.RUG, "rug"), PLANT(60, Slot.PLANT, "plant"), CLOCK(90, Slot.CLOCK, "clock"),
    FLAGS(45, Slot.LIGHTS), LANTERNS(70, Slot.LIGHTS),
    SOFA(120, Slot.SEAT, "sofa"), BEANBAG(75, Slot.SEAT, "beanbag"),
    NEON_KINO(60, Slot.SIGN), NEON_STAR(70, Slot.SIGN),
    SODA(100, Slot.SNACK, "soda"), CANDY(90, Slot.SNACK, "candy"),
    FILM_RUG(80, Slot.RUG, "film_rug"), RUNNER(65, Slot.RUG, "runner"),
    CACTUS(50, Slot.PLANT, "cactus"), FICUS(85, Slot.PLANT, "ficus"),
    CUCKOO(110, Slot.CLOCK, "cuckoo"), SUNBURST(100, Slot.CLOCK, "sunburst"),
    // Trophies: dear, for when the rest is bought.
    MARQUEE(600, Slot.SIGN), GOLD_PROJECTOR(1500, Slot.PROJECTOR);

    /** One of 2.x: shown on its place until the place is set by hand. */
    val first: Boolean get() = ordinal <= CLOCK.ordinal
    val trophy: Boolean get() = price >= TROPHY

    companion object {
        const val TROPHY = 500
        fun of(name: String?): Thing? = entries.firstOrNull { it.name == name }
    }
}

/** Where the cinema is: the booth from the start, the rest bought. [file] is its picture in resources/booth. */
enum class Room(val price: Int, val file: String?) {
    BOOTH(0, null), ROOF(1200, "room_roof");

    val key: String get() = "ROOM_$name"
}

/** Weekly tasks swapped for another (#30): each swap of a week costs twice the one before. */
object Swaps {
    const val FIRST = 15

    fun price(swappedThisWeek: Int): Int = FIRST shl swappedThisWeek.coerceAtMost(8)
}

/**
 * Copies of films and seasons you've watched, kept in a collection that never fills up, like the records in Songling:
 * each costs more than the one before, up to [MAX]; one you loved (five stars, or watched again) costs half.
 */
object Copies {
    const val FIRST = 20
    const val STEP = 5
    const val MAX = 150

    fun price(owned: Int, loved: Boolean): Int = (FIRST + STEP * owned).coerceAtMost(MAX).let { if (loved) (it + 1) / 2 else it }

    /** A stub's copy: its title, the same for a rewatch and in any case. */
    fun key(t: Ticket): String = key(t.title)
    fun key(title: String): String = title.trim().lowercase()
}

/** Making the shiny of a pet that isn't one. */
const val SHINE = 800

/** The thing on [slot]: set by hand, or, until then, the 2.x thing bought for it. */
fun thingOn(s: Settings, slot: Slot): Thing? {
    val set = s.placed[slot.name]
    if (set != null) return Thing.of(set)?.takeIf { it.slot == slot && it.name in s.bought }
    return Thing.entries.firstOrNull { it.slot == slot && it.first && it.name in s.bought }
}

/** Every place with its thing. */
fun placed(s: Settings): Map<Slot, Thing> = Slot.entries.mapNotNull { sl -> thingOn(s, sl)?.let { sl to it } }.toMap()

/** Puts [t] on its place, taking off what stood there; null [t] on [slot] leaves the place empty. */
fun Settings.place(slot: Slot, t: Thing?): Settings = copy(placed = placed + (slot.name to (t?.name ?: "")))

fun Settings.buy(t: Thing): Settings = if (t.name in bought) place(t.slot, t) else copy(bought = bought + t.name, spent = spent + t.price).place(t.slot, t)
