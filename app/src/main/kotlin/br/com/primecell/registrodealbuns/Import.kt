package br.com.primecell.registrodealbuns

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Busca e importação de artistas: iTunes + Deezer + MusicBrainz.
 * Ao adicionar, traz logo a discografia de estúdio completa, faixas e capas.
 * O mesmo artista vindo de fontes diferentes é FUNDIDO num resultado só;
 * homônimos de verdade (ids diferentes na mesma fonte) aparecem separados.
 */
object Import {

    class ArtistHit(
        var name: String,
        var detail: String = "",       // gênero / país
        var itunesId: Long = 0,
        var mbid: String = "",
        var imageUrl: String = "",
        var deezerId: Long = 0
    )

    class Cancelled : Exception("cancelado")

    // ---------- busca ----------

    /**
     * Funde resultados das três fontes. Regra: resultado de outra fonte
     * entra num já existente de mesmo nome só quando há exatamente UM
     * candidato com esse nome (senão são homônimos e o usuário escolhe).
     * Se TODAS as fontes falharem, lança — busca sem rede não é "vazio".
     */
    fun mergeHits(groups: List<List<ArtistHit>>): List<ArtistHit> {
        val hits = mutableListOf<ArtistHit>()
        for ((groupIdx, group) in groups.withIndex()) {
            // fusão é ENTRE fontes: dentro da mesma fonte, mesmo nome são
            // homônimos de verdade e ficam separados
            val previous = hits.toList()
            for (h in group) {
                val sameId = previous.firstOrNull {
                    (h.itunesId > 0 && it.itunesId == h.itunesId) ||
                        (h.mbid.isNotEmpty() && it.mbid == h.mbid) ||
                        (h.deezerId > 0 && it.deezerId == h.deezerId)
                }
                val sameName = if (groupIdx == 0) emptyList()
                    else previous.filter { normKey(it.name) == normKey(h.name) }
                val target = sameId ?: sameName.singleOrNull()
                if (target == null) {
                    // resultado só com imagem (Deezer) e homônimos ambíguos:
                    // não vira um terceiro "repetido" na lista de escolha
                    if (sameName.size > 1 && h.itunesId == 0L && h.mbid.isEmpty()) continue
                    hits.add(h)
                } else {
                    if (target.itunesId == 0L) target.itunesId = h.itunesId
                    if (target.mbid.isEmpty()) target.mbid = h.mbid
                    if (target.deezerId == 0L) target.deezerId = h.deezerId
                    if (target.detail.isEmpty()) target.detail = h.detail
                    if (target.imageUrl.isEmpty()) target.imageUrl = h.imageUrl
                }
            }
        }
        return hits
    }

    fun searchArtists(query: String): List<ArtistHit> {
        val groups = mutableListOf<List<ArtistHit>>()
        var lastErr: Exception? = null
        for (source in listOf(
            { searchItunes(query) }, { searchDeezer(query) }, { searchMusicBrainz(query) }
        )) {
            try { groups.add(source()) } catch (e: Exception) { lastErr = e }
        }
        if (groups.isEmpty()) throw lastErr ?: Exception("sem conexão para buscar")
        val qk = normKey(query)
        return mergeHits(groups).sortedWith(
            compareByDescending<ArtistHit> { normKey(it.name) == qk }
                .thenByDescending { normKey(it.name).startsWith(qk) }
                .thenBy { it.name.lowercase() }
        ).take(20)
    }

