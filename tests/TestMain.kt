import br.com.primecell.registrodealbuns.*
import android.content.Context
import org.json.JSONObject
import java.io.File

var passed = 0; var failed = 0
fun check(name: String, cond: Boolean) {
    if (cond) { passed++; println("PASS $name") } else { failed++; println("FAIL $name") }
}
fun throws(name: String, block: () -> Unit) {
    var threw = false
    try { block() } catch (e: Exception) { threw = true }
    check(name, threw)
}

fun main(args: Array<String>) {
    val fixtures = File(args.getOrElse(0) { "tests/fixtures" })

    // ---- modelos ----
    check("normKey acento", normKey("Legião Urbana!") == "legiao urbana")
    check("normKey japonês não esvazia", normKey("宇多田ヒカル").isNotEmpty())
    check("normKey cirílico não esvazia", normKey("Кино").isNotEmpty())
    check("normKey coreano distinto", normKey("방탄소년단") != normKey("블랙핑크"))
    check("clean remaster", cleanAlbumTitle("Aqualung [2001 Remaster]") == "Aqualung")
    check("clean deluxe", cleanAlbumTitle("X (Deluxe Edition)") == "X")
    check("nonStudio live at", isNonStudio("Live at Wembley"))
    check("nonStudio (Live)", isNonStudio("Show (Live)"))
    check("studio Live Through This", !isNonStudio("Live Through This"))
    check("nonStudio EP 3+ faixas", isNonStudio("Something - EP"))
    check("nonStudio coletânea", isNonStudio("Greatest Hits"))
    check("studio ok", !isNonStudio("Fireworks"))
    check("pct 199/200 = 99", pctOf(199, 200) == 99)
    check("pct completo = 100", pctOf(200, 200) == 100)
    check("slug A/B != A B", slug("A/B") != slug("A B"))
    check("slug AC/DC seguro", shareFileNameValid("conquista-${slug("AC/DC")}.png"))
    check("share nome inválido", !shareFileNameValid("../share_evil/x.png"))
    check("trackKey feat casa", trackKey("Song (feat. X)") == trackKey("Song"))
    check("trackKey feat. sufixo", trackKey("Song feat. X") == trackKey("Song"))
    check("trackKey live não casa", trackKey("Song (Live)") != trackKey("Song"))
    check("trackKey remaster casa", trackKey("Song (2011 Remaster)") == trackKey("Song"))

    // Platina prematura com álbum sem faixas
    val prem = Band("Prematura")
    val pa = Album("Cheio", 2000); pa.tracks.add(Track("A", heard = true))
    prem.albums.add(pa); prem.albums.add(Album("Vazio", 2001))
    check("sem Platina com álbum vazio", !prem.complete)

    // ---- registro vazio + marcação ----
    val store = Store(Context())
    check("registro nasce vazio", store.bands.isEmpty() && !store.started)
    val band = Band("Angra"); val alb = Album("Fireworks", 1998)
    alb.tracks.addAll(listOf(Track("Wings of Reality"), Track("Petrified Eyes"), Track("Paradise")))
    band.albums.add(alb); store.bands.add(band)
    alb.tracks[1].manualOff = true
    val listens = listOf(
        Listen("Angra", "Wings of Reality", "Fireworks", 100),
        Listen("Angra", "Petrified Eyes", "Fireworks", 101),
        Listen("Angra", "Paradise", "Fireworks", 102)
    )
    val r = Sync.applyListens(store, listens)
    check("marcou 2 (manualOff fora)", r.marked == 2 && alb.heardCount == 2)
    check("sem trofeu ainda", alb.trophyAt == null)
    alb.tracks[1].manualOff = false
    Sync.applyListens(store, listens)
    check("album completo + Disco de Ouro", alb.complete && alb.earned && alb.trophyAt == todayIso())
    check("platina", band.earned)

    // sync por álbum: Intro de um álbum não marca Intro de outro
    val sIntro = Store(Context())
    val bIntro = Band("Banda Intro")
    val a1 = Album("Um", 2000); a1.tracks.add(Track("Intro")); a1.tracks.add(Track("Fim"))
    val a2 = Album("Dois", 2001); a2.tracks.add(Track("Intro")); a2.tracks.add(Track("Fim"))
    bIntro.albums.addAll(listOf(a1, a2)); sIntro.bands.add(bIntro)
    Sync.applyListens(sIntro, listOf(Listen("Banda Intro", "Intro", "Um", 500)))
    check("Intro só no álbum ouvido", a1.tracks[0].heard && !a2.tracks[0].heard)
    Sync.applyListens(sIntro, listOf(Listen("Banda Intro", "Fim", "", 501)))
    check("título repetido sem álbum não marca", !a1.tracks[1].heard && !a2.tracks[1].heard)
    Sync.applyListens(sIntro, listOf(Listen("Banda Intro", "Fim", "Greatest Hits", 502)))
    check("coletânea não marca estúdio", !a1.tracks[1].heard && !a2.tracks[1].heard)
    // feat. casa
    val sFeat = Store(Context()); val bFeat = Band("Feat")
    val aFeat = Album("Alb", 2020); aFeat.tracks.add(Track("Musica")); aFeat.tracks.add(Track("Outra"))
    bFeat.albums.add(aFeat); sFeat.bands.add(bFeat)
    Sync.applyListens(sFeat, listOf(Listen("Feat", "Musica (feat. Alguem)", "Alb", 600)))
    check("feat. marca", aFeat.tracks[0].heard)
    // homônimos: álbum decide; sem álbum marca em todos (não só um)
    val sHom = Store(Context())
    val h1 = Band("Homônimo"); val ha1 = Album("Alpha", 2000)
    ha1.tracks.add(Track("Song")); ha1.tracks.add(Track("X"))
    h1.albums.add(ha1)
    val h2 = Band("Homônimo"); val ha2 = Album("Beta", 2001)
    ha2.tracks.add(Track("Song")); ha2.tracks.add(Track("Y"))
    h2.albums.add(ha2)
    sHom.bands.addAll(listOf(h1, h2))
    Sync.applyListens(sHom, listOf(Listen("Homônimo", "Song", "Beta", 700)))
    check("homônimo: álbum decide", !ha1.tracks[0].heard && ha2.tracks[0].heard)

    // ---- Descobertas ----
    val s2 = Store(Context())
    val four = (1..4).map { Listen("Nova Banda", "Musica $it", "", 200L + it) }
    Sync.applyListens(s2, four)
    check("4 distintas nao detecta", s2.detected.isEmpty())
    val five = four + Listen("Nova Banda", "Musica 5", "", 210)
    val r5 = Sync.applyListens(s2, five)
    check("5 distintas detecta", s2.detected.size == 1 && r5.newDetected == 1 && s2.detected[0].count == 5)
    // janela parcial não encolhe nem remove
    Sync.applyListens(s2, four, fullWindow = false)
    check("parcial não encolhe Descobertas", s2.detected.size == 1 && s2.detected[0].count == 5)
    // janela completa abaixo de 5 remove
    Sync.applyListens(s2, four, fullWindow = true)
    check("completa abaixo de 5 remove", s2.detected.isEmpty())
    Sync.applyListens(s2, five)
    s2.ignoredArtists.add(normKey("Nova Banda"))
    Sync.applyListens(s2, five)
    check("ignorado some e nao volta", s2.detected.isEmpty())
    val s3 = Store(Context())
    Sync.applyListens(s3, (1..7).map { Listen("Outra", "Mesma", "", 300L + it) })
    check("mesma musica 7x nao detecta", s3.detected.isEmpty())
    val s4 = Store(Context()); s4.bands.add(Band("Nova Banda"))
    Sync.applyListens(s4, five)
    check("registrada nao detecta", s4.detected.isEmpty())

    // ---- parsing (fixtures no repositório, sem rede) ----
    val libreJson = File(fixtures, "librefm.json").readText()
    val (ll, _, lp) = Sync.parseLibreFmPage(libreJson)
    check("libre.fm parse fixture", ll.size == 1 && ll[0].artist.isNotEmpty() && lp >= 1)
    val lbJson = File(fixtures, "listenbrainz.json").readText()
    val (bl, bt, _) = Sync.parseListenBrainzPage(lbJson)
    check("listenbrainz parse fixture", bl.isNotEmpty() && bt > 0)
    val arrJson = """{"recenttracks":{"track":[{"artist":{"#text":"A"},"name":"Tocando","album":{"#text":""},"@attr":{"nowplaying":"true"}},{"artist":{"#text":"A"},"name":"Ouvida","album":{"#text":"Alb"},"date":{"uts":"123"}}],"@attr":{"page":"1","totalPages":"3"}}}"""
    val (al, _, ap) = Sync.parseLibreFmPage(arrJson)
    check("libre array+nowplaying", al.size == 1 && al[0].track == "Ouvida" && ap == 3)
    throws("libre usuário inexistente avisa") {
        Sync.parseLibreFmPage("""{"error":6,"message":"User not found"}""")
    }
    throws("listenbrainz erro avisa") {
        Sync.parseListenBrainzPage("""{"code":404,"error":"User not found"}""")
    }

    // ---- estatísticas ----
    val st = Sync.buildStats(listens, 3, "listenbrainz", "alguem") { "Rock" }
    check("stats topArtist+dono", st.optString("topArtist") == "Angra" &&
        st.optInt("totalListens") == 3 && st.optString("source") == "listenbrainz" &&
        st.optString("user") == "alguem")
    val genreListens = (1..6).map { Listen("RockBand", "R$it", "", it.toLong()) } +
        (1..2).map { Listen("PopBand", "P$it", "", 100L + it) }
    val stG = Sync.buildStats(genreListens, 8) { if (it == "RockBand") "Rock" else "Pop" }
    check("gênero ponderado 75%", stG.optString("genre") == "Rock" && stG.optInt("genrePct") == 75)

    // ---- busca: fusão entre fontes, homônimos separados ----
    val merged = Import.mergeHits(listOf(
        listOf(Import.ArtistHit("Angra", "Metal", itunesId = 1)),
        listOf(Import.ArtistHit("Angra", imageUrl = "img", deezerId = 9)),
        listOf(Import.ArtistHit("Angra", "Group · BR", mbid = "mb-1"))
    ))
    check("busca funde 3 fontes em 1", merged.size == 1 && merged[0].itunesId == 1L &&
        merged[0].mbid == "mb-1" && merged[0].imageUrl == "img")
    val homonyms = Import.mergeHits(listOf(
        listOf(
            Import.ArtistHit("Nirvana", "Rock", itunesId = 1),
            Import.ArtistHit("Nirvana", "Pop", itunesId = 2)
        ),
        listOf(Import.ArtistHit("Nirvana", imageUrl = "img", deezerId = 9))
    ))
    check("homônimos não fundem nem repetem", homonyms.size == 2)

    // ---- discografia: dedupe e edição ----
    val deduped = Import.dedupeAlbums(listOf(
        Import.AlbInfo(1, "Album", 2000, "", 10),
        Import.AlbInfo(2, "Album", 2001, "", 12),   // reedição
        Import.AlbInfo(3, "Album", 2015, "", 8),    // homônimo legítimo
        Import.AlbInfo(4, "Outro", 2005, "", 9)
    ))
    check("dedupe reedição x homônimo", deduped.size == 3 && deduped[0].id == 1L)
    val chosen = Import.chooseRelease(listOf(
        Import.ReleaseInfo("deluxe", "Official", "2020-01-01", 20),
        Import.ReleaseInfo("original", "Official", "2000-01-01", 10),
        Import.ReleaseInfo("bootleg", "Bootleg", "1999-01-01", 30)
    ))
    check("edição original vence deluxe/bootleg", chosen?.id == "original")

    // ---- backup: validação estrita ----
    store.started = true; store.syncSource = "librefm"; store.libreUser = "alguem"
    val json = store.toJson()
    check("backup tem versão", json.optInt("version") == Store.FORMAT_VERSION)
    val s5 = Store(Context()); s5.apply(JSONObject(json.toString()))
    check("backup roundtrip", s5.bands.size == 1 && s5.libreUser == "alguem" &&
        s5.bands[0].albums[0].earned)
    throws("backup {} rejeitado") { Store.validate(JSONObject("{}")) }
    throws("backup bands errado rejeitado") {
        Store.validate(JSONObject("""{"bands":"nada"}"""))
    }
    throws("backup banda duplicada rejeitado") {
        Store.validate(JSONObject(
            """{"bands":[{"name":"X","albums":[]},{"name":"X","albums":[]}]}"""
        ))
    }
    throws("backup faixa sem título rejeitado") {
        Store.validate(JSONObject(
            """{"bands":[{"name":"X","albums":[{"title":"A","tracks":[{"title":""}]}]}]}"""
        ))
    }
    throws("backup versão futura rejeitado") {
        Store.validate(JSONObject("""{"version":99,"bands":[]}"""))
    }
    // homônimos com origem diferente são aceitos
    var homOk = true
    try {
        Store.validate(JSONObject(
            """{"bands":[{"name":"X","itunesId":1,"albums":[]},{"name":"X","itunesId":2,"albums":[]}]}"""
        ))
    } catch (e: Exception) { homOk = false }
    check("backup homônimos com id aceitos", homOk)
    // {} não apaga registro existente
    val sKeep = Store(Context()); sKeep.bands.add(Band("Fica"))
    try { sKeep.apply(JSONObject("{}")) } catch (e: Exception) { /* esperado */ }
    check("backup {} não apaga registro", sKeep.bands.size == 1)

    // ---- persistência: .bak e corrompido ----
    val ctx = Context()
    val sp = Store(ctx); sp.started = true; sp.bands.add(Band("Persistida"))
    check("save ok", sp.save())
    sp.bands.add(Band("Segunda")); sp.save() // .bak fica com 1 banda
    File(ctx.filesDir, "registro.json").writeText("{corrompido")
    val recovered = Store(ctx); recovered.load()
    check("recupera do .bak", recovered.bands.size == 1 &&
        recovered.bands[0].name == "Persistida" && recovered.loadWarning != null)
    // os dois corrompidos: preserva arquivo e avisa
    File(ctx.filesDir, "registro.json").writeText("{x")
    File(ctx.filesDir, "registro.json.bak").writeText("{y")
    val lost = Store(ctx); lost.load()
    val preserved = ctx.filesDir.listFiles()?.any {
        it.name.startsWith("registro-corrompido-")
    } == true
    check("corrompido preservado + aviso", preserved && lost.loadWarning != null && !lost.started)

    // apagar tudo de verdade
    val sw = Store(Context())
    sw.started = true; sw.lbUser = "alguem"; sw.libreUser = "outro"
    sw.syncSource = "librefm"; sw.statsJson = "{}"; sw.bands.add(Band("X"))
    sw.wipeAll()
    check("wipe apaga usuários e registro", !sw.started && sw.lbUser.isEmpty() &&
        sw.libreUser.isEmpty() && sw.bands.isEmpty() && sw.statsJson.isEmpty())

    // imagem: HTML de erro não é capa
    check("html não é imagem", !Net.isImageBytes("<html>erro</html>".toByteArray()))
    check("jpeg é imagem", Net.isImageBytes(
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(16)
    ))

    println("== $passed passaram, $failed falharam ==")
    if (failed > 0) kotlin.system.exitProcess(1)
}
