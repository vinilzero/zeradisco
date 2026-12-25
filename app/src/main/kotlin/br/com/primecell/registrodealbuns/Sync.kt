package br.com.primecell.registrodealbuns

import org.json.JSONArray
import org.json.JSONObject

/**
 * Sincronização com a fonte escolhida:
 * - ListenBrainz: só o usuário (histórico público), GET /1/user/{user}/listens
 * - Libre.fm: só o usuário (grátis, código aberto, API GNU FM compatível),
 *   user.getRecentTracks em libre.fm/2.0 — sem chave paga.
 *   (Last.fm foi descartado: desde 01/12/2026 a chave de API exige Pro pago.)
 * Marca faixas ouvidas (nunca desmarca, respeita manualOff) e alimenta
 * Descobertas (artista fora do registro com 5+ músicas distintas).
 */
object Sync {

    class Result(
        val marked: Int, val totalListens: Int, val newDetected: Int,
        val detectedNames: List<String> = emptyList()
    )

    // ---------- leitura das fontes ----------

    /**
     * ListenBrainz. O total da conta vem de /listen-count (o "count" da
     * página de listens é só quantas vieram na página, máx. 1000).
     * Paginação sem perder escutas de mesmo timestamp na borda: pede
     * max_ts = mais antigo + 1 e descarta as repetidas da borda.
     * Falha numa página posterior mantém o que já baixou.
     */
    fun fetchListenBrainz(
        user: String, maxPages: Int, cancelled: () -> Boolean = { false }
    ): Pair<List<Listen>, Int> {
        val out = mutableListOf<Listen>()
        var maxTs = 0L
        var boundaryTs = -1L
        val boundarySeen = HashMap<String, Int>()
        for (page in 0 until maxPages) {
            if (cancelled()) break
            val url = "https://api.listenbrainz.org/1/user/${Net.enc(user)}/listens?count=1000" +
                if (maxTs > 0) "&max_ts=$maxTs" else ""
            val pageListens = try {
                parseListenBrainzPage(Net.httpGet(url)).first
            } catch (e: HttpException) {
                if (e.code == 404) throw Exception("usuário não encontrado no ListenBrainz: $user")
                if (out.isEmpty()) throw e else break // mantém o já baixado
            } catch (e: Exception) {
                if (out.isEmpty()) throw e else break
            }
            if (pageListens.isEmpty()) break
            var added = 0
            for (l in pageListens) {
                if (l.ts == boundaryTs) {
                    val k = "${l.artist}|${l.track}|${l.album}"
                    val left = boundarySeen[k] ?: 0
                    if (left > 0) { boundarySeen[k] = left - 1; continue }
                }
                out.add(l); added++
            }
            val oldest = pageListens.minOfOrNull { it.ts } ?: 0L
            if (pageListens.size < 1000 || oldest <= 0L || added == 0) break
            boundaryTs = oldest
            boundarySeen.clear()
            for (l in out) if (l.ts == oldest) {
                val k = "${l.artist}|${l.track}|${l.album}"
                boundarySeen[k] = (boundarySeen[k] ?: 0) + 1
            }
            maxTs = oldest + 1
        }
        var total = out.size
        try {
            val countJson = Net.httpGet(
                "https://api.listenbrainz.org/1/user/${Net.enc(user)}/listen-count"
            )
            val c = JSONObject(countJson).optJSONObject("payload")?.optInt("count", 0) ?: 0
            if (c > 0) total = maxOf(c, out.size)
        } catch (e: Exception) { /* total aproximado pelo que leu */ }
        return out to total
    }

    fun fetchLibreFm(
        user: String, maxPages: Int, cancelled: () -> Boolean = { false }
    ): Pair<List<Listen>, Int> {
        val out = mutableListOf<Listen>()
        var total = 0
        for (page in 1..maxPages) {
            if (cancelled()) break
            val url = "https://libre.fm/2.0/?method=user.getrecenttracks" +
                "&user=${Net.enc(user)}&format=json&limit=200&page=$page"
            val (pageListens, pageTotal, totalPages) = try {
                parseLibreFmPage(Net.httpGet(url))
            } catch (e: HttpException) {
                if (out.isNotEmpty()) break // mantém o já baixado
                throw Exception(when (e.code) {
                    404 -> "usuário não encontrado no Libre.fm: $user — " +
                        "confira o nome nas configurações"
                    429, in 500..599 -> "Libre.fm ocupado agora (HTTP ${e.code}); " +
                        "tente de novo em alguns minutos"
                    else -> "Libre.fm respondeu HTTP ${e.code}"
                })
            } catch (e: Exception) {
                if (out.isEmpty()) throw e else break // mantém o já baixado
            }
            if (page == 1) total = pageTotal
            out.addAll(pageListens)
            if (page >= totalPages) break
        }
        if (total <= 0) total = out.size
        return out to maxOf(total, out.size)
    }

