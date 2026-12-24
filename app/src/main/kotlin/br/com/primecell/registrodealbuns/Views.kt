package br.com.primecell.registrodealbuns

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.Base64
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object Palette {
    val BG: Int = Color.parseColor("#05020D")
    val CARD: Int = Color.parseColor("#150B30")
    val CARD2: Int = Color.parseColor("#241254")
    val BORDER: Int = Color.parseColor("#4A2E8F")
    val TEXT: Int = Color.WHITE
    val MUTED: Int = Color.parseColor("#CDBEF2")
    val GOLD: Int = Color.parseColor("#FFC21C")
    val GOLD_LIGHT: Int = Color.parseColor("#FFE27A")
    val GOLD_DARK: Int = Color.parseColor("#B97E00")
    val BLUE: Int = Color.parseColor("#5EA0FF")
    val PURPLE: Int = Color.parseColor("#8B5CF6")
}

/**
 * Artes reaproveitadas das referências aprovadas pelo Bruno (mesmas imagens
 * da versão Muse: fundo de show roxo com plateia, logo vinil+troféu,
 * moldura Platina e medalha dourada), embutidas em assets/art (arquivos .b64)
 * (texto, para o código público no GitHub carregar as artes junto).
 */
object ArtAssets {
    private val cache = HashMap<String, Bitmap?>()
    @Synchronized
    fun get(ctx: Context, name: String): Bitmap? {
        if (cache.containsKey(name)) return cache[name]
        val bmp = try {
            val b64 = ctx.assets.open("art/$name.b64").bufferedReader().readText()
                .replace(Regex("\\s"), "")
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1080) sample *= 2
            BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (e: Exception) { null }
        cache[name] = bmp
        return bmp
    }
}

object ConcertArt {
    fun get(ctx: Context): Bitmap? = ArtAssets.get(ctx, "concert_bg")
}

/** Fundo da tela: show roxo com plateia no topo, escurecendo p/ o conteúdo. */
class ConcertBackdrop(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        p.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(
                Color.parseColor("#1D0A45"), Color.parseColor("#0B0424"),
                Palette.BG
            ), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.shader = null
        ConcertArt.get(context)?.let { art ->
            val topH = height * 0.34f
            val scale = maxOf(width.toFloat() / art.width, topH / art.height)
            val w = art.width * scale; val h = art.height * scale
            p.alpha = 210
            c.drawBitmap(
                art, null,
                RectF((width - w) / 2, topH - h, (width + w) / 2, topH), p
            )
            p.alpha = 255
        }
        // véu p/ o fundo nunca competir com o texto
        p.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(Color.argb(40, 5, 2, 13), Color.argb(235, 5, 2, 13)),
            floatArrayOf(0f, 0.5f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.shader = null
    }
}

/** Card com a arte de show ao fundo, véu roxo e borda arredondada. */
class ConcertFrame(
    ctx: Context, private val radiusDp: Int = 20, private val veil: Float = 0.38f,
    private val goldBorder: Boolean = false
) :
    FrameLayout(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun dispatchDraw(canvas: Canvas) {
        val r = dp(radiusDp).toFloat()
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val save = canvas.save()
        val clip = Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) }
        canvas.clipPath(clip)
        p.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            Color.parseColor("#2A1052"), Color.parseColor("#0D0524"), Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, p)
        p.shader = null
        ConcertArt.get(context)?.let { art ->
            val scale = maxOf(width.toFloat() / art.width, height.toFloat() / art.height)
            val w = art.width * scale; val h = art.height * scale
            val dst = RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            p.alpha = 255
            canvas.drawBitmap(art, null, dst, p)
        }
        p.color = Color.parseColor("#1B0B3D")
        p.alpha = (veil * 255).toInt()
        canvas.drawRect(rect, p)
        p.alpha = 255
        canvas.restoreToCount(save)
        // brilho dourado/roxo na borda, como nos cards da referência
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(2).toFloat()
        p.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            if (goldBorder) intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD_DARK, Palette.GOLD)
            else intArrayOf(Palette.PURPLE, Palette.BORDER, Palette.GOLD_DARK),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(
            RectF(1f, 1f, width - 1f, height - 1f), r, r, p
        )
        p.shader = null
        p.style = Paint.Style.FILL
        super.dispatchDraw(canvas)
    }
}

