package br.com.primecell.registrodealbuns

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Estado e persistência do ZeraDisco (JSON local, gravação atômica).
 * O registro nasce VAZIO: nenhum artista pré-carregado — o usuário
 * adiciona/seleciona os artistas manualmente pela busca.
 */
class Store(private val ctx: Context) {
    val bands: MutableList<Band> = CopyOnWriteArrayList()
    val detected: MutableList<Detected> = CopyOnWriteArrayList()
    val ignoredArtists: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    val removedItems: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    var started = false
    var syncSource = "listenbrainz"          // listenbrainz | librefm
    var lbUser = ""
    var libreUser = ""
    var streamingService = "archivetune"     // archivetune | ytmusic | spotify
    var autoSync = true
    var lastSync = ""
    var lastSyncTs = 0L
    var lastFullSyncTs = 0L
    var lastAutoCompleteTs = 0L
    var statsJson = ""

    private val lock = Any()
    private fun dataFile() = File(ctx.filesDir, "registro.json")

    fun syncConfigured(): Boolean = when (syncSource) {
        "librefm" -> libreUser.isNotBlank()
        else -> lbUser.isNotBlank()
    }

    fun load() {
        try {
            val f = dataFile()
            if (!f.exists()) { started = false; return }
            val root = JSONObject(String(f.readBytes(), StandardCharsets.UTF_8))
            apply(root)
        } catch (e: Exception) {
            Log.w("ZeraDisco", "load falhou", e); started = false
        }
    }

    /** Valida tudo antes de aplicar (importação de backup não destrói dados). */
    fun apply(root: JSONObject) {
        val newBands = parseBands(root.optJSONArray("bands"))
        val newDetected = parseDetected(root.optJSONArray("detected"))
        synchronized(lock) {
            started = root.optBoolean("started", false)
            syncSource = root.optString("syncSource", "listenbrainz")
            lbUser = root.optString("lbUser", "")
            libreUser = root.optString("libreUser", "")
            streamingService = root.optString("streamingService", "archivetune")
            autoSync = root.optBoolean("autoSync", true)
            lastSync = root.optString("lastSync", "")
            lastSyncTs = root.optLong("lastSyncTs", 0)
            lastFullSyncTs = root.optLong("lastFullSyncTs", 0)
            lastAutoCompleteTs = root.optLong("lastAutoCompleteTs", 0)
            statsJson = root.optString("statsJson", "")
            removedItems.clear(); removedItems.addAll(parseStringSet(root.optJSONArray("removedItems")))
            ignoredArtists.clear(); ignoredArtists.addAll(parseStringSet(root.optJSONArray("ignoredArtists")))
            bands.clear(); bands.addAll(newBands)
            detected.clear(); detected.addAll(newDetected)
        }
        migrateTrophies()
    }

    private fun migrateTrophies() {
        for (b in bands) {
            for (a in b.albums) if (a.complete && a.trophyAt == null) a.trophyAt = ""
            if (b.complete && b.trophyAt == null) b.trophyAt = ""
        }
    }

    fun toJson(): JSONObject {
        val root = JSONObject()
        root.put("started", started)
        root.put("syncSource", syncSource)
        root.put("lbUser", lbUser)
        root.put("libreUser", libreUser)
        root.put("streamingService", streamingService)
        root.put("autoSync", autoSync)
        root.put("lastSync", lastSync)
        root.put("lastSyncTs", lastSyncTs)
        root.put("lastFullSyncTs", lastFullSyncTs)
        root.put("lastAutoCompleteTs", lastAutoCompleteTs)
        root.put("statsJson", statsJson)
        root.put("removedItems", JSONArray(removedItems.toList()))
        root.put("ignoredArtists", JSONArray(ignoredArtists.toList()))
        val det = JSONArray()
        for (d in detected) {
            val o = JSONObject()
            o.put("name", d.name); o.put("count", d.count); o.put("recentTs", d.recentTs)
            o.put("tracks", JSONArray(d.trackTitles.toList()))
            det.put(o)
        }
        root.put("detected", det)
        val arr = JSONArray()
        for (band in bands) {
            val bo = JSONObject()
            bo.put("name", band.name)
            bo.put("trophyAt", band.trophyAt ?: JSONObject.NULL)
            bo.put("image", band.image ?: JSONObject.NULL)
            val albums = JSONArray()
            for (al in band.albums) {
                val ao = JSONObject()
                ao.put("title", al.title); ao.put("year", al.year)
                ao.put("cover", al.cover ?: JSONObject.NULL)
                ao.put("trophyAt", al.trophyAt ?: JSONObject.NULL)
                val tracks = JSONArray()
                for (t in al.tracks) {
                    val to = JSONObject()
                    to.put("title", t.title); to.put("heard", t.heard); to.put("manualOff", t.manualOff)
                    tracks.put(to)
                }
                ao.put("tracks", tracks); albums.put(ao)
            }
            bo.put("albums", albums); arr.put(bo)
        }
        root.put("bands", arr)
        return root
    }

