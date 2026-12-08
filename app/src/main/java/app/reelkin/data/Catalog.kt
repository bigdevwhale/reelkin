package app.reelkin.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A search result before it goes on the bill. */
data class Draft(
    val kind: Kind,
    val title: String,
    val year: Int? = null,
    val country: String = "",
    val genre: Genre = Genre.DRAMA,
    val minutes: Int? = null,
    val perSeason: Int? = null,
    val about: String = "",
    val coverUrl: String? = null,
    /** The show on TVmaze, for the seasons. */
    val tvmaze: Int? = null,
    val imdb: String? = null,
    val director: String = "",
    val cast: String = "",
    /** Subgenres, as on a title. */
    val sub: String = "",
    /** Genres besides [genre], as on a title. */
    val also: String = "",
    /** Where its seasons are, when the search already knows: «myshows:11945». */
    val show: String? = null,
    /** A film not out yet: the day it comes out, as on a title ([Title.premiere]). */
    val premiere: Long? = null,
)

/**
 * Looking a film or a series up, so it comes with its poster, year, country and length. Free and
 * keyless: Wikidata for the facts, the Wikipedia article's top picture for the poster. This is the
 * only thing that goes online, and only when someone searches.
 */
object Catalog {
    private const val AGENT = "Reelkin/1.0 (https://github.com/bigdevwhale/reelkin)"
    private const val WD = "https://www.wikidata.org/w/api.php?format=json&"

    private val films = setOf("Q11424", "Q202866", "Q24869", "Q506240", "Q93204", "Q17517379", "Q226730", "Q20650540", "Q24862")
    private val series = setOf("Q5398426", "Q581714", "Q1259759", "Q526877", "Q117467246", "Q63952888", "Q21191270")

    internal fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", AGENT)
        c.connectTimeout = 8_000
        c.readTimeout = 10_000
        try { if (c.responseCode in 200..299) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
    } catch (_: Exception) { null }