/** Logo aprovado pelo Bruno (2026-12-24): vinil preto com sulcos, centro
 *  amarelo/dourado com furo e rastros de luz laranja à esquerda — recorte
 *  da imagem que ele mandou (logo_vinyl); desenho vetorial é só reserva. */
class LogoView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = min(width, height) / 2f - 1
        // halo dourado atrás do vinil
        p.style = Paint.Style.FILL
        p.shader = android.graphics.RadialGradient(
            cx, cy, r * 1.15f,
            intArrayOf(Color.argb(90, 255, 194, 28), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, r * 1.15f, p)
        p.shader = null
        val bmp = ArtAssets.get(context, "logo_vinyl") ?: ArtAssets.get(context, "logo")
        if (bmp != null) {
            // arte larga (vinil + rastros): encaixa inteira sem cortar
            val scale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val w = bmp.width * scale; val h = bmp.height * scale
            c.drawBitmap(bmp, null, RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), p)
            return
        }
        p.color = Color.parseColor("#0A0A12")
        c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        for (i in 1..4) {
            p.color = Color.argb(70, 255, 255, 255); p.strokeWidth = 1.2f
            c.drawCircle(cx, cy, r * (0.55f + i * 0.1f), p)
        }
        p.style = Paint.Style.FILL; p.color = Palette.GOLD
        c.drawCircle(cx, cy, r * 0.42f, p)
        drawCup(c, cx, cy, r * 0.30f, Color.parseColor("#5C3D00"), p)
    }
}

fun drawCup(c: Canvas, cx: Float, cy: Float, r: Float, color: Int, p: Paint) {
    p.style = Paint.Style.FILL; p.color = color
    val cup = Path().apply {
        moveTo(cx - r * 0.7f, cy - r * 0.8f)
        lineTo(cx + r * 0.7f, cy - r * 0.8f)
        lineTo(cx + r * 0.55f, cy + r * 0.1f)
        quadTo(cx + r * 0.4f, cy + r * 0.55f, cx, cy + r * 0.55f)
        quadTo(cx - r * 0.4f, cy + r * 0.55f, cx - r * 0.55f, cy + r * 0.1f)
        close()
    }
    c.drawPath(cup, p)
    p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.16f
    c.drawArc(RectF(cx - r * 1.05f, cy - r * 0.75f, cx - r * 0.45f, cy - r * 0.05f), 90f, 180f, false, p)
    c.drawArc(RectF(cx + r * 0.45f, cy - r * 0.75f, cx + r * 1.05f, cy - r * 0.05f), -90f, 180f, false, p)
    p.style = Paint.Style.FILL
    c.drawRect(cx - r * 0.12f, cy + r * 0.55f, cx + r * 0.12f, cy + r * 0.8f, p)
    c.drawRect(cx - r * 0.45f, cy + r * 0.8f, cx + r * 0.45f, cy + r * 0.95f, p)
}

