package app.reelkin

import androidx.test.core.app.ApplicationProvider
import app.reelkin.data.Genre
import app.reelkin.data.Kind
import app.reelkin.data.Status
import app.reelkin.data.Title
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #41: a series watched to the end starts over, and the seasons watched again are rewatches. */
@RunWith(RobolectricTestRunner::class)
class RewatchTest {
    @Test fun aSeriesStartsOverAndItsSeasonsAreRewatches() = runBlocking {
        val c = ApplicationProvider.getApplicationContext<ReelkinApp>().container
        val dao = c.db.dao()
        val id = dao.insert(Title(kind = Kind.SERIES, title = "Пробный", genre = Genre.COMEDY, minutes = 20, perSeason = 2, status = Status.RUNNING))
        suspend fun s() = dao.titleList().first { it.id == id }
        assertFalse(c.office.episode(s(), true) != null)
        val first = c.office.episode(s(), true)!!
        assertFalse(first.rewatch)
        assertEquals(2, s().season)

        c.office.rewatch(s())
        assertEquals(1, s().season); assertEquals(0, s().episode); assertEquals(Status.RUNNING, s().status)
        c.office.episode(s(), true)
        val again = c.office.episode(s(), true)!!
        assertEquals(first.title, again.title)
        assertTrue(again.rewatch)
        // both rounds stay in the diary: four episodes, two stubs
        assertEquals(4, dao.episodes().first().count { it.series == id })
        assertEquals(2, dao.ticketList().count { it.title == first.title })
    }
}
