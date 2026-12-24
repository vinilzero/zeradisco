package br.com.primecell.registrodealbuns

import android.content.Context
import org.json.JSONObject

/**
 * Busca e importação de artistas: iTunes + Deezer + MusicBrainz.
 * Ao adicionar, traz logo a discografia de estúdio completa, faixas e capas.
 * Homônimos aparecem separados (com gênero) para o usuário escolher.
 */
object Import {

    class ArtistHit(
        var name: String,
        var detail: String = "",       // gênero / país
        var itunesId: Long = 0,
        var mbid: String = "",
        var imageUrl: String = ""
    )

    // ---------- busca ----------

    fun searchArtists(query: String): List<ArtistHit> {
        val hits = LinkedHashMap<String, ArtistHit>()
        fun add(h: ArtistHit) {
            val key = when {
                h.itunesId > 0 -> "it:${h.itunesId}"
                h.mbid.isNotEmpty() -> "mb:${h.mbid}"
                else -> "nm:${normKey(h.name)}|${normKey(h.detail)}"
            }
            val prev = hits[key]
            if (prev == null) hits[key] = h
            else {
                if (prev.mbid.isEmpty()) prev.mbid = h.mbid
                if (prev.itunesId == 0L) prev.itunesId = h.itunesId
                if (prev.detail.isEmpty()) prev.detail = h.detail
                if (prev.imageUrl.isEmpty()) prev.imageUrl = h.imageUrl
            }
        }
        try { searchItunes(query).forEach(::add) } catch (e: Exception) { /* segue */ }
        try { searchDeezer(query).forEach(::add) } catch (e: Exception) { /* segue */ }
        try { searchMusicBrainz(query).forEach(::add) } catch (e: Exception) { /* segue */ }
        val qk = normKey(query)
        return hits.values.sortedWith(
            compareByDescending<ArtistHit> { normKey(it.name) == qk }
                .thenByDescending { normKey(it.name).startsWith(qk) }
                .thenBy { it.name.lowercase() }
        ).take(20)
    }