    fun save() {
        synchronized(lock) {
            try {
                val tmp = File(ctx.filesDir, "registro.json.tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(toJson().toString().toByteArray(StandardCharsets.UTF_8))
                    out.flush(); out.fd.sync()
                }
                if (!tmp.renameTo(dataFile())) {
                    FileInputStream(tmp).use { input ->
                        FileOutputStream(dataFile()).use { out ->
                            input.copyTo(out); out.flush(); out.fd.sync()
                        }
                    }
                    tmp.delete()
                }
            } catch (e: Exception) {
                Log.e("ZeraDisco", "Falha ao salvar registro", e)
            }
            Unit
        }
    }

    companion object {
        fun parseStringSet(arr: JSONArray?): Set<String> {
            val out = HashSet<String>()
            if (arr != null) for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotEmpty()) out.add(v)
            }
            return out
        }

        fun parseBands(arr: JSONArray?): List<Band> {
            val out = mutableListOf<Band>()
            if (arr == null) return out
            for (i in 0 until arr.length()) {
                val bo = arr.getJSONObject(i)
                val name = bo.optString("name")
                require(name.isNotBlank()) { "banda sem nome no arquivo" }
                val band = Band(
                    name = name,
                    trophyAt = if (bo.isNull("trophyAt")) null else bo.optString("trophyAt", null),
                    image = if (bo.isNull("image")) null else bo.optString("image", null)
                )
                val albumsObj = bo.opt("albums")
                require(albumsObj == null || albumsObj is JSONArray) { "álbuns inválidos no arquivo" }
                val albums = bo.optJSONArray("albums")
                if (albums != null) for (j in 0 until albums.length()) {
                    val ao = albums.getJSONObject(j)
                    val title = ao.optString("title")
                    require(title.isNotBlank()) { "álbum sem título no arquivo" }
                    val al = Album(
                        title = title,
                        year = ao.optInt("year", 0),
                        cover = if (ao.isNull("cover")) null else ao.optString("cover", null),
                        trophyAt = if (ao.isNull("trophyAt")) null else ao.optString("trophyAt", null)
                    )
                    val tracksObj = ao.opt("tracks")
                    require(tracksObj == null || tracksObj is JSONArray) { "faixas inválidas no arquivo" }
                    val tracks = ao.optJSONArray("tracks")
                    if (tracks != null) for (k in 0 until tracks.length()) {
                        val to = tracks.getJSONObject(k)
                        al.tracks.add(
                            Track(
                                to.optString("title"),
                                to.optBoolean("heard"),
                                to.optBoolean("manualOff", false)
                            )
                        )
                    }
                    band.albums.add(al)
                }
                out.add(band)
            }
            return out
        }

        fun parseDetected(arr: JSONArray?): List<Detected> {
            val out = mutableListOf<Detected>()
            if (arr == null) return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val d = Detected(
                    o.optString("name"), o.optInt("count", 0), o.optLong("recentTs", 0)
                )
                val tt = o.optJSONArray("tracks")
                if (tt != null) for (k in 0 until tt.length()) d.trackTitles.add(tt.optString(k))
                if (d.name.isNotEmpty()) out.add(d)
            }
            return out
        }
    }
}