    fun searchItunes(query: String, fast: Boolean = false): List<ArtistHit> {
        val url = "https://itunes.apple.com/search?term=${Net.enc(query)}&entity=musicArtist&limit=15"
        val arr = JSONObject(Net.httpGet(url, fast = fast)).optJSONArray("results") ?: return emptyList()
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

    private fun searchDeezer(query: String, fast: Boolean = false): List<ArtistHit> {
        val url = "https://api.deezer.com/search/artist?q=${Net.enc(query)}&limit=10"
        val arr = JSONObject(Net.httpGet(url, fast = fast)).optJSONArray("data") ?: return emptyList()
        val out = mutableListOf<ArtistHit>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val name = a.optString("name", "")
            if (name.isNotEmpty())
                out.add(
                    ArtistHit(
                        name, imageUrl = a.optString("picture_medium", ""),
                        deezerId = a.optLong("id", 0)
                    )
                )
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

    private val genreCache = ConcurrentHashMap<String, Pair<String, Long>>()

    /**
     * Subgênero específico do artista: tags do MusicBrainz (rock
     * progressivo, rock psicodélico, metal...) mapeadas p/ pt-BR.
     * Sem tag específica, cai no gênero amplo do iTunes, sem inventar.
     */
    fun genreOf(artist: String): String? {
        val key = normKey(artist)
        genreCache[key]?.let { (genre, at) ->
            if (System.currentTimeMillis() - at < 7L * 24 * 3600 * 1000)
                return genre.ifEmpty { null }
        }
        var tags: List<String> = emptyList()
        try {
            val url = "https://musicbrainz.org/ws/2/artist/?query=" +
                Net.enc("artist:\"$artist\"") + "&fmt=json&limit=5"
            val arr = JSONObject(Net.httpGet(url, true)).optJSONArray("artists")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val a = arr.getJSONObject(i)
                    if (normKey(a.optString("name", "")) != key) continue
                    val tagArr = a.optJSONArray("tags")
                    if (tagArr != null) {
                        tags = (0 until tagArr.length())
                            .map { tagArr.getJSONObject(it) }
                            .sortedByDescending { it.optInt("count", 0) }
                            .map { it.optString("name", "") }
                            .filter { it.isNotEmpty() }
                    }
                    break
                }
            }
        } catch (e: Exception) { /* sem tags: usa o gênero amplo */ }
        val broad = try {
            searchItunes(artist)
                .firstOrNull { normKey(it.name) == key }?.detail?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
        val genre = Subgenre.pick(tags, broad)
        if (genreCache.size > 256) genreCache.clear()
        genreCache[key] = (genre ?: "") to System.currentTimeMillis()
        return genre
    }

    // ---------- candidatos a álbum (funções puras testáveis) ----------

    data class AlbInfo(
        val id: Long, val title: String, val year: Int,
        val coverUrl: String, val trackCount: Int,
        val releaseType: String = "", val secondaryTypes: String = ""
    )

    /**
     * Classificação oficial de um lançamento (MusicBrainz release-group
     * primary/secondary type ou Deezer record_type). É isto — não o
     * nome — que decide se entra na discografia (usuário, 2026-12-25).
     */
    data class ReleaseClass(
        val title: String, val primaryType: String,
        val secondaryTypes: String, val year: Int
    ) {
        val eligible: Boolean
            get() = isEligibleRelease(title, primaryType, secondaryTypes)
    }

    /**
     * Qual classificação oficial vale p/ este título/ano? Mesmo título
     * pode ser estúdio E ao vivo ("Aqualung" 1971 x edição ao vivo):
     * o ano próximo decide; sem ano próximo, o estúdio/EP vence a
     * reedição; só especial conhecido = especial.
     */
    fun classificationFor(
        title: String, year: Int, classes: List<ReleaseClass>
    ): ReleaseClass? {
        // "X - EP"/"X - Single" no iTunes casa com "X" no MusicBrainz
        fun classKey(t: String): String {
            var k = normKey(cleanAlbumTitle(t))
            k = k.replace(Regex("""\s+(ep|single)$"""), "")
            return k.replace(" ", "")
        }
        val key = classKey(title)
        val same = classes.filter { classKey(it.title) == key }
        if (same.isEmpty()) return null
        fun yearDiff(c: ReleaseClass): Int =
            if (year > 0 && c.year > 0) kotlin.math.abs(year - c.year)
            else Int.MAX_VALUE
        val eligibleNear = same.filter { it.eligible && yearDiff(it) <= 3 }
        if (eligibleNear.isNotEmpty())
            return eligibleNear.minByOrNull { yearDiff(it) }
        val badNear = same.filter { !it.eligible && yearDiff(it) <= 3 }
        if (badNear.isNotEmpty()) return badNear.minByOrNull { yearDiff(it) }
        return same.firstOrNull { it.eligible } ?: same.first()
    }

    /**
     * Filtra candidatos pela classificação oficial: só estúdio + EP
     * oficial ficam (com o tipo gravado). Sem classificação conhecida,
     * a heurística de nome é o reforço — single/curto fora, EP entra
     * mesmo com poucas faixas.
     */
    fun classifyCandidates(
        candidates: List<AlbInfo>, classes: List<ReleaseClass>
    ): List<AlbInfo> = candidates.mapNotNull { cand ->
        val cls = classificationFor(cand.title, cand.year, classes)
        when {
            cls != null && cls.eligible -> cand.copy(
                releaseType = cls.primaryType,
                secondaryTypes = cls.secondaryTypes
            )
            cls != null -> null // ao vivo/coletânea/single/etc. oficial
            isNonStudio(cand.title) -> null
            cand.trackCount in 1..2 && !isEpTitle(cand.title) -> null
            else -> cand.copy(
                releaseType = if (isEpTitle(cand.title)) "ep" else ""
            )
        }
    }

    /**
     * Deduplica reedições sem fundir álbuns homônimos legítimos: mesmo
     * título com anos muito distantes (e contagem diferente) são álbuns
     * distintos; reedição fica com a edição mais antiga (original).
     */
    fun dedupeAlbums(albs: List<AlbInfo>): List<AlbInfo> {
        // Mesmo título limpo = mesmo álbum, mesmo em reedição de outro
        // ano com faixas bônus (era assim que Jethro Tull chegava a 52
        // e Yes a 37: original + remaster + deluxe + remix contavam
        // como álbuns diferentes). Fica a edição mais antiga; no mesmo
        // ano, a com menos faixas (original, não a deluxe).
        val byKey = LinkedHashMap<String, AlbInfo>()
        for (alb in albs) {
            val key = albumIdentityKey(alb.title)
            val prev = byKey[key]
            if (prev == null) { byKey[key] = alb; continue }
            val albYear = if (alb.year > 0) alb.year else Int.MAX_VALUE
            val prevYear = if (prev.year > 0) prev.year else Int.MAX_VALUE
            if (albYear < prevYear ||
                (albYear == prevYear && alb.trackCount in 1 until prev.trackCount)
            ) byKey[key] = alb
        }
        return byKey.values.toList()
    }

    data class ReleaseInfo(
        val id: String, val status: String, val date: String, val trackCount: Int
    )

    /**
     * Escolhe a edição do MusicBrainz: oficial primeiro, depois a mais
     * antiga e com MENOS faixas (deluxe/bootleg com faixa bônus não vence
     * e não dificulta o Disco de Ouro).
     */
    fun chooseRelease(rels: List<ReleaseInfo>, minTracks: Int = 3): ReleaseInfo? {
        val usable = rels.filter { it.trackCount >= minTracks }
        if (usable.isEmpty()) return rels.maxByOrNull { it.trackCount }
        val official = usable.filter { it.status.equals("Official", true) }
        val pool = official.ifEmpty { usable }
        return pool.sortedWith(
            compareBy<ReleaseInfo> { it.date.ifEmpty { "9999" } }
                .thenBy { it.trackCount }
        ).first()
    }


    // ---------- classificação oficial (MusicBrainz / Deezer) ----------

    private val classCache = ConcurrentHashMap<String, List<ReleaseClass>>()

    /** Todos os release-groups do artista no MusicBrainz, com tipo. */
    fun musicBrainzClasses(mbid: String): List<ReleaseClass> {
        classCache[mbid]?.let { return it }
        val out = mutableListOf<ReleaseClass>()
        var offset = 0
        while (true) {
            val url = "https://musicbrainz.org/ws/2/release-group/?artist=$mbid" +
                "&fmt=json&limit=100&offset=$offset"
            val root = JSONObject(Net.httpGet(url, true))
            val arr = root.optJSONArray("release-groups") ?: break
            for (i in 0 until arr.length()) {
                val g = arr.getJSONObject(i)
                val secondary = g.optJSONArray("secondary-types")
                val secondaryStr = if (secondary == null) "" else
                    (0 until secondary.length())
                        .joinToString(",") { secondary.optString(it, "") }
                out.add(
                    ReleaseClass(
                        cleanAlbumTitle(g.optString("title", "")),
                        g.optString("primary-type", "").lowercase(),
                        secondaryStr.lowercase(),
                        g.optString("first-release-date", "").take(4)
                            .toIntOrNull() ?: 0
                    )
                )
            }
            offset += arr.length()
            if (arr.length() < 100 ||
                offset >= root.optInt("release-group-count", 0)) break
        }
        if (classCache.size > 64) classCache.clear()
        classCache[mbid] = out
        return out
    }

    /** Álbuns do artista no Deezer, com record_type oficial. */
    fun deezerClasses(deezerId: Long): List<ReleaseClass> {
        val cacheKey = "dz:$deezerId"
        classCache[cacheKey]?.let { return it }
        val out = mutableListOf<ReleaseClass>()
        var index = 0
        while (index <= 300) {
            val url = "https://api.deezer.com/artist/$deezerId/albums" +
                "?limit=100&index=$index"
            val root = JSONObject(Net.httpGet(url, fast = true))
            val arr = root.optJSONArray("data") ?: break
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                out.add(
                    ReleaseClass(
                        cleanAlbumTitle(a.optString("title", "")),
                        a.optString("record_type", "").lowercase(),
                        "",
                        a.optString("release_date", "").take(4)
                            .toIntOrNull() ?: 0
                    )
                )
            }
            if (arr.length() < 100) break
            index += 100
        }
        if (classCache.size > 64) classCache.clear()
        classCache[cacheKey] = out
        return out
    }