/** Ícones vetoriais simples (menu, engrenagem, play, chevron...). */
class IconView(ctx: Context, val kind: String, var color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2; val r = min(w, h) / 2f
        p.color = color; p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.16f
        p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        when (kind) {
            "home" -> {
                val path = Path().apply {
                    moveTo(cx - r * 0.7f, cy)
                    lineTo(cx, cy - r * 0.75f); lineTo(cx + r * 0.7f, cy)
                    moveTo(cx - r * 0.5f, cy - r * 0.15f)
                    lineTo(cx - r * 0.5f, cy + r * 0.65f); lineTo(cx + r * 0.5f, cy + r * 0.65f)
                    lineTo(cx + r * 0.5f, cy - r * 0.15f)
                }
                c.drawPath(path, p)
            }
            "disc" -> {
                c.drawCircle(cx, cy, r * 0.75f, p)
                p.style = Paint.Style.FILL; c.drawCircle(cx, cy, r * 0.18f, p)
            }
            "trophy" -> drawCup(c, cx, cy, r * 0.62f, color, p)
            "person" -> {
                c.drawCircle(cx, cy - r * 0.35f, r * 0.32f, p)
                c.drawArc(RectF(cx - r * 0.65f, cy + r * 0.05f, cx + r * 0.65f, cy + r * 1.1f), 180f, 180f, false, p)
            }
            "gear" -> {
                // engrenagem de 8 dentes de verdade
                val teeth = 8
                val path = Path()
                for (i in 0 until teeth * 4) {
                    val ang = Math.PI * i / (teeth * 2)
                    val rad = if (i % 4 == 1 || i % 4 == 2) r * 0.82f else r * 0.58f
                    val x = cx + (cos(ang) * rad).toFloat()
                    val y = cy + (sin(ang) * rad).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                p.style = Paint.Style.FILL; c.drawPath(path, p)
                p.color = Palette.BG; c.drawCircle(cx, cy, r * 0.30f, p)
            }
            "play" -> {
                p.style = Paint.Style.FILL
                val path = Path().apply {
                    moveTo(cx - r * 0.35f, cy - r * 0.55f)
                    lineTo(cx + r * 0.6f, cy); lineTo(cx - r * 0.35f, cy + r * 0.55f); close()
                }
                c.drawPath(path, p)
            }
            "chevron-down" -> {
                val path = Path().apply {
                    moveTo(cx - r * 0.5f, cy - r * 0.25f); lineTo(cx, cy + r * 0.3f)
                    lineTo(cx + r * 0.5f, cy - r * 0.25f)
                }
                c.drawPath(path, p)
            }
            "chevron-right" -> {
                val path = Path().apply {
                    moveTo(cx - r * 0.25f, cy - r * 0.5f); lineTo(cx + r * 0.3f, cy)
                    lineTo(cx - r * 0.25f, cy + r * 0.5f)
                }
                c.drawPath(path, p)
            }
            "check" -> {
                val path = Path().apply {
                    moveTo(cx - r * 0.55f, cy); lineTo(cx - r * 0.15f, cy + r * 0.45f)
                    lineTo(cx + r * 0.6f, cy - r * 0.5f)
                }
                c.drawPath(path, p)
            }
            "search" -> {
                c.drawCircle(cx - r * 0.15f, cy - r * 0.15f, r * 0.5f, p)
                c.drawLine(cx + r * 0.25f, cy + r * 0.25f, cx + r * 0.7f, cy + r * 0.7f, p)
            }
            "chart" -> {
                c.drawLine(cx - r * 0.6f, cy + r * 0.65f, cx + r * 0.65f, cy + r * 0.65f, p)
                p.style = Paint.Style.FILL
                val bw = r * 0.28f
                c.drawRect(cx - r * 0.55f, cy + r * 0.1f, cx - r * 0.55f + bw, cy + r * 0.65f, p)
                c.drawRect(cx - r * 0.12f, cy - r * 0.35f, cx - r * 0.12f + bw, cy + r * 0.65f, p)
                c.drawRect(cx + r * 0.31f, cy - r * 0.65f, cx + r * 0.31f + bw, cy + r * 0.65f, p)
            }
            "music" -> {
                c.drawCircle(cx - r * 0.35f, cy + r * 0.45f, r * 0.28f, p)
                c.drawCircle(cx + r * 0.45f, cy + r * 0.3f, r * 0.28f, p)
                c.drawLine(cx - r * 0.07f, cy + r * 0.45f, cx - r * 0.07f, cy - r * 0.6f, p)
                c.drawLine(cx + r * 0.73f, cy + r * 0.3f, cx + r * 0.73f, cy - r * 0.75f, p)
                c.drawLine(cx - r * 0.07f, cy - r * 0.6f, cx + r * 0.73f, cy - r * 0.75f, p)
            }
            "close" -> {
                c.drawLine(cx - r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.5f, p)
                c.drawLine(cx + r * 0.5f, cy - r * 0.5f, cx - r * 0.5f, cy + r * 0.5f, p)
            }
            "target" -> {
                c.drawCircle(cx, cy, r * 0.72f, p)
                p.color = Color.parseColor("#FF4D5E")
                c.drawCircle(cx, cy, r * 0.45f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy, r * 0.18f, p)
            }
            "crown" -> {
                p.style = Paint.Style.FILL
                val path = Path().apply {
                    moveTo(cx - r * 0.75f, cy + r * 0.55f)
                    lineTo(cx - r * 0.75f, cy - r * 0.35f)
                    lineTo(cx - r * 0.32f, cy + r * 0.05f)
                    lineTo(cx, cy - r * 0.65f)
                    lineTo(cx + r * 0.32f, cy + r * 0.05f)
                    lineTo(cx + r * 0.75f, cy - r * 0.35f)
                    lineTo(cx + r * 0.75f, cy + r * 0.55f)
                    close()
                }
                c.drawPath(path, p)
            }
            "star" -> {
                p.style = Paint.Style.FILL
                val path = Path()
                for (i in 0 until 10) {
                    val ang = Math.PI * i / 5 - Math.PI / 2
                    val rad = if (i % 2 == 0) r * 0.78f else r * 0.34f
                    val x = cx + (cos(ang) * rad).toFloat()
                    val y = cy + (sin(ang) * rad).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close(); c.drawPath(path, p)
            }
            "share" -> {
                p.style = Paint.Style.FILL
                c.drawCircle(cx - r * 0.55f, cy, r * 0.22f, p)
                c.drawCircle(cx + r * 0.5f, cy - r * 0.55f, r * 0.22f, p)
                c.drawCircle(cx + r * 0.5f, cy + r * 0.55f, r * 0.22f, p)
                p.style = Paint.Style.STROKE
                c.drawLine(cx - r * 0.4f, cy - r * 0.1f, cx + r * 0.35f, cy - r * 0.45f, p)
                c.drawLine(cx - r * 0.4f, cy + r * 0.1f, cx + r * 0.35f, cy + r * 0.45f, p)
            }
        }
    }
}

/** Anel de porcentagem da coleção. */
class RingView(ctx: Context, val percent: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f - dp(7)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(9).toFloat(); p.strokeCap = Paint.Cap.ROUND
        p.color = Color.argb(60, 255, 255, 255)
        c.drawCircle(cx, cy, r, p)
        p.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD, Palette.GOLD_DARK),
            null, Shader.TileMode.CLAMP
        )
        c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, 360f * percent / 100f, false, p)
        p.shader = null
        p.style = Paint.Style.FILL; p.color = Palette.TEXT
        p.textAlign = Paint.Align.CENTER; p.textSize = dp(26).toFloat(); p.isFakeBoldText = true
        c.drawText("$percent%", cx, cy + dp(9), p)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}

