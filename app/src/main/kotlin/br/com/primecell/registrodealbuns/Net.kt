package br.com.primecell.registrodealbuns

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** Erro HTTP com código (404 não é tentado de novo, por exemplo). */
class HttpException(val code: Int, url: String) : Exception("HTTP $code em $url")

/** Rede simples (sem bibliotecas): GET JSON/texto e download de imagens. */
object Net {
    const val UA = "ZeraDisco/2.4.0 (Android; https://github.com/vinilzero/zeradisco)"
    private const val MAX_TEXT_BYTES = 16L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 6L * 1024 * 1024
    @Volatile private var lastMbCall = 0L

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** MusicBrainz pede no máximo 1 requisição/segundo. */
    @Synchronized
    private fun throttleMusicBrainz() {
        val wait = 1100 - (System.currentTimeMillis() - lastMbCall)
        if (wait > 0) Thread.sleep(wait)
        lastMbCall = System.currentTimeMillis()
    }

    private fun readLimited(input: InputStream, maxBytes: Long): ByteArray {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16384)
        var total = 0L
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            total += n
            if (total > maxBytes) throw Exception("resposta grande demais")
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }

    /** [fast]: busca de capas — timeout curto e sem repetir 3x (delay v2.2.4). */
    fun httpGet(url: String, musicBrainz: Boolean = false, fast: Boolean = false): String {
        if (musicBrainz) throttleMusicBrainz()
        var lastErr: Exception? = null
        repeat(if (fast) 1 else 3) { attempt ->
            var conn: HttpURLConnection? = null
            try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = if (fast) 6000 else 15000
                conn.readTimeout = if (fast) 8000 else 20000
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                when {
                    code in 200..299 ->
                        return String(
                            conn.inputStream.use { readLimited(it, MAX_TEXT_BYTES) },
                            Charsets.UTF_8
                        )
                    code == 429 || code >= 500 -> {
                        // transitório: espera e tenta de novo
                        lastErr = HttpException(code, url)
                        if (attempt < 2) Thread.sleep(1500L * (attempt + 1))
                    }
                    else -> throw HttpException(code, url) // 4xx definitivo: sem retry
                }
            } catch (e: HttpException) {
                throw e
            } catch (e: Exception) {
                lastErr = e
                if (attempt < 2 && !fast) Thread.sleep(800L * (attempt + 1))
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { /* ok */ }
            }
        }
        throw lastErr ?: Exception("rede indisponível")
    }

    /** Imagem de verdade? (JPEG/PNG/WebP/GIF pelos bytes iniciais) */
    fun isImageBytes(b: ByteArray): Boolean {
        if (b.size < 12) return false
        val jpeg = b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
        val png = b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()
        val gif = b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte()
        val webp = b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte()
        return jpeg || png || gif || webp
    }

    fun coverFile(ctx: Context, fileName: String?): File? {
        if (fileName.isNullOrEmpty() || !shareFileNameValid(fileName)) return null
        return File(File(ctx.filesDir, "covers"), fileName)
    }

    // cache de existência: conferir 97 capas abrindo arquivo a cada
    // tela/busca pesava na navegação; chave = nome+tamanho+modificação
    private val existsCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    fun coverExists(ctx: Context, fileName: String?): Boolean {
        val f = coverFile(ctx, fileName) ?: return false
        if (!f.exists() || f.length() == 0L) return false
        val key = "$fileName|${f.length()}|${f.lastModified()}"
        existsCache[key]?.let { return it }
        val ok = try {
            f.inputStream().use { isImageBytes(it.readNBytesCompat(16)) }
        } catch (e: Exception) { false }
        if (existsCache.size > 512) existsCache.clear()
        existsCache[key] = ok
        return ok
    }

    private fun InputStream.readNBytesCompat(n: Int): ByteArray {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = read(buf, read, n - read)
            if (r < 0) break
            read += r
        }
        return if (read == n) buf else buf.copyOf(read)
    }

    /**
     * Baixa imagem para filesDir/covers/<fileName>; devolve o nome ou null.
     * Valida os bytes (página de erro HTML não vira "capa" definitiva),
     * limita o tamanho e grava via arquivo temporário.
     */
    fun downloadImage(ctx: Context, url: String, fileName: String): String? {
        if (!shareFileNameValid(fileName)) return null
        return try {
            val dir = File(ctx.filesDir, "covers").apply { mkdirs() }
            val out = File(dir, fileName)
            if (coverExists(ctx, fileName)) return fileName
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", UA)
            conn.instanceFollowRedirects = true
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { readLimited(it, MAX_IMAGE_BYTES) }
            if (!isImageBytes(bytes)) return null
            // tmp único: downloads paralelos da mesma capa não colidem
            val tmp = File(dir, "$fileName.${Thread.currentThread().id}.tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(out)) {
                FileOutputStream(out).use { it.write(bytes) }
                tmp.delete()
            }
            // invalida TODOS os tamanhos em cache desta capa
            // (antes removia só a chave sem "@tamanho": capa nova
            // continuava mostrando a antiga/placeholder em memória)
            synchronized(bitmapCache) {
                bitmapCache.keys.removeAll { it.startsWith("$fileName@") }
            }
            existsCache.keys.removeAll { it.startsWith("$fileName|") }
            fileName
            } finally {
                try { conn.disconnect() } catch (e: Exception) { /* ok */ }
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------- capas: decodificação reduzida + cache + fora da thread da tela ----------

    // cache limitado por BYTES (~16 MB), não por contagem: a mesma capa
    // em vários tamanhos não estoura a memória
    private val bitmapCache = LinkedHashMap<String, Bitmap>(32, 0.75f, true)
    private fun trimBitmapCache() {
        var bytes = bitmapCache.values.sumOf { (it.width.toLong() * it.height * 4) }
        val it = bitmapCache.entries.iterator()
        while (bytes > 16L * 1024 * 1024 && it.hasNext()) {
            val e = it.next(); bytes -= (e.value.width.toLong() * e.value.height * 4); it.remove()
        }
    }
    private val imagePool = Executors.newFixedThreadPool(3)

    /** Bitmap reduzido (máx. [maxPx] no maior lado), com cache em memória. */
    fun coverBitmap(ctx: Context, fileName: String?, maxPx: Int = 512): Bitmap? {
        val f = coverFile(ctx, fileName) ?: return null
        if (!f.exists()) return null
        val key = "$fileName@$maxPx"
        synchronized(bitmapCache) { bitmapCache[key]?.let { return it } }
        val bmp = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeFile(
                f.absolutePath,
                // nitidez (usuário, 2026-12-25): decodificação no
                // tamanho pedido, sem redução extra
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (e: Exception) { null }
        if (bmp != null) synchronized(bitmapCache) { bitmapCache[key] = bmp; trimBitmapCache() }
        return bmp
    }

    /**
     * Carrega a capa fora da thread principal e só aplica se a view ainda
     * estiver esperando aquela imagem (tag confere).
     */
    /**
     * Bitmap só do cache (nunca decodifica na thread da tela). Se o
     * tamanho exato não está em cache, reaproveita outro tamanho da
     * mesma capa — antes a capa "sumia" (ex.: 3º Disco de Ouro
     * recente) só porque estava em cache noutro tamanho.
     */
    fun cachedBitmap(fileName: String?, maxPx: Int = 512): Bitmap? {
        if (fileName.isNullOrEmpty()) return null
        return synchronized(bitmapCache) {
            bitmapCache["$fileName@$maxPx"]
                ?: bitmapCache.entries
                    .filter { it.key.startsWith("$fileName@") }
                    .maxByOrNull { it.value.width }?.value
        }
    }

    // quem espera a mesma capa: fila de callbacks por chave (antes
    // era poll de 1s no cache e a capa sumia em silêncio)
    private val waiters = HashMap<String, MutableList<(Bitmap?) -> Unit>>()

    private fun decodeAsync(
        ctx: Context, fileName: String, maxPx: Int, cb: (Bitmap?) -> Unit
    ) {
        cachedBitmap(fileName, maxPx)?.let { cb(it); return }
        val key = "$fileName@$maxPx"
        val first = synchronized(waiters) {
            val list = waiters.getOrPut(key) { mutableListOf() }
            list.add(cb)
            list.size == 1
        }
        if (!first) return
        val appCtx = ctx.applicationContext
        imagePool.execute {
            val bmp = try { coverBitmap(appCtx, fileName, maxPx) }
                catch (e: Exception) { null }
            val callbacks = synchronized(waiters) { waiters.remove(key) }
            callbacks?.forEach { it(bmp) }
        }
    }

    /** Decodifica fora da tela e entrega no callback (thread da view). */
    fun loadBitmapAsync(ctx: Context, fileName: String?, maxPx: Int, view: android.view.View, cb: (Bitmap) -> Unit) {
        if (fileName.isNullOrEmpty()) return
        decodeAsync(ctx, fileName, maxPx) { bmp ->
            if (bmp != null) view.post { cb(bmp) }
        }
    }

    fun loadCoverInto(ctx: Context, fileName: String?, view: ImageView, maxPx: Int = 384) {
        if (fileName.isNullOrEmpty()) return
        view.tag = fileName
        decodeAsync(ctx, fileName, maxPx) { bmp ->
            if (bmp != null) view.post {
                if (view.tag == fileName) view.setImageBitmap(bmp)
            }
        }
    }
}