    /**
     * Classificações oficiais p/ esta banda: MusicBrainz primeiro
     * (mbid conhecido ou homônimo exato resolvido pelo cruzamento de
     * títulos), Deezer como reserva. Vazio = nenhuma fonte respondeu
     * (aí o nome reforça, sem inventar tipo).
     */
    fun officialClasses(
        name: String, mbid: String, deezerId: Long,
        knownTitles: List<String>
    ): Pair<List<ReleaseClass>, String> {
        val knownKeys = knownTitles.map { albumIdentityKey(it) }.toSet()
        fun overlap(classes: List<ReleaseClass>): Int =
            classes.count { albumIdentityKey(it.title) in knownKeys }
        if (mbid.isNotEmpty()) {
            try {
                val classes = musicBrainzClasses(mbid)
                if (classes.isNotEmpty()) return classes to mbid
            } catch (e: Exception) { /* tenta Deezer */ }
        } else {
            try {
                val exact = searchMusicBrainz(name)
                    .filter { normKey(it.name) == normKey(name) && it.mbid.isNotEmpty() }
                    .take(3)
                var best: Pair<List<ReleaseClass>, String>? = null
                var bestScore = -1
                for (hit in exact) {
                    try {
                        val classes = musicBrainzClasses(hit.mbid)
                        val score = overlap(classes)
                        if (score > bestScore) {
                            bestScore = score; best = classes to hit.mbid
                        }
                    } catch (e: Exception) { /* próximo homônimo */ }
                }
                // homônimo só entra com cruzamento de títulos (ou único)
                if (best != null && (exact.size == 1 || bestScore >= 2))
                    return best
            } catch (e: Exception) { /* tenta Deezer */ }
        }
        try {
            val dzId = if (deezerId > 0) deezerId else searchDeezer(name)
                .filter { normKey(it.name) == normKey(name) && it.deezerId > 0 }
                .singleOrNull()?.deezerId ?: 0L
            if (dzId > 0) {
                val classes = deezerClasses(dzId)
                if (classes.isNotEmpty()) return classes to mbid
            }
        } catch (e: Exception) { /* sem classificação oficial */ }
        return emptyList<ReleaseClass>() to mbid
    }

