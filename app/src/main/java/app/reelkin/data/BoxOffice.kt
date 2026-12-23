package app.reelkin.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Every change to the cinema goes through here. */
class BoxOffice(private val ctx: Context, private val dao: CinemaDao, private val settings: SettingsStore) {
    suspend fun add(t: Title): Long = dao.insert(t)

    suspend fun update(t: Title) = dao.update(t)

    /**
     * Takes a title off for good. A series goes with everything it left (#26): its episodes and its season stubs, so
     * nothing of it stays in the statistics, the pets' food or the goals.
     */
    suspend fun remove(t: Title) {
        dao.delete(t)
        if (t.kind == Kind.SERIES) {
            dao.deleteEpisodesOf(t.id)
            val seasons = dao.ticketList().filter { it.season && Seasons.stubOf(it.title, t.title) }
            if (seasons.isNotEmpty()) dao.deleteTickets(seasons)
            val kept = (dao.ticketList().mapNotNull { it.cover } + dao.titleList().mapNotNull { it.cover }).toHashSet()
            for (c in (seasons.mapNotNull { it.cover } + listOfNotNull(t.cover)).toSet()) if (c !in kept) Covers.delete(ctx, c)
            return
        }
        if (t.cover != null && dao.ticketList().none { it.cover == t.cover }) Covers.delete(ctx, t.cover)
    }

    /** Episodes left behind by series deleted before 2.10.0 (#26): they still counted in the statistics. */
    suspend fun dropOrphanEpisodes() = dao.deleteOrphanEpisodes()

    /** Tears a stub; a film from the bill leaves it, a running seance ends. Returns the stub with its id. */
    suspend fun tear(t: Ticket, from: Long?): Ticket {
        val title = from?.let { dao.title(it) }
        val tk = if (title != null && t.director.isEmpty()) t.copy(director = title.director, cast = title.cast) else t
        val id = dao.insert(tk)
        if (title != null && title.kind == Kind.FILM) dao.delete(title)
        settings.update { it.copy(seance = null) }
        return tk.copy(id = id)
    }

    suspend fun update(t: Ticket) = dao.update(t)

    /**
     * Gives a torn stub another poster (#45, #49). Stubs of the same film change with it; a season changes alone,
     * or with [all] every season of its series and the series itself. The old picture goes once nothing shows it.
     */
    suspend fun setCover(t: Ticket, cover: String, all: Boolean = false) {
        val series = t.title.substringBeforeLast(" · ")
        val stubs = dao.ticketList().filter {
            it.id == t.id || if (t.season) all && it.season && Seasons.stubOf(it.title, series) else !it.season && it.title == t.title && it.year == t.year
        }
        val titles = if (t.season && all) dao.titleList().filter { it.kind == Kind.SERIES && it.title == series } else emptyList()
        for (o in stubs) dao.update(o.copy(cover = cover))
        for (o in titles) dao.update(o.copy(cover = cover))
        val kept = (dao.ticketList().mapNotNull { it.cover } + dao.titleList().mapNotNull { it.cover } + listOfNotNull(settings.now().seance?.cover)).toHashSet()
        for (c in (stubs.mapNotNull { it.cover } + titles.mapNotNull { it.cover }).toSet()) if (c !in kept) Covers.delete(ctx, c)
    }

    suspend fun remove(t: Ticket) {
        dao.delete(t)
        if (t.cover != null && dao.ticketList().none { it.cover == t.cover }) Covers.delete(ctx, t.cover)
    }

