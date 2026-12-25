package br.com.primecell.registrodealbuns

import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Faixa de um álbum. [manualOff]: desmarcada à mão — a sincronização não remarca. */
class Track(var title: String, var heard: Boolean = false, var manualOff: Boolean = false)

/**
 * Álbum. [trophyAt]: null = sem Disco de Ouro; "" = conquistado sem
 * data; senão data ISO. [releaseType]/[secondaryTypes] guardam o tipo
 * OFICIAL do lançamento (MusicBrainz primary/secondary type, Deezer
 * record_type): é ele que classifica, não o nome (usuário, 2026-12-25).
 */
class Album(
    var title: String,
    var year: Int = 0,
    val tracks: MutableList<Track> = CopyOnWriteArrayList(),
    var cover: String? = null,
    var trophyAt: String? = null,
    var releaseType: String = "",
    var secondaryTypes: String = ""
) {
    /** Estúdio + EP oficial contam p/ %/Platina (usuário, 2026-12-24). */
    val isStudio: Boolean
        get() = isEligibleRelease(title, releaseType, secondaryTypes)
    val heardCount: Int get() = tracks.count { it.heard }
    val complete: Boolean get() = tracks.isNotEmpty() && heardCount == tracks.size
    val earned: Boolean get() = complete && trophyAt != null
    /** Disco de Ouro já ganho: preservado mesmo se faixas novas entrarem. */
    val hasGold: Boolean get() = trophyAt != null
    val pct: Int get() = pctOf(heardCount, tracks.size)
}

/**
 * Banda com sua discografia registrada. [itunesId]/[mbid] guardam a origem
 * para distinguir homônimos na completude automática.
 */
class Band(
    var name: String,
    val albums: MutableList<Album> = CopyOnWriteArrayList(),
    var trophyAt: String? = null,
    var image: String? = null,
    var itunesId: Long = 0,
    var mbid: String = ""
) {
    /** Álbuns que contam: estúdio + EPs oficiais. Especiais já registrados (ex.:
     *  Metallica/Jethro Tull adicionados antes do filtro reforçado)
     *  continuam no registro, com marcações intactas, mas FORA do
     *  denominador da porcentagem e da Platina — nada é apagado. */
    val studioAlbums: List<Album> get() = albums.filter { it.isStudio }
    val specialAlbums: List<Album> get() = albums.filter { !it.isStudio }
    val totalTracks: Int get() = studioAlbums.sumOf { it.tracks.size }
    val heardTracks: Int get() = studioAlbums.sumOf { it.heardCount }
    // Platina exige TODOS os álbuns DE ESTÚDIO com faixas: álbum de
    // estúdio vazio (importação falhou) não pode ser ignorado na conta;
    // especial vazio/incompleto não bloqueia nem pesa.
    val complete: Boolean
        get() = studioAlbums.isNotEmpty() &&
            studioAlbums.all { it.tracks.isNotEmpty() } &&
            totalTracks > 0 && heardTracks == totalTracks
    val earned: Boolean get() = complete && trophyAt != null
    /** Platina já ganha (data guardada): conquista NÃO some se EPs
     *  oficiais novos entrarem no denominador — volta a ficar completa
     *  ao ouvir os EPs, com a data original preservada. */
    val hasPlatina: Boolean get() = trophyAt != null
    val pct: Int get() = pctOf(heardTracks, totalTracks)
    val goldCount: Int get() = albums.count { it.hasGold }
    /** Foto da banda ou, faltando ela, a primeira capa disponível.
     *  Nunca deixa avatar/Platina com o centro genérico havendo arte. */
    val displayImage: String?
        get() = image ?: studioAlbums.firstOrNull { !it.cover.isNullOrEmpty() }?.cover
            ?: albums.firstOrNull { !it.cover.isNullOrEmpty() }?.cover
}

/** Capa do álbum ou, faltando ela, a foto/capa da banda (só exibição;
 *  a capa continua contando como faltante para a busca automática). */
fun Album.displayCover(band: Band): String? = cover ?: band.displayImage

/** Artista fora do registro com 5+ músicas distintas na fonte (Descobertas). */
class Detected(
    var name: String,
    var count: Int = 0,
    var recentTs: Long = 0,
    val trackTitles: MutableList<String> = CopyOnWriteArrayList()
)

/** Uma escuta vinda da fonte de sincronização (ListenBrainz ou Libre.fm). */
data class Listen(val artist: String, val track: String, val album: String, val ts: Long, val durationMs: Long = 0)