    // ---------- importação da discografia ----------

    /**
     * Importa a discografia de estúdio completa do artista escolhido.
     * Lança exceção se nada vier (importação vazia não entra no registro
     * em silêncio) ou se o usuário cancelar.
     */
    fun importBand(
        ctx: Context, hit: ArtistHit,
        progress: (String) -> Unit,
        cancelled: () -> Boolean = { false }
    ): Band {
        progress("Buscando discografia de ${hit.name}…")
        var band: Band? = null
        var lastErr: Exception? = null
        if (hit.itunesId > 0) {
            try { band = importFromItunes(ctx, hit, progress, cancelled) }
            catch (e: Cancelled) { throw e }
            catch (e: Exception) { lastErr = e; band = null }
        }
        if ((band == null || band.albums.size <= 1) && hit.mbid.isNotEmpty()) {
            try {
                val mb = importFromMusicBrainz(ctx, hit.name, hit.mbid, progress, cancelled)
                if (band == null || mb.albums.size > band.albums.size) band = mb
            } catch (e: Cancelled) { throw e }
            catch (e: Exception) { lastErr = e }
        }
        if (band == null || band.albums.isEmpty()) {
            // sem id conhecido: procura homônimo exato no iTunes
            val exact = try {
                searchItunes(hit.name).filter { normKey(it.name) == normKey(hit.name) }
            } catch (e: Exception) { lastErr = e; emptyList() }
            if (exact.size == 1) {
                hit.itunesId = exact[0].itunesId
                band = importFromItunes(ctx, hit, progress, cancelled)
            }
        }
        val result = band
        if (result == null || result.albums.isEmpty()) {
            throw Exception(
                "não encontrei álbuns de estúdio de ${hit.name}" +
                    (lastErr?.message?.let { " ($it)" } ?: "") +
                    ". Verifique a conexão e tente de novo."
            )
        }
        result.itunesId = hit.itunesId
        result.mbid = hit.mbid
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

    private fun itunesAlbumCandidates(artistId: Long, name: String, fast: Boolean = false): List<AlbInfo> {
        val raw = mutableListOf<AlbInfo>()
        fun collect(arr: org.json.JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                if (a.optString("wrapperType") != "collection") continue
                val collType = a.optString("collectionType", "")
                if (collType.isNotEmpty() && !collType.equals("Album", true)) continue
                // coletânea de vários artistas / álbum de outro artista fora
                val collArtistId = a.optLong("artistId", 0)
                if (collArtistId > 0 && collArtistId != artistId) continue
                val collArtist = a.optString("artistName", "")
                if (collArtist.equals("Various Artists", true)) continue
                val rawTitle = a.optString("collectionName", "")
                // NÃO filtra por nome aqui: quem decide é o tipo
                // oficial (MusicBrainz/Deezer) em classifyCandidates;
                // o nome só reforça quando não há metadado. Filtrar
                // aqui derrubava estúdio com nome estranho e deixava
                // coletânea com nome inocente (Jethro Tull 46, Yes 31).
                val title = cleanAlbumTitle(rawTitle)
                if (title.isEmpty()) continue
                if (a.optInt("trackCount", 0) < 1) continue
                raw.add(
                    AlbInfo(
                        a.optLong("collectionId"), title,
                        a.optString("releaseDate", "").take(4).toIntOrNull() ?: 0,
                        a.optString("artworkUrl100", "").replace("100x100", "1000x1000"),
                        a.optInt("trackCount")
                    )
                )
            }
        }
        val url = "https://itunes.apple.com/lookup?id=$artistId&entity=album&limit=200"
        val arr = JSONObject(Net.httpGet(url, fast = fast)).optJSONArray("results")
        collect(arr)
        // lookup para em 200: se encheu, pagina pela busca filtrando o artista
        if (arr != null && arr.length() >= 200) {
            var offset = 200
            while (offset <= 600) {
                val searchUrl = "https://itunes.apple.com/search?term=${Net.enc(name)}" +
                    "&entity=album&limit=200&offset=$offset"
                val page = try {
                    JSONObject(Net.httpGet(searchUrl, fast = fast)).optJSONArray("results")
                } catch (e: Exception) { null }
                if (page == null || page.length() == 0) break
                collect(page)
                if (page.length() < 200) break
                offset += 200
            }
        }
        return dedupeAlbums(raw).sortedWith(compareBy({ it.year }, { it.title.lowercase() }))
    }

