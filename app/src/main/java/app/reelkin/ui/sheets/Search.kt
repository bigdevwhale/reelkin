package app.reelkin.ui.sheets

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.reelkin.container
import app.reelkin.data.Catalog
import app.reelkin.data.Covers
import app.reelkin.data.Draft
import app.reelkin.data.Genre
import app.reelkin.data.Genres
import app.reelkin.data.Kind as TKind
import app.reelkin.data.Seance
import app.reelkin.data.Seasons
import app.reelkin.data.Status
import app.reelkin.data.Premieres
import app.reelkin.data.Title
import app.reelkin.domain.Cinema
import app.reelkin.domain.Words
import app.reelkin.ui.LocalRu
import app.reelkin.ui.Nav
import app.reelkin.ui.Overlay
import app.reelkin.ui.Tab
import app.reelkin.ui.art.CoverArt
import app.reelkin.ui.art.Posters
import app.reelkin.ui.components.Btn
import app.reelkin.ui.components.BufImage
import app.reelkin.ui.components.PosterBuf
import app.reelkin.ui.components.Chip
import app.reelkin.ui.components.Field
import app.reelkin.ui.components.Flow
import app.reelkin.ui.components.Kind
import app.reelkin.ui.components.Sheet
import app.reelkin.ui.components.t
import app.reelkin.ui.theme.C
import app.reelkin.ui.theme.R8
import app.reelkin.ui.theme.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Downloaded posters for search results, by address, so the draft doesn't fetch them again. */
private val fetched = HashMap<String, ByteArray>()

private suspend fun fetch(url: String): ByteArray? = fetched[url] ?: Catalog.download(url)
    // Kinopoisk answers a film with no poster with a small GIF: that's no poster.
    ?.takeIf { !(it.size > 3 && it[0] == 'G'.code.toByte() && it[1] == 'I'.code.toByte() && it[2] == 'F'.code.toByte()) }?.also { fetched[url] = it }

@Composable
fun AddSheet(c: Cinema, q0: String, nav: Nav) {
    val ctx = LocalContext.current
    val ru = LocalRu.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf(q0) }
    var results by remember { mutableStateOf<List<Draft>?>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val arts = remember { mutableStateMapOf<String, CoverArt>() }
    fun go() {
        if (q.isBlank()) return
        busy = true
        scope.launch {
            results = Catalog.search(q, ru)
            busy = false
            results?.forEach { d -> d.coverUrl?.let { u -> launch { fetch(u)?.let { b -> withContext(Dispatchers.Default) { Covers.fromBytes(b) } }?.let { arts[u] = it } } } }
        }
    }
    LaunchedEffect(Unit) { if (q0.isNotBlank()) go() }
    Sheet(nav::close) {
        Text(t("Найти", "Find"), style = T.Title)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(q, { q = it }, t("название или ссылка на фильм", "a title or a link to it"), Modifier.weight(1f), onDone = ::go)
            Btn(t("Искать", "Search"), ::go, small = true)
        }
        Text(when {
            busy -> t("ищу в Википедии…", "searching Wikipedia…")
            results == null -> t("Поиск не отвечает. Проверь связь или добавь вручную.", "The search isn't answering. Check the connection or add it by hand.")
            // only Kinopoisk's poster came with the link (#22): the name is to be typed
            results!!.singleOrNull()?.title?.isBlank() == true -> t("Википедия эту ссылку не знает. Постер взят с Кинопоиска – впиши название.", "Wikipedia doesn't know this link. The poster is from Kinopoisk – type the name.")
            // a link the open catalogue doesn't have: say so plainly (#18)
            results!!.isEmpty() && Catalog.link(q) != null -> t("По этой ссылке в Википедии ничего нет. Добавь вручную – название и число серий.", "Wikipedia has nothing for this link. Add it by hand – the name and the episodes.")
            results!!.isEmpty() && q.isNotBlank() && !busy -> t("Ищет по Википедии. Можно добавить и вручную.", "Searches Wikipedia. You can also add it by hand.")
            else -> t("Выбери", "Pick one")
        }, style = T.Muted)
        for (d in results.orEmpty()) {
            // What's already here (#32): a film watched says when; one on the bill opens its card instead of a second copy.
            val seen = if (d.kind == TKind.FILM) c.seen(d.title, d.year) else null
            val there = c.onBill(d.title, d.year)?.takeIf { it.kind == d.kind }
            Row(Modifier.fillMaxWidth().clip(R8.Md).background(C.surface2).clickable {
                nav.go(when { there == null -> Overlay.NewTitle(d); there.kind == TKind.SERIES -> Overlay.Series(there.id); else -> Overlay.Film(there.id) })
            }.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PosterBuf(d.title, d.genre, d.coverUrl?.let { arts[it] }, 24, 34, Modifier.clip(R8.Sm), scale = 1.4.dp)
                Column(Modifier.weight(1f)) {
                    Text(d.title.ifBlank { t("без названия", "untitled") }, style = T.Name)
                    Text(listOfNotNull(if (d.kind == TKind.SERIES) t("сериал", "series") else t("фильм", "film"), d.year?.toString(), d.country.ifBlank { null }, d.about.ifBlank { null }).joinToString(" · "), style = T.Muted)
                    when {
                        seen != null -> Text("✓ " + (if (ru) "просмотрен " else "watched ") + Words.day(seen.at, ru), style = T.Small.copy(color = C.gold))
                        there != null -> Text(when (there.status) {
                            Status.RUNNING -> t("уже смотришь", "watching it")
                            Status.SHELVED -> t("уже в шкафу", "in the cupboard")
                            else -> t("уже в афише", "on the bill already")
                        }, style = T.Small.copy(color = C.gold))
                    }
                }
            }
        }
        Btn(t("Добавить вручную", "Add by hand"), {
            // from a link: a series if it says so, and the name without the address
            val series = Regex("""/series/|/tv/|tvmaze|myshows""", RegexOption.IGNORE_CASE).containsMatchIn(q)
            nav.go(Overlay.NewTitle(Draft(if (series) TKind.SERIES else TKind.FILM, Catalog.words(q))))
        }, Modifier.fillMaxWidth(), kind = Kind.GHOST)
        Text(t("Перенести всю историю из MyShows или Кинопоиска", "Bring your whole history from MyShows or Kinopoisk"), style = T.Small.copy(color = C.gold),
            modifier = Modifier.clickable { nav.go(Overlay.Import) }.padding(vertical = 6.dp))
    }
}