/** Barra de progresso fina. */
class BarView(ctx: Context, val percent: Int, val color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (8 * resources.displayMetrics.density).toInt())
    }
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = Color.argb(50, 255, 255, 255)
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
        if (percent > 0) {
            val w = maxOf(height.toFloat(), width * percent / 100f)
            p.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(color, Palette.GOLD_LIGHT), null, Shader.TileMode.CLAMP
            )
            c.drawRoundRect(RectF(0f, 0f, w, height.toFloat()), r, r, p)
            p.shader = null
        }
    }
}

/** Gráfico de colunas (escutas por dia no Perfil), dourado/roxo. */
class ColumnChartView(
    ctx: Context, val values: List<Int>, val labels: List<String>
) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        if (values.isEmpty()) return
        val maxV = maxOf(1, values.max())
        val labelH = height * 0.16f
        val chartH = height - labelH
        val slot = width.toFloat() / values.size
        val barW = slot * 0.58f
        p.textAlign = Paint.Align.CENTER
        for (i in values.indices) {
            val x = slot * i + (slot - barW) / 2
            val h = if (values[i] == 0) 3f else chartH * values[i] / maxV
            p.shader = LinearGradient(
                x, chartH - h, x, chartH,
                intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD, Palette.PURPLE),
                null, Shader.TileMode.CLAMP
            )
            val r = barW / 2
            c.drawRoundRect(RectF(x, chartH - h, x + barW, chartH), r, r, p)
            p.shader = null
            if (values[i] > 0) {
                p.color = Palette.GOLD; p.textSize = height * 0.085f
                p.isFakeBoldText = true
                c.drawText("${values[i]}", x + barW / 2, chartH - h - 4f, p)
                p.isFakeBoldText = false
            }
            if (i % 2 == 1 || values.size <= 7) {
                p.color = Palette.MUTED; p.textSize = height * 0.075f
                c.drawText(labels.getOrElse(i) { "" }, x + barW / 2, height - 2f, p)
            }
        }
    }
}

/** Disco de Ouro: vinil dourado com sulcos e brilho. */
fun drawGoldDisc(c: Canvas, cx: Float, cy: Float, r: Float, p: Paint) {
    p.shader = LinearGradient(
        cx - r, cy - r, cx + r, cy + r,
        intArrayOf(Color.parseColor("#FFE27A"), Color.parseColor("#FFC21C"), Color.parseColor("#B97E00")),
        null, Shader.TileMode.CLAMP
    )
    p.style = Paint.Style.FILL
    c.drawCircle(cx, cy, r, p)
    p.shader = null
    p.style = Paint.Style.STROKE
    for (i in 1..4) {
        p.color = Color.argb(60, 90, 55, 0); p.strokeWidth = 1.4f
        c.drawCircle(cx, cy, r * (0.45f + i * 0.12f), p)
    }
    p.style = Paint.Style.FILL; p.color = Color.parseColor("#FFF3C4")
    c.drawCircle(cx, cy, r * 0.30f, p)
    p.color = Color.parseColor("#5C3D00")
    c.drawCircle(cx, cy, r * 0.09f, p)
    // reflexo
    p.color = Color.argb(70, 255, 255, 255)
    c.drawArc(RectF(cx - r * 0.85f, cy - r * 0.85f, cx + r * 0.85f, cy + r * 0.85f), 200f, 55f, true, p)
}

