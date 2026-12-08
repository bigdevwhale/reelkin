package app.reelkin.ui.sheets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.reelkin.container
import app.reelkin.data.Stage
import app.reelkin.data.Ticket
import app.reelkin.domain.Cinema
import app.reelkin.domain.Copies
import app.reelkin.domain.Room
import app.reelkin.domain.SHINE
import app.reelkin.domain.Slot
import app.reelkin.domain.Thing
import app.reelkin.domain.Wall
import app.reelkin.domain.Words
import app.reelkin.domain.buy
import app.reelkin.domain.place
import app.reelkin.ui.LocalRu
import app.reelkin.ui.Nav
import app.reelkin.ui.Overlay
import app.reelkin.ui.ShopTab
import app.reelkin.ui.art.Art
import app.reelkin.ui.art.BoothScene
import app.reelkin.ui.art.PetArt
import app.reelkin.ui.art.PixelCanvas
import app.reelkin.ui.art.Scenery
import app.reelkin.ui.components.Btn
import app.reelkin.ui.components.BufImage
import app.reelkin.ui.components.FitBuf
import app.reelkin.ui.components.Kind
import app.reelkin.ui.components.PosterImage
import app.reelkin.ui.components.Sheet
import app.reelkin.ui.components.Tabs
import app.reelkin.ui.components.t
import app.reelkin.ui.theme.C
import app.reelkin.ui.theme.R8
import app.reelkin.ui.theme.T

/* ---------------- the buffet ---------------- */

@Composable
fun ShopSheet(c: Cinema, nav: Nav, first: ShopTab = ShopTab.THINGS) {
    val ru = LocalRu.current
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(first) }
    // What's on show in the booth above: what stands there, with things, a wallpaper or a room being tried on instead.
    var tryOn by remember { mutableStateOf(emptyMap<Slot, Thing?>()) }
    var wallTry by remember { mutableStateOf<Wall?>(null) }
    var roomTry by remember { mutableStateOf<Room?>(null) }
    val things = remember(tryOn, c) { (c.placed + tryOn).filterValues { it != null }.mapValues { it.value!! } }
    val preview = remember { BoothScene() }
    val look = remember(things, wallTry, roomTry, c) { app.reelkin.ui.booth.lookOf(c, ctx, ru, things, wallTry ?: c.wall, roomTry ?: c.room) }
    val tried = tryOn.count { (sl, t) -> t != c.on(sl) } + (if (wallTry != null && wallTry != c.wall) 1 else 0) + (if (roomTry != null && roomTry != c.room) 1 else 0)
    Sheet(nav::close, header = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Буфет", "Buffet"), style = T.Title, modifier = Modifier.weight(1f))
            Text("🍿 ${c.popcorn}", style = T.Strong.copy(color = C.gold), modifier = Modifier.clip(CircleShape).background(C.goldSoft).padding(horizontal = 12.dp, vertical = 5.dp))
        }
        Box(Modifier.fillMaxWidth().clip(R8.Lg).border(1.dp, C.line, R8.Lg)) {
            PixelCanvas(BoothScene.W, BoothScene.H, Modifier.fillMaxWidth(), fine = BoothScene.F) { b, tick ->
                preview.draw(b, look, tick * Art.FRAME_MS / 1000.0, Art.FRAME_MS / 1000.0)
            }
            if (tried > 0) Text(if (ru) "примерка · $tried" else "trying on · $tried", style = T.Small.copy(color = C.onGold),
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).clip(CircleShape).background(C.gold).padding(horizontal = 10.dp, vertical = 3.dp))
            if (tried > 0) Text(t("вернуть", "undo"), style = T.Small.copy(color = C.ink),
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(CircleShape).background(C.surface).clickable { tryOn = emptyMap(); wallTry = null; roomTry = null }
                    .padding(horizontal = 10.dp, vertical = 3.dp))
        }
        Tabs(listOf(t("Вещи", "Things"), t("Стены", "Walls"), t("Плёнки", "Reels"), t("Трофеи", "Trophies")), tab.ordinal, { tab = ShopTab.entries[it] })
    }, page = tab) {
        app.reelkin.ui.components.FirstVisit(app.reelkin.ui.components.Tip.SHOP, c.s)
        when (tab) {
            ShopTab.THINGS -> {
                Text(t("Нажми на вещь — она появится в будке на примерку. На каждом месте стоит одна вещь, купленное можно менять сколько угодно.",
                    "Tap a thing to try it in the booth. Each place holds one thing; what you've bought you can swap as often as you like."), style = T.Small)
                Text(t("Попкорн: 10 за фильм, 3 за серию, 15 за финал сезона, ещё 5 за пасхалку и пересмотр.",
                    "Popcorn: 10 a film, 3 an episode, 15 a season finale, 5 more for a post-credits scene or a rewatch."), style = T.Small)
                for (sl in Slot.entries) {
                    val list = Thing.entries.filter { it.slot == sl && !it.trophy }
                    if (list.isEmpty()) continue
                    Text(slotName(sl, ru).uppercase(), style = T.Eyebrow, modifier = Modifier.padding(top = 6.dp))
                    ThingGrid(c, nav, list, tryOn) { tryOn = it }
                }
            }
            ShopTab.WALLS -> WallsTab(c, nav, wallTry, roomTry, { wallTry = it }, { roomTry = it })
            ShopTab.COPIES -> CopiesTab(c, nav)
            ShopTab.TROPHIES -> {
                Text(t("Дорогие вещи — для тех, у кого уже всё есть.", "Dear things, for when you've got everything else."), style = T.Small)
                ThingGrid(c, nav, Thing.entries.filter { it.trophy }, tryOn) { tryOn = it }
                ShineCard(c, nav)
            }
        }
    }
}