/** A title before it goes on the bill, or one being edited ([edit] is its id). */
@Composable
fun DraftSheet(c: Cinema, d: Draft, edit: Long?, nav: Nav) {
    val ctx = LocalContext.current
    val ru = LocalRu.current
    val co = ctx.container
    val old = edit?.let { c.title(it) }
    var title by remember { mutableStateOf(d.title) }
    var year by remember { mutableStateOf(d.year?.toString() ?: "") }
    // The length in hours and minutes; minutes alone, past sixty too, are fine.
    var hours by remember { mutableStateOf(d.minutes?.takeIf { it >= 60 }?.let { (it / 60).toString() } ?: "") }
    var mins by remember { mutableStateOf(d.minutes?.let { if (it >= 60) (it % 60).toString() else it.toString() } ?: "") }
    fun length(): Int? = if (hours.isBlank() && mins.isBlank()) null else ((hours.toIntOrNull() ?: 0) * 60 + (mins.toIntOrNull() ?: 0)).takeIf { it > 0 }
    var country by remember { mutableStateOf(d.country) }
    var director by remember { mutableStateOf(old?.director?.takeIf { it != "?" } ?: d.director) }
    var cast by remember { mutableStateOf(old?.cast ?: d.cast) }
    var genre by remember { mutableStateOf(d.genre) }
    var sub by remember { mutableStateOf(old?.sub ?: d.sub) }
    var also by remember { mutableStateOf(old?.also ?: d.also) }
    var kind by remember { mutableStateOf(d.kind) }
    // Seasons before the one you're on are taken as watched: stubs for those not torn yet.
    var earlier by remember { mutableStateOf(old == null) }
    var perSeason by remember { mutableStateOf((d.perSeason ?: 10).toString()) }
    var season by remember { mutableStateOf((old?.season ?: 1).toString()) }
    // Episodes of that season already watched (#24): the series is marked from the next one. Blank is none.
    var watched by remember { mutableStateOf(old?.episode?.takeIf { it > 0 }?.toString() ?: "") }
    var cover by remember { mutableStateOf(old?.cover) }
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    // The day a film not out yet comes out (#14): from the catalogue, or picked; 0 for none.
    var premiere by remember { mutableStateOf(old?.premiere?.takeIf { it > 0 } ?: d.premiere ?: 0L) }
    // Asked only when a film gets such a day: the reminder that morning needs it on Android 13 and later.
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun remindable() { if (kind == TKind.FILM && premiere > 0 && !app.reelkin.remind.Reminders.canNotify(ctx)) askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    LaunchedEffect(d.coverUrl) { if (old == null) d.coverUrl?.let { bytes = fetch(it) } }
    // The seasons from TVmaze: how many are out, how long each is, when the next one starts.
    var plan by remember { mutableStateOf(old?.plan ?: "") }
    var show by remember { mutableStateOf(old?.show ?: d.show) }
    var planAt by remember { mutableStateOf(old?.planAt ?: 0L) }
    LaunchedEffect(kind) {
        // A series with no name yet (a bare Kinopoisk link) is looked up later, from its card, once it has one.
        if (kind != TKind.SERIES || plan.isNotBlank() || (show == null && title.isBlank())) return@LaunchedEffect
        val where = show ?: (if (d.imdb != null || d.tvmaze != null) Seasons.findByIds(d.imdb, d.tvmaze) else Seasons.findByName(title, year.toIntOrNull())) ?: return@LaunchedEffect
        val p = if (where.isEmpty()) emptyList() else Seasons.load(where) ?: return@LaunchedEffect
        show = where; planAt = System.currentTimeMillis(); plan = Seasons.encode(p)
        // A new series starts with its first season's length, when the catalogue knows it.
        if (old == null) p.firstOrNull { it.n == (season.toIntOrNull() ?: 1) }?.episodes?.takeIf { it > 0 }?.let { perSeason = it.toString() }
    }
    val art = remember(cover, bytes) { cover?.let { Covers.art(ctx, it) } ?: bytes?.let { Covers.fromBytes(it) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) { cover = Covers.saveUri(ctx, uri); bytes = null } }
    suspend fun saveCover(): String? = cover ?: bytes?.let { b -> withContext(Dispatchers.IO) { Covers.save(ctx, b) } }?.also { cover = it; bytes = null }
    fun per() = perSeason.toIntOrNull()?.coerceIn(1, 999) ?: 10
    // The last episode of a season is the season watched: that's «Watched season N», not a count.
    fun seen() = watched.toIntOrNull()?.coerceIn(0, per() - 1) ?: 0
    fun build(status: Status): Title {
        val sn = season.toIntOrNull()?.coerceIn(1, 99) ?: 1
        val same = old != null && old.season == sn
        val ep = seen()
        return Title(
            id = old?.id ?: 0, kind = kind, title = title.trim().ifBlank { if (ru) "Без названия" else "Untitled" }, year = year.toIntOrNull(), country = country.trim(), genre = genre,
            minutes = length() ?: if (kind == TKind.SERIES) 45 else 100, status = status, added = old?.added ?: System.currentTimeMillis(),
            season = sn, episode = ep, perSeason = per(), cliff = same && old!!.cliff && ep == old.episode,
            plan = plan, planAt = planAt, show = show,
            director = director.trim().ifEmpty { old?.director ?: "" }, cast = cast.trim(), sub = sub, also = Genres.join(Genres.parse(also) - genre),
            premiere = if (kind == TKind.FILM) premiere else 0,
        )
    }
    val sn = season.toIntOrNull()?.coerceIn(1, 99) ?: 1
    val missing = if (kind == TKind.SERIES) c.missingSeasons(old?.title ?: title.trim(), sn) else emptyList()
    val marks = earlier && missing.isNotEmpty()
    Sheet(nav::close) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PosterBuf(title.ifBlank { "?" }, genre, art, 30, 44, Modifier.clip(R8.Md), scale = 3.dp)
                Text(t("сменить афишу", "change poster"), style = T.Small.copy(color = C.gold), modifier = Modifier.clickable { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.padding(6.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(title, { title = it }, t("название", "title"))
                Field(year, { year = it.filter(Char::isDigit).take(4) }, t("год", "year"), number = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(hours, { hours = it.filter(Char::isDigit).take(2) }, if (kind == TKind.SERIES) t("серия, ч", "episode, h") else t("длина, ч", "length, h"), Modifier.weight(1f), number = true, unit = t("ч", "h"))
                    Field(mins, { mins = it.filter(Char::isDigit).take(3) }, t("мин", "min"), Modifier.weight(1f), number = true, unit = t("мин", "min"))
                }
            }
        }
        Field(country, { country = it }, t("страна", "country"))
        Field(director, { director = it.take(80) }, t("режиссёр", "director"))
        Field(cast, { cast = it.take(160) }, t("в ролях, через запятую", "starring, comma-separated"))
        Flow { Chip(t("фильм", "film"), kind == TKind.FILM, { kind = TKind.FILM }); Chip(t("сериал", "series"), kind == TKind.SERIES, { kind = TKind.SERIES }) }
        // A film not out yet (#14): offered for this year's films and later ones, and for those with no year.
        val thisYear = java.time.LocalDate.now().year
        if (kind == TKind.FILM && (premiere > 0 || year.toIntOrNull()?.let { it >= thisYear } != false)) {
            fun pickDay() {
                val tomorrow = java.time.LocalDate.now().plusDays(1)
                val at = if (premiere > 0) java.time.LocalDate.ofEpochDay(Premieres.dayOf(premiere)) else tomorrow
                android.app.DatePickerDialog(ctx, { _, y, m, dd ->
                    premiere = Premieres.of(y, m + 1, dd)
                    if (year.isBlank()) year = y.toString()
                }, at.year, at.monthValue - 1, at.dayOfMonth).apply { datePicker.minDate = tomorrow.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.show()
            }
            val ahead = premiere > 0 && Premieres.dayOf(premiere) > Premieres.today(System.currentTimeMillis())
            Flow {
                if (ahead) {
                    Chip((Words.comesOut(Title(title = "", premiere = premiere), ru) ?: "") + "…", true, ::pickDay, color = C.gold)
                    Chip(t("уже вышел", "already out"), false, { premiere = 0 })
                } else Chip(t("ещё не вышел…", "not out yet…"), false, ::pickDay)
            }
            if (ahead) Text(t("Подождёт в афише среди «Скоро выйдут», а утром в этот день я напомню.", "It waits on the bill under «Coming soon», and I'll remind you that morning."), style = T.Muted)
        }
        if (kind == TKind.SERIES) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t("смотрю сезон", "on season"), style = T.Small)
                Field(season, { v ->
                    season = v.filter(Char::isDigit).take(2)
                    // another season starts from its first episode
                    watched = if (old != null && season.toIntOrNull() == old.season && old.episode > 0) old.episode.toString() else ""
                    // Another season brings its own length, when the catalogue knows it.
                    season.toIntOrNull()?.let { n -> Seasons.decode(plan).firstOrNull { it.n == n }?.episodes?.takeIf { it > 0 }?.let { perSeason = it.toString() } }
                }, "1", number = true)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t("просмотрено", "watched"), style = T.Small)
                Field(watched, { watched = it.filter(Char::isDigit).take(3) }, "0", number = true)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t("серий в сезоне", "episodes per season"), style = T.Small)
                Field(perSeason, { perSeason = it.filter(Char::isDigit).take(3) }, "10", number = true)
            }
        }
        if (kind == TKind.SERIES) {
            val probe = Title(title = title, plan = plan, season = season.toIntOrNull() ?: 1)
            val now = System.currentTimeMillis()
            listOfNotNull(Words.seasonsOut(probe, ru, now), Words.air(probe, ru, now)).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), style = T.Small.copy(color = C.gold)) }
            // Episodes marked as seen here (#24) only move the count: no episode is torn, so they feed no pets.
            val from = if (old != null && old.season == (season.toIntOrNull() ?: 1)) old.episode else 0
            val ep = seen()
            if (ep > from) Text(if (ru) "${if (ep == from + 1) "Серия $ep отметится просмотренной" else "Серии ${from + 1}–$ep отметятся просмотренными"} раньше: питомцев не кормят и в статистику не идут. Дальше – с серии ${ep + 1}."
                else "${if (ep == from + 1) "Episode $ep counts" else "Episodes ${from + 1}–$ep count"} as seen before: they don't feed the pets or count in the statistics. Next: episode ${ep + 1}.", style = T.Muted)
            // The season field is where you are, not how many there are: the seasons before it can be taken as watched.
            if (missing.isNotEmpty()) {
                val one = missing.size == 1
                Flow { Chip((if (ru) "уже посмотрел ${Words.seasons(missing, true)}" else "already watched ${Words.seasons(missing, false)}") + if (earlier) " ✓" else "",
                    earlier, { earlier = !earlier }) }
                Text(if (earlier) (if (ru) "${if (one) "Он отметится" else "Они отметятся"} в дневнике как просмотренн${if (one) "ый" else "ые"} раньше: питомцев не кормят и в статистику не идут."
                    else "They go in the diary as seen before: they don't feed the pets or count in the statistics.")
                    else (if (ru) "Это сезон, который ты смотришь сейчас. ${Words.seasons(missing, true).replaceFirstChar { it.uppercase() }} не отмет${if (one) "ится просмотренным" else "ятся просмотренными"}."
                        else "This is the season you're on. ${Words.seasons(missing, false).replaceFirstChar { it.uppercase() }} won't count as watched."), style = T.Muted)
            }
        }
        Text(t("Жанр — от него афиша, зритель в зале и черта питомца", "Genre: it sets the poster, the spectator and the pet's trait").uppercase(), style = T.Eyebrow)
        Flow { for (g in Genre.entries) Chip(Words.genre(g, ru), genre == g, { genre = g }, color = C.genre(g)) }
        AlsoPicker(genre, also) { also = it }
        SubPicker(genre, sub, c.ownSubs(genre)) { sub = it }
        if (old != null) Btn(t("Сохранить", "Save"), {
            remindable()
            co.write { val cv = saveCover(); val tt = build(old.status).copy(cover = cv); office.update(tt); if (marks) office.earlierSeasons(tt, sn, ru, old.added) }; nav.close()
        }, Modifier.fillMaxWidth())
        else if (kind == TKind.SERIES) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn(t("В афишу", "To the bill"), {
                co.write { val cv = saveCover(); val tt = build(Status.WATCH).copy(cover = cv); office.add(tt); if (marks) office.earlierSeasons(tt, sn, ru, System.currentTimeMillis()) }
                nav.close(); nav.tab(Tab.BILL)
            }, Modifier.weight(1f), kind = Kind.GHOST)
            Btn(t("Смотрю", "Watching"), {
                co.write { val cv = saveCover(); val tt = build(Status.RUNNING).copy(cover = cv); office.add(tt); if (marks) office.earlierSeasons(tt, sn, ru, System.currentTimeMillis()) }
                nav.close(); nav.tab(Tab.BILL)
                nav.toast(if (ru) "Абонемент на «${title.trim()}» выдан." else "Season ticket for ${title.trim()} issued.")
            }, Modifier.weight(1f))
        }
            // A season already watched: its stub now (and the ones before, if so), and the series waits in the cupboard at the next season.
            val label = if (marks) Words.seasons(missing + sn, ru) else Words.seasons(listOf(sn), ru)
            Btn(if (ru) "Уже посмотрел $label" else "Watched $label", {
                co.write {
                    val cv = saveCover(); val tt = build(Status.SHELVED).copy(cover = cv)
                    val stub = Seance(tt.title + if (ru) " · сезон ${tt.season}" else " · season ${tt.season}", tt.minutes * tt.perSeason, tt.genre, tt.year, tt.country, cv, -1, false,
                        System.currentTimeMillis(), tt.sub, tt.also)
                    nav.go(Overlay.Log(stub, tt.copy(season = tt.season + 1, episode = 0, perSeason = Seasons.episodes(tt, tt.season + 1) ?: tt.perSeason), if (marks) tt.season else 0))
                }
            }, Modifier.fillMaxWidth(), kind = Kind.GOLD)
        }
        else {
            // Watched already (#32): said plainly, and logging it again is a rewatch.
            val seen = if (kind == TKind.FILM) c.seen(title, year.toIntOrNull()) else null
            if (seen != null) Text(if (ru) "Ты уже смотрел его ${Words.day(seen.at, true)}." else "You watched it on ${Words.day(seen.at, false)}.", style = T.Small.copy(color = C.gold))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn(t("В афишу", "To the bill"), {
                    remindable()
                    co.write { val cv = saveCover(); office.add(build(Status.WATCH).copy(cover = cv)) }; nav.close()
                    nav.toast(if (ru) "«${title.trim()}» в афише." else "${title.trim()} is on the bill.")
                }, Modifier.weight(1f), kind = Kind.GHOST)
                Btn(if (seen != null) t("Посмотрел снова", "Watched again") else t("Уже посмотрел", "Watched it"), {
                    co.write { val cv = saveCover(); val tt = build(Status.WATCH); nav.go(Overlay.Log(Seance(tt.title, tt.minutes, tt.genre, tt.year, tt.country, cv, -1, seen != null, System.currentTimeMillis(), tt.sub, tt.also))) }
                }, Modifier.weight(1f))
            }
        }
        Box(Modifier.size(1.dp))
    }
}