    /**
     * One more episode of a series. The last one of a season tears a season stub; returns it, or
     * null for an ordinary episode. [at]: when it was watched, now or earlier.
     */
    suspend fun episode(s: Title, ru: Boolean, at: Long = System.currentTimeMillis()): Ticket? {
        dao.insert(Episode(series = s.id, season = s.season, number = s.episode + 1, minutes = s.minutes, at = at))
        val n = s.episode + 1
        if (n < s.perSeason) { dao.update(s.copy(episode = n, cliff = false, status = Status.RUNNING)); return null }
        val name = s.title + if (ru) " · сезон ${s.season}" else " · season ${s.season}"
        // a season torn before is being watched again (#41): its stub is a rewatch, as a film's would be
        val again = dao.ticketList().any { it.season && (it.title == "${s.title} · сезон ${s.season}" || it.title == "${s.title} · season ${s.season}") }
        val stub = Ticket(title = name, season = true, year = s.year, country = s.country,
            genre = s.genre, sub = s.sub, also = s.also, minutes = s.minutes * s.perSeason, stars = 0, cover = s.cover, at = at, rewatch = again)
        val id = dao.insert(stub)
        // The next season takes its length from the catalogue, and waits in the cupboard if it isn't out yet.
        val next = s.season + 1
        val out = Seasons.air(s, next).let { it == Air.Out || it == Air.Unknown }
        dao.update(s.copy(season = next, episode = 0, cliff = false, status = if (out) Status.RUNNING else Status.SHELVED, perSeason = Seasons.episodes(s, next) ?: s.perSeason))
        return stub.copy(id = id)
    }

    /**
     * Notes down the seasons of [s] before [before] that have no stub, as watched long ago: stubs that only stay in
     * the diary ([Ticket.past]), each with its own length from the catalogue, a minute apart just before [at].
     * Returns how many.
     */
    suspend fun earlierSeasons(s: Title, before: Int, ru: Boolean, at: Long): Int {
        val torn = dao.ticketList().filter { it.season }.map { it.title }.toHashSet()
        val missing = (1 until before).filter { n -> "${s.title} · сезон $n" !in torn && "${s.title} · season $n" !in torn }
        dao.insertTickets(missing.map { n ->
            Ticket(title = s.title + if (ru) " · сезон $n" else " · season $n", season = true, past = true, year = s.year, country = s.country,
                genre = s.genre, sub = s.sub, also = s.also, minutes = s.minutes * (Seasons.episodes(s, n) ?: s.perSeason), cover = s.cover,
                director = s.director.takeIf { it != "?" } ?: "", cast = s.cast, at = at - (before - n) * 60_000L)
        })
        return missing.size
    }

    suspend fun setPlan(id: Long, show: String?, plan: String, at: Long = System.currentTimeMillis()) = dao.setPlan(id, plan, at, show)

    /**
     * Writes an import, leaving out what's already here: stubs imported before (by [Ticket.ref]),
     * stubs with the same name and year, and series already on the bill. Returns what was written,
     * with the ids the posters will need.
     */
    suspend fun import(loot: Loot): Imported {
        val tickets = dao.ticketList()
        val refs = tickets.mapNotNull { it.ref }.toHashSet()
        val names = tickets.map { key(it.title, it.year) }.toHashSet()
        val bill = dao.titleList().map { key(it.title, null) + it.kind }.toHashSet()
        var stubs = 0; var titles = 0
        val covers = ArrayList<Triple<CoverHint, List<Long>, List<Long>>>()
        for (h in loot.hauls) {
            val fresh = h.stubs.filter { (it.ref == null || it.ref !in refs) && key(it.title, it.year) !in names }
            val tIds = dao.insertTickets(fresh)
            fresh.forEach { it.ref?.let(refs::add); names += key(it.title, it.year) }
            var titleId: Long? = null
            if (h.title != null && key(h.title.title, null) + h.title.kind !in bill) {
                titleId = dao.insert(h.title)
                bill += key(h.title.title, null) + h.title.kind
                if (h.episodes.isNotEmpty()) dao.insertEpisodes(h.episodes.map { it.copy(series = titleId) })
                titles++
            }
            stubs += tIds.size
            if (h.cover != null && (tIds.isNotEmpty() || titleId != null)) covers += Triple(h.cover, listOfNotNull(titleId), tIds)
        }
        return Imported(stubs, titles, covers)
    }