/** Things two to a row: try on by tapping, buy, or put up and take down what's yours. */
@Composable
private fun ThingGrid(c: Cinema, nav: Nav, list: List<Thing>, tryOn: Map<Slot, Thing?>, setTry: (Map<Slot, Thing?>) -> Unit) {
    val ru = LocalRu.current
    val co = LocalContext.current.container
    for (row in list.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (th in row) {
            val has = c.has(th)
            val on = c.on(th.slot) == th
            val trying = !has && tryOn[th.slot] == th
            val (n, about) = thingName(th, ru)
            ShopItem(n, about, has, on, th.price, c.popcorn >= th.price, Modifier.weight(1f), trying,
                onTry = { setTry(if (tryOn[th.slot] == th) tryOn - th.slot else tryOn + (th.slot to th)) },
                picture = { ThingPicture(th, c) }) {
                setTry(tryOn - th.slot)
                when {
                    on -> co.write { settings.update { it.place(th.slot, null) } }
                    has -> co.write { settings.update { it.place(th.slot, th) } }
                    else -> {
                        co.write { settings.update { it.buy(th) } }
                        nav.scene.burst()
                        nav.say(when (th.slot) {
                            Slot.SEAT -> if (ru) "Моё место! Никому не отдам." else "My seat! Nobody else's."
                            Slot.PROJECTOR -> if (ru) "Золотой! Теперь у нас самый настоящий дворец кино." else "Golden! Now we're a real picture palace."
                            Slot.SIGN -> if (th == Thing.MARQUEE) (if (ru) "Наше имя — в огнях!" else "Our name in lights!") else (if (ru) "Светится! Красота." else "It glows! Lovely.")
                            else -> if (ru) "Красиво. Совсем как в настоящем кинотеатре." else "Lovely. Just like a real picture house."
                        })
                    }
                }
            }
        }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** Rooms to move to, and the booth's wallpaper. */
@Composable
private fun WallsTab(c: Cinema, nav: Nav, wallTry: Wall?, roomTry: Room?, setWall: (Wall?) -> Unit, setRoom: (Room?) -> Unit) {
    val ru = LocalRu.current
    val co = LocalContext.current.container
    Text(t("Комнаты", "Rooms").uppercase(), style = T.Eyebrow)
    Text(t("Кинотеатр можно перевезти: вещи переедут вместе с тобой.", "The cinema can move: your things come along."), style = T.Small)
    for (row in Room.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (r in row) {
            val has = c.has(r); val on = c.room == r
            val pic = remember(r, c.wall) { Scenery.room(r.file ?: c.wall.file) }
            Column(Modifier.weight(1f).clip(R8.Lg).background(C.surface2).then(if (on) Modifier.border(2.dp, C.gold, R8.Lg) else if (roomTry == r) Modifier.border(2.dp, C.velvet, R8.Lg) else Modifier)
                .clickable { setRoom(r); if (has && !on) { setRoom(null); co.write { settings.update { it.copy(room = r.name) } } } }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (pic != null) BufImage(pic, Modifier.clip(R8.Md), scale = .85.dp)
                Text(roomName(r, ru), style = T.Strong, maxLines = 1)
                when {
                    on -> Text(t("ты здесь", "you're here"), style = T.Small.copy(color = C.gold))
                    has -> Text(t("переехать", "move here"), style = T.Small.copy(color = C.ink))
                    else -> Btn("${r.price} 🍿", {
                        setRoom(null)
                        co.write { settings.update { s -> if (r.key in s.bought) s.copy(room = r.name) else s.copy(bought = s.bought + r.key, spent = s.spent + r.price, room = r.name) } }
                        nav.scene.burst(); nav.say(if (ru) "Кино под звёздами! Тут даже воздух другой." else "Films under the stars! Even the air's different.")
                    }, Modifier.fillMaxWidth(), kind = Kind.GOLD, small = true, enabled = c.popcorn >= r.price)
                }
            }
        }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    }
    Text(t("Обои", "Wallpaper").uppercase(), style = T.Eyebrow, modifier = Modifier.padding(top = 6.dp))
    if (c.room != Room.BOOTH) Text(t("Обои клеятся в будке: здесь вместо стен — кирпич соседнего дома.", "Wallpaper goes up in the booth; out here the wall is next door's brick."), style = T.Small)
    for (row in Wall.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (w in row) {
            val has = c.has(w); val on = c.wall == w
            val room = remember(w) { Scenery.room(w.file) }
            Column(Modifier.weight(1f).clip(R8.Lg).background(C.surface2).then(if (on) Modifier.border(2.dp, C.gold, R8.Lg) else if (wallTry == w) Modifier.border(2.dp, C.velvet, R8.Lg) else Modifier)
                .clickable { setWall(w); if (c.room != Room.BOOTH) setRoom(Room.BOOTH); if (has && !on) co.write { settings.update { it.copy(wall = w.name) } } }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (room != null) BufImage(room, Modifier.clip(R8.Md), scale = .85.dp)
                Text(wallName(w, ru), style = T.Strong, maxLines = 1)
                when {
                    on -> Text(t("на стенах", "on the walls"), style = T.Small.copy(color = C.gold))
                    has -> Text(t("поклеить", "put up"), style = T.Small.copy(color = C.ink))
                    else -> Btn("${w.price} 🍿", {
                        co.write { settings.update { s -> s.copy(bought = s.bought + ("WALL_" + w.name), spent = s.spent + w.price, wall = w.name) } }
                        nav.scene.burst(); nav.say(if (ru) "Новые обои! Пахнет клеем и попкорном." else "New wallpaper! Smells of glue and popcorn.")
                    }, Modifier.fillMaxWidth(), kind = Kind.GOLD, small = true, enabled = c.popcorn >= w.price)
                }
            }
        }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** Copies of what you've watched (#30): a collection that never fills up, like Songling's records. */
@Composable
private fun CopiesTab(c: Cinema, nav: Nav) {
    val ru = LocalRu.current
    val co = LocalContext.current.container
    val mine = c.copies
    val next = Copies.price(c.s.copies.size, false)
    Text(if (mine.isEmpty()) t("Копии просмотренных фильмов и сезонов: бобина в жестяной коробке. Каждая следующая чуть дороже, любимый фильм (пять звёзд или пересмотр) — вдвое дешевле.",
        "Copies of films and seasons you've watched: a reel in a tin. Each costs a little more than the last; one you love (five stars or a rewatch) is half price.")
    else t("Копий: ${mine.size} · следующая — $next 🍿, любимый фильм — ${Copies.price(c.s.copies.size, true)} 🍿",
        "Copies: ${mine.size} · the next $next 🍿, one you love ${Copies.price(c.s.copies.size, true)} 🍿"), style = T.Small)
    if (mine.isNotEmpty()) {
        var all by remember { mutableStateOf(false) }
        Text(t("Тапни по копии — её постер повиснет в рамке в будке.", "Tap a copy to hang its poster in the booth's frame."), style = T.Small)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = (maxWidth - 8.dp * 3) / 4
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in mine.take(if (all) mine.size else 8).chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (tk in row) {
                        val key = Copies.key(tk)
                        val framed = c.s.framed == key
                        Box(Modifier.clip(R8.Sm).then(if (framed) Modifier.border(2.dp, C.gold, R8.Sm) else Modifier).clickable {
                            co.write { settings.update { it.copy(framed = if (framed) "" else key) } }
                            nav.toast(if (framed) t2(ru, "В рамке снова любимый фильм", "The favourite's back in the frame") else t2(ru, "В рамке: «${tk.title}»", "In the frame: «${tk.title}»"))
                        }) {
                            PosterImage(tk.title, tk.genre, tk.cover, 24, 34, Modifier, scale = side / 24)
                            if (framed) Text(t("в рамке", "framed"), style = T.Small.copy(color = C.onGold),
                                modifier = Modifier.align(Alignment.TopCenter).padding(4.dp).clip(CircleShape).background(C.gold).padding(horizontal = 6.dp, vertical = 1.dp))
                        }
                    }
                }
            }
        }
        if (mine.size > 8) Btn(if (all) t("Свернуть", "Less") else t("Вся коллекция", "The whole collection"), { all = !all }, Modifier.fillMaxWidth(), kind = Kind.GHOST, small = true)
    }
    val todo = c.copiesToBuy
    if (todo.isEmpty()) {
        if (mine.isEmpty()) Text(t("Посмотри фильм — и его копию можно будет взять.", "Watch a film and its copy can be yours."), style = T.Muted)
        return
    }
    var more by remember { mutableStateOf(false) }
    Text(t("Можно взять", "To get"), style = T.Strong, modifier = Modifier.padding(top = 4.dp))
    for (tk in todo.take(if (more) 40 else 6)) {
        val loved = c.loved(tk)
        val price = c.copyPrice(tk)
        Row(Modifier.fillMaxWidth().clip(R8.Sm).clickable { nav.go(Overlay.Stub(tk.id)) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PosterImage(tk.title, tk.genre, tk.cover, 24, 34, Modifier.clip(R8.Sm), scale = 1.4.dp)
            Column(Modifier.weight(1f)) {
                Text(tk.title, style = T.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(tk.year?.toString(), Words.genre(tk.genre, ru), if (loved) t("любимый — вдвое дешевле", "loved — half price") else null).joinToString(" · "),
                    style = T.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Btn("$price 🍿", { buyCopy(co, c, tk); nav.toast(if (ru) "«${tk.title}» — в коллекции" else "«${tk.title}» is in the collection") },
                kind = Kind.GOLD, small = true, enabled = c.popcorn >= price)
        }
    }
    if (todo.size > 6) Btn(if (more) t("Свернуть", "Less") else t("Показать ещё", "Show more"), { more = !more }, Modifier.fillMaxWidth(), kind = Kind.GHOST, small = true)
}

private fun t2(ru: Boolean, r: String, e: String) = if (ru) r else e

/** Buys [tk]'s copy at what it costs when the write lands, so two quick taps never pay twice. */
private fun buyCopy(co: app.reelkin.AppContainer, c: Cinema, tk: Ticket) {
    val key = Copies.key(tk); val loved = c.loved(tk)
    co.write { settings.update { s -> if (key in s.copies) s else s.copy(spent = s.spent + Copies.price(s.copies.size, loved), copies = s.copies + key) } }
}

/** A shine for the pet in the booth: the rare colours, bought. */
@Composable
private fun ShineCard(c: Cinema, nav: Nav) {
    val ru = LocalRu.current
    val co = LocalContext.current.container
    val p = c.pet
    Column(Modifier.fillMaxWidth().clip(R8.Lg).background(C.surface2).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(.4f).height(96.dp).clip(R8.Md).background(C.surface), contentAlignment = Alignment.Center) {
                if (p != null) FitBuf(remember(p.species, p.stage, p.form) { PetArt.portrait(p.species, if (p.pet.hatched) p.stage else Stage.EGG, true, p.form) }, Modifier.fillMaxSize().padding(8.dp))
                else Text("✦", style = T.Title.copy(color = C.gold))
            }
            Column(Modifier.weight(.6f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(t("Блеск", "Shine"), style = T.Strong)
                Text(t("Искры вокруг питомца – как у одного из шестнадцати. Для того, кто сейчас в будке.", "Sparkles around the pet, like one in sixteen. For whoever's in the booth."), style = T.Small)
            }
        }
        when {
            p == null || !p.pet.hatched -> Text(t("Сначала питомец должен вылупиться.", "The pet has to hatch first."), style = T.Small.copy(color = C.muted))
            p.pet.shiny -> Text(t("${c.name(p, ru)} уже сияет ✦", "${c.name(p, ru)} already shines ✦"), style = T.Small.copy(color = C.gold))
            else -> Btn("$SHINE 🍿", {
                val pet = p.pet
                co.write {
                    db.dao().update(pet.copy(shiny = true))
                    settings.update { it.copy(spent = it.spent + SHINE) }
                }
                nav.scene.burst(40); nav.say(if (ru) "Я сияю! Смотри, как переливаюсь." else "I shine! Look at me shimmer.")
            }, Modifier.fillMaxWidth(), kind = Kind.GOLD, small = true, enabled = c.popcorn >= SHINE)
        }
    }
}

/** A thing for sale: its picture on a soft stage, name, a word on it, and the price or a way to put it up or take it down. */
@Composable
private fun ShopItem(name: String, about: String, has: Boolean, on: Boolean, price: Int, can: Boolean, modifier: Modifier, trying: Boolean, onTry: () -> Unit, picture: @Composable () -> Unit, onClick: () -> Unit) {
    Column(modifier.clip(R8.Lg).background(C.surface2).then(if (on) Modifier.border(2.dp, C.gold.copy(alpha = .7f), R8.Lg) else if (trying) Modifier.border(2.dp, C.velvet, R8.Lg) else Modifier)
        .clickable(onClick = onTry).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(96.dp).clip(R8.Md).background(C.surface), contentAlignment = Alignment.Center) { picture() }
        Text(name, style = T.Strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(when { trying -> t("на примерке", "trying on"); has && !on -> t("в шкафу", "in the cupboard"); else -> about }, style = T.Small.copy(color = if (trying) C.velvet else C.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Btn(when { on -> t("убрать", "take down"); has -> t("поставить", "put up"); else -> "$price 🍿" }, onClick, Modifier.fillMaxWidth().padding(top = 4.dp),
            kind = if (on) Kind.GHOST else Kind.GOLD, small = true, enabled = has || can)
    }
}

/** What a thing looks like: its picture from the booth, or, for the lights and signs, drawn here. */
@Composable
private fun ThingPicture(th: Thing, c: Cinema) {
    val pic = remember(th) { if (th == Thing.GOLD_PROJECTOR) Scenery.gold("projector") else th.sprite?.let { Scenery.pic(it) } }
    if (pic != null) {
        val k = minOf(80f / pic.buf.h, 140f / pic.buf.w).coerceAtMost(2.4f)
        BufImage(pic.buf, scale = k.dp)
        return
    }
    fun neon(text: String, color: Long, glow: Long) = @Composable { Text(text, style = T.Title.copy(color = Color(color), shadow = Shadow(Color(glow), blurRadius = 18f))) }
    when (th) {
        Thing.NEON -> neon(t("ТИШЕ", "HUSH"), 0xFFFF7AB0, 0xFFFF3A8A)()
        Thing.NEON_KINO -> neon(t("КИНО", "FILM"), 0xFF7AE8FF, 0xFF2AB8E8)()
        Thing.NEON_STAR -> neon("★", 0xFFFFE07A, 0xFFFFB02A)()
        Thing.MARQUEE -> app.reelkin.ui.Marquee(c.s.cinema, Modifier.padding(horizontal = 6.dp))
        Thing.FLAGS -> Canvas(Modifier.fillMaxWidth().height(60.dp)) {
            val cols = listOf(0xFFD8463E, 0xFFF0C048, 0xFF3E9AC8, 0xFF6AB85A, 0xFFE8E0D0).map { Color(it) }
            val n = 8
            for (i in 0 until n) {
                val x0 = size.width * i / n; val x1 = size.width * (i + 1) / n
                val y0 = size.height * (.25f + .12f * kotlin.math.sin(i * .9f)); val y1 = size.height * (.25f + .12f * kotlin.math.sin((i + 1) * .9f))
                drawLine(C.line, Offset(x0, y0), Offset(x1, y1), 3f)
                val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
                drawPath(Path().apply { moveTo(cx - 14f, cy); lineTo(cx + 14f, cy); lineTo(cx, cy + 30f); close() }, cols[i % cols.size])
            }
        }
        Thing.LANTERNS -> Canvas(Modifier.fillMaxWidth().height(60.dp)) {
            val cols = listOf(0xFFFF8A3A, 0xFFF04848, 0xFFFFC848, 0xFFFF6A9A).map { Color(it) }
            drawLine(C.line, Offset(0f, size.height * .2f), Offset(size.width, size.height * .2f), 3f)
            for (i in 0 until 4) {
                val x = size.width * (i + .5f) / 4; val y = size.height * .6f
                drawLine(C.line, Offset(x, size.height * .2f), Offset(x, y - 18f), 2f)
                drawCircle(cols[i].copy(alpha = .25f), 30f, Offset(x, y)); drawOval(cols[i], Offset(x - 18f, y - 15f), androidx.compose.ui.geometry.Size(36f, 30f))
            }
        }
        else -> Canvas(Modifier.fillMaxWidth().height(60.dp)) {
            val cols = listOf(0xFFFF5A6A, 0xFFFFD84A, 0xFF6AD0FF, 0xFF8AFF7A).map { Color(it) }
            val n = 9
            var prev: Offset? = null
            for (i in 0 until n) {
                val x = size.width * (i + .5f) / n; val y = size.height * (.3f + .25f * kotlin.math.sin(i * 0.9f))
                prev?.let { drawLine(C.line, it, Offset(x, y), 3f) }
                prev = Offset(x, y)
                drawCircle(cols[i % 4].copy(alpha = .3f), 14f, Offset(x, y + 10f)); drawCircle(cols[i % 4], 7f, Offset(x, y + 10f))
            }
        }
    }
}

internal fun slotName(sl: Slot, ru: Boolean): String = when (sl) {
    Slot.LIGHTS -> if (ru) "Огни" else "Lights"
    Slot.SEAT -> if (ru) "Где сидеть" else "Seat"
    Slot.SIGN -> if (ru) "Вывеска" else "Sign"
    Slot.SNACK -> if (ru) "Буфетная стойка" else "Snacks"
    Slot.RUG -> if (ru) "Ковёр" else "Rug"
    Slot.PLANT -> if (ru) "Растение" else "Plant"
    Slot.CLOCK -> if (ru) "Часы" else "Clock"
    Slot.PROJECTOR -> if (ru) "Проектор" else "Projector"
}

/** A thing's name and a word on it. */
internal fun thingName(th: Thing, ru: Boolean): Pair<String, String> {
    fun p(r: String, ra: String, e: String, ea: String) = if (ru) r to ra else e to ea
    return when (th) {
        Thing.GARLAND -> p("Гирлянда", "мигает над проектором", "String lights", "twinkles over the projector")
        Thing.FLAGS -> p("Флажки", "праздничные, из ткани", "Bunting", "cloth flags, festive")
        Thing.LANTERNS -> p("Фонарики", "бумажные, тёплый свет", "Lanterns", "paper, a warm glow")
        Thing.CHAIR -> p("Бархатное кресло", "смотреть сидя", "Velvet armchair", "to watch sitting down")
        Thing.SOFA -> p("Диванчик", "изумрудный, на двоих", "Emerald loveseat", "velvet, for two")
        Thing.BEANBAG -> p("Кресло-мешок", "плюхнуться и смотреть", "Bean bag", "flop down and watch")
        Thing.NEON -> p("Неон «ТИШЕ»", "розовый, моргает", "«HUSH» neon", "pink, flickers")
        Thing.NEON_KINO -> p("Неон «КИНО»", "холодно-голубой", "«FILM» neon", "ice blue")
        Thing.NEON_STAR -> p("Неоновая звезда", "как на аллее славы", "Neon star", "walk-of-fame style")
        Thing.MARQUEE -> p("Вывеска в огнях", "с названием кинотеатра", "Name in lights", "your cinema's name")
        Thing.POPCORN -> p("Попкорн-машина", "у окошка в зал", "Popcorn machine", "by the port")
        Thing.SODA -> p("Газировка", "автомат на три вкуса", "Soda fountain", "three flavours")
        Thing.CANDY -> p("Сахарная вата", "розовое облако", "Candy floss cart", "a pink cloud")
        Thing.RUG -> p("Ковёр с бобиной", "красный, с каймой", "A reel rug", "red, gold-edged")
        Thing.FILM_RUG -> p("Ковёр-плёнка", "кадр за кадром", "Film-strip rug", "frame by frame")
        Thing.RUNNER -> p("Дорожка", "полосатая, с бахромой", "Striped runner", "fringed")
        Thing.PLANT -> p("Монстера", "в латунном горшке", "A monstera", "in a brass pot")
        Thing.CACTUS -> p("Кактус", "цветёт!", "A cactus", "in bloom!")
        Thing.FICUS -> p("Фикус", "в плетёной корзине", "Fiddle-leaf fig", "in a wicker basket")
        Thing.CLOCK -> p("Часы на стене", "к началу сеанса", "A wall clock", "for showtime")
        Thing.CUCKOO -> p("Часы с кукушкой", "ку-ку!", "Cuckoo clock", "cuckoo!")
        Thing.SUNBURST -> p("Часы-солнце", "золотые лучи", "Sunburst clock", "golden rays")
        Thing.GOLD_PROJECTOR -> p("Золотой проектор", "для киноманов", "Golden projector", "for film buffs")
    }
}

internal fun roomName(r: Room, ru: Boolean): String = when (r) {
    Room.BOOTH -> if (ru) "Киноаппаратная" else "Projection booth"
    Room.ROOF -> if (ru) "Кино на крыше" else "Rooftop cinema"
}

internal fun wallName(w: Wall, ru: Boolean): String = when (w) {
    Wall.PLUM -> if (ru) "Сливовые" else "Plum damask"
    Wall.GREEN -> if (ru) "Зелёный бархат" else "Green velvet"
    Wall.NAVY -> if (ru) "Звёздная ночь" else "Starry night"
    Wall.DECO -> if (ru) "Ар-деко" else "Art deco"
    Wall.BRICK -> if (ru) "Кирпич" else "Brick"
}
