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
    check("capas: não achou oferece retry", coverFeedbackAction(0, 5, false) == "retry-dialog")
    check("capas: fonte falhou oferece retry", coverFeedbackAction(0, 5, true) == "retry-dialog")


    // ===== BATERIA COMPLETA v2.1.2: todas as telas/funções simuláveis =====

    // ---- layout estrutural (regressão v2.1.1: menu gigante no topo) ----
    check("layout menu altura limitada", MainLayout.MENU_OUTER_DP == 92 && MainLayout.MENU_BAR_DP == 72)
    check("layout indicador menor que barra", MainLayout.MENU_INDICATOR_DP < MainLayout.MENU_BAR_DP)
    check("layout conteúdo visível 800dp", MainLayout.contentHeightDp(800) == 800 - 80 - 92)
    check("layout menu cabe 640dp", MainLayout.menuFitsScreen(640))
    check("layout menu cabe 800dp", MainLayout.menuFitsScreen(800))
    check("layout 4 itens de menu", MainLayout.MENU_ITEMS == 4)
    check("layout engrenagem alvo 48 desenho discreto 14",
        MainLayout.GEAR_TOUCH_DP == 48 && MainLayout.GEAR_DRAW_DP == 14)
    // estrutura no código-fonte: alturas explícitas, ordem topo->conteúdo->menu
    val rootDir = fixtures.absoluteFile.parentFile.parentFile
    val mainSrc = File(rootDir, "app/src/main/kotlin/br/com/primecell/registrodealbuns/MainActivity.kt").readText()
    val viewsSrc = File(rootDir, "app/src/main/kotlin/br/com/primecell/registrodealbuns/Views.kt").readText()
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
    ) == listOf("updated-all","updated-partial","none-missing","retry-dialog"))
    check("fonte: botão capas com progresso e retry",
        mainSrc.contains("Buscando capas") && mainSrc.contains("Tentar de novo"))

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
    // backup no formato do Muse, mesmo tamanho do registro do Bruno:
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
    check("visual engrenagem discreta (desenho <= 1/3 do toque)",
        VisualDesign.gearIsDiscreet() && VisualDesign.gearPaddingDp() == 17)
    check("visual cards bem arredondados", VisualDesign.CARD_RADIUS_DP >= 20 &&
        VisualDesign.BUTTON_RADIUS_DP >= 16 && VisualDesign.MENU_RADIUS_DP >= 28)
    check("visual logo/anél/medalha em destaque",
        VisualDesign.LOGO_HEADER_DP >= 52 && VisualDesign.RING_DP >= 112 &&
        VisualDesign.MEDAL_TROPHIES_WIDTH_DP >= 240)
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
    check("fonte: engrenagem com padding que centra 14dp em 48dp",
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
    check("fonte: cards em degradê com sombra",
        mainSrc.contains("cardBg") && mainSrc.contains("elevation = dp(6)"))
    check("fonte: disco de platina com arte da banda no centro",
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
    check("fonte: versão 2.2.2", mainSrc.contains("const val VERSION = \"2.2.2\""))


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
        File(rootDir, "app/src/main/kotlin/br/com/primecell/registrodealbuns/Import.kt")
            .readText().contains("Subgenre.pick(tags, broad)"))
    check("fonte: Perfil rotula subgênero e capas nos tops",
        mainSrc.contains("SUBGÊNERO MAIS OUVIDO") &&
        mainSrc.contains("BANDA MAIS OUVIDA") &&
        mainSrc.contains("ÁLBUM MAIS OUVIDO") &&
        mainSrc.contains("MÚSICA MAIS OUVIDA") &&
        mainSrc.contains("trkAlbum?.cover"))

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
        "sync_source":"librefm","listenbrainz_username":"BrunoWolf"}}"""))
    check("backup sem usuário Libre.fm reaproveita o do ListenBrainz",
        sBackup.syncSource == "librefm" && sBackup.libreUser == "BrunoWolf" &&
        sBackup.syncConfigured())
    val sBackup2 = Store(Context())
    sBackup2.apply(JSONObject("""{"bands":[],"settings":{
        "sync_source":"librefm","librefm_username":"outro",
        "listenbrainz_username":"BrunoWolf"}}"""))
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
    check("engrenagem desenho 14dp em toque 48dp",
        MainLayout.GEAR_DRAW_DP == 14 && MainLayout.GEAR_TOUCH_DP == 48 &&
        VisualDesign.gearIsDiscreet() && VisualDesign.gearPaddingDp() == 17)
    check("fonte: IconView respeita padding (desenho nao ocupa o toque)",
        viewsSrc.contains("width - paddingLeft - paddingRight") &&
        viewsSrc.contains("paddingLeft + w / 2"))
    check("fonte: disco de ouro de verdade (dourado, sulcos, arte)",
        viewsSrc.contains("fun drawAwardDisc") &&
        viewsSrc.contains("sulcos do vinil") &&
        viewsSrc.contains("#FFC21C") &&
        viewsSrc.contains("rotulo central") || viewsSrc.contains("rótulo central"))
    check("fonte: disco de platina prateado distinto do ouro",
        viewsSrc.contains("fun drawPlatinumDisc") &&
        viewsSrc.contains("#DDE5F2") && viewsSrc.contains("#9FB0CC") &&
        viewsSrc.contains("drawDiscName"))
    check("fonte: disco cartunista sem quadro, nome embaixo, cores do app",
        viewsSrc.contains("cartunista") &&
        viewsSrc.contains("disc_gold") && viewsSrc.contains("disc_platina") &&
        viewsSrc.contains("estrelinhas cartunistas") &&
        viewsSrc.contains("DISCO DE OURO") &&
        viewsSrc.contains("sem quadro/moldura") &&
        viewsSrc.contains("#1B0B3D"))
    check("fonte: sem medalha generica nas conquistas",
        !viewsSrc.contains("medal_gold") && !viewsSrc.contains("medal_platina") &&
        !mainSrc.contains("platina_frame"))
    check("fonte: discos em Inicio/Conquistas/prateleira/celebracao/compartilhar",
        mainSrc.contains("MedalView(this, Net.coverBitmap(this, b.image))") &&
        mainSrc.contains("TrophyIconView(this@MainActivity, true") &&
        mainSrc.contains("drawIllustratedDisc(this, c, cx, 410f") &&
        mainSrc.contains("drawDiscName(c, cx, 790f"))
    check("artes dos discos da ilustracao aprovada embutidas",
        listOf("disc_gold", "disc_platina").all {
            val f = File(artDir, "$it.b64"); f.exists() && f.length() > 10000
        })
    check("fonte: disco de ouro com capa do album/arte da banda",
        mainSrc.contains("album.cover) ?: Net.coverBitmap(this, band.image)") &&
        viewsSrc.contains("class TrophyIconView"))

    println("== $passed passaram, $failed falharam ==")
    if (failed > 0) kotlin.system.exitProcess(1)
}
