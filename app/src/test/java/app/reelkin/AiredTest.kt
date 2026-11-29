package app.reelkin

import app.reelkin.data.DAY
import app.reelkin.data.Kind
import app.reelkin.data.SeasonPlan
import app.reelkin.data.Seasons
import app.reelkin.data.Title
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Episodes not out yet can't go on the projector (#28): «Dexter: Resurrection», season 2, one a week from 30 October 2026. */
class AiredTest {
    private val oct30 = Seasons.parseDay("2026-10-30")!!
    private val days = (0 until 10).map { oct30 + it * 7 * DAY }
    private val plan = Seasons.encode(listOf(SeasonPlan(1, 10, Seasons.parseDay("2025-07-11")), SeasonPlan(2, 10, oct30, days)), now = Seasons.parseDay("2026-11-29")!!)

    private fun dexter(episode: Int) = Title(kind = Kind.SERIES, title = "Dexter: Resurrection", season = 2, episode = episode, perSeason = 10, plan = plan)

    @Test
    fun daysSurviveTheLine() {
        val back = Seasons.decode(plan)
        assertEquals(days, back.first { it.n == 2 }.days)
        assertTrue(back.first { it.n == 1 }.days.isEmpty())
    }

    @Test
    fun fiveOutOnNovember29() {
        val now = Seasons.parseDay("2026-11-29")!! + 12 * 3_600_000L
        assertEquals(5, Seasons.aired(dexter(5), now = now))
        assertTrue("episode 6 isn't out", Seasons.notOut(dexter(5), now))
        assertFalse("episode 5 is", Seasons.notOut(dexter(4), now))
        assertEquals(Seasons.parseDay("2026-12-04"), Seasons.nextDay(dexter(5), now))
        // on its day it's out
        assertFalse(Seasons.notOut(dexter(5), Seasons.parseDay("2026-12-04")!! + 3_600_000L))
    }

    @Test
    fun oldPlansHoldNothingBack() {
        val old = dexter(5).copy(plan = "1:10:20280;2:10:20756")
        assertNull(Seasons.aired(old))
        assertFalse(Seasons.notOut(old))
        assertFalse(Seasons.hasDays(old))
    }
}