    /** Parsing puro (testável). Segundo valor = quantas vieram NA PÁGINA. */
    fun parseListenBrainzPage(json: String): Triple<List<Listen>, Int, Long> {
        val root = JSONObject(json)
        if (root.has("error")) throw Exception(root.optString("error", "erro no ListenBrainz"))
        val payload = root.optJSONObject("payload")
            ?: throw Exception("resposta inesperada do ListenBrainz")
        val pageCount = payload.optInt("count", 0)
        val listens = payload.optJSONArray("listens")
            ?: return Triple(emptyList(), pageCount, Long.MAX_VALUE)
        val out = mutableListOf<Listen>()
        var oldest = Long.MAX_VALUE
        for (i in 0 until listens.length()) {
            val item = listens.getJSONObject(i)
            val ts = item.optLong("listened_at", 0)
            if (ts in 1 until oldest) oldest = ts
            val meta = item.optJSONObject("track_metadata") ?: continue
            val artist = meta.optString("artist_name", "")
            val track = meta.optString("track_name", "")
            if (artist.isEmpty() || track.isEmpty()) continue
            val dur = meta.optJSONObject("additional_info")?.optLong("duration_ms", 0) ?: 0
            out.add(Listen(artist, track, meta.optString("release_name", ""), ts, dur))
        }
        return Triple(out, pageCount, oldest)
    }

    /** Parsing puro (testável) de uma página do Libre.fm (GNU FM). */
    fun parseLibreFmPage(json: String): Triple<List<Listen>, Int, Int> {
        val root = JSONObject(json)
        if (root.has("error")) throw Exception(
            root.optString("message", "usuário não encontrado no Libre.fm")
        )
        val recent = root.optJSONObject("recenttracks")
            ?: throw Exception("resposta inesperada do Libre.fm")
        val attr = recent.optJSONObject("@attr")
        val total = attr?.optString("total", "0")?.toIntOrNull() ?: 0
        val totalPages = attr?.optString("totalPages", "1")?.toIntOrNull() ?: 1
        // GNU FM: "track" vem como objeto quando há 1 faixa, array quando há várias
        val trackArray = recent.optJSONArray("track")
        val trackList = when {
            trackArray != null -> (0 until trackArray.length()).map { trackArray.getJSONObject(it) }
            recent.optJSONObject("track") != null -> listOf(recent.getJSONObject("track"))
            else -> emptyList()
        }
        val out = mutableListOf<Listen>()
        for (t in trackList) {
            if (t.optJSONObject("@attr")?.optString("nowplaying") == "true") continue
            val artist = t.optJSONObject("artist")?.optString("#text", "") ?: ""
            val track = t.optString("name", "")
            if (artist.isEmpty() || track.isEmpty()) continue
            val album = t.optJSONObject("album")?.optString("#text", "") ?: ""
            val ts = t.optJSONObject("date")?.optString("uts", "0")?.toLongOrNull() ?: 0
            out.add(Listen(artist, track, album, ts))
        }
        return Triple(out, total, totalPages)
    }

    fun fetch(
        store: Store, full: Boolean, cancelled: () -> Boolean = { false }
    ): Pair<List<Listen>, Int> {
        return if (store.syncSource == "librefm") {
            fetchLibreFm(store.libreUser.trim(), if (full) 100 else 5, cancelled)
        } else {
            fetchListenBrainz(store.lbUser.trim(), if (full) 20 else 2, cancelled)
        }
    }

    // ---------- aplicação no registro ----------

