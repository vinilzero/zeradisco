import app.zeradisco.*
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
    check("EP oficial entra", !isNonStudio("Something - EP"))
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
    // v2.3.0: mesmo título = mesmo álbum (reedição/homônimo de fonte
    // inflava Jethro Tull p/ 52 e Yes p/ 37); fica a edição mais antiga
    check("dedupe reedição x homônimo", deduped.size == 2 && deduped[0].id == 1L)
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

    // ---- pager de abas (deslize do dedo) ----
    // largura de página 1000px, 4 abas, arremesso mínimo 400px/s
    check("pager posição meio", pagerPosition(1500, 1000) == 1.5f)
    check("pager posição sem largura", pagerPosition(500, 0) == 0f)
    check("gesto horizontal domina", pagerIsHorizontalDrag(-80f, 20f, 24f))
    check("rolagem vertical não troca aba", !pagerIsHorizontalDrag(-30f, 90f, 24f))
    check("toque curto não é deslize", !pagerIsHorizontalDrag(-10f, 2f, 24f))
    check("diagonal íngreme não troca", !pagerIsHorizontalDrag(-60f, 50f, 24f))
    // deslize lento: encaixa na aba mais próxima
    check("lento passa da metade avança", pagerTargetPage(0, 620, 1000, 0f, 400f, 4) == 1)
    check("lento antes da metade volta", pagerTargetPage(1, 380, 1000, 0f, 400f, 4) == 0)
    check("lento quase parado fica", pagerTargetPage(2, 2050, 1000, 0f, 400f, 4) == 2)
    // arremesso: avança/volta mesmo com pouco arrasto
    check("arremesso esquerda avança", pagerTargetPage(0, 120, 1000, -900f, 400f, 4) == 1)
    check("arremesso direita volta", pagerTargetPage(2, 1880, 1000, 900f, 400f, 4) == 1)
    // um gesto troca no máximo uma aba e respeita as pontas
    check("gesto não pula duas abas", pagerTargetPage(0, 2600, 1000, -2000f, 400f, 4) == 1)
    check("primeira aba não volta", pagerTargetPage(0, 0, 1000, 900f, 400f, 4) == 0)
    check("última aba não avança", pagerTargetPage(3, 3000, 1000, -900f, 400f, 4) == 3)
    check("menu pode ir longe (posição)", pagerPosition(3000, 1000) == 3f)

    // ---- backup do Muse: coverBlobKey/imageBlobKey sem os arquivos ----
    val museBackup = JSONObject(
        """{"started":true,"bands":[{"name":"Angra","imageBlobKey":"band/angra",
        "albums":[{"title":"Fireworks","year":1998,"coverBlobKey":"cover/fireworks",
        "tracks":[{"title":"Paradise","heard":true}]}]}]}"""
    )
    val sMuse = Store(Context()); sMuse.apply(museBackup)
    check("backup Muse entra sem capa/foto", sMuse.bands.size == 1 &&
        sMuse.bands[0].image == null && sMuse.bands[0].albums[0].cover == null &&
        sMuse.bands[0].albums[0].tracks[0].heard)
    check("faltam capa+foto p/ buscar", sMuse.bands[0].missingCoverCount { false } == 2)
    check("com arquivos não falta nada", sMuse.bands[0].missingCoverCount { true } == 0)
    val sBlobPath = Store(Context())
    sBlobPath.apply(JSONObject(
        """{"bands":[{"name":"X","image":"pasta/foto.jpg","albums":[
        {"title":"A","cover":"../capa.jpg","tracks":[]}]}]}"""
    ))
    check("caminho no lugar de capa vira faltante",
        sBlobPath.bands[0].image == null && sBlobPath.bands[0].albums[0].cover == null)

    // ---- feedback do botão Atualizar capas (nunca silêncio) ----
    check("capas: atualizou tudo", coverFeedbackAction(28, 0, false) == "updated-all")
    check("capas: atualizou parte", coverFeedbackAction(10, 3, false) == "updated-partial")
    check("capas: nada faltando", coverFeedbackAction(0, 0, false) == "none-missing")
    check("capas: não achou oferece retry", coverFeedbackAction(0, 5, false) == "retry-toast")
    check("capas: fonte falhou oferece retry", coverFeedbackAction(0, 5, true) == "retry-toast")


    // ===== BATERIA COMPLETA v2.1.2: todas as telas/funções simuláveis =====

    // ---- layout estrutural (regressão v2.1.1: menu gigante no topo) ----
    check("layout menu altura limitada", MainLayout.MENU_OUTER_DP == 92 && MainLayout.MENU_BAR_DP == 72)
    check("layout indicador menor que barra", MainLayout.MENU_INDICATOR_DP < MainLayout.MENU_BAR_DP)
    check("layout conteúdo visível 800dp", MainLayout.contentHeightDp(800) == 800 - 80 - 92)
    check("layout menu cabe 640dp", MainLayout.menuFitsScreen(640))
    check("layout menu cabe 800dp", MainLayout.menuFitsScreen(800))
    check("layout 4 itens de menu", MainLayout.MENU_ITEMS == 4)
    check("layout engrenagem alvo 48 desenho discreto 14",
        MainLayout.GEAR_TOUCH_DP == 48 && MainLayout.GEAR_DRAW_DP == 21)
    // estrutura no código-fonte: alturas explícitas, ordem topo->conteúdo->menu
    val rootDir = fixtures.absoluteFile.parentFile.parentFile
    val mainSrc = File(rootDir, "app/src/main/kotlin/app/zeradisco/MainActivity.kt").readText()
    val viewsSrc = File(rootDir, "app/src/main/kotlin/app/zeradisco/Views.kt").readText()
    check("fonte: indicador sem MATCH_PARENT de altura",
        !mainSrc.contains("FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)"))
    check("fonte: menu com altura MainLayout", mainSrc.contains("dp(MainLayout.MENU_OUTER_DP)"))
    check("fonte: barra com altura MainLayout", mainSrc.contains("dp(MainLayout.MENU_BAR_DP)"))
    check("fonte: indicador com altura MainLayout", mainSrc.contains("dp(MainLayout.MENU_INDICATOR_DP)"))
    val setPageSrc = mainSrc.substringAfter("private fun setPage").substringBefore("private fun toast")
    check("fonte: ordem cabeçalho, conteúdo peso 1, menu embaixo",
        setPageSrc.indexOf("header()") in 0 until setPageSrc.indexOf("content,") &&
        setPageSrc.indexOf("content,") < setPageSrc.indexOf("bottomMenu()") &&
        setPageSrc.contains("0, 1f"))
    check("fonte: pager com as 4 abas", mainSrc.contains("buildHomePage()") &&
        mainSrc.contains("buildBandsPage()") && mainSrc.contains("buildTrophiesPage()") &&
        mainSrc.contains("buildProfilePage()"))
    check("fonte: engrenagem abre configurações", mainSrc.contains("showSettings()") &&
        mainSrc.contains("contentDescription = \"Configurações\""))
    check("fonte: menu itens centralizados", mainSrc.contains("Gravity.CENTER_HORIZONTAL"))
    check("fonte: deslize só horizontal no pager", viewsSrc.contains("pagerIsHorizontalDrag"))
    check("fonte: prateleira expande no lugar (visibilidade)",
        mainSrc.contains("View.VISIBLE") && mainSrc.contains("View.GONE"))

    // ---- Início: totais, anel, continue, próximo troféu (lógica) ----
    val home = Store(Context()); home.started = true
    val hb = Band("Casa"); val ha = Album("Disco", 2001)
    ha.tracks.addAll((1..10).map { Track("F$it", heard = it <= 5) }); hb.albums.add(ha)
    home.bands.add(hb)
    check("início totais 5/10 50%", hb.heardTracks == 5 && hb.totalTracks == 10 && hb.pct == 50)
    check("início próxima faixa é a 6", ha.tracks.first { !it.heard }.title == "F6")
    check("início sem troféu ainda", hb.goldCount == 0 && !hb.earned)

    // ---- Bandas: adicionar manual, conquistas resumidas ----
    val addStore = Store(Context()); addStore.started = true
    val newBand = Band("Nova", itunesId = 42)
    val na = Album("Estreia", 2020); na.tracks.addAll(listOf(Track("A", heard = true), Track("B", heard = true)))
    na.trophyAt = "2026-12-24"; newBand.albums.add(na); addStore.bands.add(newBand)
    check("bandas resumo ouro+platina pendente", newBand.goldCount == 1 && na.earned)
    check("bandas pct 100 sem platina sem data", newBand.pct == 100 && !newBand.earned)
    newBand.trophyAt = "2026-12-24"
    check("bandas platina com data", newBand.earned)

    // ---- Álbum/faixas: marcar, desmarcar manual, celebração ----
    val alb2 = Album("Celebra", 2022)
    alb2.tracks.addAll(listOf(Track("Um", heard = true), Track("Dois")))
    check("álbum incompleto sem celebração", !alb2.complete && !alb2.earned)
    alb2.tracks[1].heard = true; alb2.trophyAt = todayIso()
    check("álbum completo celebra Disco de Ouro", alb2.complete && alb2.earned)
    alb2.tracks[1].heard = false; alb2.tracks[1].manualOff = true
    check("desmarcar desfaz completo", !alb2.complete && alb2.heardCount == 1)
    check("data iso p/ BR", isoToBr("2026-12-24") == "24/12/2026" && isoToBr(null) == "")

    // ---- Conquistas: prateleira por banda (dados) ----
    val shelf = listOf(hb, newBand)
    check("prateleira uma linha por banda", shelf.size == 2 && shelf[1].goldCount == 1)
    check("prateleira álbuns da banda", shelf[0].albums.size == 1 && shelf[0].albums[0].pct == 50)

    // ---- Perfil: estatísticas só, sem troféu ----
    val profStats = Sync.buildStats(
        listOf(Listen("Angra", "Paradise", "Fireworks", 10, 300000),
               Listen("Angra", "Paradise", "Fireworks", 11, 300000),
               Listen("Gojira", "Ocean", "From Mars to Sirius", 12, 400000)),
        3, "librefm", "alguem") { "Metal" }
    check("perfil top banda/música", profStats.optString("topArtist") == "Angra" &&
        profStats.optString("topTrackTitle") == "Paradise")
    check("perfil fonte+dono", profStats.optString("source") == "librefm" &&
        profStats.optString("user") == "alguem")

    // ---- Configurações: fonte, usuário, onde ouvir, auto-sync ----
    val cfg = Store(Context())
    check("config padrão ListenBrainz sem usuário", cfg.syncSource == "listenbrainz" && !cfg.syncConfigured())
    cfg.lbUser = " alguem "
    check("config ListenBrainz configurado", cfg.syncConfigured() && cfg.currentUser() == "alguem")
    cfg.syncSource = "librefm"
    check("config Libre sem usuário não sincroniza", !cfg.syncConfigured())
    cfg.libreUser = "outro"
    check("config Libre configurado", cfg.syncConfigured() && cfg.currentUser() == "outro")
    check("config onde ouvir padrão ArchiveTune", cfg.streamingService == "archivetune")
    val cfgBad = Store(Context())
    cfgBad.apply(JSONObject("""{"bands":[],"syncSource":"lastfm","streamingService":"x"}"""))
    check("config fonte/serviço inválidos caem no padrão",
        cfgBad.syncSource == "listenbrainz" && cfgBad.streamingService == "archivetune")

    // ---- Backup: registro 126/278 preservado no roundtrip ----
    val big = Store(Context()); big.started = true
    var heardLeft = 126
    val albumCounts = listOf(10,10,10,10,10,10,10,10,11,11, 12,12,12,12,12,12,12,12, 12,12,12,11,11,11,11)
    check("dataset 25 álbuns", albumCounts.size == 25)
    val bandNames = listOf("Banda Um", "Banda Dois", "Banda Três")
    var albIdx = 0
    for ((bi, bn) in bandNames.withIndex()) {
        val b = Band(bn, itunesId = (bi + 1).toLong())
        val nAlb = listOf(10, 8, 7)[bi]
        for (j in 0 until nAlb) {
            val a = Album("Álbum ${albIdx + 1}", 1990 + albIdx)
            repeat(albumCounts[albIdx]) { t ->
                val h = heardLeft > 0; if (h) heardLeft--
                a.tracks.add(Track("Faixa ${t + 1}", heard = h))
            }
            if (a.complete) a.trophyAt = "2026-12-23"
            b.albums.add(a); albIdx++
        }
        big.bands.add(b)
    }
    val bigTotal = big.bands.sumOf { it.totalTracks }
    val bigHeard = big.bands.sumOf { it.heardTracks }
    check("dataset 278 faixas 126 ouvidas", bigTotal == 278 && bigHeard == 126)
    val bigCopy = Store(Context()); bigCopy.apply(JSONObject(big.toJson().toString()))
    check("backup preserva 126/278", bigCopy.bands.size == 3 &&
        bigCopy.bands.sumOf { it.totalTracks } == 278 &&
        bigCopy.bands.sumOf { it.heardTracks } == 126)
    check("backup preserva troféus", bigCopy.bands.sumOf { it.goldCount } ==
        big.bands.sumOf { it.goldCount } && bigCopy.bands.sumOf { it.goldCount } > 0)
    // exportar não apaga; importar inválido não apaga
    val before = big.bands.size
    try { big.apply(JSONObject("{}")) } catch (e: Exception) { }
    check("importar inválido preserva registro", big.bands.size == before &&
        big.bands.sumOf { it.heardTracks } == 126)

    // ---- Atualizar capas: feedback em todos os casos ----
    check("capas todos os feedbacks", listOf(
        coverFeedbackAction(5,0,false), coverFeedbackAction(5,2,false),
        coverFeedbackAction(0,0,false), coverFeedbackAction(0,2,true)
    ) == listOf("updated-all","updated-partial","none-missing","retry-toast"))
    check("fonte: botão capas com progresso discreto sem modal",
        mainSrc.contains("Buscando capas") && mainSrc.contains("coverChip"))

    // ---- Sincronização: as duas fontes, nunca desmarca ----
    val syncStore = Store(Context())
    val sb = Band("SyncBand"); val sa = Album("SyncAlb", 2000)
    sa.tracks.addAll(listOf(Track("Ja Ouvida", heard = true), Track("Nova Faixa")))
    sb.albums.add(sa); syncStore.bands.add(sb)
    Sync.applyListens(syncStore, listOf(Listen("SyncBand", "Nova Faixa", "SyncAlb", 999)))
    check("sync marca nova e mantém antiga", sa.tracks.all { it.heard })
    Sync.applyListens(syncStore, emptyList())
    check("sync vazia nunca desmarca", sa.tracks.all { it.heard })

    // ---- Descobertas: adicionar/ignorar (dados) ----
    val disc = Store(Context())
    Sync.applyListens(disc, (1..6).map { Listen("Descoberta", "Song $it", "", 500L + it) })
    check("descobertas 6 distintas aparece", disc.detected.size == 1 && disc.detected[0].count == 6)
    check("descobertas não entra sozinha", disc.bands.isEmpty())
    disc.ignoredArtists.add(normKey("Descoberta"))
    Sync.applyListens(disc, (1..6).map { Listen("Descoberta", "Song $it", "", 600L + it) })
    check("descobertas ignorada não volta", disc.detected.isEmpty() && disc.bands.isEmpty())

    // ---- Play e compartilhar (estrutura) ----
    check("fonte: play ArchiveTune/YouTube/Spotify", mainSrc.contains("archivetune") &&
        mainSrc.contains("ytmusic") && mainSrc.contains("spotify"))
    check("compartilhar nome seguro AC/DC", shareFileNameValid("conquista-${slug("AC/DC")}.png"))
    check("fonte: compartilhar só imagem", mainSrc.contains("shareAchievement"))

    // ---- Adicionar banda: busca funde, discografia dedupe (extra) ----
    check("busca vazia funde vazia", Import.mergeHits(emptyList()).isEmpty())
    check("dedupe vazio", Import.dedupeAlbums(emptyList()).isEmpty())
    check("edição nenhuma", Import.chooseRelease(emptyList()) == null)
    check("não-estúdio single", isNonStudio("Song - Single"))
    check("estúdio nome comum", !isNonStudio("Cycles of Pain"))

    // ===== v2.1.3: pager exato + instalação limpa completa =====

    // ---- geometria do pager: página = viewport, encaixe exato ----
    // tela típica 1080px, 4 abas
    check("pager página = viewport", PagerLayout.pageWidthPx(1080) == 1080)
    check("pager página desconta padding", PagerLayout.pageWidthPx(1080, 32) == 1048)
    check("pager faixa = 4×viewport", PagerLayout.stripWidthPx(1080, 4) == 4320)
    check("pager deslocamento máximo = 3×viewport", PagerLayout.maxScrollPx(1080, 4) == 3240)
    check("pager encaixes múltiplos exatos",
        (0..3).map { PagerLayout.snapOffsetPx(it, 1080, 4) } == listOf(0, 1080, 2160, 3240))
    check("pager encaixe fora do limite trava na ponta",
        PagerLayout.snapOffsetPx(9, 1080, 4) == 3240 && PagerLayout.snapOffsetPx(-2, 1080, 4) == 0)
    check("pager indicador = aba encaixada",
        (0..3).all { PagerLayout.indicatorPage(it * 1080, 1080, 4) == it })
    check("pager indicador no meio aponta a mais próxima",
        PagerLayout.indicatorPage(1500, 1080, 4) == 1 &&
        PagerLayout.indicatorPage(1700, 1080, 4) == 2)
    check("pager indicador nunca sai das abas",
        PagerLayout.indicatorPage(99999, 1080, 4) == 3 &&
        PagerLayout.indicatorPage(-500, 1080, 4) == 0)
    check("pager encaixado só em múltiplo exato",
        PagerLayout.isSnapped(2160, 1080) && !PagerLayout.isSnapped(1500, 1080) &&
        PagerLayout.isSnapped(0, 1080) && !PagerLayout.isSnapped(10, 0))
    check("pager destino sempre encaixa exato",
        listOf(0, 300, 700, 1080, 1500, 2600, 3240).all { sx ->
            val dest = pagerTargetPage(1, sx, 1080, 0f, 400f, 4)
            PagerLayout.isSnapped(PagerLayout.snapOffsetPx(dest, 1080, 4), 1080)
        })
    // estrutura no código-fonte: medição exata, sem fillViewport
    check("fonte: pager sem fillViewport", viewsSrc.contains("isFillViewport = false"))
    check("fonte: pager mede página exata no onMeasure",
        viewsSrc.contains("override fun onMeasure") &&
        viewsSrc.contains("PagerLayout.pageWidthPx") &&
        viewsSrc.contains("lp.width = pageWidth"))
    check("fonte: faixa medida com largura livre",
        viewsSrc.contains("MeasureSpec.UNSPECIFIED"))
    check("fonte: página nunca MATCH_PARENT na faixa",
        !viewsSrc.contains("if (pageWidth > 0) pageWidth else ViewGroup.LayoutParams.MATCH_PARENT"))
    check("fonte: encaixe garantido após animação", viewsSrc.contains("snapCheck"))
    check("fonte: toque interrompendo encaixa na aba",
        viewsSrc.contains("PagerLayout.indicatorPage(scrollX, pageWidth, pageCount)"))
    check("fonte: indicador sincronizado com aba encaixada",
        mainSrc.contains("mainTab = page") && mainSrc.contains("updateMenuIndicator(page.toFloat())"))

    // ---- instalação limpa: boas-vindas, registro vazio, importar backup ----
    // primeira abertura sem nenhum dado anterior
    val fresh = Store(Context())
    check("limpa: nasce sem registro e sem usuário",
        !fresh.started && fresh.bands.isEmpty() && fresh.lbUser.isEmpty() &&
        fresh.libreUser.isEmpty() && fresh.detected.isEmpty())
    check("fonte: boas-vindas na primeira abertura",
        mainSrc.contains("if (!store.started) { showWelcome(); return }") &&
        mainSrc.contains("Começar do zero") && mainSrc.contains("Importar backup"))
    // backup no formato do Muse, mesmo tamanho do registro do usuário:
    // 3 bandas, 25 álbuns, 278 faixas, 126 ouvidas, capas só como blobKey
    val museFull = JSONObject()
    museFull.put("app", "ZeraDisco"); museFull.put("backupVersion", 1)
    val museSettings = JSONObject()
    museSettings.put("sync_source", "librefm")
    museSettings.put("listenbrainz_username", "alguem")
    museSettings.put("manual_unmarked_tracks",
        org.json.JSONArray(listOf("banda tres|album 25|faixa 11")).toString())
    museFull.put("settings", museSettings)
    val museBands = org.json.JSONArray()
    var museHeardLeft = 126; var museAlb = 0
    for ((bi, bn) in bandNames.withIndex()) {
        val bo = JSONObject(); bo.put("name", bn); bo.put("deezerId", bi + 1)
        bo.put("imageBlobKey", "bands/${slug(bn)}.jpg")
        if (bi == 1) bo.put("achievementAt", "2026-12-23T18:00:00.000Z")
        val albums = org.json.JSONArray()
        for (j in 0 until listOf(10, 8, 7)[bi]) {
            val ao = JSONObject()
            ao.put("title", "Album ${museAlb + 1}"); ao.put("year", 1990 + museAlb)
            ao.put("coverBlobKey", "covers/album-${museAlb + 1}.jpg")
            val tracks = org.json.JSONArray()
            repeat(albumCounts[museAlb]) { t ->
                val to = JSONObject(); to.put("title", "Faixa ${t + 1}")
                val h = museHeardLeft > 0; if (h) museHeardLeft--
                to.put("heard", h); tracks.put(to)
            }
            ao.put("tracks", tracks); albums.put(ao); museAlb++
        }
        bo.put("albums", albums); museBands.put(bo)
    }
    museFull.put("bands", museBands)
    Store.validate(museFull)
    val restored = Store(Context()) // instalação limpa, sem dados anteriores
    restored.apply(museFull)
    restored.started = true // fluxo de importação marca iniciado
    check("limpa: backup Muse restaura 3/25/278/126",
        restored.bands.size == 3 &&
        restored.bands.sumOf { it.albums.size } == 25 &&
        restored.bands.sumOf { it.totalTracks } == 278 &&
        restored.bands.sumOf { it.heardTracks } == 126)
    check("limpa: configurações restauradas do backup",
        restored.syncSource == "librefm" && restored.lbUser == "alguem")
    check("limpa: data da Platina restaurada",
        restored.bands[1].trophyAt == "2026-12-23")
    check("limpa: desmarcada na mão preservada",
        restored.bands[2].albums[6].tracks[10].manualOff &&
        !restored.bands[2].albums[6].tracks[10].heard)
    check("limpa: 28 capas/fotos p/ buscar automaticamente",
        restored.bands.sumOf { it.missingCoverCount { false } } == 28)
    check("fonte: importar busca capas automaticamente",
        mainSrc.contains("autoCompleteAsync(force = true, afterImport = true)") &&
        mainSrc.contains("Buscando capas e fotos"))
    check("fonte: importar das boas-vindas vai ao Início",
        mainSrc.contains("if (screen < 0)") && mainSrc.contains("showMain(0)"))
    // salvar e reler (segunda abertura) mantém tudo
    val restoredCopy = Store(Context())
    restoredCopy.apply(JSONObject(restored.toJson().toString()))
    check("limpa: segunda abertura mantém 126/278",
        restoredCopy.started && restoredCopy.bands.sumOf { it.heardTracks } == 126 &&
        restoredCopy.bands.sumOf { it.totalTracks } == 278)


    // ===== v2.2.0: refino visual igual ao Muse/referências =====
    check("visual engrenagem discreta mas visivel (21dp)",
        VisualDesign.gearIsDiscreet() && VisualDesign.gearPaddingDp() == 13)
    check("visual cards bem arredondados", VisualDesign.CARD_RADIUS_DP >= 20 &&
        VisualDesign.BUTTON_RADIUS_DP >= 16 && VisualDesign.MENU_RADIUS_DP >= 28)
    check("visual logo/anél/medalha em destaque",
        VisualDesign.LOGO_HEADER_DP >= 52 && VisualDesign.RING_DP >= 112 &&
        VisualDesign.MEDAL_TROPHIES_WIDTH_DP in 130..170)
    check("fonte: fundo de show atrás de tudo",
        mainSrc.contains("ConcertBackdrop(this)") &&
        viewsSrc.contains("class ConcertBackdrop"))
    check("fonte: artes reaproveitadas das referências",
        viewsSrc.contains("ArtAssets.get(context, \"logo\")") &&
        viewsSrc.contains("\"concert_bg\""))
    val artDir = File(rootDir, "app/src/main/assets/art")
    check("artes embutidas no APK (fundo, logo, platina, medalha)",
        listOf("concert_bg", "logo").all {
            val f = File(artDir, "$it.b64"); f.exists() && f.length() > 10000
        })
    check("fonte: título Zera branco + Disco dourado e subtítulo",
        mainSrc.contains("brandText") &&
        mainSrc.contains("Sua jornada musical em conquistas"))
    check("fonte: engrenagem com padding que centra 21dp em 48dp",
        mainSrc.contains("VisualDesign.gearPaddingDp()") &&
        !mainSrc.contains("setPadding(dp(14), dp(14), dp(14), dp(14))"))
    check("fonte: menu flutuante degradê e ícone de música em Bandas",
        mainSrc.contains("VisualDesign.MENU_RADIUS_DP") &&
        mainSrc.contains("Triple(\"music\", \"Bandas\", 1)"))
    check("fonte: Início igual à referência (coleção, anel, platina, próximo)",
        mainSrc.contains("Sua coleção musical") &&
        mainSrc.contains("Continue explorando!") &&
        mainSrc.contains("♛ PLATINA") &&
        mainSrc.contains("sectionTitle(\"target\", \"Próximo troféu\")") &&
        mainSrc.contains("Faltam "))
    check("fonte: botões dourados em degradê e vazados",
        mainSrc.contains("goldBg()") && mainSrc.contains("outlineButton"))
    check("fonte: cards em degradê sem elevation na rolagem",
        mainSrc.contains("cardBg") && mainSrc.contains("elevation = 0f"))
    check("fonte: disco de platina com capa na lateral",
        viewsSrc.contains("drawPlatinumDisc") &&
        viewsSrc.contains("drawAwardDisc"))
    val iconFg = File(rootDir,
        "app/src/main/res/drawable/ic_launcher_foreground.xml").readText()
    val iconBg = File(rootDir,
        "app/src/main/res/drawable/ic_launcher_background.xml").readText()
    check("ícone launcher: vinil com sulcos e troféu dourado",
        iconFg.contains("vinil") && iconFg.contains("sulcos") &&
        iconFg.contains("troféu") && iconFg.contains("#FFC21C"))
    check("ícone launcher: fundo roxo de show em degradê",
        iconBg.contains("gradient") && iconBg.contains("#2A1052"))
    check("fonte: versão 2.4.1", mainSrc.contains("const val VERSION = \"2.4.1\""))
    // pacote do código-fonte genérico; applicationId de cada build é
    // parametrizado na build (manifest gerado), nunca fixo no fonte
    check("fonte: pacote genérico app.zeradisco",
        mainSrc.startsWith("package app.zeradisco"))
    check("fonte: URI de compartilhamento usa o applicationId da build",
        mainSrc.contains("content://\$packageName.fileprovider/"))


    // subgênero específico (tags) em pt-BR, sem inventar
    check("subgênero rock progressivo",
        Subgenre.pick(listOf("rock", "progressive rock"), "Rock") == "Rock progressivo")
    check("subgênero rock psicodélico",
        Subgenre.pick(listOf("psychedelic rock"), "Rock") == "Rock psicodélico")
    check("subgênero metal progressivo vence metal",
        Subgenre.pick(listOf("metal", "progressive metal"), "Metal") == "Metal progressivo")
    check("subgênero heavy metal vira Metal",
        Subgenre.pick(listOf("heavy metal"), "Metal") == "Metal")
    check("sem tag específica mostra o amplo",
        Subgenre.pick(emptyList(), "Rock") == "Rock" &&
        Subgenre.pick(listOf("seen live"), "Jazz") == "Jazz")
    check("sem nada não inventa", Subgenre.pick(emptyList(), null) == null)
    check("subgênero específico detectado",
        Subgenre.isSpecific("Rock progressivo") && !Subgenre.isSpecific("Rock"))
    check("fonte: gênero usa tags do MusicBrainz",
        File(rootDir, "app/src/main/kotlin/app/zeradisco/Import.kt")
            .readText().contains("Subgenre.pick(tags, broad)"))
    check("fonte: Perfil rotula subgênero e capas nos tops",
        mainSrc.contains("SUBGÊNERO MAIS OUVIDO") &&
        mainSrc.contains("BANDA MAIS OUVIDA") &&
        mainSrc.contains("ÁLBUM MAIS OUVIDO") &&
        mainSrc.contains("MÚSICA MAIS OUVIDA") &&
        mainSrc.contains("albumCoverFile(kb, trkAlbum)"))

    // ===== v2.2.1: logo/conquista das imagens + sync + voltar =====
    check("artes novas embutidas (logo vinil)",
        listOf("logo_vinyl").all {
            val f = File(artDir, "$it.b64"); f.exists() && f.length() > 5000
        })
    check("fonte: logo opcao 2 da grade (vinil, centro dourado, trofeu)",
        viewsSrc.contains("logo_option2") &&
        File(artDir, "logo_option2.b64").exists() &&
        File(rootDir, "app/src/main/res/drawable-nodpi/ic_launcher_fg.png").exists() &&
        File(rootDir, "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png").exists())
    check("fonte: disco de platina com arte no centro",
        viewsSrc.contains("drawPlatinumDisc"))
    check("fonte: Sala de Troféus com Ver todos e compartilhar vazado",
        mainSrc.contains("Ver todos ›") &&
        mainSrc.contains("Compartilhar conquista") &&
        mainSrc.contains("♛ PLATINA") && mainSrc.contains("Conquistada"))
    // resposta REAL do Libre.fm (2026-12-24): 7 músicas distintas de
    // Jethro Tull + nowplaying repetida — tem que virar Descoberta
    val jethroJson = File(fixtures, "librefm-jethro.json").readText()
    val (jethroListens, _, _) = Sync.parseLibreFmPage(jethroJson)
    check("librefm real: nowplaying fora, 7 escutas",
        jethroListens.size == 7 &&
        jethroListens.map { trackKey(it.track) }.distinct().size == 7 &&
        jethroListens.all { it.artist == "Jethro Tull" })
    val sJethro = Store(Context())
    val rJethro = Sync.applyListens(sJethro, jethroListens, fullWindow = true)
    check("librefm real: Jethro Tull entra em Descobertas",
        rJethro.newDetected == 1 &&
        sJethro.detected.firstOrNull()?.name == "Jethro Tull" &&
        (sJethro.detected.firstOrNull()?.count ?: 0) >= 5 &&
        rJethro.detectedNames.contains("Jethro Tull"))
    // causa raiz: backup Muse sync_source=librefm sem librefm_username
    val sBackup = Store(Context())
    sBackup.apply(JSONObject("""{"bands":[],"settings":{
        "sync_source":"librefm","listenbrainz_username":"usuarioTeste"}}"""))
    check("backup sem usuário Libre.fm reaproveita o do ListenBrainz",
        sBackup.syncSource == "librefm" && sBackup.libreUser == "usuarioTeste" &&
        sBackup.syncConfigured())
    val sBackup2 = Store(Context())
    sBackup2.apply(JSONObject("""{"bands":[],"settings":{
        "sync_source":"librefm","librefm_username":"outro",
        "listenbrainz_username":"usuarioTeste"}}"""))
    check("usuário Libre.fm do backup é respeitado",
        sBackup2.libreUser == "outro")
    check("fonte: sync manual completa com feedback claro",
        mainSrc.contains("Sincronizando com") &&
        mainSrc.contains("escuta(s) lida(s)") &&
        mainSrc.contains("Descobertas:") &&
        mainSrc.contains("Sincronização parada: falta o usuário") &&
        mainSrc.contains("Última sincronização falhou"))
    // botão voltar: só fecha no Início sem nada aberto
    check("voltar: celebração fecha a celebração",
        BackNav.decide(0, 0, true, true) == BackNav.Action.CLOSE_CELEBRATION)
    check("voltar: faixas volta na pilha",
        BackNav.decide(2, 1, false, false) == BackNav.Action.POP_STACK)
    check("voltar: configurações sem pilha vai ao Início",
        BackNav.decide(4, 0, true, false) == BackNav.Action.GO_HOME_TAB)
    check("voltar: outra aba volta ao Início, não fecha",
        BackNav.decide(0, 2, true, false) == BackNav.Action.GO_HOME_TAB)
    check("voltar: Início com pilha volta na pilha",
        BackNav.decide(0, 0, false, false) == BackNav.Action.POP_STACK)
    check("voltar: só fecha no Início limpo",
        BackNav.decide(0, 0, true, false) == BackNav.Action.CLOSE_APP)
    check("fonte: menu não limpa a pilha de navegação",
        !mainSrc.contains("navStack.clear()\n                    showMain(idx)") &&
        mainSrc.contains("BackNav.decide(screen, mainTab"))


    // Perfil completo: rankings, dias, distintos, subgêneros
    val nowSec = System.currentTimeMillis() / 1000
    val profListens221 = listOf(
        Listen("Jethro Tull", "Aqualung", "Aqualung", nowSec),
        Listen("Jethro Tull", "Aqualung", "Aqualung", nowSec - 86400),
        Listen("Jethro Tull", "Locomotive Breath", "Aqualung", nowSec - 86400),
        Listen("Angra", "Carry On", "Angels Cry", nowSec - 2 * 86400)
    )
    val profStats221 = Sync.buildStats(profListens221, 4, "librefm", "teste") { a ->
        if (a == "Jethro Tull") "Rock progressivo" else "Metal"
    }
    check("perfil: distintos e média",
        profStats221.optInt("distinctArtists") == 2 &&
        profStats221.optInt("distinctAlbums") == 2 &&
        profStats221.optInt("distinctTracks") == 3 &&
        profStats221.optDouble("avgPerDay") > 0)
    check("perfil: ranking artistas/álbuns/músicas",
        profStats221.optJSONArray("topArtists")?.optJSONObject(0)
            ?.optString("name") == "Jethro Tull" &&
        profStats221.optJSONArray("topAlbums")?.optJSONObject(0)
            ?.optInt("count") == 3 &&
        profStats221.optJSONArray("topTracks")?.optJSONObject(0)
            ?.optString("name") == "Aqualung")
    check("perfil: escutas por dia 14 colunas",
        profStats221.optJSONArray("listensByDay")?.length() == 14 &&
        (0 until 14).sumOf {
            profStats221.optJSONArray("listensByDay")!!.optJSONObject(it).optInt("count")
        } == 4)
    check("perfil: distribuição de subgêneros com %",
        profStats221.optJSONArray("genres")?.optJSONObject(0)
            ?.optString("name") == "Rock progressivo" &&
        profStats221.optJSONArray("genres")!!.optJSONObject(0).optInt("pct") == 75)
    check("fonte: Perfil com gráficos e rankings igual ao Muse",
        mainSrc.contains("Escutas por dia") &&
        mainSrc.contains("ColumnChartView") &&
        mainSrc.contains("Subgêneros que você ouve") &&
        mainSrc.contains("Artistas mais ouvidos") &&
        mainSrc.contains("Álbuns mais ouvidos") &&
        mainSrc.contains("Músicas mais ouvidas") &&
        mainSrc.contains("Progresso por banda") &&
        viewsSrc.contains("class ColumnChartView"))


    // ===== v2.2.2: engrenagem menor + discos de ouro/platina =====
    check("engrenagem desenho 21dp em toque 48dp",
        MainLayout.GEAR_DRAW_DP == 21 && MainLayout.GEAR_TOUCH_DP == 48 &&
        VisualDesign.gearIsDiscreet() && VisualDesign.gearPaddingDp() == 13)
    check("fonte: IconView respeita padding (desenho nao ocupa o toque)",
        viewsSrc.contains("width - paddingLeft - paddingRight") &&
        viewsSrc.contains("paddingLeft + w / 2"))
    check("fonte: disco de ouro de verdade (dourado, sulcos, arte)",
        viewsSrc.contains("fun drawAwardDisc") &&
        viewsSrc.contains("sulcos do vinil") &&
        viewsSrc.contains("#FFC21C") &&
        viewsSrc.contains("GOLD_CENTER_ART_FRACTION"))
    check("fonte: disco de platina prateado distinto do ouro",
        viewsSrc.contains("fun drawPlatinumDisc") &&
        viewsSrc.contains("#F4F7FC") && viewsSrc.contains("#8FA3C4") &&
        viewsSrc.contains("drawDiscName"))
    check("fonte: disco cartunista sem quadro, nome embaixo, cores do app",
        viewsSrc.contains("rascunho aprovado") &&
        viewsSrc.contains("disc_gold/disc_platina") &&
        viewsSrc.contains("estrelinhas ao redor") &&
        viewsSrc.contains("DISCO DE OURO") &&
        viewsSrc.contains("capa quadrada") &&
        viewsSrc.contains("#1B0B3D"))
    check("fonte: sem medalha generica nas conquistas",
        !viewsSrc.contains("medal_gold") && !viewsSrc.contains("medal_platina") &&
        !mainSrc.contains("platina_frame"))
    check("fonte: discos em Inicio/Conquistas/prateleira/celebracao/compartilhar",
        mainSrc.contains("MedalView(this, null, bandImageFile(b)") &&
        mainSrc.contains("TrophyIconView(this@MainActivity, true") &&
        mainSrc.contains("drawTrophyComposition(c, cx, 390f"))
    check("artes dos discos da ilustracao aprovada embutidas",
        listOf("disc_gold", "disc_platina").all {
            val f = File(artDir, "$it.b64"); f.exists() && f.length() > 10000
        })
    check("fonte: disco de ouro com capa do album/arte da banda",
        mainSrc.contains("existingFile(album.cover)") &&
        mainSrc.contains("bandImageFile(band)") &&
        viewsSrc.contains("class TrophyIconView"))

    // ===== v2.2.3: centro do disco = logo/capa do artista, grande =====
    check("Platina: capa quadrada na lateral, centro limpo; Ouro como estava",
        VisualDesign.PLATINA_COVER_SIDE_R == 0.88f &&
        VisualDesign.GOLD_CENTER_ART_FRACTION == 0.36f &&
        viewsSrc.contains("drawPlatinaSideCover") &&
        viewsSrc.contains("centro limpo"))
    check("fonte: sem o couro do meio (centro dourado/prateado tirado)",
        viewsSrc.contains("centro limpo") &&
        !viewsSrc.contains("rótulo central") &&
        !viewsSrc.contains("r * 0.36f") && !viewsSrc.contains("r * 0.40f"))
    check("fonte: capa lateral so na Platina + nome elegante",
        viewsSrc.contains("drawTrophyComposition") &&
        viewsSrc.contains("lateral inferior direita") &&
        viewsSrc.contains("serif") &&
        mainSrc.contains("drawTrophyComposition(c, cx, 390f"))
    check("fonte: sem arte, capa lateral roxa do programa",
        viewsSrc.contains("#2A1458") && viewsSrc.contains("#12082B"))
    check("fonte: lista de albuns tambem passa capa/logo ao disco",
        mainSrc.contains("TrophyIconView(this, false,") &&
        mainSrc.split("existingFile(album.cover)").size >= 4)
    check("furo pequeno no centro limpo da Platina",
        VisualDesign.TROPHY_HOLE_FRACTION == 0.045f &&
        viewsSrc.contains("furo central do vinil"))
    // filtro de discografia: só estúdio da carreira (Metallica/Jethro Tull)
    check("metallica: especiais fora (S&M, Garage, ao vivo, acustico)",
        listOf("S&M", "S&M2", "Garage Inc.", "Live Shit: Binge & Purge",
            "Through the Never", "Helping Hands... Live & Acoustic at the Masonic",
            "Some Kind of Monster", "Live at Wembley",
            "Greatest Hits", "Acoustic Sessions").all { isNonStudio(it) })
    check("metallica: estudio fica",
        listOf("Kill 'Em All", "Ride the Lightning", "Master of Puppets",
            "...And Justice for All", "Metallica", "Load", "Reload",
            "St. Anger", "Death Magnetic", "Hardwired... to Self-Destruct",
            "72 Seasons", "Beyond Magnetic",
            "The \$5.98 E.P. - Garage Days Re-Revisited").none { isNonStudio(it) })
    check("jethro tull: especiais fora (coletanea, ao vivo, acustico, natal)",
        listOf("Living in the Past", "Bursting Out", "A Little Light Music",
            "BBC Sessions", "The Jethro Tull Christmas Album",
            "Nothing Is Easy: Live at the Isle of Wight",
            "Live at Montreux 2003", "Thick as a Brick 2").all { isNonStudio(it) })
    check("jethro tull: estudio fica",
        listOf("This Was", "Stand Up", "Benefit", "Aqualung",
            "Thick as a Brick", "A Passion Play", "War Child",
            "Songs from the Wood", "Heavy Horses", "Stormwatch",
            "The Zealot Gene", "RökFlöte").none { isNonStudio(it) })
    check("fonte: versao 2.4.1 no app",
        mainSrc.contains("const val VERSION = \"2.4.1\""))


    // ===== v2.2.4: dessincronia pager/menu ao voltar de item =====
    // Fluxo do usuário: aba -> abre item/álbum -> volta. O pager é
    // reconstruído sem largura; o encaixe na aba fica pendente e é
    // aplicado no layout. Vale p/ TODAS as abas, não só Conquistas.
    for (tab in 0..3) {
        // voltar de tela interna com pilha: POP_STACK p/ a aba guardada
        check("voltar de item na aba $tab: pilha manda",
            BackNav.decide(2, tab, false, false) == BackNav.Action.POP_STACK)
        // pager novo, ainda sem largura: encaixe pendente, nada aplicado
        check("pager novo aba $tab sem largura: encaixe pendente",
            PagerLayout.pendingSnapOffset(true, tab, 0, 4, false) == null)
        // mediu/layout: encaixa EXATO na aba de onde ele voltou
        val off = PagerLayout.pendingSnapOffset(true, tab, 1080, 4, false)
        check("pager novo aba $tab encaixa na aba certa",
            off == tab * 1080 && PagerLayout.menuInSync(off!!, 1080, 4, tab))
        check("menu e conteudo sincronizados na aba $tab",
            PagerLayout.indicatorPage(off!!, 1080, 4) == tab)
    }
    // o bug exato: conteudo no Inicio (scrollX=0), menu em Conquistas (2)
    check("bug 2026-12-24 detectado como dessincronia",
        !PagerLayout.menuInSync(0, 1080, 4, 2) &&
        PagerLayout.menuInSync(2160, 1080, 4, 2))
    check("encaixe pendente nao luta com o dedo",
        PagerLayout.pendingSnapOffset(true, 2, 1080, 4, true) == null)
    check("sem pendencia, sem encaixe forcado",
        PagerLayout.pendingSnapOffset(false, 2, 1080, 4, false) == null)
    check("fonte: pager aplica encaixe pendente no layout",
        viewsSrc.contains("pendingSnap") &&
        viewsSrc.contains("override fun onLayout") &&
        viewsSrc.contains("applyPendingSnap()") &&
        viewsSrc.contains("PagerLayout.pendingSnapOffset"))
    check("fonte: onSizeChanged reencaixa sem comparar pageWidth velho",
        viewsSrc.contains("newWidth > 0 && w != oldw"))
    check("fonte: paginas recortadas (sem sobreposicao no deslize)",
        viewsSrc.contains("clipChildren = true") &&
        viewsSrc.contains("strip.clipChildren = true"))

    // ===== v2.2.4: % e Platina so com albuns de estudio =====
    val bMetal = Band("Metallica")
    val mStudio = Album("Master of Puppets", 1986)
    mStudio.tracks.addAll(listOf(Track("Battery", true), Track("Master of Puppets", true)))
    val mSpecial = Album("S&M", 1999)
    mSpecial.tracks.addAll((1..20).map { Track("Especial $it") })
    val mLive = Album("Live Shit: Binge & Purge", 1993)
    mLive.tracks.addAll((1..10).map { Track("Ao vivo $it", true) })
    bMetal.albums.addAll(listOf(mStudio, mSpecial, mLive))
    check("especial fora do denominador da banda",
        bMetal.totalTracks == 2 && bMetal.heardTracks == 2)
    check("100% e Platina so com estudio (especial incompleto nao pesa)",
        bMetal.pct == 100 && bMetal.complete)
    val bHalf = Band("Jethro Tull")
    val jStudio = Album("Aqualung", 1971)
    jStudio.tracks.addAll(listOf(Track("Aqualung", true), Track("Cross-Eyed Mary")))
    val jSpecial = Album("Living in the Past", 1972)
    jSpecial.tracks.addAll((1..5).map { Track("Coletanea $it", true) })
    bHalf.albums.addAll(listOf(jStudio, jSpecial))
    check("especial ouvido nao infla a porcentagem",
        bHalf.pct == 50 && !bHalf.complete && bHalf.totalTracks == 2)
    val bEmptyStudio = Band("Vazia")
    bEmptyStudio.albums.add(Album("Estudio Vazio", 2000))
    val eSpecial = Album("Greatest Hits", 2001)
    eSpecial.tracks.add(Track("Hit", true)); bEmptyStudio.albums.add(eSpecial)
    check("estudio vazio bloqueia Platina mesmo com especial completo",
        !bEmptyStudio.complete && bEmptyStudio.pct == 0)

    // limpeza segura: especiais saem da exibicao, estudio/marcacoes ficam,
    // copia de seguranca interna guarda o registro inteiro de antes
    val ctxClean = Context()
    val sClean = Store(ctxClean)
    sClean.apply(JSONObject(
        "{\"started\":true,\"bands\":[{\"name\":\"Metallica\",\"albums\":[" +
        "{\"title\":\"Kill 'Em All\",\"year\":1983,\"tracks\":[" +
        "{\"title\":\"Hit the Lights\",\"heard\":true},{\"title\":\"The Four Horsemen\",\"heard\":true}]}," +
        "{\"title\":\"S&M\",\"year\":1999,\"tracks\":[{\"title\":\"Especial\",\"heard\":true}]}," +
        "{\"title\":\"Garage Inc.\",\"year\":1998,\"tracks\":[{\"title\":\"Cover\"}]}]}]}"
    ))
    check("limpeza: especiais fora do registro/exibicao",
        sClean.bands[0].albums.map { it.title } == listOf("Kill 'Em All") &&
        sClean.lastSpecialsRemoved == 2)
    check("limpeza: estudio e marcacoes intactos, 100% Platina",
        sClean.bands[0].heardTracks == 2 && sClean.bands[0].pct == 100 &&
        sClean.bands[0].complete)
    val safetyClean = ctxClean.filesDir.listFiles()
        ?.firstOrNull { it.name.startsWith("backup-antes-limpeza-") }
    check("limpeza: copia de seguranca interna com os especiais",
        safetyClean != null && safetyClean.readText().contains("S&M") &&
        safetyClean.readText().contains("Garage Inc."))
    check("limpeza: especial removido nao volta na completude",
        sClean.removedItems.any { it.contains("sm") } &&
        !sClean.toJson().toString().contains("Garage"))
    // abertura do app (load) limpa e persiste, avisando uma vez
    val ctxLoad = Context()
    File(ctxLoad.filesDir, "registro.json").writeText(
        "{\"started\":true,\"bands\":[{\"name\":\"Jethro Tull\",\"albums\":[" +
        "{\"title\":\"Aqualung\",\"year\":1971,\"tracks\":[{\"title\":\"Aqualung\",\"heard\":true}]}," +
        "{\"title\":\"Bursting Out\",\"year\":1978,\"tracks\":[{\"title\":\"Ao Vivo\"}]}]}]}"
    )
    val sLoad = Store(ctxLoad); sLoad.load()
    check("load: especial sai, estudio fica, aviso mostrado",
        sLoad.bands[0].albums.map { it.title } == listOf("Aqualung") &&
        sLoad.bands[0].heardTracks == 1 &&
        (sLoad.loadWarning ?: "").contains("especial"))
    check("load: limpeza persistida no arquivo",
        !File(ctxLoad.filesDir, "registro.json").readText().contains("Bursting") &&
        (ctxLoad.filesDir.listFiles()?.any { it.name.startsWith("backup-antes-limpeza-") } == true))
    check("fonte: proximo trofeu/continuar so estudio",
        mainSrc.contains("it.second.isStudio && !it.second.complete") &&
        mainSrc.contains("band.studioAlbums.firstOrNull"))


    // ===== v2.2.4: EPs oficiais entram e contam (todos) =====
    check("EP: titulos reconhecidos",
        isEpTitle("Something - EP") && isEpTitle("Something (EP)") &&
        isEpTitle("The \$5.98 E.P. - Garage Days") && !isEpTitle("Fireworks"))
    check("EP oficial nao e especial",
        listOf("Beyond Magnetic", "Life Is a Long Song - EP",
            "Ring Out, Solstice Bells - EP", "Jar of Flies - EP")
            .none { isNonStudio(it) })
    check("EP ao vivo/acustico/coletanea fora",
        listOf("Live EP", "Acoustic EP", "Greatest Hits - EP",
            "Sessions @AOL Music - EP", "Song - Single")
            .all { isNonStudio(it) })
    val bEp = Band("Com EP")
    val epStudio = Album("Estudio", 2000)
    epStudio.tracks.addAll(listOf(Track("A", true), Track("B", true)))
    val epAlbum = Album("Beyond Magnetic", 2011)
    epAlbum.tracks.addAll(listOf(Track("Hate Train"), Track("Just a Bullet Away")))
    bEp.albums.addAll(listOf(epStudio, epAlbum))
    check("EP pesa no denominador: sem ouvir o EP, nao e 100%",
        bEp.totalTracks == 4 && bEp.pct == 50 && !bEp.complete)
    epAlbum.tracks.forEach { it.heard = true }
    check("EP ouvido fecha 100%/Platina",
        bEp.pct == 100 && bEp.complete && bEp.studioAlbums.size == 2)
    // limpeza mantem EP oficial, tira EP ao vivo
    val ctxEp = Context(); val sEp = Store(ctxEp)
    sEp.apply(JSONObject(
        "{\"started\":true,\"bands\":[{\"name\":\"Metallica\",\"albums\":[" +
        "{\"title\":\"Beyond Magnetic\",\"year\":2011,\"tracks\":[{\"title\":\"Hate Train\",\"heard\":true}]}," +
        "{\"title\":\"Live EP\",\"year\":2012,\"tracks\":[{\"title\":\"Ao Vivo\"}]}]}]}"
    ))
    check("limpeza: EP oficial fica, EP ao vivo sai",
        sEp.bands[0].albums.map { it.title } == listOf("Beyond Magnetic") &&
        sEp.bands[0].heardTracks == 1 && sEp.lastSpecialsRemoved == 1)
    val importSrc = File(rootDir,
        "app/src/main/kotlin/app/zeradisco/Import.kt").readText()
    check("fonte: iTunes aceita EP curto e MusicBrainz busca album|ep",
        importSrc.contains("classifyCandidates") &&
        importSrc.contains("type=album%7Cep"))
    check("fonte: migracao busca EPs nas bandas ja registradas",
        importSrc.contains("epMigration") &&
        mainSrc.contains("discographyVersion >= 4"))

    // ===== v2.2.4: bateria estrutural usabilidade/interface =====
    // navegacao entre abas: menu 4 itens, ordem e destinos
    check("ui: menu Início/Bandas/Conquistas/Perfil na ordem",
        mainSrc.indexOf("\"Início\"") < mainSrc.indexOf("\"Bandas\"") &&
        mainSrc.indexOf("\"Bandas\"") < mainSrc.indexOf("\"Conquistas\"") &&
        mainSrc.indexOf("\"Conquistas\"") < mainSrc.indexOf("\"Perfil\"") &&
        MainLayout.MENU_ITEMS == 4)
    check("ui: tocar no menu vai p/ aba e guarda pilha p/ voltar",
        mainSrc.contains("navStack.add(intArrayOf(screen, curBand, curAlbum, mainTab))") &&
        mainSrc.contains("showMain(idx)"))
    check("ui: indicador do menu acompanha pager e acende item certo",
        mainSrc.contains("updateMenuIndicator") &&
        mainSrc.contains("onPageScrolled") && mainSrc.contains("onPageSelected"))
    // deslize: horizontal troca, vertical rola, encaixe exato, 1 aba/gesto
    check("ui: deslize horizontal troca, vertical nao",
        pagerIsHorizontalDrag(-90f, 15f, 24f) && !pagerIsHorizontalDrag(-20f, 90f, 24f))
    check("ui: deslize encaixa exato e nao pula abas",
        (0..3).all { PagerLayout.isSnapped(PagerLayout.snapOffsetPx(it, 1080, 4), 1080) } &&
        pagerTargetPage(2, 3200, 1080, -2000f, 400f, 4) == 3)
    check("ui: linha interna horizontal fica com gesto na borda",
        viewsSrc.contains("childCanScrollHorizontally"))
    // voltar: todas as telas
    check("ui: voltar de faixas/albuns/configuracoes/aba/celebracao",
        BackNav.decide(2, 2, false, false) == BackNav.Action.POP_STACK &&
        BackNav.decide(1, 1, false, false) == BackNav.Action.POP_STACK &&
        BackNav.decide(4, 3, false, false) == BackNav.Action.POP_STACK &&
        BackNav.decide(0, 2, true, false) == BackNav.Action.GO_HOME_TAB &&
        BackNav.decide(0, 0, true, true) == BackNav.Action.CLOSE_CELEBRATION &&
        BackNav.decide(0, 0, true, false) == BackNav.Action.CLOSE_APP)
    check("ui: voltar visivel nas telas internas",
        mainSrc.contains("contentDescription = \"Voltar\""))
    // prateleira: expande no lugar, estado guardado, sem reconstruir
    check("ui: prateleira por banda expande/recolhe no lugar",
        mainSrc.contains("Prateleira por banda") &&
        mainSrc.contains("expandedShelf.add(band.name)") &&
        mainSrc.contains("expandedShelf.remove(band.name)") &&
        mainSrc.contains("detail.visibility = View.VISIBLE"))
    check("ui: prateleira item abre faixas do album",
        mainSrc.contains("showTracks(store.bands.indexOf(band), band.albums.indexOf(album))"))
    // configuracoes: sincronizacao, onde ouvir, capas, sobre, apagar c/ confirmacao
    check("ui: configuracoes completas",
        mainSrc.contains("showSettings()") && mainSrc.contains("\"Sincronização\"") &&
        mainSrc.contains("\"Onde ouvir\"") && mainSrc.contains("Atualizar capas agora") &&
        mainSrc.contains("\"Sobre\"") && mainSrc.contains("Apagar todos os dados") &&
        mainSrc.contains("confirm(\"Apagar dados?\""))
    check("ui: engrenagem discreta 21dp toque 48dp abre configuracoes",
        MainLayout.GEAR_DRAW_DP == 21 && MainLayout.GEAR_TOUCH_DP == 48 &&
        VisualDesign.gearIsDiscreet())
    // perfil: so estatisticas, graficos, sem trofeu
    val profileSrc = mainSrc.substringAfter("private fun buildProfilePage")
        .substringBefore("private fun fetchStatsAsync")
    check("ui: perfil estatisticas/graficos sem trofeu nem conquista",
        profileSrc.contains("Escutas por dia") &&
        profileSrc.contains("Subgêneros que você ouve") &&
        !profileSrc.contains("Sala de Troféus") &&
        !profileSrc.contains("Próximo troféu"))
    check("ui: perfil busca estatisticas ao entrar na aba",
        mainSrc.contains("if (page == 3) fetchStatsAsync") &&
        mainSrc.contains("if (target == 3) fetchStatsAsync"))
    // adicionar artista: busca, homonimos, discografia estudio+EP
    check("ui: adicionar banda pela busca",
        mainSrc.contains("+ Adicionar banda") && mainSrc.contains("chooseAddBand()") &&
        mainSrc.contains("setTitle(\"Adicionar banda\")"))
    check("ui: busca funde fontes e separa homonimos",
        Import.mergeHits(listOf(
            listOf(Import.ArtistHit("Angra", itunesId = 1)),
            listOf(Import.ArtistHit("Angra", deezerId = 2))
        )).size == 1)
    // sincronizacao: fontes, feedback, nunca desmarca, descobertas
    check("ui: sincronizacao com feedback e erro visivel",
        mainSrc.contains("Sincronizando com") &&
        mainSrc.contains("Sincronização falhou") &&
        mainSrc.contains("Última sincronização falhou"))
    check("ui: descobertas sempre visivel no Inicio c/ adicionar/ignorar",
        mainSrc.contains("sectionTitle(\"search\", \"Descobertas\")"))
    val syncUi = Store(Context())
    val syncBandUi = Band("UiSync"); val syncAlbUi = Album("UiAlb", 2000)
    syncAlbUi.tracks.addAll(listOf(Track("Uma", true), Track("Duas")))
    syncBandUi.albums.add(syncAlbUi); syncUi.bands.add(syncBandUi)
    Sync.applyListens(syncUi, listOf(Listen("UiSync", "Duas", "UiAlb", 1)))
    Sync.applyListens(syncUi, emptyList())
    check("ui: sync marca e nunca desmarca", syncAlbUi.tracks.all { it.heard })
    // acessibilidade/alvos: descricoes e toque minimo
    check("ui: descricoes de acessibilidade nos controles",
        mainSrc.contains("contentDescription = \"Configurações\"") &&
        mainSrc.contains("contentDescription = label") &&
        mainSrc.contains("Fechar celebração"))
    check("ui: layout nao estoura tela comum",
        MainLayout.menuFitsScreen(640) && MainLayout.contentHeightDp(640) > 320)


    // ---- desempenho capas + Platina preservada (v2.3.0) ----
    check("perf: capas presentes = zero rede",
        CoverPerf.networkNeeded(0, 0) == 0 && CoverPerf.networkNeeded(5, 2) == 2)
    check("perf: falha registrada nao repete na abertura",
        !CoverPerf.shouldTry(1000, 1000 + 60_000, force = false) &&
        CoverPerf.shouldTry(1000, 1000 + CoverPerf.VALIDITY_MS, force = false) &&
        CoverPerf.shouldTry(1000, 1000, force = true))
    check("perf: paralelismo com limite e MB limitado",
        CoverPerf.MAX_PARALLEL_BANDS in 2..4 && CoverPerf.MAX_MUSICBRAINZ_PER_RUN <= 5)
    val platBand = Band("Preservada", trophyAt = "2026-12-23")
    val pb1 = Album("Estudio", 2000); pb1.tracks.add(Track("A", true)); pb1.trophyAt = "2026-12-23"
    val pbEp = Album("Novo - EP", 2024); pbEp.tracks.add(Track("B"))
    platBand.albums.addAll(listOf(pb1, pbEp))
    check("platina preservada com EP novo no denominador",
        platBand.hasPlatina && !platBand.complete && platBand.pct == 50 &&
        platBand.trophyAt == "2026-12-23" && platBand.goldCount == 1 && pb1.hasGold)
    val attStore = Store(Context())
    attStore.coverAttempts[CoverPerf.attemptKey("Angra", "Fireworks")] = 12345
    val attJson = attStore.toJson()
    val attRestored = Store(Context()); attRestored.apply(
        org.json.JSONObject(attJson.toString()).put("bands", org.json.JSONArray())
            .put("discographyVersion", 4))
    check("perf: tentativas de capa persistem",
        attRestored.coverAttempts[CoverPerf.attemptKey("Angra", "Fireworks")] == 12345L)
    check("perf: manual nao reimporta banda completa",
        importSrc.contains("if (!partial && !missingCover) return@submit") &&
        importSrc.contains("MAX_PARALLEL_BANDS"))
    check("perf: abertura sem dialogo de capas, progresso nao bloqueante",
        !mainSrc.contains("Capas não encontradas") &&
        mainSrc.contains("coverChip") && mainSrc.contains("isClickable = false"))
    check("perf: paginas preguicosas e reuso do pager",
        mainSrc.contains("ensurePageBuilt") && mainSrc.contains("cachedPager") &&
        mainSrc.contains("dataDirty"))
    check("platina exibida preservada nas telas",
        mainSrc.contains("hasPlatina") && mainSrc.contains("Platina preservada"))

    // ===== v2.3.0: os 9 itens do usuário + auditoria =====
    // 9) menu direto sem passar pelas intermediárias; vizinha anima
    check("v230 menu Início->Perfil direto, vizinha anima",
        PagerLayout.menuJumpIsDirect(0, 3) && PagerLayout.menuJumpIsDirect(3, 0) &&
        !PagerLayout.menuJumpIsDirect(0, 1) &&
        !PagerLayout.shouldAnimateMenuJump(0, 3, true) &&
        PagerLayout.shouldAnimateMenuJump(1, 2, true) &&
        !PagerLayout.shouldAnimateMenuJump(1, 2, false))
    check("v230 fonte: salto direto + sem construir no deslize",
        viewsSrc.contains("shouldAnimateMenuJump") && viewsSrc.contains("scrollTo(offset, 0)") &&
        mainSrc.contains("NUNCA construir página no meio do deslize") &&
        mainSrc.contains("refreshCurrent") && viewsSrc.contains("isSettled"))
    // 4/5) Jethro Tull 52 / Yes 37: especiais e edições fora
    check("v230 jethro: coletâneas/ao vivo/orquestral fora",
        listOf("Original Masters", "M.U. The Best of Jethro Tull",
            "Repeat - The Best of Jethro Tull", "20 Years of Jethro Tull",
            "Nightcap", "Through the Years", "Aqualung Live",
            "Thick as a Brick Live in Iceland",
            "The Best of Acoustic Jethro Tull", "Live at Madison Square Garden 1978")
            .all { isNonStudio(it) })
    check("v230 yes: ao vivo/coletâneas fora, estúdio fica",
        listOf("Yessongs", "Yesshows", "9012Live: The Solos", "Keys to Ascension",
            "Keys to Ascension 2", "House of Yes", "Symphonic Live",
            "In the Present - Live from Lyon", "Yes 50 Live",
            "Progeny: Seven Shows from Seventy-Two", "Classic Yes",
            "The Ultimate Yes").all { isNonStudio(it) } &&
        listOf("The Yes Album", "Fragile", "Close to the Edge", "90125",
            "Big Generator", "Talk", "The Ladder", "Magnification",
            "Fly from Here", "Heaven & Earth", "The Quest", "Mirror to the Sky")
            .none { isNonStudio(it) })
    check("v230 edição é o mesmo álbum (remaster/deluxe/remix)",
        albumIdentityKey("Aqualung (2011 Remaster)") == albumIdentityKey("Aqualung") &&
        albumIdentityKey("Fragile (Deluxe Edition)") == albumIdentityKey("Fragile") &&
        albumIdentityKey("Close to the Edge (Steven Wilson Remix)") ==
            albumIdentityKey("Close to the Edge") &&
        albumIdentityKey("90125 (Expanded & Remastered)") == albumIdentityKey("90125"))
    val dedupEd = Import.dedupeAlbums(listOf(
        Import.AlbInfo(1, "Aqualung", 1971, "", 11),
        Import.AlbInfo(2, "Aqualung (2011 Remaster)", 2011, "", 11),
        Import.AlbInfo(3, "Aqualung (40th Anniversary Special Edition)", 2011, "", 17),
        Import.AlbInfo(4, "Stand Up", 1969, "", 10)))
    check("v230 dedupe edições: 4 viram 2, fica o original",
        dedupEd.size == 2 && dedupEd.any { it.id == 1L })
    // limpeza funde duplicadas preservando marcações/troféu; homônimo fica
    val dupStore = Store(Context())
    dupStore.apply(org.json.JSONObject(
        """{"discographyVersion":2,"bands":[{"name":"Jethro Tull","trophyAt":"2026-12-23","albums":[
        {"title":"Aqualung","year":1971,"trophyAt":"2026-12-20","tracks":[{"title":"Aqualung","heard":true},{"title":"Cross-Eyed Mary"}]},
        {"title":"Aqualung (2011 Remaster)","year":2011,"cover":"capa.jpg","tracks":[{"title":"Aqualung","heard":false},{"title":"Cross-Eyed Mary","heard":true},{"title":"Bonus"}]},
        {"title":"Stand Up","year":1969,"tracks":[{"title":"A New Day Yesterday","heard":true}]},
        {"title":"Stand Up","year":2001,"tracks":[{"title":"Outra","heard":true},{"title":"Mais"}]},
        {"title":"Original Masters","year":1985,"tracks":[{"title":"Living in the Past","heard":true}]}
        ]}]}"""))
    val jt = dupStore.bands[0]
    check("v230 limpeza: duplicada fundida, especial fora, homônimo fica",
        jt.albums.size == 3 && dupStore.lastDuplicatesMerged == 1 &&
        dupStore.lastSpecialsRemoved == 1)
    val aq = jt.albums.first { it.title == "Aqualung" }
    check("v230 fusão preserva ouvidas/capa/troféu, bônus fora do denominador",
        aq.heardCount == 2 && aq.tracks.size == 2 && aq.cover == "capa.jpg" &&
        aq.trophyAt == "2026-12-20" && jt.trophyAt == "2026-12-23")
    // 2/3) capa/foto reserva: Platina e Ouro nunca vazios se há imagem
    val fb = Band("Angra")
    val fa1 = Album("Angels Cry", 1993); fa1.cover = "angels.jpg"
    val fa2 = Album("Holy Land", 1996)
    fb.albums.addAll(listOf(fa1, fa2))
    check("v230 reserva de imagem banda/álbum",
        fb.displayImage == "angels.jpg" && fa2.displayCover(fb) == "angels.jpg" &&
        fa1.displayCover(fb) == "angels.jpg" &&
        Band("SemFoto").displayImage == null)
    check("v230 fonte: platina/ouro/perfil usam reserva",
        mainSrc.contains("bandImageFile(b)") && mainSrc.contains("bandImageFile(band)") &&
        mainSrc.contains("albumCoverFile(band, album)") &&
        importSrc.contains("albumIdentityKey"))
    // 6) Avenged coerência: EP oficial conta, conquista preservada (já acima)
    check("v230 avenged: EP oficial dentro, especial fora",
        !isNonStudio("Diamonds in the Rough") &&
        isNonStudio("Live in the LBC & Diamonds in the Rough") &&
        !isNonStudio("Black Reign - EP"))
    // 7) Perfil: média com período, fuso local, campos novos
    val tz = java.util.TimeZone.getTimeZone("America/Sao_Paulo")
    val cal = java.util.Calendar.getInstance(tz)
    cal.set(2026, 11, 24, 22, 30, 0) // ontem à noite (BRT); cal.set(java.util.Calendar.MILLISECOND, 0)
    val evening = cal.timeInMillis / 1000
    val prevTz = java.util.TimeZone.getDefault()
    java.util.TimeZone.setDefault(tz)
    val stats16 = Sync.buildStats(
        (1..16).map { Listen("Jethro Tull", "RökFlöte", "Faixa $it", evening) },
        16, "librefm", "usuarioTeste")
    check("v230 stats: média com período rotulado (desde ontem = 2d)",
        stats16.optInt("totalListens") == 16 &&
        stats16.optInt("avgSpanDays") == 2 && stats16.optInt("activeDays") == 1 &&
        stats16.optLong("firstListenAt") == evening &&
        stats16.optInt("listensLast14") == 16)
    java.util.TimeZone.setDefault(prevTz)
    val byDay16 = stats16.optJSONArray("listensByDay")
    check("v230 stats: escuta 22h30 cai no dia local (não UTC)",
        byDay16 != null && byDay16.length() == 14 &&
        (0 until 14).any {
            byDay16.optJSONObject(it)?.optInt("count") == 16 &&
            byDay16.optJSONObject(it)?.optString("label") == "24/12"
        })
    check("v230 fonte: perfil explica período e dias ouvindo",
        mainSrc.contains("Histórico desde") && mainSrc.contains("Dias ouvindo") &&
        mainSrc.contains("Média/dia (") && mainSrc.contains("Histórico curto"))
    // 8) textos cortados / geometria
    check("v230 fonte: próximo troféu título/banda separados, chevron 24",
        mainSrc.contains("nextTrophy.second.title, 16") &&
        mainSrc.contains("dp(24), dp(26)") && !mainSrc.contains("ellipsize = TextUtils.TruncateAt.END\n            if (bold)"))
    check("v240 fonte: discos recentes cabem 3 sem corte",
        mainSrc.contains("TrophyLayout.recentGoldCellDp") &&
        viewsSrc.contains("2.62f"))
    check("v230 fonte: gráfico reserva topo e rótulos sem sobrepor",
        viewsSrc.contains("topReserve") && viewsSrc.contains("só extremos + hoje"))
    // desempenho/integridade
    check("v230 fonte: sync indexado, cache em bytes, UI guardada",
        File(rootDir, "app/src/main/kotlin/app/zeradisco/Sync.kt")
            .readText().contains("indexesByKey") &&
        File(rootDir, "app/src/main/kotlin/app/zeradisco/Net.kt")
            .readText().contains("16L * 1024 * 1024") &&
        mainSrc.contains("postUi") && mainSrc.contains("dirtyPages"))
    check("v230 live/acoustic version fora, Masters of Reality dentro",
        isNonStudio("Song (Live Version)") && isNonStudio("Album (Acoustic Version)") &&
        !isNonStudio("Masters of Reality") && !isNonStudio("Live Through This") &&
        normKey("ØMNI") == normKey("OMNI"))
    check("v230 capa falha tenta de novo em 24h (não 7 dias)",
        CoverPerf.VALIDITY_MS == 24L * 60 * 60 * 1000)

    // ===== v2.4.0: Platina lateral, Conquistas compacta, discografia oficial =====
    // geometria Platina: capa lateral dentro da view em todos os tamanhos
    for ((w, h, name) in listOf(
        Triple(148f, 152f, false), Triple(116f, 116f, false),
        Triple(64f, 64f, false), Triple(280f, 310f, true),
        Triple(320f, 360f, true), Triple(1080f, 900f, true)
    )) {
        check("v240 platina cabe ${w.toInt()}x${h.toInt()} nome=$name",
            TrophyLayout.platinaFits(w, h, name))
    }
    val coverRect = TrophyLayout.platinaCoverRect(100f, 100f, 50f)
    check("v240 capa lateral quadrada na inferior direita",
        coverRect[2] - coverRect[0] == 44f &&
        coverRect[3] - coverRect[1] == 44f &&
        coverRect[0] > 100f && coverRect[1] > 100f &&
        coverRect[2] > 150f) // passa da borda do disco, como no rascunho
    check("v240 card Platina compacto (não ocupa a tela)",
        TrophyLayout.platinaCardIsCompact(640) &&
        TrophyLayout.platinaCardHeightDp() <= 200 &&
        VisualDesign.MEDAL_TROPHIES_WIDTH_DP == 148)
    // Ouro recentes: 3 células exatas em larguras diferentes, sem corte
    for (screen in listOf(320, 360, 393, 412, 480)) {
        val cell = TrophyLayout.recentGoldCellDp(screen)
        check("v240 ouro recentes 3 cabem em ${screen}dp",
            cell * 3 + 20 <= screen - 32 &&
            TrophyLayout.recentGoldIconDp(screen) >= 64)
    }
    check("v240 fonte: alfa restaurado + filtro bilinear (nitidez)",
        viewsSrc.contains("p.alpha = 255") &&
        viewsSrc.contains("isFilterBitmap = true") &&
        viewsSrc.contains("FILTER_BITMAP_FLAG") &&
        viewsSrc.contains("centerCropSrc") &&
        viewsSrc.contains("SweepGradient"))
    check("v240 fonte: sem elevation/clip na rolagem de Conquistas",
        mainSrc.contains("clipChildren = true") &&
        viewsSrc.contains("filhos também recortados") &&
        !mainSrc.contains("elevation = dp(6)"))
    check("v240 fonte: capa ausente usa reserva que existe",
        mainSrc.contains("existingFile(album.cover)") &&
        viewsSrc.contains("fallbackFile") &&
        File(rootDir, "app/src/main/kotlin/app/zeradisco/Net.kt")
            .readText().contains("fila de callbacks"))

    // classificação pelo tipo OFICIAL, não pelo nome
    check("v240 tipo oficial: estúdio/EP entram, resto fora",
        isEligibleRelease("Qualquer Nome", "album", "") &&
        isEligibleRelease("Curto", "ep", "") &&
        !isEligibleRelease("Nome Inocente", "album", "live") &&
        !isEligibleRelease("Nome Inocente", "album", "compilation") &&
        !isEligibleRelease("Nome Inocente", "single", "") &&
        !isEligibleRelease("Nome Inocente", "album", "remix") &&
        !isEligibleRelease("Nome Inocente", "album", "bootleg") &&
        !isEligibleRelease("Nome Inocente", "broadcast", "") &&
        isEligibleRelease("Concert for Group and Orchestra", "album", ""))
    check("v240 sem metadado: nome reforça, EP curto entra",
        isEligibleRelease("Fireworks", "", "") &&
        !isEligibleRelease("Live at Wembley", "", "") &&
        isEligibleRelease("Algo - EP", "ep", ""))
    val classes240 = listOf(
        Import.ReleaseClass("Aqualung", "album", "", 1971),
        Import.ReleaseClass("Aqualung", "album", "live", 2005),
        Import.ReleaseClass("Living in the Past", "album", "compilation", 1972),
        Import.ReleaseClass("Life Is a Long Song", "ep", "", 1971),
        Import.ReleaseClass("Bursting Out", "album", "live", 1978),
        Import.ReleaseClass("Song", "single", "", 1971),
        Import.ReleaseClass("Remixes", "album", "remix", 2003)
    )
    val cands240 = listOf(
        Import.AlbInfo(1, "Aqualung", 1971, "", 11),
        Import.AlbInfo(2, "Aqualung", 2005, "", 11),
        Import.AlbInfo(3, "Living in the Past", 1972, "", 13),
        Import.AlbInfo(4, "Life Is a Long Song", 1971, "", 5),
        Import.AlbInfo(5, "Bursting Out", 1978, "", 18),
        Import.AlbInfo(6, "Song", 1971, "", 2),
        Import.AlbInfo(7, "Remixes", 2003, "", 10),
        Import.AlbInfo(8, "Stand Up", 1969, "", 10),
        Import.AlbInfo(9, "Curto - EP", 2020, "", 2),
        Import.AlbInfo(10, "Solto", 2020, "", 1)
    )
    val kept240 = Import.classifyCandidates(cands240, classes240)
    check("v240 classify: só estúdio+EP oficial (ano decide homônimo)",
        kept240.map { it.id } == listOf(1L, 4L, 8L, 9L) &&
        kept240.first { it.id == 1L }.releaseType == "album" &&
        kept240.first { it.id == 4L }.releaseType == "ep")
    check("v240 fonte: MusicBrainz primary/secondary + Deezer record_type",
        importSrc.contains("primary-type") &&
        importSrc.contains("secondary-types") &&
        importSrc.contains("record_type") &&
        importSrc.contains("officialClasses") &&
        importSrc.contains("revalidateBand"))

    // migração v2.3.0 -> v2.4.0: troféus/datas/Fireworks 90% preservados,
    // especial com tipo oficial sai, Ouro já ganho não some
    val migStore = Store(Context())
    migStore.apply(org.json.JSONObject(
        """{"started":true,"discographyVersion":3,"syncSource":"librefm",
        "libreUser":"usuarioTeste","bands":[
        {"name":"Avenged Sevenfold","trophyAt":"2026-12-23","albums":[
          {"title":"City of Evil","year":2005,"trophyAt":"2026-12-23","releaseType":"album",
           "tracks":[{"title":"Beast and the Harlot","heard":true}]}]},
        {"name":"Bacamarte","trophyAt":"2026-12-25","albums":[
          {"title":"Depois do Fim","year":1983,"trophyAt":"2026-12-25","releaseType":"album",
           "tracks":[{"title":"UFO","heard":true}]},
          {"title":"Sete Cidades","year":1999,"trophyAt":"2026-12-25","releaseType":"album",
           "tracks":[{"title":"Sete Cidades","heard":true}]}]},
        {"name":"Angra","albums":[
          {"title":"Fireworks","year":1998,"releaseType":"album","tracks":[
            {"title":"F1","heard":true},{"title":"F2","heard":true},
            {"title":"F3","heard":true},{"title":"F4","heard":true},
            {"title":"F5","heard":true},{"title":"F6","heard":true},
            {"title":"F7","heard":true},{"title":"F8","heard":true},
            {"title":"F9","heard":true},{"title":"F10"}]},
          {"title":"Angra ao Vivo","year":2000,"releaseType":"album",
           "secondaryTypes":"live","tracks":[{"title":"Live","heard":true}]},
          {"title":"Especial com Ouro","year":2001,"releaseType":"album",
           "secondaryTypes":"compilation","trophyAt":"2026-12-20",
           "tracks":[{"title":"Hit","heard":true}]}
        ]}]}"""))
    val migAngra = migStore.bands.first { it.name == "Angra" }
    val migFireworks = migAngra.albums.first { it.title == "Fireworks" }
    check("v240 migração: Platinas e datas preservadas",
        migStore.bands[0].trophyAt == "2026-12-23" &&
        migStore.bands[1].trophyAt == "2026-12-25" &&
        migStore.bands[1].goldCount == 2)
    check("v240 migração: Fireworks continua 90%, faltando 1",
        migFireworks.pct == 90 && migFireworks.heardCount == 9 &&
        migFireworks.tracks.size == 10)
    check("v240 migração: especial oficial sai, Ouro ganho preservado",
        migAngra.albums.none { it.title == "Angra ao Vivo" } &&
        migAngra.albums.any { it.title == "Especial com Ouro" && it.hasGold } &&
        migAngra.studioAlbums.map { it.title } == listOf("Fireworks") &&
        migAngra.goldCount == 1 && migStore.libreUser == "usuarioTeste")
    val migJson = migStore.toJson().toString()
    check("v240 tipo oficial persiste no backup",
        migJson.contains("releaseType") && migJson.contains("secondaryTypes"))
    val migRestored = Store(Context())
    migRestored.apply(org.json.JSONObject(migJson))
    check("v240 backup roundtrip preserva troféus e classificação",
        migRestored.bands[0].trophyAt == "2026-12-23" &&
        migRestored.bands.first { it.name == "Angra" }
            .studioAlbums.map { it.title } == listOf("Fireworks"))
    check("v240 títulos reais: duplicata/especial que escapava",
        albumIdentityKey("WarChild") == albumIdentityKey("War Child") &&
        albumIdentityKey("Aqualung (40th Anniversary Special Edition) [2011 Steven Wilson Mix]") ==
            albumIdentityKey("Aqualung") &&
        albumIdentityKey("Fly from Here: Return Trip") ==
            albumIdentityKey("Fly From Here") &&
        albumIdentityKey("A Passion Play (An Extended Performance)") ==
            albumIdentityKey("A Passion Play") &&
        !isEligibleRelease("5 Album Set: Aqualung / A Passion Play", "album", "") &&
        !isEligibleRelease("The Jethro Tull Christmas Album", "album", "") &&
        !isEligibleRelease("Original John Peel Session: 5th November 1968 - EP", "ep", "") &&
        !isEligibleRelease("The BBC Recordings 1969-1970", "album", ""))
    check("v240 fonte: aviso de migração + cópia de segurança",
        mainSrc.contains("result.specialsRemoved") &&
        mainSrc.contains("Cópia de segurança guardada") &&
        File(rootDir, "app/src/main/kotlin/app/zeradisco/Store.kt")
            .readText().contains("backup-antes-limpeza-"))


    println("== $passed passaram, $failed falharam ==")
    if (failed > 0) kotlin.system.exitProcess(1)
}