    /** A POST with a [type] body, for the Wikidata query service and MyShows. */
    internal fun post(url: String, body: String, type: String, accept: String = "application/json"): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("User-Agent", AGENT)
        c.setRequestProperty("Content-Type", type)
        c.setRequestProperty("Accept", accept)
        c.connectTimeout = 8_000
        c.readTimeout = 30_000
        try {
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().readText() else c.errorStream?.bufferedReader()?.readText()
        } finally { c.disconnect() }
    } catch (_: Exception) { null }

    internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** The genre from English genre names and the kind of film; drama when nothing fits. */
    fun guessGenre(s: String): Genre {
        val t = s.lowercase()
        return when {
            "horror" in t || "slasher" in t -> Genre.HORROR
            "noir" in t || "neo-noir" in t || "detective" in t || "crime" in t -> Genre.NOIR
            "science fiction" in t || "sci-fi" in t || "cyberpunk" in t || "space" in t -> Genre.SCIFI
            "anim" in t || "anime" in t || "cartoon" in t -> Genre.ANIMATION
            "musical" in t || "music" in t -> Genre.MUSICAL
            "western" in t -> Genre.WESTERN
            "reality" in t || "game show" in t || "talent show" in t || "dating show" in t -> Genre.REALITY
            "documentary" in t -> Genre.DOC
            "comedy" in t || "sitcom" in t || "parody" in t -> Genre.COMEDY
            "romance" in t || "romantic" in t || "melodrama" in t -> Genre.ROMANCE
            "thriller" in t || "mystery" in t || "suspense" in t || "spy" in t -> Genre.NOIR
            "adventure" in t || "action" in t || "fantasy" in t || "war" in t -> Genre.ADVENTURE
            else -> Genre.DRAMA
        }
    }

    private val plain = mapOf(
        "drama" to Genre.DRAMA, "comedy" to Genre.COMEDY, "horror" to Genre.HORROR, "science fiction" to Genre.SCIFI, "sci fi" to Genre.SCIFI,
        "romance" to Genre.ROMANCE, "romantic" to Genre.ROMANCE, "melodrama" to Genre.ROMANCE, "western" to Genre.WESTERN, "musical" to Genre.MUSICAL,
        "documentary" to Genre.DOC, "animated" to Genre.ANIMATION, "animation" to Genre.ANIMATION, "adventure" to Genre.ADVENTURE, "action" to Genre.ADVENTURE,
        "fantasy" to Genre.ADVENTURE, "war" to Genre.ADVENTURE, "thriller" to Genre.NOIR, "mystery" to Genre.NOIR, "crime" to Genre.NOIR,
        "detective" to Genre.NOIR, "reality" to Genre.REALITY, "reality show" to Genre.REALITY,
    )

    /**
     * Genres besides [main] from genre names (English, as Wikidata gives them, or MyShows aliases). Only plain genre
     * names count («comedy film», «drama television series»), not finer ones («black comedy», «neo-western»): those are
     * subgenres, and taking them for genres would feed the wrong pets. At most two.
     */
    fun guessAlso(labels: List<String>, main: Genre): String {
        val suffix = Regex("""\s+(film|movie|television series|tv series|television program|television programme|series|anime|show)$""")
        val found = labels.mapNotNull { l -> plain[l.lowercase().replace('-', ' ').trim().replace(suffix, "").trim()] }
        return Genres.join(found.distinct().filter { it != main }.take(2))
    }

    /** Subgenres from English genre names; animation from Japan is anime. */
    fun guessSub(labels: List<String>, genre: Genre, country: String): String {
        val l = Subgenres.match(labels, genre)
        val anime = genre == Genre.ANIMATION && country.lowercase().let { "япон" in it || "japan" in it }
        return Subgenres.join(if (anime) listOf("anime") + l else l)
    }

    private val URL_RE = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    /** What a link points at: a Wikidata item, a Wikipedia article, or an id under a Wikidata property. */
    sealed class Link {
        data class Item(val q: String) : Link()
        data class Wiki(val lang: String, val title: String) : Link()
        data class Prop(val p: String, val v: String) : Link()
    }

    /** The first link in [text] the search knows: IMDb, Kinopoisk, Letterboxd, TMDB, TVmaze, MyAnimeList, Wikipedia, Wikidata. */
    fun link(text: String): Link? {
        for (m in URL_RE.findAll(text)) {
            // Punctuation after a link in a sentence; a bracket only when unpaired, as in «Матрица (фильм)».
            var u = m.value.trimEnd('.', ',', '»', '"', '\'')
            while (u.endsWith(')') && u.count { it == ')' } > u.count { it == '(' }) u = u.dropLast(1).trimEnd('.', ',', '»', '"', '\'')
            fun f(re: String) = Regex(re, RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)
            f("""imdb\.com/(?:[a-z]{2}/)?title/(tt\d+)""")?.let { return Link.Prop("P345", it.lowercase()) }
            f("""kinopoisk\.ru/(?:film|series)/(\d+)""")?.let { return Link.Prop("P2603", it) }
            f("""letterboxd\.com/(?:[^/]+/)?film/([a-z0-9-]+)""")?.let { return Link.Prop("P6127", it.lowercase()) }
            f("""themoviedb\.org/movie/(\d+)""")?.let { return Link.Prop("P4947", it) }
            f("""themoviedb\.org/tv/(\d+)""")?.let { return Link.Prop("P4983", it) }
            f("""tvmaze\.com/shows/(\d+)""")?.let { return Link.Prop("P8600", it) }
            f("""myanimelist\.net/anime/(\d+)""")?.let { return Link.Prop("P4086", it) }
            f("""wikidata\.org/(?:wiki|entity)/(Q\d+)""")?.let { return Link.Item(it.uppercase()) }
            Regex("""([a-z]{2,3})(?:\.m)?\.wikipedia\.org/wiki/([^?#\s]+)""", RegexOption.IGNORE_CASE).find(u)?.let { w ->
                // A link cut short ends on half an escape, which the decoder throws on.
                val title = runCatching { java.net.URLDecoder.decode(w.groupValues[2].replace("+", "%2B"), "UTF-8") }.getOrDefault(w.groupValues[2])
                return Link.Wiki(w.groupValues[1].lowercase(), title.replace('_', ' '))
            }
            // Letterboxd shares a short address; where it leads is in the redirect.
            if (Regex("""//boxd\.it/""", RegexOption.IGNORE_CASE).containsMatchIn(u)) redirect(u)?.let { to -> link(to)?.let { return it } }
        }
        return null
    }

    /** Where a short address sends, without following it. */
    private fun redirect(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.requestMethod = "HEAD"
        c.setRequestProperty("User-Agent", AGENT)
        c.connectTimeout = 8_000
        c.readTimeout = 8_000
        try { c.responseCode; c.getHeaderField("Location") } finally { c.disconnect() }
    } catch (_: Exception) { null }

    /** The Wikidata items a link names; null when the network failed. */
    private fun items(l: Link): List<String>? = when (l) {
        is Link.Item -> listOf(l.q)
        is Link.Wiki -> get(WD + "action=wbgetentities&sites=${l.lang}wiki&titles=${enc(l.title)}&props=info&normalize=1")
            ?.let { JSONObject(it).optJSONObject("entities") }?.keys()?.asSequence()?.filter { it.startsWith("Q") }?.toList()
        is Link.Prop -> get(WD + "action=query&list=search&srsearch=${enc("haswbstatement:${l.p}=${l.v}")}&srlimit=5")
            ?.let { JSONObject(it).optJSONObject("query")?.optJSONArray("search") }
            ?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("title") }.filter { it.startsWith("Q") } }
    }

    /**
     * Types not on the lists, as an "original net animation series", by the classes they belong to two steps up:
     * each one's kind and the classes passed on the way, so an animated one is known as such.
     */
    private fun above(types: Collection<String>): Map<String, Pair<Kind, Set<String>>> {
        val out = HashMap<String, Pair<Kind, Set<String>>>()
        val seen = types.associateWith { HashSet<String>() }
        var front = types.associateWith { setOf(it) }
        repeat(2) {
            val ask = front.values.flatten().distinct().take(50)
            if (ask.isEmpty()) return out
            val es = get(WD + "action=wbgetentities&ids=${ask.joinToString("|")}&props=claims")?.let { JSONObject(it).optJSONObject("entities") } ?: return out
            val up = ask.associateWith { q -> es.optJSONObject(q)?.optJSONObject("claims")?.let { ids(it, "P279") }.orEmpty() }
            val next = HashMap<String, Set<String>>()
            for ((t, f) in front) {
                val parents = f.flatMap { up[it].orEmpty() }.toSet()
                seen.getValue(t) += parents
                when {
                    parents.any { it in series } -> out[t] = Kind.SERIES to seen.getValue(t)
                    parents.any { it in films } -> out[t] = Kind.FILM to seen.getValue(t)
                    parents.isNotEmpty() -> next[t] = parents
                }
            }
            front = next
        }
        return out
    }

    /** Null when the network failed; an empty list when nothing matched. A link in [q] finds what it points at. */
    /** Wikidata items of the Wikipedia articles a full-text search finds for [w], trying its «did you mean» if nothing. */
    private fun byArticles(w: String, lang: String): List<String> {
        val api = "https://$lang.wikipedia.org/w/api.php?format=json&"
        fun find(q: String): Pair<List<String>, String?> {
            val s = get(api + "action=query&list=search&srsearch=${enc(q)}&srlimit=8&srinfo=suggestion&srprop=") ?: return emptyList<String>() to null
            val qo = JSONObject(s).optJSONObject("query") ?: return emptyList<String>() to null
            val titles = qo.optJSONArray("search")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("title") } }.orEmpty()
            return titles to qo.optJSONObject("searchinfo")?.optString("suggestion")?.ifBlank { null }
        }
        var (titles, hint) = find(w)
        if (titles.isEmpty() && hint != null) titles = find(hint).first
        if (titles.isEmpty()) return emptyList()
        val s = get(api + "action=query&prop=pageprops&ppprop=wikibase_item&redirects=1&titles=${enc(titles.joinToString("|"))}") ?: return emptyList()
        val pages = JSONObject(s).optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        val byTitle = HashMap<String, String>()
        for (k in pages.keys()) pages.optJSONObject(k)?.let { p -> p.optJSONObject("pageprops")?.optString("wikibase_item")?.ifBlank { null }?.let { byTitle[p.optString("title")] = it } }
        return titles.mapNotNull { byTitle[it] }.ifEmpty { byTitle.values.toList() }
    }

    suspend fun search(q: String, ru: Boolean): List<Draft>? = withContext(Dispatchers.IO) {
        val link = link(q)
        // A shared text with a link nobody knows is searched by its words.
        val query = (if (link == null) q.replace(URL_RE, " ") else q).trim()
        if (link == null && query.length < 2) return@withContext emptyList()
        val lang = if (Regex("[а-яё]", RegexOption.IGNORE_CASE).containsMatchIn(query) || ru) "ru" else "en"
        fun byWords(w: String): List<String>? {
            val s = get(WD + "action=wbsearchentities&search=${enc(w)}&language=$lang&uselang=$lang&type=item&limit=20") ?: return null
            val prefix = JSONObject(s).optJSONArray("search")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }.orEmpty()
            // Wikidata only matches the start of a name, letter for letter: Wikipedia's own search forgives a full
            // stop for a colon, a slip of a letter, and knows titles Wikidata has no label for (#34)
            return (prefix + byArticles(w, lang)).distinct().take(24)
        }
        val linked = if (link != null) items(link) ?: return@withContext null else emptyList()
        // A Kinopoisk link Wikidata doesn't know (#22): MyShows knows a series by its Kinopoisk id; anything else is
        // drafted from the link itself, with Kinopoisk's poster and the name shared with it, so it can still be added.
        val kp = (link as? Link.Prop)?.takeIf { it.p == "P2603" && linked.isEmpty() }?.v?.toIntOrNull()
        if (kp != null) MyShows.byKinopoisk(kp, ru)?.let { return@withContext listOf(it) }
        val extra = kp?.let { kinopoiskDraft(q, it, ru) }
        // A link Wikidata doesn't know (many Kinopoisk series, #18) is searched by the words shared with it, if any.
        val words = words(q)
        val ids = if (link != null) linked.ifEmpty { if (words.length >= 2) byWords(words) ?: return@withContext listOfNotNull(extra).ifEmpty { null } else emptyList() }
            else byWords(query) ?: return@withContext null
        if (ids.isEmpty()) return@withContext listOfNotNull(extra)
        val ents = get(WD + "action=wbgetentities&ids=${ids.joinToString("|")}&props=claims|labels|sitelinks&languages=ru|en|mul&sitefilter=enwiki|ruwiki")
            ?.let { JSONObject(it).optJSONObject("entities") } ?: return@withContext listOfNotNull(extra).ifEmpty { null }

        class Raw(val kind: Kind, val label: String, val year: Int?, val countries: List<String>, val genres: List<String>, val types: List<String>,
                  val minutes: Int?, val eps: Int?, val seasons: Int?, val en: String?, val ruw: String?, val tvmaze: Int?, val imdb: String?,
                  val directors: List<String> = emptyList(), val cast: List<String> = emptyList(), val premiere: Long? = null)
        val raws = ArrayList<Raw>()
        val known = series + films
        val odd = above(ids.mapNotNull { ents.optJSONObject(it)?.optJSONObject("claims")?.let { c -> ids(c, "P31") } }
            .filter { t -> t.none { it in known } }.flatten().distinct())
        for (id in ids) {
            val e = ents.optJSONObject(id) ?: continue
            val c = e.optJSONObject("claims") ?: continue
            val own = ids(c, "P31")
            val p31 = own + own.flatMap { odd[it]?.second.orEmpty() }
            val kind = when {
                p31.any { it in series } -> Kind.SERIES
                p31.any { it in films } -> Kind.FILM
                else -> continue
            }
            val labels = e.optJSONObject("labels")
            val label = listOf(lang, "mul", "en", "ru").firstNotNullOfOrNull { labels?.optJSONObject(it)?.optString("value")?.ifBlank { null } } ?: continue
            val time = (c.optJSONArray("P580") ?: c.optJSONArray("P577"))?.let { first(it)?.optString("time") }
            val dur = c.optJSONArray("P2047")?.let { first(it) }?.let { v ->
                val a = v.optString("amount").toDoubleOrNull() ?: return@let null
                val unit = v.optString("unit")
                when { unit.endsWith("Q11574") -> a / 60; unit.endsWith("Q25235") -> a * 60; else -> a }.toInt().takeIf { it > 0 }
            }
            val links = e.optJSONObject("sitelinks")
            raws += Raw(kind, label, time?.let { Regex("""(\d{4})""").find(it)?.value?.toIntOrNull() }, ids(c, "P495").take(1), ids(c, "P136").take(6), p31,
                dur, amount(c, "P1113"), amount(c, "P2437"), links?.optJSONObject("enwiki")?.optString("title"), links?.optJSONObject("ruwiki")?.optString("title"),
                string(c, "P8600")?.toIntOrNull(), string(c, "P345"), ids(c, "P57").take(2), ids(c, "P161").take(4),
                if (kind == Kind.FILM) premiere(c, lang == "ru") else null)
            if (raws.size >= 8) break
        }
        val more = raws.flatMap { it.countries + it.genres + it.directors + it.cast }.distinct().take(150)
        val names = HashMap<String, String>()
        val en = HashMap<String, String>()
        // Fifty to a request, as the API takes them.
        for (chunk in more.chunked(50)) get(WD + "action=wbgetentities&ids=${chunk.joinToString("|")}&props=labels&languages=$lang|en|mul")
            ?.let { JSONObject(it).optJSONObject("entities") }?.let { es ->
                for (id in chunk) {
                    val l = es.optJSONObject(id)?.optJSONObject("labels") ?: continue
                    listOf(lang, "mul", "en").firstNotNullOfOrNull { l.optJSONObject(it)?.optString("value") }?.let { names[id] = it }
                    listOf("en", "mul", lang).firstNotNullOfOrNull { l.optJSONObject(it)?.optString("value") }?.let { en[id] = it }
                }
            }
        coroutineScope {
            raws.map { r ->
                async {
                    val g = when {
                        "Q202866" in r.types || "Q20650540" in r.types || "Q581714" in r.types || "Q63952888" in r.types -> Genre.ANIMATION
                        "Q93204" in r.types -> Genre.DOC
                        else -> guessGenre(r.genres.mapNotNull { en[it] }.joinToString(" "))
                    }
                    val country = r.countries.mapNotNull { names[it] }.firstOrNull() ?: ""
                    Draft(
                        kind = r.kind, title = r.label, year = r.year, country = country, genre = g,
                        sub = guessSub(r.genres.mapNotNull { en[it] }, g, r.countries.mapNotNull { en[it] }.firstOrNull() ?: country),
                        also = guessAlso(r.genres.mapNotNull { en[it] }, g),
                        minutes = r.minutes, perSeason = if (r.eps != null && r.seasons != null && r.seasons > 0) (r.eps / r.seasons).coerceAtLeast(1) else null,
                        about = r.genres.mapNotNull { names[it] }.take(2).joinToString(", "),
                        coverUrl = poster(r.ruw, "ru") ?: poster(r.en, "en"), tvmaze = r.tvmaze, imdb = r.imdb,
                        director = People.join(r.directors.mapNotNull { names[it] }), cast = People.join(r.cast.mapNotNull { names[it] }),
                        premiere = r.premiere,
                    )
                }
            }.awaitAll()
        } + listOfNotNull(extra)
    }

    /** The words shared along with a link, without the link and Kinopoisk's «смотрите на Кинопоиске». */
    fun words(text: String): String = text.replace(URL_RE, " ").replace(Regex("""(?iu)смотрите на кинопоиске|на кинопоиске|кинопоиск"""), " ")
        .replace(Regex("""\s+"""), " ").trim(' ', '—', '–', '-', ':', '.', ',')

    /**
     * A title from a Kinopoisk link alone (#22): a series if the link says so, Kinopoisk's own poster, and the name and
     * year from the words shared with it («Название (2021)», «Название, 2021»). The name is blank when only the link came.
     */
    fun kinopoiskDraft(text: String, id: Int, ru: Boolean): Draft {
        val w = words(text)
        val year = Regex("""(?:\(|,\s*)((?:18|19|20)\d{2})\)?\s*$""").find(w)?.groupValues?.get(1)?.toIntOrNull()
        val name = w.replace(Regex("""(?:\(|,\s*)(?:18|19|20)\d{2}\)?\s*$"""), " ").replace(Regex("""[«»"“”]"""), " ")
            .replace(Regex("""\s+"""), " ").trim(' ', '—', '–', '-', ':', '.', ',')
        val series = Regex("""kinopoisk\.ru/series/""", RegexOption.IGNORE_CASE).containsMatchIn(text)
        return Draft(if (series) Kind.SERIES else Kind.FILM, name, year, about = if (ru) "с Кинопоиска" else "from Kinopoisk", coverUrl = Kinopoisk.poster(id))
    }

    /** A poster address for a known title, trying the usual Wikipedia article names. */
    fun posterFor(title: String, year: Int?, series: Boolean): String? {
        val kind = if (series) "TV series" else "film"
        return listOfNotNull(year?.let { "$title ($it $kind)" }, "$title ($kind)", title).firstNotNullOfOrNull { poster(it, "en") }
    }

    private fun poster(title: String?, lang: String): String? {
        title ?: return null
        val body = get("https://$lang.wikipedia.org/api/rest_v1/page/summary/${enc(title.replace(' ', '_')).replace("+", "%20")}") ?: return null
        return JSONObject(body).optJSONObject("thumbnail")?.optString("source")?.ifBlank { null }
    }

    /**
     * The day a film comes out (#14), if that's still ahead: its release dates to the day, the one in Russia (or the
     * US) first when there is one, else the earliest. Null when it's out already or the date isn't to the day.
     */
    internal fun premiere(c: JSONObject, ru: Boolean, now: Long = System.currentTimeMillis()): Long? {
        val a = c.optJSONArray("P577") ?: return null
        val dates = (0 until a.length()).mapNotNull { i ->
            val st = a.optJSONObject(i) ?: return@mapNotNull null
            val v = st.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value") ?: return@mapNotNull null
            if (v.optInt("precision") < 11) return@mapNotNull null
            val m = Regex("""^\+(\d{4})-(\d{2})-(\d{2})""").find(v.optString("time")) ?: return@mapNotNull null
            val day = runCatching { Premieres.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: return@mapNotNull null
            val q = st.optJSONObject("qualifiers")?.optJSONArray("P291")
            val places = q?.let { (0 until it.length()).mapNotNull { j -> it.optJSONObject(j)?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("id") } }.orEmpty()
            day to places
        }
        val home = if (ru) "Q159" else "Q30"
        val day = (dates.filter { home in it.second }.ifEmpty { dates }).minOfOrNull { it.first } ?: return null
        return day.takeIf { Premieres.dayOf(it) > Premieres.today(now) }
    }

    private fun first(a: JSONArray): JSONObject? = a.optJSONObject(0)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value")

    private fun ids(c: JSONObject, p: String): List<String> {
        val a = c.optJSONArray(p) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("id")?.ifBlank { null } }
    }

    private fun string(c: JSONObject, p: String): String? = c.optJSONArray(p)?.optJSONObject(0)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value")?.ifBlank { null }

    /**
     * The TVmaze show of a series known only by name: through Wikidata (its TVmaze or IMDb id), then
     * TVmaze's own search. 0 when there's none; null when the network failed.
     */
    suspend fun tvmazeFor(title: String, year: Int?): Int? = withContext(Dispatchers.IO) {
        val q = title.substringBefore(" · ").trim()
        if (q.length < 2) return@withContext 0
        val lang = if (Regex("[а-яё]", RegexOption.IGNORE_CASE).containsMatchIn(q)) "ru" else "en"
        val s = get(WD + "action=wbsearchentities&search=${enc(q)}&language=$lang&uselang=$lang&type=item&limit=8") ?: return@withContext null
        val ids = JSONObject(s).optJSONArray("search")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }.orEmpty()
        if (ids.isNotEmpty()) {
            val ents = get(WD + "action=wbgetentities&ids=${ids.joinToString("|")}&props=claims")?.let { JSONObject(it).optJSONObject("entities") } ?: return@withContext null
            for (id in ids) {
                val c = ents.optJSONObject(id)?.optJSONObject("claims") ?: continue
                if (ids(c, "P31").none { it in series }) continue
                val y = (c.optJSONArray("P580") ?: c.optJSONArray("P577"))?.let { first(it)?.optString("time") }?.let { Regex("""(\d{4})""").find(it)?.value?.toIntOrNull() }
                if (year != null && y != null && kotlin.math.abs(y - year) > 1) continue
                string(c, "P8600")?.toIntOrNull()?.let { return@withContext it }
                string(c, "P345")?.let { Seasons.byImdb(it) }?.let { return@withContext it }
            }
        }
        if (lang == "en") Seasons.byName(q, year) ?: 0 else 0
    }

    /** What Wikidata knows of a title found by its Kinopoisk id, with its Wikipedia articles for the poster. */
    data class Found(val draft: Draft, val enwiki: String?, val ruwiki: String?)

    /** Kinopoisk ids to what Wikidata knows; ids it doesn't know are left out. Null when the query failed. */
    suspend fun byKinopoisk(kp: Collection<Int>, ru: Boolean): Map<Int, Found>? = withContext(Dispatchers.IO) {
        val out = HashMap<Int, Found>()
        for (chunk in kp.distinct().chunked(150)) {
            val q = """
                SELECT ?kp (SAMPLE(?ru) AS ?r) (SAMPLE(?en) AS ?e) (SAMPLE(?mul) AS ?m) (MIN(?date) AS ?d) (SAMPLE(?dur) AS ?min) (SAMPLE(?cL) AS ?c)
                 (GROUP_CONCAT(DISTINCT ?gL; separator="|") AS ?g) (GROUP_CONCAT(DISTINCT STRAFTER(STR(?t), "entity/"); separator="|") AS ?types)
                 (SAMPLE(?enw) AS ?enwiki) (SAMPLE(?ruw) AS ?ruwiki) (SAMPLE(?eps) AS ?ep) (SAMPLE(?ss) AS ?sn) (SAMPLE(?tvm) AS ?tv) WHERE {
                 VALUES ?kp { ${chunk.joinToString(" ") { "\"$it\"" }} }
                 ?item wdt:P2603 ?kp .
                 OPTIONAL { ?item rdfs:label ?ru FILTER(LANG(?ru)="ru") }
                 OPTIONAL { ?item rdfs:label ?en FILTER(LANG(?en)="en") }
                 OPTIONAL { ?item rdfs:label ?mul FILTER(LANG(?mul)="mul") }
                 OPTIONAL { ?item wdt:P577|wdt:P580 ?date }
                 OPTIONAL { ?item wdt:P2047 ?dur }
                 OPTIONAL { ?item wdt:P1113 ?eps }
                 OPTIONAL { ?item wdt:P2437 ?ss }
                 OPTIONAL { ?item wdt:P8600 ?tvm }
                 OPTIONAL { ?item wdt:P495 ?co . ?co rdfs:label ?cL FILTER(LANG(?cL)="${if (ru) "ru" else "en"}") }
                 OPTIONAL { ?item wdt:P136 ?gn . ?gn rdfs:label ?gL FILTER(LANG(?gL)="en") }
                 OPTIONAL { ?item wdt:P31 ?t }
                 OPTIONAL { ?enw schema:about ?item; schema:isPartOf <https://en.wikipedia.org/> }
                 OPTIONAL { ?ruw schema:about ?item; schema:isPartOf <https://ru.wikipedia.org/> }
                } GROUP BY ?kp
            """.trimIndent()
            val body = post("https://query.wikidata.org/sparql", "query=" + enc(q), "application/x-www-form-urlencoded", "application/sparql-results+json") ?: return@withContext null
            val rows = runCatching { JSONObject(body).getJSONObject("results").getJSONArray("bindings") }.getOrNull() ?: return@withContext null
            for (i in 0 until rows.length()) {
                val b = rows.getJSONObject(i)
                fun v(k: String) = b.optJSONObject(k)?.optString("value")?.ifBlank { null }
                val id = v("kp")?.toIntOrNull() ?: continue
                val types = v("types").orEmpty().split('|')
                val kind = if (types.any { it in series }) Kind.SERIES else Kind.FILM
                val label = (if (ru) listOf(v("r"), v("m"), v("e")) else listOf(v("e"), v("m"), v("r"))).firstNotNullOfOrNull { it } ?: continue
                val g = when {
                    types.any { it in setOf("Q202866", "Q20650540", "Q581714", "Q63952888") } -> Genre.ANIMATION
                    "Q93204" in types -> Genre.DOC
                    else -> guessGenre(v("g").orEmpty().replace('|', ' '))
                }
                val eps = v("ep")?.toDoubleOrNull()?.toInt()
                val ss = v("sn")?.toDoubleOrNull()?.toInt()
                fun page(u: String?) = u?.substringAfter("/wiki/", "")?.ifBlank { null }?.let { java.net.URLDecoder.decode(it, "UTF-8").replace('_', ' ') }
                out[id] = Found(
                    Draft(kind, label, v("d")?.take(4)?.toIntOrNull(), v("c").orEmpty(), g, v("min")?.toDoubleOrNull()?.toInt()?.takeIf { it in 1..1000 },
                        if (eps != null && ss != null && ss > 0) (eps / ss).coerceAtLeast(1) else null, tvmaze = v("tv")?.toIntOrNull(),
                        sub = guessSub(v("g").orEmpty().split('|'), g, v("c").orEmpty()), also = guessAlso(v("g").orEmpty().split('|'), g)),
                    page(v("enwiki")), page(v("ruwiki")),
                )
            }
        }
        out
    }

    /** A poster address from a Wikipedia article, Russian first. */
    fun posterOf(ruwiki: String?, enwiki: String?): String? = poster(ruwiki, "ru") ?: poster(enwiki, "en")

    private fun amount(c: JSONObject, p: String): Int? = c.optJSONArray(p)?.let { first(it) }?.optString("amount")?.toDoubleOrNull()?.toInt()

    /** A poster's bytes, or null: placeholders (GIFs, tiny files) don't count, and a failed try is tried once more. */
    suspend fun picture(url: String): ByteArray? {
        repeat(2) { attempt ->
            val b = download(url)
            if (b != null) return b.takeIf { it.size > 4_000 && !(it[0] == 'G'.code.toByte() && it[1] == 'I'.code.toByte() && it[2] == 'F'.code.toByte()) }
            if (attempt == 0) kotlinx.coroutines.delay(1_500)
        }
        return null
    }

    /** Downloads a picture's bytes, or null. */
    suspend fun download(url: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", AGENT)
            c.connectTimeout = 8_000
            c.readTimeout = 15_000
            try { if (c.responseCode in 200..299) c.inputStream.readBytes() else null } finally { c.disconnect() }
        } catch (_: Exception) { null }
    }
}
