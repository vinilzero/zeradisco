package br.com.primecell.registrodealbuns

import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Faixa de um álbum. [manualOff]: desmarcada à mão — a sincronização não remarca. */
class Track(var title: String, var heard: Boolean = false, var manualOff: Boolean = false)

/** Álbum. [trophyAt]: null = sem Disco de Ouro; "" = conquistado sem data; senão data ISO. */
class Album(
    var title: String,
    var year: Int = 0,
    val tracks: MutableList<Track> = CopyOnWriteArrayList(),
    var cover: String? = null,
    var trophyAt: String? = null
) {
    val heardCount: Int get() = tracks.count { it.heard }
    val complete: Boolean get() = tracks.isNotEmpty() && heardCount == tracks.size
    val earned: Boolean get() = complete && trophyAt != null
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
    val totalTracks: Int get() = albums.sumOf { it.tracks.size }
    val heardTracks: Int get() = albums.sumOf { it.heardCount }
    // Platina exige TODOS os álbuns com faixas: álbum vazio (importação
    // falhou) não pode ser ignorado na conta.
    val complete: Boolean
        get() = albums.isNotEmpty() && albums.all { it.tracks.isNotEmpty() } &&
            totalTracks > 0 && heardTracks == totalTracks
    val earned: Boolean get() = complete && trophyAt != null
    val pct: Int get() = pctOf(heardTracks, totalTracks)
    val goldCount: Int get() = albums.count { it.earned }
}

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
fun normKey(s: String): String {
    val n = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
    return n.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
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
    t = t.replace(Regex("""(?i)[\(\[]\s*(feat\.?|featuring|com)\s+[^\)\]]*[\)\]]"""), " ")
    t = t.replace(Regex("""(?i)\s+(feat\.?|featuring)\s+.*$"""), "")
    t = t.replace(Regex("""(?i)[\(\[][^\)\]]*(remaster|remastered)[^\)\]]*[\)\]]"""), " ")
    t = t.replace(Regex("""(?i)\s*[-–—]\s*remaster(ed)?( \d{4})?\s*$"""), "")
    return normKey(t)
}

/** Tira sufixos de edição/remaster do título do álbum. */
fun cleanAlbumTitle(s: String): String {
    var t = s.trim()
    val suffix = Regex(
        """(?i)[\s\-–—]*[\(\[][^\)\]]*(remaster|deluxe|expanded|anniversary|special edition|bonus)[^\)\]]*[\)\]]\s*$"""
    )
    while (true) {
        val nt = t.replace(suffix, "").trim()
        if (nt == t) break
        t = nt
    }
    return t.replace(Regex("""(?i)\s*[-–—]\s*(remaster(ed)?( \d{4})?|deluxe edition)\s*$"""), "").trim()
}

/**
 * Títulos que não são álbum de estúdio (ao vivo, coletânea, EP, single...).
 * "Live Through This" é estúdio — "live" só conta em padrão de gravação
 * ao vivo ("Live at/in/from...", "... Live", "(Live)").
 */
fun isNonStudio(title: String): Boolean {
    val raw = title.lowercase(Locale.ROOT)
    if (raw.contains("(live") || raw.contains("[live") || raw.contains("- live") ||
        raw.contains("ao vivo")
    ) return true
    val t = normKey(title)
    val phrases = listOf(
        "live at", "live in", "live from", "live on", "live sessions",
        "greatest hits", "best of", "the very best", "collection", "coletanea",
        "compilation", "anthology", "essentials", "unplugged", "acoustic sessions",
        "demos", "rarities", "b sides", "remixes", "karaoke", "tribute",
        "soundtrack", "trilha sonora"
    )
    if (phrases.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") || t.contains(" $it ") })
        return true
    if (t.endsWith(" live")) return true
    if (Regex("""(?i)[\(\[]\s*(ep|single)\s*[\)\]]\s*$""").containsMatchIn(title)) return true
    if (Regex("""(?i)\s[-–—]\s*(ep|single)\s*$""").containsMatchIn(title)) return true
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
    missingAfter > 0 && changed == 0 -> "retry-dialog"
    changed > 0 && missingAfter == 0 -> "updated-all"
    changed > 0 -> "updated-partial"
    failed -> "retry-dialog"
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
    const val GEAR_DRAW_DP = 16       // desenho discreto, como no Muse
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
    const val MEDAL_HOME_DP = 104
    const val MEDAL_TROPHIES_WIDTH_DP = 240
    const val TITLE_SP = 24
    const val SECTION_SP = 19
    /** Engrenagem discreta: desenho bem menor que o alvo de toque. */
    fun gearIsDiscreet(): Boolean =
        MainLayout.GEAR_DRAW_DP <= 16 && MainLayout.GEAR_TOUCH_DP == 48 &&
            MainLayout.GEAR_DRAW_DP * 3 <= MainLayout.GEAR_TOUCH_DP
    /** Padding que centra o desenho da engrenagem no alvo de 48dp. */
    fun gearPaddingDp(): Int = (MainLayout.GEAR_TOUCH_DP - MainLayout.GEAR_DRAW_DP) / 2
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