    class Imported(val stubs: Int, val titles: Int, val covers: List<Triple<CoverHint, List<Long>, List<Long>>>)

    private fun key(title: String, year: Int?) = title.trim().lowercase().replace('ё', 'е') + "|" + (year ?: "")

    /** Posters for what was imported, a few at a time; slow, so it runs after the import is already on screen. */
    suspend fun fillCovers(jobs: List<Triple<CoverHint, List<Long>, List<Long>>>): Int = coroutineScope {
        val gate = Semaphore(4)
        // Found posters are written a batch at a time: every write redraws the screens, and a thousand of them one by one stall the app.
        val found = ArrayList<Triple<String, List<Long>, List<Long>>>()
        val lock = Any()
        var got = 0
        suspend fun flush() {
            val batch = synchronized(lock) { found.toList().also { found.clear() } }
            if (batch.isEmpty()) return
            dao.coverAll(batch)
        }
        val writer = launch { while (true) { kotlinx.coroutines.delay(3_000); flush() } }
        jobs.map { (hint, titles, tickets) ->
            launch(Dispatchers.IO) {
                gate.withPermit {
                    val name = posterBytes(hint)?.let { Covers.save(ctx, it) } ?: return@withPermit
                    synchronized(lock) { found += Triple(name, titles, tickets); got++ }
                }
            }
        }.joinAll()
        writer.cancel()
        flush()
        got
    }

    /** A poster from the first source that has one: the address given, then Wikipedia's articles, then a guess by name. */
    private suspend fun posterBytes(hint: CoverHint): ByteArray? {
        hint.url?.let { Catalog.picture(it) }?.let { return it }
        Catalog.posterOf(hint.ruwiki, hint.enwiki)?.let { Catalog.picture(it) }?.let { return it }
        return hint.name?.let { Catalog.posterFor(it, hint.year, hint.series) }?.let { Catalog.picture(it) }
    }

    /**
     * Posters for stubs brought from Kinopoisk without one, by the Kinopoisk id. Runs once per
     * install: earlier versions looked only on Wikipedia, which doesn't have every film.
     */
    suspend fun mendCovers() {
        if (settings.done("kp_covers")) return
        val bare = dao.ticketList().filter { it.cover == null && it.ref?.startsWith("kinopoisk:") == true }
        val jobs = bare.mapNotNull { t -> t.ref!!.removePrefix("kinopoisk:").toIntOrNull()?.let { Triple(CoverHint(url = Kinopoisk.poster(it)), emptyList<Long>(), listOf(t.id)) } }
        // Nothing found at all most likely means no connection: try again next launch.
        if (jobs.isEmpty() || fillCovers(jobs) > 0) settings.markDone("kp_covers")
    }

    /**
     * Season stubs and series with no poster (#37): a season takes its series' poster, or another season's; with none
     * anywhere, the series is looked up by name, and a spin-off («Fear the Walking Dead: Flight 462») by the show it
     * comes from. Runs at each launch, a few titles at a time.
     */
    suspend fun mendSeasonCovers() {
        val titles = dao.titleList(); val tickets = dao.ticketList()
        fun base(s: String) = s.substringBefore(" · ").trim()
        val known = HashMap<String, String>()
        for (t in titles) t.cover?.let { known.putIfAbsent(base(t.title), it) }
        for (t in tickets) if (t.season) t.cover?.let { known.putIfAbsent(base(t.title), it) }
        for (t in tickets.filter { it.season && it.cover == null }) known[base(t.title)]?.let { dao.update(t.copy(cover = it)) }
        for (t in titles.filter { it.cover == null && it.kind == Kind.SERIES }) known[base(t.title)]?.let { dao.update(t.copy(cover = it)) }
        val bare = (tickets.filter { it.season && it.cover == null && base(it.title) !in known }.map { base(it.title) to it.year } +
            titles.filter { it.cover == null && it.kind == Kind.SERIES && base(it.title) !in known }.map { base(it.title) to it.year })
            .distinctBy { it.first }.take(6)
        for ((name, year) in bare) {
            val url = withContext(Dispatchers.IO) { Catalog.posterFor(name, year, true) ?: name.substringBefore(':').trim().takeIf { it != name && it.length > 2 }?.let { Catalog.posterFor(it, null, true) } } ?: continue
            val file = Catalog.picture(url)?.let { Covers.save(ctx, it) } ?: continue
            for (t in dao.ticketList().filter { it.season && it.cover == null && base(it.title) == name }) dao.update(t.copy(cover = file))
            for (t in dao.titleList().filter { it.cover == null && base(it.title) == name }) dao.update(t.copy(cover = file))
        }
    }

