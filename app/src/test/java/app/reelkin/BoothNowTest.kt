package app.reelkin

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.reelkin.data.Covers
import app.reelkin.data.DAY
import app.reelkin.data.Episode
import app.reelkin.data.Genre
import app.reelkin.data.Kind
import app.reelkin.data.Seance
import app.reelkin.data.Settings
import app.reelkin.data.Species
import app.reelkin.data.Status
import app.reelkin.data.Ticket
import app.reelkin.data.Title
import app.reelkin.domain.Cinema
import app.reelkin.domain.Mood
import app.reelkin.domain.Pets
import app.reelkin.domain.Picker
import app.reelkin.widget.BoothWidget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What's in the booth on the widget (#47), its pet's shape (#50), posters of torn stubs (#45, #49), the panda and the griffin (#39). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoothNowTest {
    private val app get() = ApplicationProvider.getApplicationContext<ReelkinApp>()
    private val now = 1_790_000_000_000L
    private val min = 60_000L

    private fun face(titles: List<Title> = emptyList(), tickets: List<Ticket> = emptyList(), episodes: List<Episode> = emptyList(), seance: Seance? = null) =
        BoothWidget.face(app, Cinema(titles, tickets, episodes, Settings(seance = seance), now), true)

    private fun show(started: Long, paused: Long = 0) = Seance("Дюна", 150, Genre.SCIFI, 2021, "США", null, 1, false, started, paused = paused)

    @Test fun theShowOnTheProjectorComesFirst() {
        val seen = Ticket(title = "Вчерашний", at = now - DAY)
        assertEquals("Дюна", face(tickets = listOf(seen), seance = show(now - 40 * min))!!.title)
        val p = face(tickets = listOf(seen), seance = show(now - 100 * min, paused = now - 60 * min))!!
        assertEquals("Антракт", p.eyebrow); assertTrue(p.note, "40" in p.note)
        // left on the projector since yesterday: forgotten, not showing
        assertEquals("Вчерашний", face(tickets = listOf(seen), seance = show(now - DAY))!!.title)
    }

    @Test fun thenWhatIsBeingWatched() {
        val s = Title(id = 7, kind = Kind.SERIES, title = "Сериал", status = Status.RUNNING, episode = 3, minutes = 45)
        val film = Title(id = 8, title = "Начатый", minutes = 120, frame = 50)
        val seen = Ticket(title = "Фильм", at = now - DAY)
        assertEquals("Сериал", face(listOf(s, film), listOf(seen), listOf(Episode(series = 7, season = 1, number = 3, minutes = 45, at = now - 60 * min)))!!.title)
        assertEquals("Фильм", face(listOf(s, film), listOf(seen), listOf(Episode(series = 7, season = 1, number = 3, minutes = 45, at = now - 3 * DAY)))!!.title)
        assertEquals("Начатый", face(listOf(s, film), listOf(seen.copy(at = now - 5 * DAY)))!!.title)
        assertNull(face())
    }

    @Test fun thePetKeepsItsShape() {
        val r = BoothWidget.fit(Bitmap.createBitmap(30, 60, Bitmap.Config.ARGB_8888), 10f, 20f, 40f)
        assertEquals(20f, r.width(), .01f); assertEquals(40f, r.height(), .01f)
        assertEquals(30f, r.centerX(), .01f); assertEquals(60f, r.bottom, .01f)
        val wide = BoothWidget.fit(Bitmap.createBitmap(60, 30, Bitmap.Config.ARGB_8888), 0f, 0f, 40f)
        assertEquals(40f, wide.width(), .01f); assertEquals(20f, wide.height(), .01f); assertEquals(40f, wide.bottom, .01f)
    }

    @Test fun aLogoIsNoBlackRectangle() {
        val logo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (x in 20 until 40) for (y in 20 until 40) logo.setPixel(x, y, Color.BLACK)
        val b = Covers.grounded(logo)
        assertTrue(Color.red(b.getPixel(2, 2)) > 200); assertEquals(Color.BLACK, b.getPixel(30, 30))
        logo.eraseColor(0); for (x in 20 until 40) for (y in 20 until 40) logo.setPixel(x, y, Color.WHITE)
        assertTrue(Color.red(Covers.grounded(logo).getPixel(2, 2)) < 80)
    }

    @Test fun aPosterForATornStub() = runBlocking {
        val c = app.container; val dao = c.db.dao()
        fun file(n: String) = java.io.File(Covers.dir(app), n).apply { writeBytes(byteArrayOf(1)) }
        val old = file("old.jpg"); file("one.jpg"); file("all.jpg"); file("film.jpg")
        val id = dao.insert(Title(kind = Kind.SERIES, title = "Знамения", status = Status.RUNNING, cover = "old.jpg"))
        for (n in 1..3) dao.insert(Ticket(title = "Знамения · сезон $n", season = true, past = n < 3, cover = "old.jpg"))
        dao.insert(Ticket(title = "Знамения", year = 1990, cover = null)); dao.insert(Ticket(title = "Знамения", year = 1990, rewatch = true, cover = null))
        suspend fun covers() = dao.ticketList().filter { it.season }.sortedBy { it.title }.map { it.cover }
        c.office.setCover(dao.ticketList().first { it.title.endsWith("сезон 1") }, "one.jpg")
        assertEquals(listOf("one.jpg", "old.jpg", "old.jpg"), covers())
        assertTrue(old.exists())
        c.office.setCover(dao.ticketList().first { it.title.endsWith("сезон 2") }, "all.jpg", all = true)
        assertEquals(listOf("all.jpg", "all.jpg", "all.jpg"), covers())
        assertEquals("all.jpg", dao.title(id)!!.cover)
        assertFalse(old.exists())
        // the film of the same name is another thing, and its two stubs go together
        assertTrue(dao.ticketList().filter { !it.season }.all { it.cover == null })
        c.office.setCover(dao.ticketList().first { !it.season }, "film.jpg")
        assertEquals(2, dao.ticketList().count { it.cover == "film.jpg" })
        assertNotNull(Covers.file(app, "film.jpg"))
    }

    @Test fun thePandaAndTheGriffinDoNotRunOut() {
        val films = (1..7).map { Ticket(id = it.toLong(), title = "Ф$it", year = 2020, country = "Дания", minutes = 100, at = now - (20 - it) * DAY) } +
            Ticket(id = 9, title = "Старый", year = 1985, country = "Дания", minutes = 100, at = now - 2 * DAY) + Ticket(id = 10, title = "Старый 2", year = 1986, country = "Дания", minutes = 100, at = now - DAY)
        val w = Cinema(emptyList(), films, emptyList(), Settings(), now).watches
        assertEquals(5, w.count { Pets.favourite(Species.REDPANDA, it) })
        assertEquals(1, w.count { it.newCountry })
        // two new decades and one more old film
        assertEquals(3, w.count { Pets.favourite(Species.GRIFFIN, it) })
    }

    @Test fun seriesForTonight() {
        val run = Title(id = 1, kind = Kind.SERIES, title = "Идёт", genre = Genre.HORROR, status = Status.RUNNING, minutes = 45)
        val wait = Title(id = 2, kind = Kind.SERIES, title = "Ждёт", genre = Genre.COMEDY, minutes = 25)
        val off = Title(id = 3, kind = Kind.SERIES, title = "Снят", genre = Genre.COMEDY, status = Status.SHELVED)
        val c = Cinema(listOf(run, wait, off), emptyList(), emptyList(), Settings(), now)
        assertEquals(listOf(2L, 1L), Picker.series(c, Mood.LAUGH, emptySet()).map { it.id })
        assertEquals(listOf(1L), Picker.series(c, Mood.FEAR, setOf(2L)).map { it.id })
    }
}