    fun searchItunes(query: String): List<ArtistHit> {
        val url = "https://itunes.apple.com/search?term=${Net.enc(query)}&entity=musicArtist&limit=15"
        val arr = JSONObject(Net.httpGet(url)).optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<ArtistHit>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val id = a.optLong("artistId", 0)
            val name = a.optString("artistName", "")
            if (id > 0 && name.isNotEmpty())
                out.add(ArtistHit(name, a.optString("primaryGenreName", ""), itunesId = id))
        }
        return out
    }

    private fun searchDeezer(query: String): List<ArtistHit> {
        val url = "https://api.deezer.com/search/artist?q=${Net.enc(query)}&limit=10"
        val arr = JSONObject(Net.httpGet(url)).optJSONArray("data") ?: return emptyList()
        val out = mutableListOf<ArtistHit>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val name = a.optString("name", "")
            if (name.isNotEmpty())
                out.add(ArtistHit(name, imageUrl = a.optString("picture_medium", "")))
        }
        return out
    }

    private fun searchMusicBrainz(query: String): List<ArtistHit> {
        val url = "https://musicbrainz.org/ws/2/artist/?query=${Net.enc("artist:\"$query\"")}&fmt=json&limit=10"
        val arr = JSONObject(Net.httpGet(url, true)).optJSONArray("artists") ?: return emptyList()
        val out = mutableListOf<ArtistHit>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val name = a.optString("name", "")
            if (name.isNotEmpty()) {
                val detail = listOf(a.optString("type", ""), a.optString("country", ""))
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                out.add(ArtistHit(name, detail, mbid = a.optString("id", "")))
            }
        }
        return out
    }

    fun genreOf(artist: String): String? =
        searchItunes(artist).firstOrNull { normKey(it.name) == normKey(artist) }?.detail
            ?.takeIf { it.isNotEmpty() }

    // ---------- importação da discografia ----------

    /**
     * Importa a discografia de estúdio completa do artista escolhido.
     * iTunes é a fonte principal (faixas+capas); MusicBrainz complementa
     * quando o iTunes traz pouco. [progress] recebe mensagens p/ a tela.
     */
    fun importBand(ctx: Context, hit: ArtistHit, progress: (String) -> Unit): Band {
        progress("Buscando discografia de ${hit.name}…")
        var band: Band? = null
        if (hit.itunesId > 0) {
            try { band = importFromItunes(ctx, hit.name, hit.itunesId, progress) }
            catch (e: Exception) { band = null }
        }
        if ((band == null || band.albums.size <= 1) && hit.mbid.isNotEmpty()) {
            try {
                val mb = importFromMusicBrainz(ctx, hit.name, hit.mbid, progress)
                if (band == null || mb.albums.size > band.albums.size) band = mb
            } catch (e: Exception) { /* mantém o que tiver */ }
        }
        if (band == null) {
            // sem id conhecido: procura homônimo exato no iTunes
            val exact = searchItunes(hit.name).filter { normKey(it.name) == normKey(hit.name) }
            if (exact.size == 1) band = importFromItunes(ctx, hit.name, exact[0].itunesId, progress)
        }
        val result = band ?: Band(hit.name)
        // imagem da banda
        if (result.image == null && hit.imageUrl.isNotEmpty()) {
            result.image = Net.downloadImage(ctx, hit.imageUrl, "band__${slug(result.name)}.jpg")
        }
        if (result.image == null) {
            try {
                val dz = searchDeezer(result.name)
                    .firstOrNull { normKey(it.name) == normKey(result.name) && it.imageUrl.isNotEmpty() }
                if (dz != null)
                    result.image = Net.downloadImage(ctx, dz.imageUrl, "band__${slug(result.name)}.jpg")
            } catch (e: Exception) { /* sem imagem */ }
        }
        result.albums.sortWith(compareBy({ it.year }, { it.title.lowercase() }))
        return result
    }

    private fun importFromItunes(
        ctx: Context, name: String, artistId: Long, progress: (String) -> Unit
    ): Band {
        val band = Band(name)
        val url = "https://itunes.apple.com/lookup?id=$artistId&entity=album&limit=200"
        val arr = JSONObject(Net.httpGet(url)).optJSONArray("results") ?: return band
        val seen = HashSet<String>()
        data class Alb(val id: Long, val title: String, val year: Int, val coverUrl: String, val trackCount: Int)
        val albs = mutableListOf<Alb>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            if (a.optString("wrapperType") != "collection") continue
            val rawTitle = a.optString("collectionName", "")
            val title = cleanAlbumTitle(rawTitle)
            if (title.isEmpty() || isNonStudio(title)) continue
            if (a.optInt("trackCount", 0) < 3) continue // single/EP curto fora
            val key = normKey(title)
            val year = a.optString("releaseDate", "").take(4).toIntOrNull() ?: 0
            val cover = a.optString("artworkUrl100", "").replace("100x100", "600x600")
            val prevIdx = albs.indexOfFirst { normKey(it.title) == key }
            if (prevIdx >= 0) {
                // reedição: fica a edição mais antiga (original)
                if (year in 1 until albs[prevIdx].year)
                    albs[prevIdx] = Alb(a.optLong("collectionId"), title, year, cover, a.optInt("trackCount"))
                continue
            }
            if (!seen.add(key)) continue
            albs.add(Alb(a.optLong("collectionId"), title, year, cover, a.optInt("trackCount")))
        }
        albs.sortWith(compareBy({ it.year }, { it.title.lowercase() }))
        for ((idx, alb) in albs.withIndex()) {
            progress("Álbum ${idx + 1} de ${albs.size}: ${alb.title}")
            val album = Album(alb.title, alb.year)
            try {
                val songsUrl = "https://itunes.apple.com/lookup?id=${alb.id}&entity=song&limit=200"
                val songs = JSONObject(Net.httpGet(songsUrl)).optJSONArray("results")
                val trackSeen = HashSet<String>()
                if (songs != null) {
                    val list = mutableListOf<Triple<Int, Int, String>>()
                    for (i in 0 until songs.length()) {
                        val s = songs.getJSONObject(i)
                        if (s.optString("wrapperType") != "track") continue
                        val t = s.optString("trackName", "")
                        if (t.isEmpty() || !trackSeen.add(normKey(t))) continue
                        list.add(Triple(s.optInt("discNumber", 1), s.optInt("trackNumber", 0), t))
                    }
                    list.sortWith(compareBy({ it.first }, { it.second }))
                    for ((_, _, t) in list) album.tracks.add(Track(t))
                }
            } catch (e: Exception) { /* álbum sem faixas por ora; autoComplete tenta depois */ }
            if (alb.coverUrl.isNotEmpty()) {
                album.cover = Net.downloadImage(
                    ctx, alb.coverUrl, "${slug(name)}__${slug(alb.title)}.jpg"
                )
            }
            band.albums.add(album)
        }
        return band
    }

    private fun importFromMusicBrainz(
        ctx: Context, name: String, mbid: String, progress: (String) -> Unit
    ): Band {
        val band = Band(name)
        val groups = mutableListOf<JSONObject>()
        var offset = 0
        while (true) {
            val url = "https://musicbrainz.org/ws/2/release-group/?artist=$mbid" +
                "&type=album&fmt=json&limit=100&offset=$offset"
            val root = JSONObject(Net.httpGet(url, true))
            val arr = root.optJSONArray("release-groups") ?: break
            for (i in 0 until arr.length()) groups.add(arr.getJSONObject(i))
            offset += arr.length()
            if (arr.length() < 100 || offset >= root.optInt("release-group-count", 0)) break
        }
        val seen = HashSet<String>()
        val studio = groups.filter { g ->
            val secondary = g.optJSONArray("secondary-types")
            val hasSecondary = secondary != null && secondary.length() > 0
            val title = cleanAlbumTitle(g.optString("title", ""))
            !hasSecondary && title.isNotEmpty() && !isNonStudio(title) && seen.add(normKey(title))
        }.sortedBy { it.optString("first-release-date", "9999") }
        for ((idx, g) in studio.withIndex()) {
            val title = cleanAlbumTitle(g.optString("title", ""))
            val year = g.optString("first-release-date", "").take(4).toIntOrNull() ?: 0
            progress("Álbum ${idx + 1} de ${studio.size}: $title")
            val album = Album(title, year)
            try {
                val relUrl = "https://musicbrainz.org/ws/2/release/?release-group=${g.optString("id")}&fmt=json&limit=25"
                val rels = JSONObject(Net.httpGet(relUrl, true)).optJSONArray("releases")
                var bestId = ""; var bestTracks = -1
                if (rels != null) for (i in 0 until rels.length()) {
                    val r = rels.getJSONObject(i)
                    val media = r.optJSONArray("media")
                    var count = 0
                    if (media != null) for (m in 0 until media.length())
                        count += media.getJSONObject(m).optInt("track-count", 0)
                    if (count > bestTracks) { bestTracks = count; bestId = r.optString("id") }
                }
                if (bestId.isNotEmpty()) {
                    val trUrl = "https://musicbrainz.org/ws/2/release/$bestId?inc=recordings&fmt=json"
                    val media = JSONObject(Net.httpGet(trUrl, true)).optJSONArray("media")
                    if (media != null) for (m in 0 until media.length()) {
                        val tracks = media.getJSONObject(m).optJSONArray("tracks") ?: continue
                        for (t in 0 until tracks.length()) {
                            val title2 = tracks.getJSONObject(t).optString("title", "")
                            if (title2.isNotEmpty()) album.tracks.add(Track(title2))
                        }
                    }
                }
            } catch (e: Exception) { /* segue sem faixas */ }
            album.cover = Net.downloadImage(
                ctx,
                "https://coverartarchive.org/release-group/${g.optString("id")}/front-500",
                "${slug(name)}__${slug(title)}.jpg"
            )
            band.albums.add(album)
        }
        return band
    }

    // ---------- completude automática ----------

    /**
     * Completa capas/faixas que faltam e discografia de banda vazia/parcial.
     * Banda completa só recebe lançamento mais novo que o álbum mais recente
     * (fontes misturam EP/ao vivo/coletânea e despejar tudo quebraria a Platina).
     * Item removido à mão não volta sozinho. Marcações nunca são apagadas.
     */
    fun autoComplete(ctx: Context, store: Store, force: Boolean): Int {
        var changed = 0
        for (band in store.bands) {
            val partial = band.albums.isEmpty() || band.albums.any { it.tracks.isEmpty() }
            val missingCover = band.albums.any { it.cover == null } || band.image == null
            if (!partial && !missingCover && !force) continue
            try {
                val hits = searchArtists(band.name)
                    .filter { normKey(it.name) == normKey(band.name) }
                if (hits.size != 1) continue // homônimo: não entra sozinho
                val fresh = importBand(ctx, hits[0]) {}
                if (band.image == null && fresh.image != null) { band.image = fresh.image; changed++ }
                val newestYear = band.albums.maxOfOrNull { it.year } ?: 0
                for (fa in fresh.albums) {
                    val existing = band.albums.firstOrNull { normKey(it.title) == normKey(fa.title) }
                    if (existing != null) {
                        if (existing.cover == null && fa.cover != null) { existing.cover = fa.cover; changed++ }
                        if (existing.year == 0 && fa.year > 0) existing.year = fa.year
                        if (existing.tracks.isEmpty() && fa.tracks.isNotEmpty()) {
                            existing.tracks.addAll(fa.tracks); changed++
                        }
                    } else {
                        val removedKey = "${normKey(band.name)}|${normKey(fa.title)}"
                        if (store.removedItems.contains(removedKey)) continue
                        if (partial || band.albums.isEmpty() || fa.year > newestYear) {
                            band.albums.add(fa); changed++
                        }
                    }
                }
                band.albums.sortWith(compareBy({ it.year }, { it.title.lowercase() }))
            } catch (e: Exception) { /* tenta de novo depois */ }
        }
        return changed
    }
}