    /** How many stubs came from [source] ("myshows", "kinopoisk"). */
    suspend fun importedFrom(source: String): Int = dao.ticketList().count { it.ref?.startsWith("$source:") == true || it.ref?.startsWith("$source-") == true }

    /** Takes back the stubs an import from [source] tore. */
    suspend fun undoImport(source: String) {
        val gone = dao.ticketList().filter { it.ref?.startsWith("$source:") == true || it.ref?.startsWith("$source-") == true }
        dao.deleteTickets(gone)
        val kept = (dao.ticketList().mapNotNull { it.cover } + dao.titleList().mapNotNull { it.cover }).toHashSet()
        for (c in gone.mapNotNull { it.cover }.toSet()) if (c !in kept) Covers.delete(ctx, c)
    }

    /**
     * Takes back the last episode of this season. One only marked as seen before (#24) has nothing torn to take back:
     * just the count goes down, and an episode of another season stays.
     */
    /** Starts a series over from its first episode (#41): what was watched stays in the diary, the new round adds to it. */
    suspend fun rewatch(s: Title) =
        dao.update(s.copy(season = 1, episode = 0, cliff = false, status = Status.RUNNING, perSeason = Seasons.episodes(s, 1) ?: s.perSeason))

    suspend fun undoEpisode(s: Title) {
        if (s.episode <= 0) return
        // found by its number, not by the latest date: an episode can be dated earlier than the one before it
        dao.episodeOf(s.id, s.season, s.episode)?.let { dao.delete(it) }
        dao.update(s.copy(episode = s.episode - 1, cliff = false))
    }

    /** Opens a can: the pet goes into the booth and whoever was there goes to rest. */
    suspend fun takePet(sp: Species): Long {
        val now = System.currentTimeMillis()
        val all = dao.petList()
        all.filter { it.spans.endsWith("-0") }.forEach { dao.update(it.copy(spans = it.spans.dropLast(1) + now)) }
        val id = dao.insert(app.reelkin.domain.Pets.hatch(sp, now))
        settings.update { it.copy(pet = id) }
        return id
    }

    /** Brings a pet back into the booth. */
    suspend fun callPet(p: Pet) {
        val now = System.currentTimeMillis()
        val all = dao.petList()
        for (o in app.reelkin.domain.Pets.swap(all, p, now)) dao.update(o)
        settings.update { it.copy(pet = p.id) }
    }

    /** The one pet of 1.x becomes the first in the pets table, fed by everything since the first stub. */
    suspend fun bringOldPet() {
        val s = settings.now()
        val sp = s.species ?: return
        if (dao.petList().isNotEmpty()) return
        val id = dao.insert(Pet(species = sp, name = s.petName, laid = 0, shiny = s.shiny,
            nature = Nature.entries[(sp.ordinal + s.petName.length) % Nature.entries.size], spans = "0-0", hatched = true))
        settings.update { it.copy(pet = id, species = null) }
    }