    /**
     * Marca faixas ouvidas e atualiza Descobertas.
     *
     * Casamento: usa o álbum da escuta quando ele bate com um álbum
     * registrado (título igual em álbuns diferentes não marca todos);
     * sem álbum que bata, só marca se o título for único na banda e a
     * escuta não vier de ao vivo/coletânea. Homônimos registrados: o
     * álbum decide; sem álbum, marca em todos (nunca só um arbitrário).
     *
     * [fullWindow]: leitura completa recalcula Descobertas (quem caiu
     * abaixo de 5 sai, contagem é a da janela); leitura parcial só
     * mescla (contagem nunca encolhe, ninguém some).
     */
    fun applyListens(store: Store, listens: List<Listen>, fullWindow: Boolean = true): Result {
        synchronized(store.lock) {
            var marked = 0
            val bandsByKey = HashMap<String, MutableList<Band>>()
            for (b in store.bands) bandsByKey.getOrPut(normKey(b.name)) { mutableListOf() }.add(b)

            // Índices uma vez por sincronização: antes, cada escuta
            // varria todos os álbuns/faixas recalculando trackKey com
            // regex (milhares de escutas × milhares de faixas = delay).
            class BandIndex(val band: Band) {
                val byAlbum = HashMap<String, MutableList<Track>>()
                val byTrack = HashMap<String, MutableList<Track>>()
                init {
                    // só estúdio + EP oficial: especial não marca nem conta
                    for (album in band.studioAlbums) {
                        val ak = albumIdentityKey(album.title)
                        for (t in album.tracks) {
                            byAlbum.getOrPut(ak) { mutableListOf() }.add(t)
                            byTrack.getOrPut(trackKey(t.title)) { mutableListOf() }.add(t)
                        }
                    }
                }
            }
            val indexesByKey = HashMap<String, MutableList<BandIndex>>()
            for ((k, bands) in bandsByKey)
                indexesByKey[k] = bands.map { BandIndex(it) }.toMutableList()

            for (l in listens) {
                val candidates = indexesByKey[normKey(l.artist)] ?: continue
                val tk = trackKey(l.track)
                if (tk.isEmpty()) continue
                val albumKey = albumIdentityKey(l.album)
                // 1) álbum da escuta bate com álbum registrado
                val albumHits = mutableListOf<Track>()
                if (albumKey.isNotEmpty()) {
                    for (idx in candidates) {
                        val inAlbum = idx.byAlbum[albumKey] ?: continue
                        for (t in inAlbum) if (trackKey(t.title) == tk) albumHits.add(t)
                    }
                }
                val targets: List<Track> = if (albumHits.isNotEmpty()) {
                    albumHits
                } else if (l.album.isNotEmpty() && isNonStudio(l.album)) {
                    emptyList() // ao vivo/coletânea não marca a versão de estúdio
                } else {
                    // 2) sem álbum que bata: só título único entre os candidatos
                    val all = candidates.flatMap { it.byTrack[tk] ?: emptyList() }
                    if (all.size == 1) all else emptyList()
                }
                for (t in targets) {
                    if (!t.heard && !t.manualOff) { t.heard = true; marked++ }
                }
            }
            // conquistas geradas pela sincronização ganham data (sem celebração)
            for (b in store.bands) {
                for (a in b.studioAlbums) if (a.complete && a.trophyAt == null) a.trophyAt = todayIso()
                if (b.complete && b.trophyAt == null) b.trophyAt = todayIso()
            }

            // Descobertas: 5+ músicas DISTINTAS de artista fora do registro
            val byArtist = HashMap<String, MutableMap<String, Pair<String, Long>>>()
            val dispName = HashMap<String, String>()
            for (l in listens) {
                val ak = normKey(l.artist)
                if (ak.isEmpty() || bandsByKey.containsKey(ak) ||
                    store.ignoredArtists.contains(ak)
                ) continue
                if (!dispName.containsKey(ak)) dispName[ak] = l.artist
                val tracks = byArtist.getOrPut(ak) { HashMap() }
                val tk = trackKey(l.track)
                if (tk.isEmpty()) continue
                val prev = tracks[tk]
                if (prev == null || l.ts > prev.second) tracks[tk] = l.track to l.ts
            }
            var newDetected = 0
            val qualifying = byArtist.filterValues { it.size >= 5 }
            for ((ak, tracks) in qualifying) {
                val recent = tracks.values.maxOf { it.second }
                val existing = store.detected.firstOrNull { normKey(it.name) == ak }
                if (existing != null) {
                    if (fullWindow) {
                        existing.count = tracks.size
                        existing.trackTitles.clear()
                        existing.trackTitles.addAll(tracks.values.map { it.first }.sorted())
                    } else {
                        val merged = (existing.trackTitles.map { trackKey(it) }.toSet() +
                            tracks.keys)
                        existing.count = maxOf(existing.count, merged.size)
                        val titles = (existing.trackTitles + tracks.values.map { it.first })
                            .distinctBy { trackKey(it) }.sorted()
                        existing.trackTitles.clear()
                        existing.trackTitles.addAll(titles)
                    }
                    existing.recentTs = maxOf(existing.recentTs, recent)
                } else {
                    val d = Detected(dispName[ak] ?: ak, tracks.size, recent)
                    d.trackTitles.addAll(tracks.values.map { it.first }.sorted())
                    store.detected.add(d)
                    newDetected++
                }
            }
            store.detected.removeAll { d ->
                val k = normKey(d.name)
                bandsByKey.containsKey(k) || store.ignoredArtists.contains(k) ||
                    (fullWindow && !qualifying.containsKey(k))
            }
            store.detected.sortByDescending { it.recentTs }
            return Result(marked, listens.size, newDetected,
                store.detected.map { it.name })
        }
    }