/** Medalha Platina: coroa prata, louros, arte da banda no centro, fita PLATINA. */
class MedalView(ctx: Context, val art: Bitmap?) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        // medalha Platina da imagem do Bruno (2026-12-24): redonda dourada,
        // coroa no topo, louros dos lados; arte da banda no centro
        val frame = ArtAssets.get(context, "medal_platina")
            ?: ArtAssets.get(context, "platina_frame")
        if (frame != null) {
            val fw = width.toFloat()
            val fh = fw * frame.height / frame.width
            val top = (height - fh) / 2f
            c.drawBitmap(frame, null, RectF(0f, top, fw, top + fh), p)
            val cx = fw * 0.493f; val cy = top + fh * 0.50f; val r = fw * 0.315f
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD, Palette.GOLD_DARK),
                null, Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            if (art != null) {
                val save = c.save()
                val clip = Path().apply { addCircle(cx, cy, r * 0.92f, Path.Direction.CW) }
                c.clipPath(clip)
                c.drawBitmap(
                    art, null,
                    RectF(cx - r * 0.92f, cy - r * 0.92f, cx + r * 0.92f, cy + r * 0.92f), p
                )
                c.restoreToCount(save)
            } else {
                drawCup(c, cx, cy, r * 0.55f, Color.parseColor("#5C3D00"), p)
            }
            p.style = Paint.Style.STROKE; p.color = Color.parseColor("#D7DEEE")
            p.strokeWidth = r * 0.035f
            c.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.FILL
            return
        }
        drawMedal(c, width / 2f, height * 0.46f, min(width, height) * 0.34f, art, p)
    }
}