    private fun importFromItunes(
        ctx: Context, hit: ArtistHit,
        progress: (String) -> Unit, cancelled: () -> Boolean
    ): Band {
        val name = hit.name
        val band = Band(name)
        val candidates = itunesAlbumCandidates(hit.itunesId, name)
        // tipo oficial decide ANTES de baixar faixas: ao vivo/coletânea/
        // single/remix/bootleg/box nem entram (nem gastam rede)
        val (classes, resolvedMbid) = officialClasses(
            name, hit.mbid, hit.deezerId, candidates.map { it.title }
        )
        if (hit.mbid.isEmpty()) hit.mbid = resolvedMbid
        val albs = classifyCandidates(candidates, classes)
        for ((idx, alb) in albs.withIndex()) {
            if (cancelled()) throw Cancelled()
            progress("Álbum ${idx + 1} de ${albs.size}: ${alb.title}")
            val album = Album(
                alb.title, alb.year,
                releaseType = alb.releaseType,
                secondaryTypes = alb.secondaryTypes
            )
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
                        // mesma faixa em discos diferentes é legítima: chave com disco
                        val disc = s.optInt("discNumber", 1)
                        if (t.isEmpty() || !trackSeen.add("$disc|${normKey(t)}")) continue
                        list.add(Triple(disc, s.optInt("trackNumber", 0), t))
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
        ctx: Context, name: String, mbid: String,
        progress: (String) -> Unit, cancelled: () -> Boolean
    ): Band {
        val band = Band(name)
        val groups = mutableListOf<JSONObject>()
        var offset = 0
        while (true) {
            if (cancelled()) throw Cancelled()
            val url = "https://musicbrainz.org/ws/2/release-group/?artist=$mbid" +
                "&type=album%7Cep&fmt=json&limit=100&offset=$offset"
            val root = JSONObject(Net.httpGet(url, true))
            val arr = root.optJSONArray("release-groups") ?: break
            for (i in 0 until arr.length()) groups.add(arr.getJSONObject(i))
            offset += arr.length()
            if (arr.length() < 100 || offset >= root.optInt("release-group-count", 0)) break
        }
        // type=album|ep + sem secondary-types = estúdio ou EP oficial
        // (live/compilation/etc. fora). O tipo oficial manda: nome
        // estranho de estúdio não derruba o álbum.
        val candidates = groups.mapNotNull { g ->
            val secondary = g.optJSONArray("secondary-types")
            if (secondary != null && secondary.length() > 0) return@mapNotNull null
            val primary = g.optString("primary-type", "").lowercase()
            if (primary != "album" && primary != "ep") return@mapNotNull null
            val title = cleanAlbumTitle(g.optString("title", ""))
            if (title.isEmpty()) return@mapNotNull null
            val year = g.optString("first-release-date", "").take(4).toIntOrNull() ?: 0
            Triple(g, title, year)
        }
        val kept = mutableListOf<Triple<JSONObject, String, Int>>()
        for (cand in candidates.sortedBy { it.third }) {
            val dup = kept.any { prev ->
                albumIdentityKey(prev.second) == albumIdentityKey(cand.second)
            }
            if (!dup) kept.add(cand)
        }
        for ((idx, triple) in kept.withIndex()) {
            if (cancelled()) throw Cancelled()
            val (g, title, year) = triple
            progress("Álbum ${idx + 1} de ${kept.size}: $title")
            val album = Album(
                title, year,
                releaseType = g.optString("primary-type", "").lowercase()
            )
            try {
                val relUrl = "https://musicbrainz.org/ws/2/release/?release-group=${g.optString("id")}&fmt=json&limit=25"
                val rels = JSONObject(Net.httpGet(relUrl, true)).optJSONArray("releases")
                val infos = mutableListOf<ReleaseInfo>()
                if (rels != null) for (i in 0 until rels.length()) {
                    val r = rels.getJSONObject(i)
                    val media = r.optJSONArray("media")
                    var count = 0
                    if (media != null) for (m in 0 until media.length())
                        count += media.getJSONObject(m).optInt("track-count", 0)
                    infos.add(
                        ReleaseInfo(
                            r.optString("id"), r.optString("status", ""),
                            r.optString("date", ""), count
                        )
                    )
                }
                val best = chooseRelease(infos)
                if (best != null && best.id.isNotEmpty()) {
                    val trUrl = "https://musicbrainz.org/ws/2/release/${best.id}?inc=recordings&fmt=json"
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
                "https://coverartarchive.org/release-group/${g.optString("id")}/front-1200",
                "${slug(name)}__${slug(title)}.jpg"
            )
            band.albums.add(album)
        }
        return band
    }


    /**
     * Busca SÓ as capas/foto que faltam (ex.: backup importado do Muse traz
     * coverBlobKey/imageBlobKey sem os arquivos). Fontes: iTunes (capas dos
     * álbuns, homônimo resolvido pelo cruzamento de títulos registrados),
     * Deezer (foto da banda e capas que o iTunes não tem) e MusicBrainz/
     * Cover Art Archive como último recurso. Não mexe em faixas/marcações.
     * Devolve quantas imagens entraram; lança se NENHUMA fonte respondeu.
     */
    fun fetchMissingCovers(
        ctx: Context, store: Store, band: Band, force: Boolean = false
    ): Int {
        // SÓ o que falta: capas presentes = zero rede (delay v2.2.4:
        // o botão manual reimportava as 5 bandas inteiras, ~30s).
        val now = System.currentTimeMillis()
        val missingAlbums = band.albums.filter { !Net.coverExists(ctx, it.cover) }
        val photoMissing = !Net.coverExists(ctx, band.image)
        if (missingAlbums.isEmpty() && !photoMissing) return 0
        val eligible = missingAlbums.filter {
            CoverPerf.shouldTry(
                store.coverAttempts[CoverPerf.attemptKey(band.name, it.title)] ?: 0, now, force
            )
        }
        val photoEligible = photoMissing && CoverPerf.shouldTry(
            store.coverAttempts[CoverPerf.attemptKey(band.name, null)] ?: 0, now, force
        )
        if (eligible.isEmpty() && !photoEligible) return 0
        var changed = 0
        var sourceOk = false
        val idSuffix = if (band.itunesId > 0) "-${band.itunesId}" else ""
        fun assignAlbumCover(album: Album, url: String) {
            if (url.isEmpty() || Net.coverExists(ctx, album.cover)) return
            val file = Net.downloadImage(
                ctx, url, "${slug(band.name)}$idSuffix" + "__${slug(album.title)}.jpg"
            ) ?: return
            synchronized(store.lock) {
                album.cover = file
                store.coverAttempts.remove(CoverPerf.attemptKey(band.name, album.title))
            }
            synchronized(this) { changed++ }
        }
        // 1) iTunes: uma chamada p/ todas as capas que faltam da banda
        if (eligible.isNotEmpty()) try {
            val candidates: List<AlbInfo> = if (band.itunesId > 0) {
                itunesAlbumCandidates(band.itunesId, band.name, fast = true)
                    .filter { !isNonStudio(it.title) }
            } else {
                val exact = searchItunes(band.name, fast = true)
                    .filter { normKey(it.name) == normKey(band.name) }
                sourceOk = true
                when {
                    exact.size == 1 -> {
                        synchronized(store.lock) { band.itunesId = exact[0].itunesId }
                        itunesAlbumCandidates(exact[0].itunesId, band.name, fast = true)
                    }
                    exact.isEmpty() -> emptyList()
                    else -> {
                        val registered = band.albums.map { normKey(it.title) }.toSet()
                        val scored = exact.map { hit ->
                            val cands = try {
                                itunesAlbumCandidates(hit.itunesId, band.name, fast = true)
                            } catch (e: Exception) { emptyList() }
                            hit to cands
                        }.map { (hit, cands) ->
                            Triple(hit, cands, cands.count { normKey(it.title) in registered })
                        }.sortedByDescending { it.third }
                        val best = scored.firstOrNull()
                        if (best != null && best.third > 0 &&
                            (scored.size == 1 || best.third > scored[1].third)
                        ) {
                            synchronized(store.lock) { band.itunesId = best.first.itunesId }
                            best.second
                        } else emptyList()
                    }
                }
            }
            sourceOk = true
            // downloads em paralelo com limite
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            val jobs = eligible.mapNotNull { album ->
                val match = candidates.firstOrNull {
                    albumIdentityKey(it.title) == albumIdentityKey(album.title) &&
                        (it.year == 0 || album.year == 0 ||
                            kotlin.math.abs(it.year - album.year) <= 2)
                } ?: candidates.firstOrNull {
                    albumIdentityKey(it.title) == albumIdentityKey(album.title)
                }
                match?.let { album to it.coverUrl }
            }
            jobs.map { (album, url) -> pool.submit { assignAlbumCover(album, url) } }
                .forEach { try { it.get() } catch (e: Exception) { /* segue */ } }
            pool.shutdown()
        } catch (e: Exception) { /* tenta as outras fontes */ }
        // 2) Deezer: foto da banda
        if (photoEligible) {
            try {
                val dzHits = searchDeezer(band.name, fast = true)
                    .filter { it.imageUrl.isNotEmpty() }
                val dz = dzHits.firstOrNull { normKey(it.name) == normKey(band.name) }
                    ?: dzHits.filter {
                        normKey(it.name).startsWith(normKey(band.name)) ||
                            normKey(band.name).startsWith(normKey(it.name))
                    }.singleOrNull()
                sourceOk = true
                if (dz != null) {
                    val file = Net.downloadImage(
                        ctx, dz.imageUrl, "band__${slug(band.name)}$idSuffix.jpg"
                    )
                    if (file != null) {
                        synchronized(store.lock) {
                            band.image = file
                            store.coverAttempts.remove(CoverPerf.attemptKey(band.name, null))
                        }
                        synchronized(this) { changed++ }
                    }
                }
            } catch (e: Exception) { /* segue */ }
        }
        // 3) Deezer: capas que ainda faltam, em paralelo com limite
        val stillMissing = eligible.filter { !Net.coverExists(ctx, it.cover) }
        if (stillMissing.isNotEmpty()) {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            stillMissing.map { album ->
                pool.submit {
                    try {
                        val q = Net.enc("${band.name} ${album.title}")
                        val arr = JSONObject(
                            Net.httpGet(
                                "https://api.deezer.com/search/album?q=$q&limit=10",
                                fast = true
                            )
                        ).optJSONArray("data")
                        synchronized(this) { sourceOk = true }
                        if (arr != null) for (i in 0 until arr.length()) {
                            val a = arr.getJSONObject(i)
                            val artist = a.optJSONObject("artist")?.optString("name", "") ?: ""
                            if (normKey(artist) == normKey(band.name) &&
                                albumIdentityKey(a.optString("title", "")) == albumIdentityKey(album.title)
                            ) {
                                assignAlbumCover(
                                    album,
                                    a.optString("cover_xl", "").ifEmpty { a.optString("cover_big", "") }
                                )
                                break
                            }
                        }
                    } catch (e: Exception) { /* segue */ }
                }
            }.forEach { try { it.get() } catch (e: Exception) { /* segue */ } }
            pool.shutdown()
        }
        // 4) MusicBrainz: último recurso, POUCOS por vez (1 req/s da
        // fonte fazia 20 capas levarem ~30s); o resto fica p/ próxima
        val mbTargets = eligible.filter { !Net.coverExists(ctx, it.cover) }
            .take(CoverPerf.MAX_MUSICBRAINZ_PER_RUN)
        for (album in mbTargets) {
            try {
                val query = Net.enc("artist:\"${band.name}\" AND releasegroup:\"${album.title}\"")
                val arr = JSONObject(
                    Net.httpGet(
                        "https://musicbrainz.org/ws/2/release-group/?query=$query&fmt=json&limit=5",
                        true, fast = true
                    )
                ).optJSONArray("release-groups")
                sourceOk = true
                if (arr != null) for (i in 0 until arr.length()) {
                    val g = arr.getJSONObject(i)
                    if (albumIdentityKey(g.optString("title", "")) != albumIdentityKey(album.title))
                        continue
                    val credit = g.optJSONArray("artist-credit")
                    val artistOk = credit == null || (0 until credit.length()).any { j ->
                        normKey(credit.getJSONObject(j).optJSONObject("artist")
                            ?.optString("name", "") ?: "") == normKey(band.name)
                    }
                    if (!artistOk) continue
                    assignAlbumCover(
                        album,
                        "https://coverartarchive.org/release-group/${g.optString("id")}/front-1200"
                    )
                    if (Net.coverExists(ctx, album.cover)) break
                }
            } catch (e: Exception) { /* segue */ }
        }
        // registra a tentativa que não achou: não repete a cada abertura
        if (sourceOk) synchronized(store.lock) {
            for (album in eligible)
                if (!Net.coverExists(ctx, album.cover))
                    store.coverAttempts[CoverPerf.attemptKey(band.name, album.title)] = now
            if (photoEligible && !Net.coverExists(ctx, band.image))
                store.coverAttempts[CoverPerf.attemptKey(band.name, null)] = now
        }
        if (!sourceOk && changed == 0)
            throw Exception("nenhuma fonte de capas respondeu (conexão?)")
        return changed
    }

    // ---------- completude automática ----------

    class AutoResult(
        val changed: Int, val attempted: Int, val succeeded: Int,
        val missingAfter: Int = 0,
        val specialsRemoved: Int = 0, val duplicatesMerged: Int = 0
    )

    /**
     * Revalida os álbuns JÁ cadastrados pelo tipo oficial: grava
     * releaseType/secondaryTypes em cada um (a limpeza do Store então
     * tira os especiais com cópia de segurança e funde duplicadas,
     * preservando marcações/troféus). Devolve false se nenhuma fonte
     * de classificação respondeu — migração tenta de novo depois.
     */
    fun revalidateBand(store: Store, band: Band): Boolean {
        val titles = synchronized(store.lock) { band.albums.map { it.title } }
        val (classes, resolvedMbid) = officialClasses(
            band.name, band.mbid, 0L, titles
        )
        if (classes.isEmpty()) return false
        synchronized(store.lock) {
            if (band.mbid.isEmpty()) band.mbid = resolvedMbid
            for (album in band.albums) {
                val cls = classificationFor(album.title, album.year, classes)
                if (cls != null) {
                    album.releaseType = cls.primaryType
                    album.secondaryTypes = cls.secondaryTypes
                }
            }
        }
        return true
    }

    private val autoRunning = AtomicBoolean(false)

    /**
     * Completa capas/faixas que faltam e discografia de banda vazia/parcial.
     * Banda completa só recebe lançamento do ano mais recente em diante
     * (2º álbum no mesmo ano entra; fontes misturam EP/ao vivo/coletânea e
     * despejar tudo quebraria a Platina). Item removido à mão não volta.
     * Marcações nunca são apagadas. Uma execução por vez.
     */
    fun autoComplete(ctx: Context, store: Store, force: Boolean, progress: (String) -> Unit = {}): AutoResult {
        if (!autoRunning.compareAndSet(false, true)) return AutoResult(0, 0, 0)
        try {
            val changed = java.util.concurrent.atomic.AtomicInteger(0)
            val attempted = java.util.concurrent.atomic.AtomicInteger(0)
            val succeeded = java.util.concurrent.atomic.AtomicInteger(0)
            val bandsSnapshot = store.bands.toList()
            // migração p/ regra nova (v4): revalidar TODAS as bandas
            // pelo tipo oficial e buscar EPs que faltam (uma vez;
            // depois marca a versão). Sem rede, tenta na próxima vez.
            val epMigration = store.discographyVersion < 4
            val revalidated = java.util.concurrent.atomic.AtomicInteger(0)
            // bandas em paralelo com limite (antes: uma por vez, ~30s)
            val bandPool = java.util.concurrent.Executors.newFixedThreadPool(
                CoverPerf.MAX_PARALLEL_BANDS
            )
            val bandJobs = bandsSnapshot.withIndex().map { (bandIdx, band) ->
              bandPool.submit {
                val partial = epMigration || band.albums.isEmpty() ||
                    band.albums.any { it.tracks.isEmpty() }
                val missingCover = band.albums.any { !Net.coverExists(ctx, it.cover) } ||
                    !Net.coverExists(ctx, band.image)
                // força (botão manual) NÃO reimporta banda completa:
                // era a causa dos ~30s percorrendo as 5 bandas mesmo
                // com capas presentes (delay v2.2.4)
                if (!partial && !missingCover) return@submit
                attempted.incrementAndGet()
                progress("Buscando capas e fotos de ${band.name}… (${bandIdx + 1}/${bandsSnapshot.size})")
                if (!partial) {
                    try {
                        changed.addAndGet(fetchMissingCovers(ctx, store, band, force = force))
                        succeeded.incrementAndGet()
                    } catch (e: Exception) { /* avisa quem chamou */ }
                    return@submit
                }
                // migração: tipo oficial nos álbuns já cadastrados
                if (epMigration) {
                    progress("Revalidando discografia de ${band.name}…")
                    if (revalidateBand(store, band)) revalidated.incrementAndGet()
                }
                // banda parcial também busca capas que faltam
                try {
                    changed.addAndGet(fetchMissingCovers(ctx, store, band, force = force))
                } catch (e: Exception) { /* segue p/ completude */ }
                try {
                    val hit = resolveHit(band) ?: return@submit
                    val fresh = importBand(ctx, hit, {})
                    synchronized(store.lock) {
                        if (band.itunesId == 0L) band.itunesId = fresh.itunesId
                        if (band.mbid.isEmpty()) band.mbid = fresh.mbid
                        if (!Net.coverExists(ctx, band.image) && fresh.image != null) {
                            band.image = fresh.image; changed.incrementAndGet()
                        }
                        val newestYear = band.albums.maxOfOrNull { it.year } ?: 0
                        for (fa in fresh.albums) {
                            if (!fa.isStudio) continue // especial nunca volta
                            val existing = band.albums.firstOrNull {
                                albumIdentityKey(it.title) == albumIdentityKey(fa.title)
                            }
                            if (existing != null) {
                                if (existing.releaseType.isEmpty() &&
                                    fa.releaseType.isNotEmpty()) {
                                    existing.releaseType = fa.releaseType
                                    existing.secondaryTypes = fa.secondaryTypes
                                }
                                if (!Net.coverExists(ctx, existing.cover) && fa.cover != null) {
                                    existing.cover = fa.cover; changed.incrementAndGet()
                                }
                                if (existing.year == 0 && fa.year > 0) existing.year = fa.year
                                if (existing.tracks.isEmpty() && fa.tracks.isNotEmpty()) {
                                    existing.tracks.addAll(fa.tracks); changed.incrementAndGet()
                                }
                            } else {
                                val removedKey = "${normKey(band.name)}|${albumIdentityKey(fa.title)}"
                                if (store.removedItems.contains(removedKey)) continue
                                if (partial || band.albums.isEmpty() || fa.year >= newestYear) {
                                    band.albums.add(fa); changed.incrementAndGet()
                                }
                            }
                        }
                        band.albums.sortWith(compareBy({ it.year }, { it.title.lowercase() }))
                    }
                    succeeded.incrementAndGet()
                } catch (e: Exception) { /* tenta de novo depois; não marca como feito */ }
              }
            }
            bandJobs.forEach { try { it.get() } catch (e: Exception) { /* segue */ } }
            bandPool.shutdown()
            // limpeza única depois de revalidar: cópia de segurança com
            // timestamp (nunca sobrescrita) conferida antes de remover
            // qualquer especial/duplicada; troféus preservados
            var specialsRemoved = 0
            var duplicatesMerged = 0
            if (epMigration && revalidated.get() > 0) {
                store.cleanSpecialAlbums()
                specialsRemoved = store.lastSpecialsRemoved
                duplicatesMerged = store.lastDuplicatesMerged
                if (specialsRemoved > 0 || duplicatesMerged > 0)
                    changed.addAndGet(specialsRemoved + duplicatesMerged)
            }
            if (epMigration && bandsSnapshot.isNotEmpty() &&
                revalidated.get() == bandsSnapshot.size &&
                succeeded.get() == attempted.get()) {
                synchronized(store.lock) { store.discographyVersion = 4 }
            }
            val missingAfter = store.bands.sumOf {
                it.missingCoverCount { f -> Net.coverExists(ctx, f) }
            }
            return AutoResult(
                changed.get(), attempted.get(), succeeded.get(), missingAfter,
                specialsRemoved, duplicatesMerged
            )
        } finally {
            autoRunning.set(false)
        }
    }

    /**
     * Qual artista da busca é esta banda? Origem salva (itunesId/mbid)
     * decide; senão, resultado fundido único; com homônimos, o que tiver
     * mais álbuns em comum com o registro; banda vazia + homônimo = não mexe.
     */
    private fun resolveHit(band: Band): ArtistHit? {
        if (band.itunesId > 0 || band.mbid.isNotEmpty()) {
            return ArtistHit(band.name, itunesId = band.itunesId, mbid = band.mbid)
        }
        val hits = searchArtists(band.name).filter { normKey(it.name) == normKey(band.name) }
        if (hits.size == 1) return hits[0]
        if (hits.isEmpty() || band.albums.isEmpty()) return null
        // homônimos: escolhe pelo cruzamento de títulos já registrados
        // (sem importar tudo: usa o detalhe/gênero não basta, então só
        // resolve se um único hit tiver id e os outros não)
        val withId = hits.filter { it.itunesId > 0 || it.mbid.isNotEmpty() }
        return withId.singleOrNull()
    }
}
