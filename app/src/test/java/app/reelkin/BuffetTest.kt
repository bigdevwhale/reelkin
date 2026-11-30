package app.reelkin

import app.reelkin.data.Genre
import app.reelkin.data.Settings
import app.reelkin.data.Ticket
import app.reelkin.domain.Cinema
import app.reelkin.domain.Copies
import app.reelkin.domain.Quests
import app.reelkin.domain.Room
import app.reelkin.domain.Slot
import app.reelkin.domain.Swaps
import app.reelkin.domain.Thing
import app.reelkin.domain.buy
import app.reelkin.domain.place
import app.reelkin.domain.placed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #30: places for things, rooms, copies and swapped tasks. */
class BuffetTest {
    private fun cin(s: Settings, t: List<Ticket> = emptyList(), now: Long = 0) = Cinema(emptyList(), t, emptyList(), s, now)

    @Test fun thingsBoughtBeforeStandOnTheirPlacesUntilSetByHand() {
        // 2.x: everything bought stood in the booth.
        val old = Settings(bought = setOf("GARLAND", "CHAIR", "CLOCK", "WALL_GREEN"))
        assertEquals(mapOf(Slot.LIGHTS to Thing.GARLAND, Slot.SEAT to Thing.CHAIR, Slot.CLOCK to Thing.CLOCK), placed(old))
        // A new thing takes its place; the old one stays bought, in the cupboard.
        val sofa = old.copy(spent = 100).buy(Thing.SOFA)
        assertEquals(Thing.SOFA, placed(sofa)[Slot.SEAT])
        assertTrue("CHAIR" in sofa.bought)
        assertEquals(100 + Thing.SOFA.price, sofa.spent)
        // Putting up what's yours is free; taking down leaves the place empty, not back to the 2.x thing.
        val chairAgain = sofa.buy(Thing.CHAIR)
        assertEquals(sofa.spent, chairAgain.spent)
        assertEquals(Thing.CHAIR, placed(chairAgain)[Slot.SEAT])
        assertNull(placed(chairAgain.place(Slot.SEAT, null))[Slot.SEAT])
        // A place can't show a thing that isn't bought.
        assertNull(placed(Settings(placed = mapOf("SEAT" to "SOFA")))[Slot.SEAT])
        // Every place has its first thing, and only trophies are dear.
        assertEquals(Slot.entries.toSet() - Slot.PROJECTOR, Thing.entries.filter { it.first }.map { it.slot }.toSet())
        assertEquals(setOf(Thing.MARQUEE, Thing.GOLD_PROJECTOR), Thing.entries.filter { it.trophy }.toSet())
    }

    @Test fun aRoomIsTheBoothUntilBought() {
        assertEquals(Room.BOOTH, cin(Settings(room = "ROOF")).room)
        val c = cin(Settings(room = "ROOF", bought = setOf("ROOM_ROOF"), wall = "GREEN"))
        assertEquals(Room.ROOF, c.room)
        assertEquals("room_roof", c.backdropFile)
        // Back in the booth, its wallpaper is there again.
        assertEquals("room", cin(Settings(bought = setOf("ROOM_ROOF"), wall = "GREEN")).backdropFile)
    }

    @Test fun copiesGetDearerAndLovedOnesCostHalf() {
        assertEquals(20, Copies.price(0, false))
        assertEquals(10, Copies.price(0, true))
        assertEquals(45, Copies.price(5, false))
        assertEquals(150, Copies.price(100, false))
        assertEquals(75, Copies.price(100, true))
        val t = listOf(
            Ticket(id = 1, title = "Alien", genre = Genre.SCIFI, at = 1),
            Ticket(id = 2, title = "Heat", genre = Genre.NOIR, at = 2, stars = 5),
            Ticket(id = 3, title = "alien ", genre = Genre.SCIFI, at = 3, rewatch = true),
        )
        val c = cin(Settings(), t)
        // A rewatch is the same copy, the latest stub first.
        assertEquals(listOf(3L, 2L), c.copiesToBuy.map { it.id })
        assertTrue(c.loved(t[0]))
        assertEquals(10, c.copyPrice(t[1]))
        val owned = cin(Settings(copies = listOf("heat"), framed = "heat"), t)
        assertEquals(listOf(2L), owned.copies.map { it.id })
        assertEquals(listOf(3L), owned.copiesToBuy.map { it.id })
        assertEquals(2L, owned.framed?.id)
        // A frame left on a copy that isn't bought shows the favourite.
        assertEquals(2L, cin(Settings(framed = "alien"), t).framed?.id)
    }

    @Test fun aSwappedTaskGivesWayToTheNextInLine() {
        val c = cin(Settings())
        val week = c.weekId
        val first = c.quests.map { it.q }
        assertEquals(3, first.size)
        assertEquals(Quests.order(week).take(3), first)
        val swapped = cin(Settings(swapped = setOf("$week:${first[1].name}")))
        assertEquals(listOf(first[0], first[2], Quests.order(week)[3]), swapped.quests.map { it.q })
        assertEquals(30, swapped.swapPrice)
        assertEquals(15, Swaps.price(0))
        // Swaps of another week don't count.
        assertEquals(15, cin(Settings(swapped = setOf("1999-1:FILMS"))).swapPrice)
        // With only three left there's nothing to swap for.
        val six = Quests.order(week).take(6).map { "$week:${it.name}" }.toSet()
        val left = cin(Settings(swapped = six))
        assertFalse(left.quests.any { Quests.canSwap(left, it) })
        assertTrue(c.quests.all { Quests.canSwap(c, it) })
    }
}
