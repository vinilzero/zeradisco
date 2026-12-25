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
 * Estado e persistência do ZeraDisco (JSON local, gravação atômica + .bak).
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
    var lastSyncError = ""
    var lastSyncTs = 0L
    var lastFullSyncTs = 0L
    var lastAutoCompleteTs = 0L
    /** Regra da discografia: 4 = classificação pelo tipo OFICIAL do
     *  lançamento (MusicBrainz/Deezer), não só pelo nome (2026-12-25);
     *  3 = estúdio + EPs oficiais e duplicadas fundidas.
     *  Abaixo de 4, a completude revalida as bandas já registradas
     *  uma vez (com cópia de segurança) e limpa tentativas de capa. */
    var discographyVersion = 0
    var statsJson = ""
    /** Última tentativa de capa que falhou, por banda|álbum (CoverPerf). */
    val coverAttempts: MutableMap<String, Long> = ConcurrentHashMap()

    /** Aviso de recuperação/corrupção para a tela mostrar uma vez. */
    @Volatile var loadWarning: String? = null
    /** Especiais removidos na última limpeza (0 = nenhum). */
    @Volatile var lastSpecialsRemoved = 0
    /** Edições duplicadas fundidas na última limpeza. */
    @Volatile var lastDuplicatesMerged = 0
    @Volatile var lastSaveError: String? = null

    /** Trava compartilhada: sincronização/importação/tela não mutam ao mesmo tempo. */
    val lock = Any()

    private fun dataFile() = File(ctx.filesDir, "registro.json")
    private fun bakFile() = File(ctx.filesDir, "registro.json.bak")

    fun syncConfigured(): Boolean = when (syncSource) {
        "librefm" -> libreUser.isNotBlank()
        else -> lbUser.isNotBlank()
    }

    fun currentUser(): String = if (syncSource == "librefm") libreUser.trim() else lbUser.trim()

    /**
     * Carrega o registro. Arquivo corrompido NUNCA é sobrescrito em silêncio:
     * tenta o .bak; se os dois falharem, preserva o corrompido com outro nome
     * e avisa a tela.
     */
    fun load() {
        val f = dataFile()
        if (!f.exists()) { started = false; return }
        try {
            apply(JSONObject(String(f.readBytes(), StandardCharsets.UTF_8)))
            if (lastSpecialsRemoved > 0 || lastDuplicatesMerged > 0) {
                // persiste a limpeza; save() guarda o arquivo anterior
                // (com os especiais) no .bak, além da cópia da limpeza
                save()
                loadWarning = buildString {
                    if (lastSpecialsRemoved > 0) append(
                        "$lastSpecialsRemoved álbum(ns) especial(is) saiu(ram) do registro")
                    if (lastDuplicatesMerged > 0) {
                        if (isNotEmpty()) append("; ")
                        append("$lastDuplicatesMerged edição(ões) duplicada(s) foi(ram) fundida(s), " +
                            "sem perder marcações")
                    }
                    append(" — só álbuns de estúdio e EPs oficiais aparecem e contam. " +
                        "Cópia de segurança guardada no aparelho.")
                }
            }
            return
        } catch (e: Exception) {
            Log.w("ZeraDisco", "registro.json inválido, tentando .bak", e)
        }
        val bak = bakFile()
        if (bak.exists()) {
            try {
                apply(JSONObject(String(bak.readBytes(), StandardCharsets.UTF_8)))
                loadWarning = "O arquivo do registro estava corrompido e foi " +
                    "recuperado da cópia de segurança."
                save() // regrava o principal a partir do .bak
                return
            } catch (e: Exception) {
                Log.w("ZeraDisco", ".bak também inválido", e)
            }
        }
        // preserva o arquivo corrompido para não destruir nada
        try {
            val keep = File(ctx.filesDir, "registro-corrompido-${System.currentTimeMillis()}.json")
            if (!f.renameTo(keep)) f.copyTo(keep, overwrite = false)
        } catch (e: Exception) { Log.w("ZeraDisco", "não preservou corrompido", e) }
        started = false
        loadWarning = "O arquivo do registro estava corrompido. Ele foi preservado " +
            "no aparelho e o registro começou vazio."
    }

    /** Valida tudo antes de aplicar (importação de backup não destrói dados). */
    fun apply(root: JSONObject) {
        validate(root)
        val newBands = parseBands(root.getJSONArray("bands"))
        val newDetected = parseDetected(root.optJSONArray("detected"))
        // backup do Muse guarda as configurações num objeto "settings"
        // (sync_source, listenbrainz_username, manual_unmarked_tracks):
        // instalação limpa + importar esse backup restaura tudo, sem
        // depender de dados da instalação anterior
        val settings = root.optJSONObject("settings")
        synchronized(lock) {
            started = root.optBoolean("started", false)
            syncSource = root.optString("syncSource",
                settings?.optString("sync_source", "listenbrainz") ?: "listenbrainz")
                .takeIf { it == "librefm" } ?: "listenbrainz"
            lbUser = root.optString("lbUser",
                settings?.optString("listenbrainz_username", "") ?: "")
            libreUser = root.optString("libreUser",
                settings?.optString("librefm_username",
                    settings?.optString("libre_username", "") ?: "") ?: "")
            // Causa do Jethro Tull não sincronizar (2026-12-24): o backup
            // do Muse traz sync_source=librefm SEM librefm_username; após
            // instalação limpa o usuário ficava vazio, syncConfigured()
            // falso e a sincronização nunca rodava, sem aviso. Mesmo nome
            // nas duas fontes é o caso comum: reaproveita o do ListenBrainz
            // como usuário do Libre.fm (editável nas configurações; se não
            // existir lá, o erro aparece na tela).
            if (syncSource == "librefm" && libreUser.isBlank() && lbUser.isNotBlank())
                libreUser = lbUser
            streamingService = root.optString("streamingService", "archivetune")
                .takeIf { it in setOf("archivetune", "ytmusic", "spotify") } ?: "archivetune"
            autoSync = root.optBoolean("autoSync", true)
            lastSync = root.optString("lastSync", "")
            lastSyncError = root.optString("lastSyncError", "")
            lastSyncTs = root.optLong("lastSyncTs", 0)
            lastFullSyncTs = root.optLong("lastFullSyncTs", 0)
            lastAutoCompleteTs = root.optLong("lastAutoCompleteTs", 0)
            discographyVersion = root.optInt("discographyVersion", 0)
            statsJson = root.optString("statsJson", "")
            coverAttempts.clear()
            root.optJSONObject("coverAttempts")?.let { obj ->
                for (k in obj.keys()) coverAttempts[k] = obj.optLong(k, 0)
            }
            // filtro/capas novos: falha antiga não bloqueia a nova busca
            if (discographyVersion < 4) coverAttempts.clear()
            removedItems.clear()
            // chave antiga tinha espaços no título; identidade nova não
            removedItems.addAll(parseStringSet(root.optJSONArray("removedItems"))
                .map { item ->
                    val parts = item.split("|", limit = 2)
                    if (parts.size == 2) "${parts[0]}|${parts[1].replace(" ", "")}"
                    else item
                })
            ignoredArtists.clear(); ignoredArtists.addAll(parseStringSet(root.optJSONArray("ignoredArtists")))
            bands.clear(); bands.addAll(newBands)
            detected.clear(); detected.addAll(newDetected)
            // faixas desmarcadas na mão no Muse ("banda|álbum|faixa"
            // normalizados, como JSON em texto): a sincronização não
            // pode remarcá-las depois da importação
            val manualRaw = settings?.optString("manual_unmarked_tracks", "") ?: ""
            if (manualRaw.isNotBlank()) {
                val manual = try {
                    parseStringSet(JSONArray(manualRaw))
                } catch (e: Exception) { emptySet() }
                for (b in bands) for (a in b.albums) for (t in a.tracks) {
                    if ("${normKey(b.name)}|${normKey(a.title)}|${normKey(t.title)}" in manual) {
                        t.manualOff = true
                        t.heard = false
                    }
                }
            }
        }
        cleanSpecialAlbums()
        migrateTrophies()
    }

    /**
     * Limpeza segura de especiais já registrados (usuário, 2026-12-24:
     * especiais nem aparecem no registro). Antes de remover, grava
     * cópia de segurança interna com o registro INTEIRO (incl. os
     * especiais e suas marcações); se a cópia falhar, NADA é removido.
     * Álbuns de estúdio e suas marcações não são tocados. Removidos
     * entram em removedItems p/ a completude nunca trazê-los de volta.
     * Devolve quantos saíram.
     */
    fun cleanSpecialAlbums(): Int {
        synchronized(lock) {
            // especial com Disco de Ouro já ganho NÃO some (conquista
            // preservada): fica fora do denominador/exibição da
            // discografia, mas o troféu continua em Conquistas
            val specials = bands.flatMap { b ->
                b.albums.filter { !it.isStudio && !it.hasGold }.map { b to it }
            }
            val duplicateGroups = bands.map { band ->
                band to band.albums.filter { it.isStudio }
                    .groupBy { albumIdentityKey(it.title) }
                    .values.filter { group ->
                        group.size > 1 && group.zipWithNext().any { (a, b) ->
                            sameAlbumEdition(a, b)
                        }
                    }
            }.filter { it.second.isNotEmpty() }
            lastSpecialsRemoved = 0
            lastDuplicatesMerged = 0
            if (specials.isEmpty() && duplicateGroups.isEmpty()) return 0
            // cópia com carimbo de tempo, nunca sobrescrita, relida e
            // conferida antes de remover qualquer coisa
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT)
                .format(java.util.Date())
            val safety = File(ctx.filesDir, "backup-antes-limpeza-$stamp.json")
            try {
                val json = toJson().toString()
                FileOutputStream(safety).use { out ->
                    out.write(json.toByteArray(StandardCharsets.UTF_8))
                    out.flush(); out.fd.sync()
                }
                val reread = JSONObject(safety.readText(StandardCharsets.UTF_8))
                check(reread.optJSONArray("bands")?.length() == bands.size) {
                    "cópia não confere"
                }
            } catch (e: Exception) {
                Log.w("ZeraDisco", "limpeza de especiais adiada: cópia falhou", e)
                return 0
            }
            for ((band, album) in specials) {
                band.albums.remove(album)
                removedItems.add("${normKey(band.name)}|${albumIdentityKey(album.title)}")
            }
            lastSpecialsRemoved = specials.size
            // Edições do mesmo álbum (remaster/deluxe/remix/reedição de
            // outro ano) viram UMA, fundindo marcações: faixa ouvida em
            // qualquer edição continua ouvida; troféu/capa preservados.
            // Homônimos legítimos (faixas quase sem sobreposição) ficam.
            for ((band, groups) in duplicateGroups) {
                for (group in groups) {
                    val ordered = group.sortedWith(
                        compareBy<Album> { if (it.year > 0) it.year else Int.MAX_VALUE }
                            .thenBy { it.tracks.size }
                    )
                    val keep = ordered.first()
                    for (other in ordered.drop(1)) {
                        if (!sameAlbumEdition(keep, other)) continue
                        mergeAlbumInto(keep, other)
                        band.albums.remove(other)
                        lastDuplicatesMerged++
                    }
                }
            }
            for (band in bands) band.albums.sortWith(
                compareBy({ it.year }, { it.title.lowercase() })
            )
            return specials.size + lastDuplicatesMerged
        }
    }

    /** Mesmo álbum em outra edição? Sobreposição de faixas decide;
     *  álbum sem faixas ou anos próximos também fundem. */
    private fun sameAlbumEdition(a: Album, b: Album): Boolean {
        if (albumIdentityKey(a.title) != albumIdentityKey(b.title)) return false
        if (a.tracks.isEmpty() || b.tracks.isEmpty()) return true
        val ka = a.tracks.map { trackKey(it.title) }.toSet()
        val kb = b.tracks.map { trackKey(it.title) }.toSet()
        val overlap = ka.intersect(kb).size
        val smaller = minOf(ka.size, kb.size).coerceAtLeast(1)
        if (overlap * 2 >= smaller) return true
        return a.year > 0 && b.year > 0 && kotlin.math.abs(a.year - b.year) <= 2 &&
            overlap > 0
    }

    private fun mergeAlbumInto(keep: Album, other: Album) {
        if (keep.releaseType.isEmpty()) {
            keep.releaseType = other.releaseType
            keep.secondaryTypes = other.secondaryTypes
        }
        if (keep.year == 0 || (other.year in 1 until keep.year)) keep.year = other.year
        if (keep.cover.isNullOrEmpty()) keep.cover = other.cover
        val keepTrophy = keep.trophyAt
        val otherTrophy = other.trophyAt
        keep.trophyAt = when {
            keepTrophy.isNullOrEmpty() -> otherTrophy ?: keepTrophy
            otherTrophy.isNullOrEmpty() -> keepTrophy
            else -> minOf(keepTrophy, otherTrophy)
        }
        val keepWasEmpty = keep.tracks.isEmpty()
        val byKey = keep.tracks.associateBy { trackKey(it.title) }
        for (t in other.tracks) {
            val existing = byKey[trackKey(t.title)]
            if (existing == null) {
                // faixa só da edição deluxe (bônus/live/demo) NÃO entra
                // no denominador; marcação fica na cópia de segurança.
                // Só entra se o álbum mantido não tinha faixa nenhuma.
                if (keepWasEmpty) keep.tracks.add(Track(t.title, t.heard, t.manualOff))
            } else {
                if (t.heard) { existing.heard = true; existing.manualOff = false }
                else if (!existing.heard && t.manualOff) existing.manualOff = true
            }
        }
    }

    private fun migrateTrophies() {
        for (b in bands) {
            // troféu novo só p/ estúdio/EP; Ouro já ganho é preservado
            for (a in b.studioAlbums) if (a.complete && a.trophyAt == null) a.trophyAt = ""
            if (b.complete && b.trophyAt == null) b.trophyAt = ""
        }
    }

    /** Apaga TUDO de verdade: registro, usuários, fonte, estatísticas, capas. */
    fun wipeAll() {
        synchronized(lock) {
            bands.clear(); detected.clear()
            ignoredArtists.clear(); removedItems.clear()
            started = false
            syncSource = "listenbrainz"; lbUser = ""; libreUser = ""
            streamingService = "archivetune"; autoSync = true
            lastSync = ""; lastSyncError = ""
            lastSyncTs = 0; lastFullSyncTs = 0; lastAutoCompleteTs = 0
            discographyVersion = 4
            statsJson = ""
            coverAttempts.clear()
        }
        try { File(ctx.filesDir, "covers").deleteRecursively() } catch (e: Exception) { /* ok */ }
        try { bakFile().delete() } catch (e: Exception) { /* ok */ }
        save()
    }

    fun toJson(): JSONObject = synchronized(lock) { toJsonLocked() }

    private fun toJsonLocked(): JSONObject {
        val root = JSONObject()
        root.put("app", "zeradisco")
        root.put("version", FORMAT_VERSION)
        root.put("started", started)
        root.put("syncSource", syncSource)
        root.put("lbUser", lbUser)
        root.put("libreUser", libreUser)
        root.put("streamingService", streamingService)
        root.put("autoSync", autoSync)
        root.put("lastSync", lastSync)
        root.put("lastSyncError", lastSyncError)
        root.put("lastSyncTs", lastSyncTs)
        root.put("lastFullSyncTs", lastFullSyncTs)
        root.put("lastAutoCompleteTs", lastAutoCompleteTs)
        root.put("discographyVersion", discographyVersion)
        root.put("statsJson", statsJson)
        root.put("coverAttempts", JSONObject(coverAttempts as Map<*, *>))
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
            bo.put("itunesId", band.itunesId)
            bo.put("mbid", band.mbid)
            val albums = JSONArray()
            for (al in band.albums) {
                val ao = JSONObject()
                ao.put("title", al.title); ao.put("year", al.year)
                ao.put("cover", al.cover ?: JSONObject.NULL)
                ao.put("trophyAt", al.trophyAt ?: JSONObject.NULL)
                ao.put("releaseType", al.releaseType)
                ao.put("secondaryTypes", al.secondaryTypes)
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

    /** Grava com cópia .bak do arquivo anterior. Devolve false se falhou. */
    fun save(): Boolean {
        synchronized(lock) {
            return try {
                val tmp = File(ctx.filesDir, "registro.json.tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(toJson().toString().toByteArray(StandardCharsets.UTF_8))
                    out.flush(); out.fd.sync()
                }
                val cur = dataFile()
                if (cur.exists() && cur.length() > 0) {
                    try { cur.copyTo(bakFile(), overwrite = true) } catch (e: Exception) { /* segue */ }
                }
                if (!tmp.renameTo(cur)) {
                    FileInputStream(tmp).use { input ->
                        FileOutputStream(cur).use { out ->
                            input.copyTo(out); out.flush(); out.fd.sync()
                        }
                    }
                    tmp.delete()
                }
                lastSaveError = null
                true
            } catch (e: Exception) {
                Log.e("ZeraDisco", "Falha ao salvar registro", e)
                lastSaveError = e.message ?: "erro ao salvar"
                false
            }
        }
    }

    /** Cópia de segurança do estado atual antes de importar backup. */
    fun safetyCopy(): Boolean = try {
        val cur = dataFile()
        if (cur.exists()) cur.copyTo(
            File(ctx.filesDir, "backup-antes-import.json"), overwrite = true
        )
        true
    } catch (e: Exception) { false }

    companion object {
        const val FORMAT_VERSION = 2
        const val MAX_BACKUP_BYTES = 64L * 1024 * 1024

        /**
         * Validação estrita do backup/registro: "{}" ou "bands" em formato
         * errado é REJEITADO (antes virava registro vazio por cima dos dados).
         */
        fun validate(root: JSONObject) {
            require(root.has("bands")) { "arquivo sem a lista de bandas — não é um backup do ZeraDisco" }
            val bands = root.opt("bands")
            require(bands is JSONArray) { "lista de bandas em formato inválido" }
            val version = root.optInt("version", 1)
            require(version in 1..FORMAT_VERSION) { "versão de backup não suportada: $version" }
            for (field in listOf("detected", "removedItems", "ignoredArtists")) {
                val v = root.opt(field)
                require(v == null || v is JSONArray) { "campo $field inválido" }
            }
            for (field in listOf("syncSource", "lbUser", "libreUser", "streamingService",
                "lastSync", "statsJson")) {
                val v = root.opt(field)
                require(v == null || v is String) { "campo $field inválido" }
            }
            parseBands(bands) // valida estrutura inteira (nomes, duplicadas, limites)
        }

        fun parseStringSet(arr: JSONArray?): Set<String> {
            val out = HashSet<String>()
            if (arr != null) for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotEmpty() && v.length <= 512) out.add(v)
            }
            return out
        }

        fun parseBands(arr: JSONArray?): List<Band> {
            require(arr != null) { "lista de bandas ausente" }
            require(arr.length() <= 500) { "bandas demais no arquivo" }
            val out = mutableListOf<Band>()
            val seenBands = HashSet<String>()
            for (i in 0 until arr.length()) {
                val bo = arr.getJSONObject(i)
                val name = bo.optString("name")
                require(name.isNotBlank() && name.length <= 300) { "banda sem nome no arquivo" }
                val itunesId = bo.optLong("itunesId", 0)
                val mbid = bo.optString("mbid", "")
                // duplicada de verdade é rejeitada; homônimos com origem
                // diferente (itunesId/mbid) são bandas distintas legítimas
                val dupKey = "${normKey(name)}|it:$itunesId|mb:$mbid"
                require(seenBands.add(dupKey)) { "banda duplicada no arquivo: $name" }
                val band = Band(
                    name = name,
                    trophyAt = trophyValue(bo),
                    image = fileNameValue(bo, "image"),
                    itunesId = itunesId,
                    mbid = mbid.take(64)
                )
                val albums = bo.opt("albums")
                require(albums == null || albums is JSONArray) { "álbuns inválidos no arquivo" }
                if (albums is JSONArray) {
                    require(albums.length() <= 300) { "álbuns demais para $name" }
                    val seenAlbums = HashSet<String>()
                    for (j in 0 until albums.length()) {
                        val ao = albums.getJSONObject(j)
                        val title = ao.optString("title")
                        require(title.isNotBlank() && title.length <= 300) {
                            "álbum sem título no arquivo"
                        }
                        val year = ao.optInt("year", 0)
                        require(year in 0..2100) { "ano inválido no arquivo: $year" }
                        require(seenAlbums.add("${normKey(title)}|$year")) {
                            "álbum duplicado no arquivo: $title"
                        }
                        val al = Album(
                            title = title,
                            year = year,
                            cover = fileNameValue(ao, "cover"),
                            trophyAt = trophyValue(ao),
                            releaseType = ao.optString("releaseType", "")
                                .take(32),
                            secondaryTypes = ao.optString("secondaryTypes", "")
                                .take(128)
                        )
                        val tracks = ao.opt("tracks")
                        require(tracks == null || tracks is JSONArray) {
                            "faixas inválidas no arquivo"
                        }
                        if (tracks is JSONArray) {
                            require(tracks.length() <= 500) { "faixas demais em $title" }
                            for (k in 0 until tracks.length()) {
                                val to = tracks.getJSONObject(k)
                                val tTitle = to.optString("title")
                                require(tTitle.isNotBlank() && tTitle.length <= 500) {
                                    "faixa sem título no arquivo ($title)"
                                }
                                al.tracks.add(
                                    Track(
                                        tTitle,
                                        to.optBoolean("heard"),
                                        to.optBoolean("manualOff", false)
                                    )
                                )
                            }
                        }
                        band.albums.add(al)
                    }
                }
                out.add(band)
            }
            return out
        }

        private fun trophyValue(o: JSONObject): String? {
            // formato Android: trophyAt "2026-12-23"; formato Muse:
            // achievementAt/completedAt em ISO completo — a data da
            // conquista (Platina/Disco de Ouro) sobrevive à importação
            val raw = listOf("trophyAt", "achievementAt", "completedAt")
                .firstOrNull { !o.isNull(it) && o.optString(it, "").isNotEmpty() }
                ?.let { o.optString(it, "") }
                ?: return if (o.isNull("trophyAt")) null else ""
            val v = raw.take(10)
            require(Regex("""\d{4}-\d{2}-\d{2}""").matches(v)) {
                "data de troféu inválida no arquivo"
            }
            return v
        }

        private fun fileNameValue(o: JSONObject, field: String): String? {
            if (o.isNull(field)) return null
            val v = o.optString(field, "")
            // só nome de arquivo simples, sem caminho
            return v.takeIf { it.isNotEmpty() && shareFileNameValid(it) }
        }

        fun parseDetected(arr: JSONArray?): List<Detected> {
            val out = mutableListOf<Detected>()
            if (arr == null) return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val d = Detected(
                    o.optString("name"), o.optInt("count", 0).coerceAtLeast(0),
                    o.optLong("recentTs", 0)
                )
                val tt = o.optJSONArray("tracks")
                if (tt != null) for (k in 0 until tt.length()) {
                    val t = tt.optString(k)
                    if (t.isNotEmpty()) d.trackTitles.add(t)
                }
                if (d.name.isNotEmpty()) out.add(d)
            }
            return out
        }
    }
}
