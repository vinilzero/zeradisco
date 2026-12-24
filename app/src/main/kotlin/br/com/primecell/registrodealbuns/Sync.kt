package br.com.primecell.registrodealbuns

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

    class Result(val marked: Int, val totalListens: Int, val newDetected: Int)

    // ---------- leitura das fontes ----------

    fun fetchListenBrainz(user: String, maxPages: Int): Pair<List<Listen>, Int> {
        val out = mutableListOf<Listen>()
        var total = 0
        var maxTs = 0L
        for (page in 0 until maxPages) {
            val url = "https://api.listenbrainz.org/1/user/${Net.enc(user)}/listens?count=1000" +
                if (maxTs > 0) "&max_ts=$maxTs" else ""
            val (pageListens, pageTotal, oldest) = parseListenBrainzPage(Net.httpGet(url))
            if (page == 0) total = pageTotal
            if (pageListens.isEmpty()) break
            out.addAll(pageListens)
            if (pageListens.size < 1000 || oldest == Long.MAX_VALUE) break
            maxTs = oldest
        }
        if (total <= 0) total = out.size
        return out to total
    }

    fun fetchLibreFm(user: String, maxPages: Int): Pair<List<Listen>, Int> {
        val out = mutableListOf<Listen>()
        var total = 0
        for (page in 1..maxPages) {
            val url = "https://libre.fm/2.0/?method=user.getrecenttracks" +
                "&user=${Net.enc(user)}&format=json&limit=200&page=$page"
            val (pageListens, pageTotal, totalPages) = parseLibreFmPage(Net.httpGet(url))
            if (page == 1) total = pageTotal
            if (pageListens.isEmpty() && totalPages <= page) break
            out.addAll(pageListens)
            if (page >= totalPages) break
        }
        if (total <= 0) total = out.size
        return out to total
    }

    /** Parsing puro (testável) de uma página do ListenBrainz. */
    fun parseListenBrainzPage(json: String): Triple<List<Listen>, Int, Long> {
        val payload = JSONObject(json).optJSONObject("payload")
            ?: return Triple(emptyList(), 0, Long.MAX_VALUE)
        val total = payload.optInt("count", 0)
        val listens = payload.optJSONArray("listens")
            ?: return Triple(emptyList(), total, Long.MAX_VALUE)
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
        return Triple(out, total, oldest)
    }

    /** Parsing puro (testável) de uma página do Libre.fm (GNU FM). */
    fun parseLibreFmPage(json: String): Triple<List<Listen>, Int, Int> {
        val root = JSONObject(json)
        if (root.has("error")) throw Exception(root.optString("message", "erro no Libre.fm"))
        val recent = root.optJSONObject("recenttracks")
            ?: return Triple(emptyList(), 0, 1)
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

    fun fetch(store: Store, full: Boolean): Pair<List<Listen>, Int> {
        return if (store.syncSource == "librefm") {
            fetchLibreFm(store.libreUser.trim(), if (full) 100 else 5)
        } else {
            fetchListenBrainz(store.lbUser.trim(), if (full) 20 else 2)
        }
    }

    // ---------- aplicação no registro ----------

    /**
     * Marca faixas ouvidas e atualiza Descobertas. Devolve quantas faixas
     * foram marcadas agora e quantos artistas novos entraram em Descobertas.
     * Artista detectado NUNCA entra sozinho em Bandas/Conquistas.
     */
    fun applyListens(store: Store, listens: List<Listen>): Result {
        var marked = 0
        val bandByKey = HashMap<String, Band>()
        for (b in store.bands) bandByKey[normKey(b.name)] = b

        // marcação
        for (l in listens) {
            val band = bandByKey[normKey(l.artist)] ?: continue
            val trackKey = normKey(l.track)
            for (album in band.albums) {
                for (t in album.tracks) {
                    if (!t.heard && !t.manualOff && normKey(t.title) == trackKey) {
                        t.heard = true; marked++
                    }
                }
            }
        }
        // conquistas geradas pela sincronização ganham data (sem celebração aqui)
        for (b in store.bands) {
            for (a in b.albums) if (a.complete && a.trophyAt == null) a.trophyAt = todayIso()
            if (b.complete && b.trophyAt == null) b.trophyAt = todayIso()
        }

        // Descobertas: 5+ músicas DISTINTAS de artista fora do registro
        val byArtist = HashMap<String, MutableMap<String, Pair<String, Long>>>()
        val dispName = HashMap<String, String>()
        for (l in listens) {
            val ak = normKey(l.artist)
            if (bandByKey.containsKey(ak) || store.ignoredArtists.contains(ak)) continue
            if (!dispName.containsKey(ak)) dispName[ak] = l.artist
            val tracks = byArtist.getOrPut(ak) { HashMap() }
            val tk = normKey(l.track)
            val prev = tracks[tk]
            if (prev == null || l.ts > prev.second) tracks[tk] = l.track to l.ts
        }
        var newDetected = 0
        val known = store.detected.map { normKey(it.name) }.toMutableSet()
        for ((ak, tracks) in byArtist) {
            if (tracks.size < 5) continue
            val recent = tracks.values.maxOf { it.second }
            val existing = store.detected.firstOrNull { normKey(it.name) == ak }
            if (existing != null) {
                existing.count = tracks.size
                existing.recentTs = maxOf(existing.recentTs, recent)
                existing.trackTitles.clear()
                existing.trackTitles.addAll(tracks.values.map { it.first }.sorted())
            } else {
                val d = Detected(dispName[ak] ?: ak, tracks.size, recent)
                d.trackTitles.addAll(tracks.values.map { it.first }.sorted())
                store.detected.add(d)
                if (known.add(ak)) newDetected++
            }
        }
        // remove detectados que entraram no registro ou foram ignorados
        store.detected.removeAll {
            bandByKey.containsKey(normKey(it.name)) || store.ignoredArtists.contains(normKey(it.name))
        }
        store.detected.sortByDescending { it.recentTs }
        return Result(marked, listens.size, newDetected)
    }

    // ---------- estatísticas do Perfil ----------

    fun buildStats(listens: List<Listen>, total: Int): JSONObject {
        val artists = HashMap<String, Int>(); val artistDisp = HashMap<String, String>()
        val albums = HashMap<String, Int>(); val albumDisp = HashMap<String, String>()
        val tracks = HashMap<String, Int>(); val trackDisp = HashMap<String, String>()
        var durationMs = 0L
        for (l in listens) {
            durationMs += l.durationMs
            val ak = normKey(l.artist)
            artists[ak] = (artists[ak] ?: 0) + 1
            if (!artistDisp.containsKey(ak)) artistDisp[ak] = l.artist
            if (l.album.isNotEmpty()) {
                val k = "$ak|${normKey(cleanAlbumTitle(l.album))}"
                albums[k] = (albums[k] ?: 0) + 1
                if (!albumDisp.containsKey(k)) albumDisp[k] = cleanAlbumTitle(l.album)
            }
            val tk = "$ak|${normKey(l.track)}"
            tracks[tk] = (tracks[tk] ?: 0) + 1
            if (!trackDisp.containsKey(tk)) trackDisp[tk] = l.track
        }
        val st = JSONObject()
        st.put("totalListens", if (total > 0) total else listens.size)
        st.put("durationMs", durationMs)
        st.put("at", System.currentTimeMillis())
        fun top(map: Map<String, Int>): Pair<String, Int>? =
            map.entries.maxByOrNull { it.value }?.let { it.key to it.value }
        top(artists)?.let { (k, c) ->
            st.put("topArtist", artistDisp[k]); st.put("topArtistCount", c)
            // gênero do artista mais ouvido (iTunes, homônimo exato)
            try {
                val genre = Import.genreOf(artistDisp[k] ?: k)
                if (!genre.isNullOrEmpty()) { st.put("genre", genre); st.put("genrePct", 100) }
            } catch (e: Exception) { /* gênero é opcional */ }
        }
        top(albums)?.let { (k, c) ->
            st.put("topAlbumTitle", albumDisp[k])
            st.put("topAlbumArtist", artistDisp[k.substringBefore("|")])
            st.put("topAlbumCount", c)
        }
        top(tracks)?.let { (k, c) ->
            st.put("topTrackTitle", trackDisp[k])
            st.put("topTrackArtist", artistDisp[k.substringBefore("|")])
            st.put("topTrackCount", c)
        }
        return st
    }
}