fun drawMedal(c: Canvas, cx: Float, cy: Float, r: Float, art: Bitmap?, p: Paint) {
    // louros
    p.style = Paint.Style.FILL
    for (side in intArrayOf(-1, 1)) {
        for (i in 0..6) {
            val ang = Math.toRadians((130 - i * 16).toDouble()) * side
            val lx = cx + (sin(ang) * r * 1.22f).toFloat()
            val ly = cy + (cos(ang) * r * 1.22f).toFloat()
            p.color = Color.parseColor("#C9D2E8")
            c.save(); c.translate(lx, ly); c.rotate(side * (30f - i * 10f))
            c.drawOval(RectF(-r * 0.07f, -r * 0.20f, r * 0.07f, r * 0.20f), p)
            c.restore()
        }
    }
    // disco prateado
    p.shader = LinearGradient(
        cx - r, cy - r, cx + r, cy + r,
        intArrayOf(Color.parseColor("#F4F7FF"), Color.parseColor("#C9D2E8"), Color.parseColor("#8E9BB8")),
        null, Shader.TileMode.CLAMP
    )
    c.drawCircle(cx, cy, r, p)
    p.shader = null
    p.style = Paint.Style.STROKE; p.color = Color.parseColor("#7C89A8"); p.strokeWidth = r * 0.03f
    c.drawCircle(cx, cy, r * 0.88f, p)
    // centro dourado com arte da banda
    p.style = Paint.Style.FILL
    p.shader = LinearGradient(
        cx - r, cy - r, cx + r, cy + r,
        intArrayOf(Color.parseColor("#FFE27A"), Color.parseColor("#FFC21C"), Color.parseColor("#B97E00")),
        null, Shader.TileMode.CLAMP
    )
    c.drawCircle(cx, cy, r * 0.72f, p)
    p.shader = null
    if (art != null) {
        val save = c.save()
        val clip = Path().apply { addCircle(cx, cy, r * 0.60f, Path.Direction.CW) }
        c.clipPath(clip)
        val dst = RectF(cx - r * 0.60f, cy - r * 0.60f, cx + r * 0.60f, cy + r * 0.60f)
        c.drawBitmap(art, null, dst, p)
        c.restoreToCount(save)
    } else {
        drawCup(c, cx, cy, r * 0.42f, Color.parseColor("#5C3D00"), p)
    }
    // coroa prata no topo
    p.style = Paint.Style.FILL; p.color = Color.parseColor("#E8EEFA")
    val cw = r * 0.85f; val ch = r * 0.42f; val top = cy - r - ch * 0.55f
    val crown = Path().apply {
        moveTo(cx - cw / 2, top + ch)
        lineTo(cx - cw / 2, top + ch * 0.25f)
        lineTo(cx - cw * 0.25f, top + ch * 0.6f)
        lineTo(cx, top)
        lineTo(cx + cw * 0.25f, top + ch * 0.6f)
        lineTo(cx + cw / 2, top + ch * 0.25f)
        lineTo(cx + cw / 2, top + ch)
        close()
    }
    c.drawPath(crown, p)
    p.color = Palette.GOLD
    c.drawCircle(cx, top + ch * 0.72f, r * 0.07f, p)
    // fita PLATINA
    val fw = r * 1.7f; val fh = r * 0.42f; val fy = cy + r * 0.78f
    p.shader = LinearGradient(cx - fw / 2, fy, cx + fw / 2, fy + fh, intArrayOf(Color.parseColor("#F4F7FF"), Color.parseColor("#AEB9D4")), null, Shader.TileMode.CLAMP)
    val ribbon = Path().apply {
        moveTo(cx - fw / 2, fy); lineTo(cx + fw / 2, fy)
        lineTo(cx + fw / 2 - r * 0.12f, fy + fh / 2); lineTo(cx + fw / 2, fy + fh)
        lineTo(cx - fw / 2, fy + fh); lineTo(cx - fw / 2 + r * 0.12f, fy + fh / 2)
        close()
    }
    c.drawPath(ribbon, p)
    p.shader = null
    p.color = Color.parseColor("#232A3D")
    p.textAlign = Paint.Align.CENTER; p.textSize = fh * 0.62f; p.isFakeBoldText = true
    while (p.measureText("PLATINA") > fw * 0.82f && p.textSize > 8f) p.textSize *= 0.92f
    c.drawText("PLATINA", cx, fy + fh * 0.72f, p)
    p.isFakeBoldText = false
}

/** Ícone de troféu (Disco de Ouro ou Platina) para listas. */
class TrophyIconView(ctx: Context, val platina: Boolean, val art: Bitmap? = null) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        if (platina) {
            // miniatura da medalha Platina da imagem do Bruno
            val frame = ArtAssets.get(context, "medal_platina")
                ?: ArtAssets.get(context, "platina_frame")
            if (frame != null) {
                val fw = width.toFloat(); val fh = fw * frame.height / frame.width
                c.drawBitmap(frame, null, RectF(0f, cy - fh / 2, fw, cy + fh / 2), p)
                if (art != null) {
                    val r = fw * 0.29f; val ay = cy
                    val save = c.save()
                    val clip = Path().apply { addCircle(cx, ay, r, Path.Direction.CW) }
                    c.clipPath(clip)
                    c.drawBitmap(art, null, RectF(cx - r, ay - r, cx + r, ay + r), p)
                    c.restoreToCount(save)
                }
            } else drawMedal(c, cx, cy - height * 0.06f, min(width, height) * 0.30f, art, p)
        } else {
            val medal = ArtAssets.get(context, "medal_gold")
            if (medal != null && art == null) {
                val save = c.save()
                val clip = Path().apply {
                    addCircle(cx, cy, min(width, height) * 0.48f, Path.Direction.CW)
                }
                c.clipPath(clip)
                c.drawBitmap(medal, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), p)
                c.restoreToCount(save)
            } else drawGoldDisc(c, cx, cy, min(width, height) * 0.44f, p)
        }
    }
}

/** Confetes da celebração. */
class ConfettiView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colors = intArrayOf(
        Palette.GOLD, Palette.BLUE, Color.parseColor("#B388FF"),
        Color.WHITE, Color.parseColor("#69F0AE")
    )
    private val pieces = List(90) {
        floatArrayOf(
            Math.random().toFloat(), Math.random().toFloat(),
            (0.4 + Math.random() * 0.9).toFloat(), (Math.random() * 360).toFloat()
        )
    }
    var progress = 0f
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        pieces.forEachIndexed { i, pc ->
            val x = pc[0] * width
            val y = ((pc[1] + progress * pc[2]) % 1.15f - 0.07f) * height
            p.color = colors[i % colors.size]
            c.save(); c.translate(x, y); c.rotate(pc[3] + progress * 540f)
            val s = 7f * resources.displayMetrics.density
            c.drawRect(-s / 2, -s / 4, s / 2, s / 4, p)
            c.restore()
        }
    }
}