    /** The catalogue's guess at a film or a series by its name and year: its director and leading actors, or null when offline. */
    private suspend fun peopleOf(title: String, year: Int?, series: Boolean): Pair<String, String>? {
        val ru = Regex("[а-яё]", RegexOption.IGNORE_CASE).containsMatchIn(title)
        val found = Catalog.search(title.substringBefore(" · "), ru) ?: return null
        val kind = if (series) Kind.SERIES else Kind.FILM
        val d = found.firstOrNull { it.kind == kind && (year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1) && (it.director.isNotEmpty() || it.cast.isNotEmpty()) }
            ?: return "?" to ""
        return d.director.ifEmpty { "?" } to d.cast
    }

    /** Fills in who made a title and who's in it, once; returns it as it is now. */
    suspend fun people(t: Title): Title {
        if (t.director.isNotEmpty()) return t
        val (d, c) = peopleOf(t.title, t.year, t.kind == Kind.SERIES) ?: return t
        return t.copy(director = d, cast = c).also { dao.update(it) }
    }

    suspend fun people(t: Ticket): Ticket {
        if (t.director.isNotEmpty()) return t
        val (d, c) = peopleOf(t.title, t.year, t.season) ?: return t
        // Every stub of the same film learns it at once.
        for (o in dao.ticketList().filter { it.title == t.title && it.year == t.year && it.director.isEmpty() }) dao.update(o.copy(director = d, cast = c))
        return t.copy(director = d, cast = c)
    }

    /** Looks up the people of everything on the bill and every stub, a few at a time; [onStep] hears how far it got. */
    suspend fun allPeople(onStep: (Int, Int) -> Unit) {
        val titles = dao.titleList().filter { it.director.isEmpty() }
        val stubs = dao.ticketList().filter { it.director.isEmpty() }.distinctBy { it.title + "|" + it.year }
        val total = titles.size + stubs.size
        var n = 0
        for (t in titles) { people(t); onStep(++n, total) }
        for (t in stubs) { people(t); onStep(++n, total) }
    }

    /** The year's goals of 1.x (films, seasons) become goals like any other, once. */
    suspend fun bringYearGoals() {
        if (settings.done("year_goals")) return
        val s = settings.now()
        val year = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_YEAR, 1); set(java.util.Calendar.HOUR_OF_DAY, 0) }.timeInMillis
        if (dao.goalList().isEmpty()) {
            dao.insert(Goal(kind = GoalKind.FILMS, target = s.goal, period = Period.YEAR, created = year))
            if (s.goalSeasons > 0) dao.insert(Goal(kind = GoalKind.SEASONS, target = s.goalSeasons, period = Period.YEAR, created = year))
        }
        settings.markDone("year_goals")
    }

    suspend fun startSeance(se: Seance) = settings.update { it.copy(seance = se) }
    /** Ends the show. A film from the bill stopped halfway keeps its frame (#29) and goes on from there next time. */
    suspend fun stopSeance() {
        val se = settings.now().seance
        settings.update { it.copy(seance = null) }
        if (se == null || se.episode || se.rewatch || se.titleId <= 0) return
        val t = dao.title(se.titleId)?.takeIf { it.kind == Kind.FILM } ?: return
        val m = (se.played(System.currentTimeMillis()) / 60_000).toInt()
        if (m >= 1 && (t.minutes <= 0 || m < t.minutes)) dao.update(t.copy(frame = m))
    }

    /** The minute a film was watched to elsewhere (#29); 0 starts it over. */
    suspend fun setFrame(t: Title, minute: Int) = dao.update(t.copy(frame = minute.coerceAtLeast(0)))

    /** An interval (#21): the film stops where it is, and goes on from there. */
    suspend fun pauseSeance() = settings.update { it.copy(seance = it.seance?.pause(System.currentTimeMillis())) }
    /** The show has been asked whether it was watched (#31). */
    suspend fun seanceAsked() = settings.update { it.copy(seance = it.seance?.copy(asked = true)) }
    suspend fun resumeSeance() = settings.update { it.copy(seance = it.seance?.resume(System.currentTimeMillis())) }
}
