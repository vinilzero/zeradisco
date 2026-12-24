package br.com.primecell.registrodealbuns

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Rede simples (sem bibliotecas): GET JSON/texto e download de imagens. */
object Net {
    const val UA = "ZeraDisco/2.0.0 (Android; https://github.com/vinilzero/zeradisco)"
    @Volatile private var lastMbCall = 0L

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** MusicBrainz pede no máximo 1 requisição/segundo. */
    @Synchronized
    private fun throttleMusicBrainz() {
        val wait = 1100 - (System.currentTimeMillis() - lastMbCall)
        if (wait > 0) Thread.sleep(wait)
        lastMbCall = System.currentTimeMillis()
    }

    fun httpGet(url: String, musicBrainz: Boolean = false): String {
        if (musicBrainz) throttleMusicBrainz()
        var lastErr: Exception? = null
        repeat(3) { attempt ->
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 20000
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                if (code == 503 || code == 429) {
                    Thread.sleep(1500L * (attempt + 1))
                    lastErr = Exception("HTTP $code")
                    return@repeat
                }
                if (code !in 200..299) throw Exception("HTTP $code")
                return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: Exception) {
                lastErr = e
                if (attempt < 2) Thread.sleep(800L * (attempt + 1))
            }
        }
        throw lastErr ?: Exception("rede indisponível")
    }

    /** Baixa imagem para filesDir/covers/<fileName>; devolve o nome ou null. */
    fun downloadImage(ctx: Context, url: String, fileName: String): String? {
        return try {
            val dir = File(ctx.filesDir, "covers").apply { mkdirs() }
            val out = File(dir, fileName)
            if (out.exists() && out.length() > 0) return fileName
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", UA)
            conn.instanceFollowRedirects = true
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            FileOutputStream(out).use { it.write(bytes) }
            fileName
        } catch (e: Exception) {
            null
        }
    }

    fun coverBitmap(ctx: Context, fileName: String?): Bitmap? {
        if (fileName.isNullOrEmpty()) return null
        val f = File(File(ctx.filesDir, "covers"), fileName)
        if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null }
    }
}