/** Percentual arredondado para BAIXO: 100% só quando está completo mesmo. */
fun pctOf(heard: Int, total: Int): Int =
    if (total == 0) 0 else (heard.toLong() * 100 / total).toInt().coerceIn(0, 100)

fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

fun isoToBr(iso: String?): String {
    if (iso.isNullOrEmpty()) return ""
    val p = iso.split("-")
    return if (p.size == 3) "${p[2]}/${p[1]}/${p[0]}" else iso
}

/**
 * Chave normalizada p/ comparar nomes (sem acento/caixa/pontuação).
 * Mantém letras de qualquer alfabeto (japonês, coreano, cirílico...):
 * apagar tudo que não é a-z fazia esses nomes virarem chave vazia e colidirem.
 */
private val RE_MARKS = Regex("\\p{Mn}+")
private val RE_NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")
private val RE_FEAT_PAREN = Regex("""(?i)[\(\[]\s*(feat\.?|featuring|com)\s+[^\)\]]*[\)\]]""")
private val RE_FEAT_SUFFIX = Regex("""(?i)\s+(feat\.?|featuring)\s+.*$""")
private val RE_REMASTER_PAREN = Regex("""(?i)[\(\[][^\]\)]*(remaster|remastered)[^\]\)]*[\)\]]""")
private val RE_REMASTER_SUFFIX = Regex("""(?i)\s*[-–—]\s*remaster(ed)?( \d{4})?\s*$""")
private val RE_EP_TITLE = Regex("""(?i)(^|[\s\-–—\(\[])e\.?p\.?([\s\-–—\)\]]|$)""")
private val RE_SINGLE_PAREN = Regex("""(?i)[\(\[]\s*single\s*[\)\]]\s*$""")
private val RE_SINGLE_SUFFIX = Regex("""(?i)\s[-–—]\s*single\s*$""")

fun normKey(s: String): String {
    // dobra letras que o NFD não decompõe (ØMNI casa com OMNI)
    val folded = s.lowercase(Locale.ROOT)
        .replace("ø", "o").replace("æ", "ae").replace("ß", "ss")
        .replace("đ", "d").replace("ł", "l").replace("œ", "oe")
    val n = Normalizer.normalize(folded, Normalizer.Form.NFD)
        .replace(RE_MARKS, "")
    return n.replace(RE_NON_ALNUM, " ").trim()
}

/**
 * Nome de arquivo seguro e sem colisão: "A/B" e "A B" geram arquivos
 * diferentes graças ao sufixo com hash do nome original exato.
 */