/**
 * Pager das abas principais: deslizar o dedo para os lados troca entre
 * Início/Bandas/Conquistas/Perfil, encaixando numa aba ao soltar.
 *
 * - Só assume o gesto quando ele é claramente horizontal
 *   ([pagerIsHorizontalDrag]): rolagem vertical da página e toques
 *   (ex.: expandir a prateleira no lugar) continuam com a página.
 * - Linha horizontal interna que ainda pode rolar na direção do gesto
 *   (Discos de Ouro recentes) fica com o gesto; na borda dela, o pager
 *   assume e troca de aba.
 * - [onPageScrolled] avisa a posição fracionária p/ o menu inferior
 *   acompanhar; [onPageSelected] avisa a aba encaixada.
 */
class TabPagerView(ctx: Context) : HorizontalScrollView(ctx) {
    var onPageScrolled: ((Float) -> Unit)? = null
    var onPageSelected: ((Int) -> Unit)? = null

    private val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private var pageWidth = 0
    var currentPage = 0
        private set
    private var pageCount = 0

    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
    private val minFling = ViewConfiguration.get(ctx).scaledMinimumFlingVelocity.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var startPage = 0
    private var dragging = false
    private var tracker: VelocityTracker? = null

    init {
        isHorizontalScrollBarEnabled = false
        // NUNCA fillViewport num pager: com ele o HorizontalScrollView mede
        // a faixa com AT_MOST = largura da tela, as páginas (MATCH_PARENT
        // dentro da faixa horizontal) nascem com a largura do CONTEÚDO
        // (texto sem quebra) e ficam mais largas que a tela — conteúdo
        // cortado à direita e encaixe no meio entre abas (v2.1.2).
        isFillViewport = false
        overScrollMode = OVER_SCROLL_NEVER
        setBackgroundColor(Color.TRANSPARENT)
        addView(strip, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    fun setPages(pages: List<View>, initial: Int) {
        strip.removeAllViews()
        pageCount = pages.size
        currentPage = initial.coerceIn(0, maxOf(0, pageCount - 1))
        for (page in pages) {
            // largura EXATA da página (onMeasure corrige antes de medir
            // quando o viewport ainda não é conhecido); nunca MATCH_PARENT
            // nem WRAP_CONTENT dentro da faixa horizontal
            strip.addView(page, LinearLayout.LayoutParams(
                pageWidth, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        if (pageWidth > 0) scrollTo(PagerLayout.snapOffsetPx(currentPage, pageWidth, pageCount), 0)
    }

    /**
     * Medição determinística do pager: cada página é medida com largura
     * EXATAMENTE igual à do viewport e a faixa com largura livre
     * (UNSPECIFIED = soma das páginas). Sem depender da medição padrão
     * do HorizontalScrollView, que capava/esticava as páginas.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val viewportWidth = MeasureSpec.getSize(widthMeasureSpec)
        if (viewportWidth > 0) {
            pageWidth = PagerLayout.pageWidthPx(viewportWidth, paddingLeft + paddingRight)
        }
        for (i in 0 until strip.childCount) {
            val lp = strip.getChildAt(i).layoutParams
            lp.width = pageWidth
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        val stripWidthSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val stripHeightSpec = getChildMeasureSpec(
            heightMeasureSpec, paddingTop + paddingBottom,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        strip.measure(stripWidthSpec, stripHeightSpec)
        setMeasuredDimension(
            resolveSize(viewportWidth, widthMeasureSpec),
            resolveSize(strip.measuredHeight + paddingTop + paddingBottom, heightMeasureSpec)
        )
    }

    // garante o encaixe exato mesmo se a animação for interrompida
    private val snapCheck = Runnable {
        if (!dragging && pageWidth > 0) {
            val target = PagerLayout.snapOffsetPx(currentPage, pageWidth, pageCount)
            if (scrollX != target) scrollTo(target, 0)
            onPageScrolled?.invoke(currentPage.toFloat())
        }
    }

    /** Vai para a aba (menu inferior): desliza animando quando já tem largura. */
    fun goToPage(page: Int, animate: Boolean) {
        val target = page.coerceIn(0, maxOf(0, pageCount - 1))
        currentPage = target
        removeCallbacks(snapCheck)
        if (pageWidth > 0) {
            val offset = PagerLayout.snapOffsetPx(target, pageWidth, pageCount)
            if (animate) {
                smoothScrollTo(offset, 0)
                postDelayed(snapCheck, 450)
            } else scrollTo(offset, 0)
        }
        onPageSelected?.invoke(target)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val newWidth = PagerLayout.pageWidthPx(w, paddingLeft + paddingRight)
        if (newWidth > 0 && newWidth != pageWidth) {
            pageWidth = newWidth
            for (i in 0 until strip.childCount) {
                val lp = strip.getChildAt(i).layoutParams
                lp.width = newWidth; lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                strip.getChildAt(i).layoutParams = lp
            }
            // rotação/redimensionamento: reencaixa na aba atual, sem animar
            post { scrollTo(PagerLayout.snapOffsetPx(currentPage, pageWidth, pageCount), 0) }
        }
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (pageWidth > 0) onPageScrolled?.invoke(pagerPosition(l, pageWidth))
    }

    /**
     * Alguma view sob o toque (fora o próprio pager) ainda rola na
     * horizontal na direção do gesto? direction: -1 = conteúdo p/ esquerda
     * (deslize p/ esquerda), 1 = p/ direita, como em canScrollHorizontally.
     */
    private fun childCanScrollHorizontally(view: View, x: Float, y: Float, direction: Int): Boolean {
        if (view !== this && view.canScrollHorizontally(direction)) return true
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility != VISIBLE) continue
                val cx = x + view.scrollX - child.left
                val cy = y + view.scrollY - child.top
                if (cx >= 0 && cx < child.width && cy >= 0 && cy < child.height &&
                    childCanScrollHorizontally(child, cx, cy, direction)
                ) return true
            }
        }
        return false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y
                startPage = currentPage
                dragging = false
                removeCallbacks(snapCheck)
                tracker?.recycle(); tracker = VelocityTracker.obtain()
                tracker?.addMovement(ev)
                // não intercepta o toque inicial: clique/rolagem vertical
                // da página começam normalmente
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(ev)
                val dx = ev.x - downX; val dy = ev.y - downY
                if (!dragging && pagerIsHorizontalDrag(dx, dy, touchSlop)) {
                    // deslize p/ esquerda quer conteúdo à direita (direction 1)
                    val direction = if (dx < 0) 1 else -1
                    if (childCanScrollHorizontally(this, ev.x, ev.y, direction)) {
                        // linha interna ainda rola: o gesto é dela; recomeça
                        // a medição para o pager poder assumir na borda
                        downX = ev.x; downY = ev.y
                        return false
                    }
                    dragging = true
                    lastTouchX = ev.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                return dragging
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    tracker?.recycle(); tracker = null
                    // toque que interrompeu um encaixe animado não pode
                    // deixar o pager parado no meio entre duas abas
                    if (pageWidth > 0 && !PagerLayout.isSnapped(scrollX, pageWidth)) {
                        goToPage(
                            PagerLayout.indicatorPage(scrollX, pageWidth, pageCount),
                            animate = true
                        )
                    }
                }
                return dragging
            }
        }
        return false
    }

    private var lastTouchX = 0f

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; startPage = currentPage
                lastTouchX = ev.x
                if (tracker == null) tracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                smoothScrollTo(scrollX, 0) // para um encaixe animado em andamento
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                // arrasta seguindo o dedo (o estado interno de arraste do
                // HorizontalScrollView não é usado: quem intercepta é este
                // pager, no meio do gesto)
                val dx = (lastTouchX - ev.x).toInt()
                lastTouchX = ev.x
                val maxScroll = PagerLayout.maxScrollPx(pageWidth, pageCount)
                scrollTo((scrollX + dx).coerceIn(0, maxScroll), 0)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // soltar/cancelar: encaixa na aba de destino (sem deixar o
                // fling livre do HorizontalScrollView passar das abas)
                val velocity = if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    tracker?.computeCurrentVelocity(1000)
                    tracker?.xVelocity ?: 0f
                } else 0f
                tracker?.recycle(); tracker = null
                dragging = false
                val target = pagerTargetPage(
                    startPage, scrollX, pageWidth, velocity, minFling, pageCount
                )
                goToPage(target, animate = true)
                return true
            }
        }
        return true
    }
}