    // ---------- estatísticas do Perfil ----------

    /**
     * Estatísticas com dono (fonte+usuário) para o Perfil não rotular
     * número da fonte errada. Gênero: ponderado pelos artistas mais
     * ouvidos (percentual real, não 100% fixo).
     */
    fun buildStats(
        listens: List<Listen>,
        total: Int,
        source: String = "",
        user: String = "",
        genreLookup: (String) -> String? = { Import.genreOf(it) }
    ): JSONObject {
        val artists = HashMap<String, Int>(); val artistDisp = HashMap<String, String>()
        val albums = HashMap<String, Int>(); val albumDisp = HashMap<String, String>()
        val tracks = HashMap<String, Int>(); val trackDisp = HashMap<String, String>()
        val trackAlbum = HashMap<String, String>()
        var durationMs = 0L
        for (l in listens) {
            durationMs += l.durationMs
            val ak = normKey(l.artist)
            if (ak.isEmpty()) continue
            artists[ak] = (artists[ak] ?: 0) + 1
            if (!artistDisp.containsKey(ak)) artistDisp[ak] = l.artist
            if (l.album.isNotEmpty()) {
                val k = "$ak|${normKey(cleanAlbumTitle(l.album))}"
                albums[k] = (albums[k] ?: 0) + 1
                if (!albumDisp.containsKey(k)) albumDisp[k] = cleanAlbumTitle(l.album)
            }
            val tk = "$ak|${trackKey(l.track)}"
            tracks[tk] = (tracks[tk] ?: 0) + 1
            if (!trackDisp.containsKey(tk)) trackDisp[tk] = l.track
            if (l.album.isNotEmpty() && !trackAlbum.containsKey(tk))
                trackAlbum[tk] = cleanAlbumTitle(l.album)
        }
        val st = JSONObject()
        st.put("source", source)
        st.put("user", user)
        st.put("totalListens", if (total > 0) maxOf(total, listens.size) else listens.size)
        st.put("durationMs", durationMs)
        st.put("at", System.currentTimeMillis())
        fun top(map: Map<String, Int>): Pair<String, Int>? =
            map.entries.maxByOrNull { it.value }?.let { it.key to it.value }
        top(artists)?.let { (k, c) ->
            st.put("topArtist", artistDisp[k]); st.put("topArtistCount", c)
        }
        // gênero ponderado: consulta UMA vez os 12 artistas mais
        // ouvidos e reaproveita p/ destaque e distribuição (antes
        // consultava a rede duas vezes, em sequência)
        val genreCountsAll = HashMap<String, Int>()
        var genreBaseAll = 0
        try {
            for ((k, c) in artists.entries.sortedByDescending { it.value }.take(12)) {
                val genre = genreLookup(artistDisp[k] ?: k)?.takeIf { it.isNotEmpty() }
                    ?: continue
                genreCountsAll[genre] = (genreCountsAll[genre] ?: 0) + c
                genreBaseAll += c
            }
            top(genreCountsAll)?.let { (genre, c) ->
                st.put("genre", genre)
                st.put("genreSpecific", Subgenre.isSpecific(genre))
                st.put("genrePct", if (genreBaseAll > 0) c * 100 / genreBaseAll else 0)
            }
        } catch (e: Exception) { /* gênero é opcional */ }
        top(albums)?.let { (k, c) ->
            st.put("topAlbumTitle", albumDisp[k])
            st.put("topAlbumArtist", artistDisp[k.substringBefore("|")])
            st.put("topAlbumCount", c)
        }
        top(tracks)?.let { (k, c) ->
            st.put("topTrackTitle", trackDisp[k])
            st.put("topTrackArtist", artistDisp[k.substringBefore("|")])
            trackAlbum[k]?.let { st.put("topTrackAlbum", it) }
            st.put("topTrackCount", c)
        }
        // Perfil completo igual ao Muse: rankings com barras, distribuição
        // de subgêneros, escutas por dia (14 dias) e distintos
        fun ranking(map: Map<String, Int>, disp: Map<String, String>,
                    artistOf: Boolean): JSONArray {
            val arr = JSONArray()
            for ((k, c) in map.entries.sortedByDescending { it.value }.take(5)) {
                val o = JSONObject()
                o.put("name", disp[k] ?: k)
                if (artistOf) o.put("artist", artistDisp[k.substringBefore("|")] ?: "")
                o.put("count", c)
                arr.put(o)
            }
            return arr
        }
        st.put("topArtists", ranking(artists, artistDisp, false))
        st.put("topAlbums", ranking(albums, albumDisp, true))
        st.put("topTracks", ranking(tracks, trackDisp, true))
        st.put("distinctArtists", artists.size)
        st.put("distinctAlbums", albums.size)
        st.put("distinctTracks", tracks.size)
        // escutas por dia nos últimos 14 dias, no fuso LOCAL do
        // aparelho (antes era meia-noite UTC: escuta da noite caía
        // no dia seguinte e o gráfico parecia vazio/errado)
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        val dayMs = 24L * 60 * 60 * 1000
        val byDay = IntArray(14)
        var firstTs = Long.MAX_VALUE
        var lastTs = 0L
        val activeDays = HashSet<Long>()
        for (l in listens) {
            if (l.ts <= 0) continue
            val ms = l.ts * 1000
            if (ms < firstTs) firstTs = ms
            if (ms > lastTs) lastTs = ms
            val dayStart = run {
                val c = java.util.Calendar.getInstance()
                c.timeInMillis = ms
                c.set(java.util.Calendar.HOUR_OF_DAY, 0)
                c.set(java.util.Calendar.MINUTE, 0)
                c.set(java.util.Calendar.SECOND, 0)
                c.set(java.util.Calendar.MILLISECOND, 0)
                c.timeInMillis
            }
            activeDays.add(dayStart)
            val diffDays = kotlin.math.round((todayStart - dayStart).toDouble() / dayMs).toInt()
            val idx = 13 - diffDays
            if (idx in 0..13) byDay[idx]++
        }
        val days = JSONArray()
        val fmt = java.text.SimpleDateFormat("dd/MM", java.util.Locale("pt", "BR"))
        for (i in 0..13) {
            val c = java.util.Calendar.getInstance()
            c.timeInMillis = todayStart
            c.add(java.util.Calendar.DAY_OF_YEAR, -(13 - i))
            val o = JSONObject()
            o.put("label", fmt.format(c.time))
            o.put("count", byDay[i])
            days.put(o)
        }
        st.put("listensByDay", days)
        st.put("listensLast14", byDay.sum())
        // média honesta: por dia corrido desde a 1ª escuta registrada
        // na fonte, com o período exposto p/ a tela explicar (conta
        // nova com 16 escutas num dia = 16,0/dia naquele período)
        val spanDays = if (firstTs == Long.MAX_VALUE) 1L
            else maxOf(1L, kotlin.math.round(
                (todayStart - run {
                    val c = java.util.Calendar.getInstance()
                    c.timeInMillis = firstTs
                    c.set(java.util.Calendar.HOUR_OF_DAY, 0)
                    c.set(java.util.Calendar.MINUTE, 0)
                    c.set(java.util.Calendar.SECOND, 0)
                    c.set(java.util.Calendar.MILLISECOND, 0)
                    c.timeInMillis
                }).toDouble() / dayMs).toLong() + 1)
        st.put("avgPerDay", (listens.size * 10 / spanDays) / 10.0)
        st.put("avgSpanDays", spanDays)
        st.put("activeDays", activeDays.size)
        if (firstTs != Long.MAX_VALUE) st.put("firstListenAt", firstTs / 1000)
        // distribuição de subgêneros (top 5 com %), da mesma consulta
        try {
            val arr = JSONArray()
            for ((g, c) in genreCountsAll.entries.sortedByDescending { it.value }.take(5)) {
                val o = JSONObject()
                o.put("name", g)
                o.put("count", c)
                o.put("pct", if (genreBaseAll > 0) c * 100 / genreBaseAll else 0)
                arr.put(o)
            }
            st.put("genres", arr)
        } catch (e: Exception) { /* opcional */ }
        return st
    }
}
