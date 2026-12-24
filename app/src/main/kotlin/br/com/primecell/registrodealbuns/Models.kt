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

/** Nome de arquivo de compartilhamento seguro (sem separador nem ".."). */
fun shareFileNameValid(name: String): Boolean =
    name.isNotEmpty() && name.length <= 128 &&
        !name.contains('/') && !name.contains('\\') && !name.contains("..") &&
        name.none { it.code < 32 }