fun slug(s: String): String {
    val base = normKey(s).replace(" ", "_").take(48).ifEmpty { "item" }
    val hash = (s.hashCode().toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0')
    return "${base}_$hash"
}

/**
 * Chave de faixa para casamento da sincronização: ignora "feat." e sufixos
 * de remaster, mas MANTÉM versão ao vivo/acústica/parte — "(Live)" não casa
 * com a versão de estúdio.
 */
fun trackKey(title: String): String {
    var t = title.trim()
    t = t.replace(RE_FEAT_PAREN, " ")
    t = t.replace(RE_FEAT_SUFFIX, "")
    t = t.replace(Regex("""(?i)[\(\[][^\)\]]*(remaster|remastered)[^\)\]]*[\)\]]"""), " ")
    t = t.replace(RE_REMASTER_SUFFIX, "")
    return normKey(t)
}

/** Tira sufixos de edição/remaster/remix do título do álbum.
 *  Edição não é álbum novo: "Aqualung (2011 Remaster)",
 *  "Thick as a Brick (2012 Steven Wilson Remix)" e
 *  "X - Deluxe Version" são o mesmo álbum de estúdio. */
fun cleanAlbumTitle(s: String): String {
    var t = s.trim()
    val suffix = Regex(
        """(?i)[\s\-–—]*[\(\[][^\]\)]*(remaster|deluxe|expanded|anniversary|special edition|bonus|remix|mix|version|edition|mono|stereo|hi-res|high resolution|extended performance|complete return trip|return trip)[^\]\)]*[\)\]]\s*$"""
    )
    while (true) {
        val nt = t.replace(suffix, "").trim()
        if (nt == t) break
        t = nt
    }
    t = t.replace(
        Regex("""(?i)\s*[-–—]\s*(\d{4}\s+)?(remaster(ed)?( \d{4})?|deluxe( edition| version)?|expanded edition|special edition|anniversary edition|(steven wilson )?remix|\d{4} remix)\s*$"""),
        ""
    ).trim()
    // reedição/regravação do mesmo álbum não é álbum novo
    t = t.replace(
        Regex("""(?i)\s*[:\-–—]\s*(complete )?return trip\s*$"""), ""
    ).trim()
    t = t.replace(
        Regex("""(?i)\s*[\(\[]an extended performance[\)\]]\s*$"""), ""
    ).trim()
    t = t.replace(
        Regex("""(?i)\s*[:\-–—]\s*resurrected\s*$"""), ""
    ).trim()
    return t
}

/**
 * Identidade de um álbum p/ deduplicar edições (título limpo
 * normalizado, sem espaços: "WarChild" = "War Child").
 */
fun albumIdentityKey(title: String): String =
    normKey(cleanAlbumTitle(title)).replace(" ", "")

/**
 * Títulos fora da discografia que conta (usuário, 2026-12-24, regra
 * corrigida): álbuns de ESTÚDIO + EPs OFICIAIS entram todos e contam
 * p/ 100%/Platina; só ficam fora ao vivo, acústico, coletânea e
 * especiais (inclusive EP ao vivo/acústico/coletânea). Single fora.
 * "Live Through This" é estúdio — "live" só conta em padrão de gravação
 * ao vivo ("Live at/in/from...", "... Live", "(Live)").
 */

/** O título se anuncia como EP? ("X - EP", "X (EP)", "X E.P.") */
fun isEpTitle(title: String): Boolean =
    RE_EP_TITLE.containsMatchIn(title.trim())

/**
 * Classificação pelo TIPO OFICIAL do lançamento (usuário, 2026-12-25:
 * não confiar só no nome). [primaryType]: album/ep/single/broadcast/
 * other (MusicBrainz) ou record_type do Deezer (album/ep/single/
 * compilation/live...). [secondaryTypes]: live, compilation, remix,
 * bootleg, dj-mix, mixtape/street, demo, interview, soundtrack etc.
 * Só álbum de estúdio e EP oficial, sem tipo secundário, entram e
 * contam. Sem metadado, a heurística de nome é só o reforço.
 */
fun isEligibleRelease(
    title: String, primaryType: String, secondaryTypes: String
): Boolean {
    val primary = primaryType.trim().lowercase(Locale.ROOT)
    val secondary = secondaryTypes.lowercase(Locale.ROOT)
        .split(",", ";", "|").map { it.trim() }.filter { it.isNotEmpty() }
    val badSecondary = setOf(
        "live", "compilation", "remix", "bootleg", "dj-mix", "dj mix",
        "mixtape/street", "mixtape", "demo", "interview", "audiobook",
        "spokenword", "spoken word", "soundtrack", "karaoke", "tribute"
    )
    if (secondary.any { it in badSecondary }) return false
    // especial forte pelo nome reforça o metadado: box set, álbum de
    // natal e sessão de rádio não são discografia de estúdio/EP
    if (isStrongSpecialTitle(title)) return false
    return when (primary) {
        // metadado oficial manda: estúdio/EP entra mesmo com nome
        // estranho ("Concert for Group and Orchestra" é estúdio)
        "album", "ep" -> true
        "single", "broadcast", "other", "compilation", "live",
        "remix", "bootleg", "demo", "soundtrack" -> false
        // sem tipo oficial: nome como reforço (registros antigos)
        else -> !isNonStudio(title)
    }
}

/** Especial evidente no título (box set, natal, sessão de rádio...). */
fun isStrongSpecialTitle(title: String): Boolean {
    val t = normKey(cleanAlbumTitle(title))
    val phrases = listOf(
        "box set", "album set", "the studio albums", "complete album collection",
        "christmas album", "holiday album", "john peel", "peel session",
        "top gear session", "bbc recordings", "bbc session", "radio session",
        "string quartets", "orchestral versions", "blacklist",
        "tribute album", "a tribute to"
    )
    return phrases.any { t == it || t.contains(it) }
}

fun isNonStudio(title: String): Boolean {
    val raw = title.lowercase(Locale.ROOT)
    val t = normKey(cleanAlbumTitle(title))
    // estúdios cujo título contém palavra de ao vivo/coletânea
    val studioExceptions = setOf(
        "live through this", "live and let die", "alive", "live wires",
        "concert for group and orchestra"
    )
    if (t in studioExceptions) return false
    if (raw.contains("ao vivo") || raw.contains("acústico") || raw.contains("acustico"))
        return true
    // "(Live Version)"/"(Acoustic Version)": o sufixo some na limpeza
    // do título, então barra no título bruto
    if (Regex("""(?i)[\(\[\-–—]\s*(live|acoustic|unplugged)\b""").containsMatchIn(raw) &&
        t !in studioExceptions) return true
    // especiais conhecidos que o título não denuncia
    val specials = listOf(
        // Metallica
        "s m", "s m2", "garage inc", "live shit binge purge",
        "through the never", "helping hands", "some kind of monster",
        "six feet down under", "francais pour une nuit",
        "orgullo pasion y gloria",
        // Jethro Tull: coletâneas/ao vivo que inflavam p/ 52 álbuns
        "living in the past", "bursting out", "a little light music",
        "nothing is easy", "thick as a brick 2", "original masters",
        "m u the best of jethro tull", "repeat the best of jethro tull",
        "20 years of jethro tull", "nightcap", "through the years",
        "a bestiary of jethro tull", "the best of jethro tull",
        "jethro tull a collection", "aqualung live",
        "thick as a brick live in iceland", "live at montreux",
        "ian anderson plays the orchestral jethro tull",
        // Yes: ao vivo/coletâneas que inflavam p/ 37 álbuns
        "yessongs", "yesshows", "9012live", "keys to ascension",
        "keys to ascension 2", "house of yes", "symphonic live",
        "in the present live from lyon", "yes 50 live",
        "progeny seven shows from seventy two",
        "topographic drama live across america",
        "the royal affair tour", "like it is yes at the bristol hippodrome",
        "like it is yes at the mesa arts center", "yesstories",
        "the word is live", "live at montreux 2003", "classic yes",
        "the ultimate yes", "ultimate yes", "yesyears", "in a word yes",
        // genéricos de coletânea
        "original masters", "through the years", "nightcap"
    )
    if (specials.any { t == it || t.startsWith("$it ") }) return true
    val words = t.split(" ").filter { it.isNotEmpty() }.toSet()
    // "live"/"acoustic"/"unplugged" como palavra = gravação ao vivo,
    // em qualquer posição ("Aqualung Live", "Live in Iceland"...)
    if ("live" in words || "acoustic" in words || "unplugged" in words) return true
    val phrases = listOf(
        "in concert", "concert", "greatest hits", "best of", "the very best",
        "very best", "collection", "collected", "coletanea", "compilation",
        "anthology", "essentials", "essential", "sessions", "bbc sessions",
        "radio broadcast", "fm broadcast", "broadcast", "demos",
        "rarities", "b sides", "remixes", "remixed", "remix album",
        "karaoke", "tribute", "soundtrack", "trilha sonora",
        "especial", "box set", "tour edition", "anniversary tour",
        "covers", "cover album", "songbook", "hits", "singles",
        "early years", "complete recordings", "archive", "vault",
        "bootleg", "official bootleg", "fan club", "promo", "sampler",
        "interview", "spoken word", "audiobook", "podcast", "symphony",
        "orchestra", "orchestral", "christmas album", "holiday album",
        "instrumental versions", "unreleased", "outtakes", "alternate takes",
        "original masters", "classics", "millennium collection",
        "platinum collection", "gold collection", "chronicles",
        "retrospective", "masterpieces", "ultimate collection",
        "complete collection", "the collection", "a collection",
        "years of", "the years", "in the present", "seven shows",
        "shows from", "tour live", "live tour"
    )
    if (phrases.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") || t.contains(" $it ") })
        return true
    // EP oficial ENTRA (todos); single não. EP ao vivo/acústico/
    // coletânea já caiu nas regras acima.
    if (RE_SINGLE_PAREN.containsMatchIn(title)) return true
    if (RE_SINGLE_SUFFIX.containsMatchIn(title)) return true
    return false
}

/**
 * Lógica pura do pager de abas (deslize do dedo entre Início/Bandas/
 * Conquistas/Perfil), separada da View para ser testável sem Android.
 */

/** Posição fracionária do pager: 0.0 = primeira aba, 1.5 = meio da troca. */
fun pagerPosition(scrollX: Int, pageWidth: Int): Float =
    if (pageWidth <= 0) 0f else scrollX.toFloat() / pageWidth

/**
 * Geometria EXATA do pager (regressão v2.1.2: páginas mais largas que a
 * tela, conteúdo cortado à direita e deslize parado entre duas abas).
 * Cada página tem exatamente a largura do viewport; a faixa tem
 * pageCount × viewport; o deslocamento máximo é (pageCount-1) × viewport
 * e todo encaixe cai num múltiplo exato da largura da página.
 */
object PagerLayout {
    /** Largura de cada página = largura do viewport menos o padding. */
    fun pageWidthPx(viewportWidthPx: Int, horizontalPaddingPx: Int = 0): Int =
        maxOf(0, viewportWidthPx - horizontalPaddingPx)

    /** Largura total da faixa horizontal com todas as páginas. */
    fun stripWidthPx(pageWidthPx: Int, pageCount: Int): Int =
        maxOf(0, pageWidthPx) * maxOf(0, pageCount)

    /** Deslocamento máximo: última aba encaixada, sem passar dela. */
    fun maxScrollPx(pageWidthPx: Int, pageCount: Int): Int =
        maxOf(0, pageWidthPx) * maxOf(0, pageCount - 1)

    /** Deslocamento de encaixe de uma aba: múltiplo exato da página. */
    fun snapOffsetPx(page: Int, pageWidthPx: Int, pageCount: Int): Int =
        page.coerceIn(0, maxOf(0, pageCount - 1)) * maxOf(0, pageWidthPx)

    /** Aba do indicador do menu para um deslocamento qualquer. */
    fun indicatorPage(scrollX: Int, pageWidthPx: Int, pageCount: Int): Int {
        if (pageCount <= 0 || pageWidthPx <= 0) return 0
        return kotlin.math.round(pagerPosition(scrollX, pageWidthPx)).toInt()
            .coerceIn(0, pageCount - 1)
    }

    /** O deslocamento está encaixado numa aba inteira? */
    fun isSnapped(scrollX: Int, pageWidthPx: Int): Boolean =
        pageWidthPx > 0 && scrollX >= 0 && scrollX % pageWidthPx == 0

    /**
     * Pager recém-criado (voltar de álbum/item p/ as abas, refresh,
     * rotação) nasce sem largura: o encaixe na aba atual fica PENDENTE
     * até medir/layout. Sem isso ele fica em scrollX=0 mostrando o
     * Início com o menu marcando outra aba (bug usuário 2026-12-24:
     * Conquistas no menu, Início no conteúdo) e o deslize seguinte
     * atravessa as abas do meio, parecendo telas sobrepostas.
     * Devolve o deslocamento a aplicar quando já há largura, ou null
     * se ainda não dá / usuário está arrastando.
     */
    fun pendingSnapOffset(
        pending: Boolean, currentPage: Int, pageWidthPx: Int,
        pageCount: Int, dragging: Boolean
    ): Int? = if (pending && !dragging && pageWidthPx > 0 && pageCount > 0)
        snapOffsetPx(currentPage, pageWidthPx, pageCount) else null

    /**
     * Toque no menu para aba distante vai DIRETO, sem deslizar pelas
     * intermediárias (usuário, 2026-12-25: Início→Perfil passava por
     * Bandas e Conquistas, com travamento e telas sobrepostas).
     * Animação só entre abas vizinhas; deslize do dedo é outro caminho.
     */
    fun menuJumpIsDirect(fromPage: Int, toPage: Int): Boolean =
        kotlin.math.abs(toPage - fromPage) > 1

    fun shouldAnimateMenuJump(fromPage: Int, toPage: Int, animate: Boolean): Boolean =
        animate && !menuJumpIsDirect(fromPage, toPage)

    /** Conteúdo e menu sincronizados? (aba visível = aba do menu) */
    fun menuInSync(scrollX: Int, pageWidthPx: Int, pageCount: Int, menuPage: Int): Boolean =
        isSnapped(scrollX, pageWidthPx) &&
            indicatorPage(scrollX, pageWidthPx, pageCount) ==
                menuPage.coerceIn(0, maxOf(0, pageCount - 1))
}

/**
 * O gesto é um deslize horizontal (troca de aba) e não rolagem vertical?
 * Exige passar do limiar de toque e dominar o eixo vertical — assim rolar
 * a página para cima/baixo (e tocar na prateleira) nunca troca de aba.
 */
fun pagerIsHorizontalDrag(dx: Float, dy: Float, touchSlop: Float): Boolean =
    kotlin.math.abs(dx) > touchSlop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f

/**
 * Aba de destino ao soltar o dedo: arremesso rápido avança/volta uma aba
 * na direção do gesto; deslize lento encaixa na aba mais próxima. Um gesto
 * troca no máximo uma aba a partir de onde começou.
 * [velocityX] é a velocidade do dedo (negativa = deslizou para a esquerda).
 */
fun pagerTargetPage(
    startPage: Int, scrollX: Int, pageWidth: Int,
    velocityX: Float, minFlingVelocity: Float, pageCount: Int
): Int {
    if (pageCount <= 0) return 0
    val pos = pagerPosition(scrollX, pageWidth)
    val target = when {
        velocityX <= -minFlingVelocity -> kotlin.math.floor(pos).toInt() + 1
        velocityX >= minFlingVelocity -> kotlin.math.ceil(pos).toInt() - 1
        else -> kotlin.math.round(pos).toInt()
    }
    return target.coerceIn(maxOf(0, startPage - 1), minOf(pageCount - 1, startPage + 1))
}

/** Quantas capas/foto faltam nesta banda (arquivo ausente conta). */
fun Band.missingCoverCount(exists: (String?) -> Boolean): Int =
    (if (exists(image)) 0 else 1) + albums.count { !exists(it.cover) }

/**
 * Feedback da busca de capas (botão Atualizar capas / pós-importação):
 * nunca silêncio — ou atualizou, ou não faltava nada, ou oferece tentar
 * de novo. Devolve o código da ação que a tela deve mostrar.
 */
fun coverFeedbackAction(changed: Int, missingAfter: Int, failed: Boolean): String = when {
    missingAfter > 0 && changed == 0 -> "retry-toast"
    changed > 0 && missingAfter == 0 -> "updated-all"
    changed > 0 -> "updated-partial"
    failed -> "retry-toast"
    else -> "none-missing"
}

/**
 * Estrutura da tela principal (alturas em dp, testáveis sem Android).
 * Regressão v2.1.1: indicador do menu com MATCH_PARENT dentro de
 * contêineres sem altura fixa esticou o menu inferior pela tela inteira
 * e empurrou o conteúdo para fora. Toda altura aqui é LIMITADA e a
 * tela principal usa exatamente estes valores — menu sempre embaixo,
 * conteúdo sempre visível entre cabeçalho e menu.
 */
object MainLayout {
    const val HEADER_DP = 80          // logo 52 + título/subtítulo, respiro
    const val MENU_BAR_DP = 72        // barra flutuante (ícone+nome)
    const val MENU_OUTER_DP = 92      // 6 topo + barra 72 + 14 baixo
    const val MENU_INDICATOR_DP = 56  // pílula: barra menos padding 8+8
    const val GEAR_TOUCH_DP = 48      // alvo de toque continua 48dp
    const val GEAR_DRAW_DP = 21       // discreto, mas visível (usuário: 14 ficou pequeno demais)
    const val MENU_ITEMS = 4

    /** Altura que sobra para o conteúdo (pager) numa tela de [screenDp]. */
    fun contentHeightDp(screenDp: Int): Int =
        maxOf(0, screenDp - HEADER_DP - MENU_OUTER_DP)

    /** Menu cabe sem comer a tela: ocupa no máximo 1/5 da altura. */
    fun menuFitsScreen(screenDp: Int): Boolean =
        screenDp > 0 && MENU_OUTER_DP * 5 <= screenDp && contentHeightDp(screenDp) > screenDp / 2
}

/** Nome de arquivo de compartilhamento seguro (sem separador nem ".."). */
fun shareFileNameValid(name: String): Boolean =
    name.isNotEmpty() && name.length <= 128 &&
        !name.contains('/') && !name.contains('\\') && !name.contains("..") &&
        name.none { it.code < 32 }


/**
 * Acabamento visual igual ao Muse/referências (v2.2.0): valores puros e
 * testáveis do design — cards bem arredondados, dourado vivo, menu
 * flutuante, engrenagem discreta e logo em destaque no cabeçalho.
 */
object VisualDesign {
    const val CARD_RADIUS_DP = 20
    const val BUTTON_RADIUS_DP = 16
    const val MENU_RADIUS_DP = 28
    const val LOGO_HEADER_DP = 52
    const val LOGO_HEADER_WIDTH_DP = 86 // vinil + rastros de luz (arte larga)
    const val RING_DP = 112
    const val MEDAL_HOME_DP = 116
    /** Card de Platina em Conquistas: compacto, em linha (v2.4.0). */
    const val MEDAL_TROPHIES_WIDTH_DP = 148
    const val MEDAL_TROPHIES_HEIGHT_DP = 152
    const val TITLE_SP = 24
    const val SECTION_SP = 19
    /**
     * Platina (usuário, 2026-12-25, rascunho aprovado): disco prateado
     * brilhante, centro LIMPO só com o furo pequeno do vinil e a capa
     * QUADRADA, nítida, com borda dourada, sobreposta na lateral
     * inferior direita do disco. Nada de capa no miolinho.
     * O Disco de Ouro fica como estava (centro de 36%), só mais nítido.
     */
    const val GOLD_CENTER_ART_FRACTION = 0.36f   // Ouro: como estava
    /** Furo central do vinil (pequeno, no centro limpo da Platina). */
    const val TROPHY_HOLE_FRACTION = 0.045f
    /** Lado da capa lateral da Platina, em fração do RAIO do disco. */
    const val PLATINA_COVER_SIDE_R = 0.88f
    /** Canto superior esquerdo da capa lateral, em fração do raio. */
    const val PLATINA_COVER_LEFT_R = 0.30f
    const val PLATINA_COVER_TOP_R = 0.16f
    /** Engrenagem discreta: desenho bem menor que o alvo de toque. */
    fun gearIsDiscreet(): Boolean =
        MainLayout.GEAR_DRAW_DP in 20..22 && MainLayout.GEAR_TOUCH_DP == 48 &&
            MainLayout.GEAR_DRAW_DP * 2 <= MainLayout.GEAR_TOUCH_DP
    /** Padding que centra o desenho da engrenagem no alvo de 48dp. */
    fun gearPaddingDp(): Int = (MainLayout.GEAR_TOUCH_DP - MainLayout.GEAR_DRAW_DP) / 2
}

/**
 * Geometria pura do troféu e da aba Conquistas (v2.4.0), testável sem
 * Android: a capa lateral da Platina nunca sai da view, o card de
 * Platina é compacto e os Discos de Ouro recentes cabem 3 por tela
 * sem o terceiro cortado, em qualquer largura.
 */
object TrophyLayout {
    /** Retângulo da capa lateral da Platina: [left, top, right, bottom]. */
    fun platinaCoverRect(cx: Float, cy: Float, r: Float): FloatArray {
        val side = r * VisualDesign.PLATINA_COVER_SIDE_R
        val left = cx + r * VisualDesign.PLATINA_COVER_LEFT_R
        val top = cy + r * VisualDesign.PLATINA_COVER_TOP_R
        return floatArrayOf(left, top, left + side, top + side)
    }

    /** Largura total da composição Platina (disco + capa) em raios. */
    fun platinaWidthR(): Float =
        1f + VisualDesign.PLATINA_COVER_LEFT_R + VisualDesign.PLATINA_COVER_SIDE_R

    /**
     * Raio e centro do disco p/ caber numa view [widthPx]x[heightPx]:
     * devolve [cx, cy, r]. Com nome embaixo, reserva a faixa do nome;
     * a capa lateral (que passa da borda direita do disco) fica dentro.
     */
    fun platinaFit(widthPx: Float, heightPx: Float, showName: Boolean): FloatArray {
        val r = minOf(
            widthPx / (platinaWidthR() + 0.08f),
            heightPx / if (showName) 2.62f else 2.14f
        )
        // centra disco+capa: sobra maior à direita por causa da capa
        val cx = widthPx / 2f - r * (platinaWidthR() - 2f) / 2f
        val cy = r + heightPx * 0.02f
        return floatArrayOf(cx, cy, r)
    }

    /** A composição inteira (disco, capa e nome) cabe na view? */
    fun platinaFits(widthPx: Float, heightPx: Float, showName: Boolean): Boolean {
        val (cx, cy, r) = platinaFit(widthPx, heightPx, showName)
        val cover = platinaCoverRect(cx, cy, r)
        val nameBaseline = cy + r * 1.42f
        return cx - r >= 0f && cover[2] <= widthPx &&
            cy - r >= 0f && cover[3] <= heightPx &&
            (!showName || nameBaseline <= heightPx)
    }

    /**
     * Largura de cada célula de "Discos de Ouro recentes": exatamente
     * 3 células cabem na largura útil (tela menos padding da página),
     * então o terceiro card nunca fica cortado; o resto rola.
     */
    fun recentGoldCellDp(screenWidthDp: Int): Int {
        val usable = screenWidthDp - 32 // padding da página (16+16)
        val cell = (usable - 20) / 3     // 2 espaços de 10dp entre 3
        return cell.coerceIn(80, 140)
    }

    /** Ícone do Ouro dentro da célula (padding 10dp de cada lado). */
    fun recentGoldIconDp(screenWidthDp: Int): Int =
        (recentGoldCellDp(screenWidthDp) - 20).coerceAtLeast(64)

    /** Altura do card de Platina em Conquistas (linha compacta). */
    fun platinaCardHeightDp(): Int = VisualDesign.MEDAL_TROPHIES_HEIGHT_DP + 28

    /** Card compacto: bem menos que meia tela comum (640dp). */
    fun platinaCardIsCompact(screenHeightDp: Int): Boolean =
        platinaCardHeightDp() * 3 <= screenHeightDp
}

/**
 * Subgênero específico a partir das tags das fontes (MusicBrainz etc.),
 * em pt-BR: "progressive rock" -> "Rock progressivo", "psychedelic rock"
 * -> "Rock psicodélico", "heavy metal" -> "Metal" etc. Sem tag específica,
 * devolve o gênero amplo como veio — nunca inventa subgênero.
 */
/**
 * Botão voltar do Android (bug 2026-12-24: fechava o app em vez de
 * voltar): navega dentro do app e só fecha na tela inicial (Início,
 * sem celebração e sem pilha). Puro e testável.
 */
object BackNav {
    enum class Action { CLOSE_APP, CLOSE_CELEBRATION, POP_STACK, GO_HOME_TAB }
    fun decide(
        screen: Int, mainTab: Int, stackEmpty: Boolean, celebrating: Boolean
    ): Action = when {
        celebrating -> Action.CLOSE_CELEBRATION
        screen != 0 -> if (stackEmpty) Action.GO_HOME_TAB else Action.POP_STACK
        mainTab != 0 -> Action.GO_HOME_TAB
        !stackEmpty -> Action.POP_STACK
        else -> Action.CLOSE_APP
    }
}

object Subgenre {
    private val specific = listOf(
        "progressive metal" to "Metal progressivo",
        "progressive rock" to "Rock progressivo",
        "psychedelic rock" to "Rock psicodélico",
        "psychedelic" to "Rock psicodélico",
        "death metal" to "Death metal",
        "black metal" to "Black metal",
        "thrash metal" to "Thrash metal",
        "power metal" to "Power metal",
        "doom metal" to "Doom metal",
        "symphonic metal" to "Metal sinfônico",
        "folk metal" to "Folk metal",
        "nu metal" to "Nu metal",
        "metalcore" to "Metalcore",
        "deathcore" to "Deathcore",
        "heavy metal" to "Metal",
        "hard rock" to "Hard rock",
        "punk rock" to "Punk rock",
        "post punk" to "Pós-punk",
        "alternative rock" to "Rock alternativo",
        "indie rock" to "Rock indie",
        "classic rock" to "Rock clássico",
        "blues rock" to "Blues rock",
        "folk rock" to "Folk rock",
        "jazz fusion" to "Jazz fusion",
        "bossa nova" to "Bossa nova",
        "mpb" to "MPB",
        "samba" to "Samba",
        "sertanejo" to "Sertanejo",
        "forro" to "Forró",
        "electronic" to "Eletrônica",
        "hip hop" to "Hip hop",
        "metal" to "Metal",
        "jazz" to "Jazz",
        "blues" to "Blues",
        "folk" to "Folk",
        "punk" to "Punk",
        "rock" to "Rock"
    )

    /** A tag é específica (mais que o gênero amplo)? */
    fun isSpecific(label: String): Boolean =
        label.isNotEmpty() && label !in listOf("Rock", "Metal", "Jazz", "Blues", "Folk", "Punk")

    fun pick(tags: List<String>, broad: String?): String? {
        val keys = tags.map { normKey(it) }
        // tag específica vence, na ordem de especificidade da tabela
        for ((tag, label) in specific) {
            if (isSpecific(label) && keys.any { it == tag || it.contains(tag) }) return label
        }
        for ((tag, label) in specific) {
            if (keys.any { it == tag }) return label
        }
        val b = broad?.trim().orEmpty()
        if (b.isEmpty()) return null
        val bk = normKey(b)
        return specific.firstOrNull { it.first == bk }?.second ?: b
    }
}


/**
 * Desempenho das capas (delay v2.2.4, usuário 2026-12-24): só busca o
 * que falta; tentativa que falhou fica registrada por [VALIDITY_MS] e
 * NÃO repete a cada abertura (botão manual força). Capas presentes =
 * zero rede. Puro e testável.
 */
object CoverPerf {
    const val VALIDITY_MS = 24L * 60 * 60 * 1000
    const val MAX_PARALLEL_BANDS = 3
    const val MAX_MUSICBRAINZ_PER_RUN = 5
    fun attemptKey(band: String, album: String?): String =
        "${normKey(band)}|${if (album == null) "@foto" else normKey(album)}"
    fun shouldTry(lastAttemptTs: Long, now: Long, force: Boolean): Boolean =
        force || lastAttemptTs <= 0 || now - lastAttemptTs >= VALIDITY_MS
    /** Quantas buscas de rede uma banda precisa: 0 se nada falta. */
    fun networkNeeded(missing: Int, eligible: Int): Int =
        if (missing <= 0) 0 else eligible.coerceIn(0, missing)
}
