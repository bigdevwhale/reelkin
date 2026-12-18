package app.reelkin

import app.reelkin.data.Company
import app.reelkin.data.Counts
import app.reelkin.data.Goal
import app.reelkin.data.GoalKind
import app.reelkin.data.Period
import app.reelkin.data.Settings
import app.reelkin.data.Ticket
import app.reelkin.domain.Cinema
import app.reelkin.domain.Goals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Goals can count series too (#44). */
class GoalCountsTest {
    private val now = 1_800_000_000_000L
    private val tickets = listOf(
        Ticket(title = "Film", stars = 5, company = Company.TWO, at = now - 1000),
        Ticket(title = "Show · season 1", season = true, stars = 5, company = Company.TWO, at = now - 2000),
        Ticket(title = "Show · season 2", season = true, stars = 3, at = now - 3000),
    )
    private val c = Cinema(emptyList(), tickets, emptyList(), Settings(), now)

    @Test fun countsFilmsSeriesOrBoth() {
        val g = Goal(kind = GoalKind.FIVE_STARS, target = 5, period = Period.ONCE, created = 0)
        assertEquals(1, Goals.progress(c, g).have)
        assertEquals(1, Goals.progress(c, g.copy(counts = Counts.SERIES)).have)
        assertEquals(2, Goals.progress(c, g.copy(counts = Counts.ALL)).have)
        assertEquals(2, Goals.progress(c, Goal(kind = GoalKind.RATED, target = 5, period = Period.ONCE, created = 0, counts = Counts.SERIES)).have)
        // a goal that's about films only stays so whatever it says
        assertEquals(1, Goals.progress(c, Goal(kind = GoalKind.FILMS, target = 5, period = Period.ONCE, created = 0, counts = Counts.SERIES)).have)
    }

    @Test fun titlesSayWhatTheyCount() {
        val g = Goal(kind = GoalKind.COMPANY, target = 4, period = Period.MONTH)
        assertEquals("4 фильма не в одиночку за месяц", Goals.title(g, true))
        assertEquals("4 сезона не в одиночку за месяц", Goals.title(g.copy(counts = Counts.SERIES), true))
        assertEquals("4 фильма или сезона не в одиночку за месяц", Goals.title(g.copy(counts = Counts.ALL), true))
        assertTrue(Goals.title(Goal(kind = GoalKind.FIVE_STARS, target = 10, period = Period.YEAR), true).startsWith("10 фильмов на пять попкорнов"))
    }
}
