package br.com.primecell.registrodealbuns

import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Faixa de um álbum. [manualOff]: desmarcada à mão — a sincronização não remarca. */
class Track(var title: String, var heard: Boolean = false, var manualOff: Boolean = false)

/** Álbum. [trophyAt]: null = sem Disco de Ouro; "" = conquistado sem data; senão data ISO. */
class Album(
    var title: String,
    var year: Int = 0,
    val tracks: MutableList<Track> = mutableListOf(),
    var cover: String? = null,
    var trophyAt: String? = null
) {
    val heardCount: Int get() = tracks.count { it.heard }
    val complete: Boolean get() = tracks.isNotEmpty() && heardCount == tracks.size
    val earned: Boolean get() = complete && trophyAt != null
    val pct: Int get() = pctOf(heardCount, tracks.size)
}

/** Banda com sua discografia registrada. */
class Band(
    var name: String,
    val albums: MutableList<Album> = mutableListOf(),
    var trophyAt: String? = null,
    var image: String? = null
) {
    val totalTracks: Int get() = albums.sumOf { it.tracks.size }
    val heardTracks: Int get() = albums.sumOf { it.heardCount }
    val complete: Boolean get() = totalTracks > 0 && heardTracks == totalTracks
    val earned: Boolean get() = complete && trophyAt != null
    val pct: Int get() = pctOf(heardTracks, totalTracks)
    val goldCount: Int get() = albums.count { it.earned }
}

/** Artista fora do registro com 5+ músicas distintas na fonte (Descobertas). */
class Detected(
    var name: String,
    var count: Int = 0,
    var recentTs: Long = 0,
    val trackTitles: MutableList<String> = mutableListOf()
)

/** Uma escuta vinda da fonte de sincronização (ListenBrainz ou Libre.fm). */
data class Listen(val artist: String, val track: String, val album: String, val ts: Long, val durationMs: Long = 0)

fun pctOf(heard: Int, total: Int): Int = if (total == 0) 0 else Math.round(100f * heard / total)

fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

fun isoToBr(iso: String?): String {
    if (iso.isNullOrEmpty()) return ""
    val p = iso.split("-")
    return if (p.size == 3) "${p[2]}/${p[1]}/${p[0]}" else iso
}

/** Chave normalizada p/ comparar nomes (sem acento/caixa/pontuação). */
fun normKey(s: String): String {
    val n = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
    return n.replace(Regex("[^a-z0-9]+"), " ").trim()
}

fun slug(s: String): String = normKey(s).replace(" ", "_").ifEmpty { "item" }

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

/** Títulos que não são álbum de estúdio (ao vivo, coletânea, EP, single...). */
fun isNonStudio(title: String): Boolean {
    val t = normKey(title)
    val bad = listOf(
        "live", "ao vivo", "greatest hits", "best of", "collection", "coletanea",
        "compilation", "anthology", "essentials", "unplugged", "acoustic sessions",
        "demos", "rarities", "b sides", "remixes", "karaoke", "tribute"
    )
    return bad.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") || t.contains(" $it ") }
}
