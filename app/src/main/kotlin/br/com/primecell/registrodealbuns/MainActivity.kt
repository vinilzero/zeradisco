package br.com.primecell.registrodealbuns

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.Base64
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ZeraDisco 2.4.0 — reescrito do zero em Kotlin.
 * Registro nasce vazio: o usuário adiciona/seleciona os artistas manualmente.
 * Menu inferior fixo: Início | Bandas | Conquistas | Perfil.
 * Topo: só logo/nome + engrenagem. Descobertas é seção do Início.
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    // telas: 0=principal(abas) 1=álbuns 2=faixas 4=configurações
    private var screen = -2
    private var mainTab = 0
    private var curBand = -1
    private var curAlbum = -1
    private val navStack = mutableListOf<IntArray>()
    private var backNav = false
    private val expandedShelf = HashSet<String>()
    private val savedScroll = HashMap<String, Int>()
    private var syncing = false
    private var statsLoading = false
    private var statsFetchKey = ""
    private var celebrating = false
    private val celebrationQueue = ArrayDeque<Pair<Band, Album?>>()
    @Volatile private var importCancelled = false
    private var pager: TabPagerView? = null
    private var menuBar: FrameLayout? = null
    private var menuIndicator: View? = null
    private val menuCells = mutableListOf<Pair<IconView, TextView>>()
    private val settingsDrafts = HashMap<String, String>()
    private var settingsDraftDirty = false
    // páginas preguiçosas + reuso: trocar/voltar de aba não reconstrói
    // as 4 páginas (97 álbuns) toda vez (delay v2.2.4)
    private var dataDirty = true
    private val dirtyPages = BooleanArray(4) { true }
    private var lastMenuSelected = -1
    @Volatile private var destroyed = false

    /** runOnUiThread seguro: thread de fundo não toca tela morta. */
    private fun postUi(block: () -> Unit) {
        if (destroyed || isFinishing) return
        runOnUiThread { if (!destroyed && !isFinishing) block() }
    }

    private fun markAllPagesDirty() {
        dataDirty = true
        for (i in dirtyPages.indices) dirtyPages[i] = true
    }
    private var cachedPager: TabPagerView? = null
    private val pageHolders = mutableListOf<FrameLayout>()
    private val builtPages = BooleanArray(4)

    private fun watchDraft(input: EditText, key: String) {
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(e: Editable?) {
                settingsDrafts[key] = e?.toString() ?: ""
                settingsDraftDirty = true
            }
        })
    }

    private val autoHandler = Handler(Looper.getMainLooper())
    private val autoRunnable = object : Runnable {
        override fun run() {
            if (store.autoSync && store.started && store.syncConfigured()) syncNow(silent = true)
            autoHandler.postDelayed(this, 5L * 60 * 1000)
        }
    }

    companion object {
        const val VERSION = "2.4.0"
        const val REQ_EXPORT = 41
        const val REQ_IMPORT = 42
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this)
        store.load()
        store.loadWarning?.let { toast(it); store.loadWarning = null }
        if (!store.started) { showWelcome(); return }
        val tab = b?.getInt("mainTab", 0) ?: 0
        b?.getStringArrayList("expandedShelf")?.let { expandedShelf.addAll(it) }
        showMain(tab)
        startBackground()
    }

    /** Auto-sync + completude + ciclo de 5 min (também após importar backup). */
    private var backgroundStarted = false
    private fun startBackground(autoComplete: Boolean = true) {
        if (autoComplete) autoCompleteAsync(force = false)
        if (store.autoSync && store.syncConfigured()) syncNow(silent = true)
        if (!backgroundStarted) {
            backgroundStarted = true
            autoHandler.postDelayed(autoRunnable, 5L * 60 * 1000)
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("mainTab", mainTab)
        out.putStringArrayList("expandedShelf", ArrayList(expandedShelf))
    }

    override fun onDestroy() {
        destroyed = true
        autoHandler.removeCallbacks(autoRunnable)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Voltar navega dentro do app (faixas→álbuns→aba/Início,
        // configurações→anterior, celebração fecha); só fecha o app
        // estando no Início sem nada aberto (bug 2026-12-24).
        when (BackNav.decide(screen, mainTab, navStack.isEmpty(), celebrating)) {
            BackNav.Action.CLOSE_CELEBRATION -> closeCelebration()
            BackNav.Action.POP_STACK -> goBack()
            BackNav.Action.GO_HOME_TAB -> showMain(0)
            BackNav.Action.CLOSE_APP -> super.onBackPressed()
        }
    }

    // ---------- navegação ----------

    private fun enterScreen(next: Int, band: Int, album: Int) {
        if (!backNav && screen >= 0 && (screen != next || curBand != band || curAlbum != album))
            navStack.add(intArrayOf(screen, curBand, curAlbum, mainTab))
        screen = next; curBand = band; curAlbum = album
    }

    private fun refreshCurrent() {
        backNav = true
        when {
            screen == 1 && curBand in store.bands.indices -> showAlbums(curBand)
            screen == 2 && curBand in store.bands.indices &&
                curAlbum in store.bands[curBand].albums.indices -> showTracks(curBand, curAlbum)
            screen == 4 -> showSettings()
            else -> showMain(mainTab, rebuild = dataDirty)
        }
        backNav = false
    }

    private fun goBack() {
        if (navStack.isEmpty()) { showMain(0, rebuild = true); return }
        val prev = navStack.removeAt(navStack.lastIndex)
        backNav = true
        when {
            prev[0] == 0 -> showMain(prev.getOrElse(3) { 0 })
            prev[0] == 1 && prev[1] in store.bands.indices -> showAlbums(prev[1])
            prev[0] == 2 && prev[1] in store.bands.indices &&
                prev[2] in store.bands[prev[1]].albums.indices -> showTracks(prev[1], prev[2])
            prev[0] == 4 -> showSettings()
            else -> showMain(mainTab, rebuild = true)
        }
        backNav = false
    }

    // ---------- helpers de UI ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s; textSize = size.toFloat(); setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.08f)
            // sem ellipsize global: parágrafo quebra linha; corte só
            // onde maxLines é intencional (com reticências visíveis)
        }

    private fun ripple(): android.graphics.drawable.Drawable? {
        val tv = android.util.TypedValue()
        return if (theme.resolveAttribute(
                android.R.attr.selectableItemBackground, tv, true
            )
        ) getDrawable(tv.resourceId) else null
    }

    private fun roundedBg(color: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    /** Fundo em degradê (dourado vivo / roxo de show), como no Muse. */
    private fun gradientBg(
        colors: IntArray, radiusDp: Int, stroke: Int? = null
    ): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, colors
    ).apply {
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun goldBg(radiusDp: Int = VisualDesign.BUTTON_RADIUS_DP): GradientDrawable =
        gradientBg(
            intArrayOf(Palette.GOLD_LIGHT, Palette.GOLD, Color.parseColor("#E89B00")),
            radiusDp
        )

    private fun cardBg(gold: Boolean = false): GradientDrawable = gradientBg(
        if (gold) intArrayOf(
            Color.parseColor("#3A2403"), Color.parseColor("#1D1206"),
            Color.parseColor("#120A24")
        ) else intArrayOf(
            Color.parseColor("#1B0E3D"), Palette.CARD, Color.parseColor("#0D0620")
        ),
        VisualDesign.CARD_RADIUS_DP,
        if (gold) Palette.GOLD_DARK else Palette.BORDER
    )

    private fun button(label: String, bg: Int, fg: Int): Button = Button(this).apply {
        text = label; setTextColor(fg); isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD; textSize = 15f
        background = if (bg == Palette.GOLD) goldBg()
            else gradientBg(
                intArrayOf(Palette.CARD2, Color.parseColor("#180B38")),
                VisualDesign.BUTTON_RADIUS_DP, Palette.BORDER
            )
        elevation = 0f
        foreground = ripple()
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
        ); lp.topMargin = dp(10); layoutParams = lp
    }

    /** Botão vazado dourado (Compartilhar conquista / Ver detalhes). */
    private fun outlineButton(label: String): Button = Button(this).apply {
        text = label; setTextColor(Palette.GOLD); isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD; textSize = 15f
        background = gradientBg(
            intArrayOf(Color.parseColor("#1A0F02"), Color.parseColor("#120A24")),
            VisualDesign.BUTTON_RADIUS_DP, Palette.GOLD
        )
        foreground = ripple()
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
        ); lp.topMargin = dp(10); layoutParams = lp
    }

    /** Pílula PLATINA / selo dourado. */
    private fun pill(label: String): TextView = text(label, 11, Palette.GOLD, true).apply {
        background = gradientBg(
            intArrayOf(Color.parseColor("#2A1A05"), Color.parseColor("#17102E")),
            14, Palette.GOLD
        )
        setPadding(dp(10), dp(4), dp(10), dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /** Título Zera (branco) + Disco (dourado), como na referência. */
    private fun brandText(size: Int): TextView = TextView(this).apply {
        val span = SpannableString("ZeraDisco")
        span.setSpan(
            ForegroundColorSpan(Palette.GOLD), 4, 9,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        text = span; textSize = size.toFloat(); setTextColor(Palette.TEXT)
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    private fun card(gold: Boolean = false): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg(gold)
        // elevation 0 dentro da rolagem: mistura de elevations fazia
        // card passar por cima do vizinho ao rolar (v2.3.0)
        elevation = 0f
        clipChildren = true
        setPadding(dp(16), dp(15), dp(16), dp(15))
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ); lp.bottomMargin = dp(12); layoutParams = lp
    }

    private fun sectionTitle(
        icon: String, title: String, action: String? = null,
        onAction: (() -> Unit)? = null
    ): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(10))
            addView(IconView(this@MainActivity, icon, Palette.GOLD).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            addView(text(title, VisualDesign.SECTION_SP, Palette.TEXT, true).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            if (action != null) {
                addView(text(action, 14, Palette.GOLD, true).apply {
                    setPadding(dp(8), dp(6), 0, dp(6))
                    contentDescription = action
                    foreground = ripple()
                    setOnClickListener { onAction?.invoke() }
                })
            }
        }

    private fun coverView(fileName: String?, label: String, sizeDp: Int, round: Boolean = false): View {
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply {
                rightMargin = dp(12)
            }
            background = gradientBg(intArrayOf(Palette.CARD2, Color.parseColor("#120A24")), if (round) sizeDp / 2 else 14, if (round) Palette.GOLD_DARK else Palette.BORDER)
            elevation = 0f
            clipToOutline = true
            contentDescription = label
        }
        frame.addView(IconView(this, "disc", Palette.MUTED).apply {
            layoutParams = FrameLayout.LayoutParams(dp(sizeDp / 2), dp(sizeDp / 2), Gravity.CENTER)
        })
        if (!fileName.isNullOrEmpty()) {
            // capa decodifica fora da thread da tela, reduzida e com cache
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
                contentDescription = label
            }
            frame.addView(img)
            Net.loadCoverInto(this, fileName, img, maxPx = dp(sizeDp) * 2)
        }
        return frame
    }

    private fun bandAvatar(band: Band, sizeDp: Int): View =
        coverView(bandImageFile(band), band.name, sizeDp, round = true)

    /**
     * Arquivo de imagem que EXISTE no aparelho. Nome guardado sem o
     * arquivo (backup importado) não pode bloquear a reserva: era
     * assim que um Disco de Ouro recente ficava sem capa mesmo com a
     * foto da banda presente (usuário, 2026-12-25).
     */
    private fun existingFile(name: String?): String? =
        name?.takeIf { Net.coverExists(this, it) }

    /** Foto da banda ou primeira capa que existe (Platina/avatar). */
    private fun bandImageFile(band: Band): String? =
        existingFile(band.image)
            ?: band.studioAlbums.firstNotNullOfOrNull { existingFile(it.cover) }
            ?: band.albums.firstNotNullOfOrNull { existingFile(it.cover) }

    /** Capa do álbum que existe, ou a imagem da banda como reserva. */
    private fun albumCoverFile(band: Band, album: Album): String? =
        existingFile(album.cover) ?: bandImageFile(band)

    private fun scrollPage(key: String, content: LinearLayout): ScrollView {
        val sv = ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFillViewport = true
            clipChildren = true
            clipToPadding = true
            addView(content)
        }
        // guarda/restaura a posição: reconstruir a tela não joga p/ o topo
        var restoring = true
        sv.viewTreeObserver.addOnScrollChangedListener {
            if (!restoring) savedScroll[key] = sv.scrollY
        }
        val target = savedScroll[key] ?: 0
        if (target > 0) {
            var tries = 0
            val restore = object : Runnable {
                override fun run() {
                    sv.scrollTo(0, target)
                    if (sv.scrollY < target && ++tries < 12) sv.postDelayed(this, 40)
                    else restoring = false
                }
            }
            sv.post(restore)
            sv.postDelayed({ restoring = false }, 800)
        } else restoring = false
        return sv
    }

    private fun rootLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(dp(16), dp(8), dp(16), dp(40))
        // nenhum card desenha fora do seu lugar na rolagem
        clipChildren = true
        clipToPadding = true
    }

    private fun header(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        setPadding(dp(16), dp(10), dp(8), dp(6))
        addView(LogoView(this@MainActivity).apply {
            layoutParams = LinearLayout.LayoutParams(
                dp(VisualDesign.LOGO_HEADER_WIDTH_DP), dp(VisualDesign.LOGO_HEADER_DP)
            )
            contentDescription = "ZeraDisco"
        })
        val titles = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        titles.addView(brandText(VisualDesign.TITLE_SP))
        titles.addView(text(
            "Sua jornada musical em conquistas", 12, Palette.MUTED
        ).apply { includeFontPadding = false })
        addView(titles)
        // engrenagem discreta igual ao Muse: desenho de 14dp dentro do
        // alvo de toque de 48dp (antes ocupava o cabeçalho inteiro)
        val gearPad = dp(VisualDesign.gearPaddingDp())
        addView(IconView(this@MainActivity, "gear", Palette.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(
                dp(MainLayout.GEAR_TOUCH_DP), dp(MainLayout.GEAR_TOUCH_DP)
            )
            setPadding(gearPad, gearPad, gearPad, gearPad)
            contentDescription = "Configurações"
            foreground = ripple()
            setOnClickListener { showSettings() }
        })
    }

    private fun bottomMenu(): View {
        // ALTURAS EXPLÍCITAS E LIMITADAS (MainLayout): sem isso, filho com
        // MATCH_PARENT dentro de pai sem altura fixa estica o menu pela
        // tela inteira (regressão v2.1.1) e o conteúdo some.
        val outer = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(14), dp(6), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(MainLayout.MENU_OUTER_DP)
            )
        }
        val bar = FrameLayout(this).apply {
            background = gradientBg(
                intArrayOf(Color.parseColor("#1D0F42"), Color.parseColor("#0B0420")),
                VisualDesign.MENU_RADIUS_DP, Palette.BORDER
            )
            setPadding(dp(8), dp(8), dp(8), dp(8))
            elevation = dp(12).toFloat()
        }
        menuBar = bar
        // indicador (pílula) atrás dos itens: desliza junto com o pager
        val indicator = View(this).apply {
            background = gradientBg(intArrayOf(Color.parseColor("#3A2403"), Color.parseColor("#1D1206")), 22, Palette.GOLD_DARK)
            visibility = if (screen == 0) View.VISIBLE else View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                0, dp(MainLayout.MENU_INDICATOR_DP), Gravity.CENTER_VERTICAL or Gravity.START
            )
        }
        menuIndicator = indicator
        bar.addView(indicator)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        menuCells.clear()
        val items = listOf(
            Triple("home", "Início", 0), Triple("music", "Bandas", 1),
            Triple("trophy", "Conquistas", 2), Triple("person", "Perfil", 3)
        )
        for ((icon, label, idx) in items) {
            val selected = screen == 0 && mainTab == idx
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                setPadding(0, dp(6), 0, dp(6))
                contentDescription = label
                foreground = ripple()
                setOnClickListener {
                    // NÃO limpa a pilha: voltar depois do menu deve
                    // retornar à tela/aba anterior, não fechar o app
                    if (screen != 0 || idx != mainTab)
                        navStack.add(intArrayOf(screen, curBand, curAlbum, mainTab))
                    showMain(idx)
                }
            }
            val iconView = IconView(this, icon, if (selected) Palette.GOLD else Palette.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(25), dp(25)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            val labelView = text(label, 12, if (selected) Palette.GOLD else Palette.MUTED, selected).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            }
            cell.addView(iconView)
            cell.addView(labelView)
            menuCells.add(iconView to labelView)
            row.addView(cell)
        }
        bar.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        // posição inicial do indicador assim que a barra tem largura
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            lastMenuSelected = -1
            updateMenuIndicator(
                pager?.let {
                    if (it.width > 0) pagerPosition(it.scrollX, it.width) else mainTab.toFloat()
                } ?: mainTab.toFloat()
            )
        }
        outer.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(MainLayout.MENU_BAR_DP), Gravity.BOTTOM
        ))
        return outer
    }

    /** Menu acompanha o pager: pílula desliza e o item mais próximo acende. */
    private fun updateMenuIndicator(position: Float) {
        val bar = menuBar ?: return
        val indicator = menuIndicator ?: return
        if (bar.width == 0 || menuCells.isEmpty()) return
        val cellWidth = (bar.width - bar.paddingLeft - bar.paddingRight) / menuCells.size
        if (cellWidth <= 0) return
        val lp = indicator.layoutParams
        if (lp.width != cellWidth) {
            lp.width = cellWidth
            indicator.layoutParams = lp
        }
        indicator.translationX = position.coerceIn(0f, (menuCells.size - 1).toFloat()) * cellWidth
        val selected = kotlin.math.round(position).toInt().coerceIn(0, menuCells.size - 1)
        if (selected == lastMenuSelected && screen == 0) return
        lastMenuSelected = selected
        menuCells.forEachIndexed { idx, (iconView, labelView) ->
            val on = screen == 0 && idx == selected
            iconView.color = if (on) Palette.GOLD else Palette.MUTED
            iconView.invalidate()
            labelView.setTextColor(if (on) Palette.GOLD else Palette.MUTED)
            labelView.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun setPage(content: View, mainPager: TabPagerView? = null) {
        pager = mainPager
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        root.addView(header(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            maxOf(dp(MainLayout.HEADER_DP),
                (MainLayout.HEADER_DP * resources.configuration.fontScale).toInt()
                    .let { dp(it) })
        ))
        root.addView(content, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(bottomMenu(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(MainLayout.MENU_OUTER_DP)
        ))
        // fundo de show roxo com plateia atrás de tudo
        val shell = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        shell.addView(ConcertBackdrop(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        shell.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(shell)
        if (mainPager != null) {
            mainPager.onPageScrolled = { position ->
                // NUNCA construir página no meio do deslize (engasgo e
                // tela pipocando montada): só o indicador acompanha
                updateMenuIndicator(position)
            }
            mainPager.onPageSelected = { page ->
                ensurePageBuilt(page)
                mainTab = page
                updateMenuIndicator(page.toFloat())
                // vizinhas depois de assentar, p/ o próximo deslize
                mainPager.post {
                    ensurePageBuilt(page - 1); ensurePageBuilt(page + 1)
                }
                // Perfil busca estatísticas ao ENTRAR na aba (deslize ou menu)
                if (page == 3) fetchStatsAsync(force = false)
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun confirm(title: String, msg: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title).setMessage(msg)
            .setPositiveButton("Sim") { _, _ -> onYes() }
            .setNegativeButton("Não", null)
            .show()
    }

    // ---------- boas-vindas (registro vazio) ----------

    private fun showWelcome() {
        screen = -1
        pager = null
        val root = rootLayout()
        root.gravity = Gravity.CENTER
        root.addView(LogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(216), dp(132)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        root.addView(brandText(34).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(2))
        })
        root.addView(text(
            "Sua jornada musical em conquistas", 13, Palette.GOLD
        ).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(8)) })
        root.addView(text(
            "Seu registro de discografias ouvidas.\n" +
                "Comece do zero: adicione os artistas que você quer acompanhar, " +
                "marque as faixas ouvidas e conquiste Disco de Ouro e Platina.",
            15, Palette.MUTED
        ).apply { gravity = Gravity.CENTER; setPadding(dp(8), 0, dp(8), dp(10)) })
        root.addView(button("Começar do zero", Palette.GOLD, Color.parseColor("#3D2800")).apply {
            setOnClickListener {
                store.started = true; saveOrWarn()
                showMain(1)
                startBackground()
            }
        })
        root.addView(button("Importar backup", Palette.CARD2, Palette.TEXT).apply {
            setOnClickListener { importBackupPicker() }
        })
        val shell = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        shell.addView(ConcertBackdrop(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        shell.addView(ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT); isFillViewport = true; addView(root)
        }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(shell)
    }

    // ---------- abas principais ----------

    /**
     * Abas principais num pager: deslizar o dedo troca de aba e tocar no
     * menu inferior desliza animando até ela. [rebuild] força reconstruir
     * as páginas (dados novos: sync, refresh, voltar de outra tela);
     * sem ele, já estando nas abas, só desliza até a aba pedida.
     */
    private fun buildPageContent(tab: Int): LinearLayout = when (tab) {
        1 -> buildBandsPage()
        2 -> buildTrophiesPage()
        3 -> buildProfilePage()
        else -> buildHomePage()
    }

    /** Constrói a página só quando ela (ou a vizinha) vai aparecer. */
    private fun ensurePageBuilt(tab: Int) {
        if (tab !in 0..3 || pageHolders.size != 4) return
        if (builtPages[tab] && !dirtyPages[tab]) return
        builtPages[tab] = true
        dirtyPages[tab] = false
        pageHolders[tab].removeAllViews()
        pageHolders[tab].addView(
            scrollPage("main$tab", buildPageContent(tab)),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    private fun showMain(tab: Int, rebuild: Boolean = false) {
        val target = tab.coerceIn(0, 3)
        val existing = pager
        if (screen == 0 && existing != null && existing.isAttachedToWindow) {
            // já nas abas: menu vai DIRETO à aba; dados novos só
            // invalidam páginas (sem reconstruir pager/header/menu)
            enterScreen(0, -1, -1)
            mainTab = target
            if (rebuild || dataDirty) {
                for (i in dirtyPages.indices) dirtyPages[i] = true
                dataDirty = false
            }
            ensurePageBuilt(target)
            existing.goToPage(target, animate = true)
            existing.post {
                ensurePageBuilt(target - 1); ensurePageBuilt(target + 1)
            }
            if (target == 3) fetchStatsAsync(force = false)
            return
        }
        enterScreen(0, -1, -1)
        mainTab = target
        val cached = cachedPager
        if (cached != null && pageHolders.size == 4 && (rebuild || dataDirty)) {
            // dados mudaram: invalida páginas, reusa pager/header/menu
            // (reconstruir tudo a cada save travava a troca de aba)
            for (i in dirtyPages.indices) dirtyPages[i] = true
            dataDirty = false
            (cached.parent as? ViewGroup)?.removeView(cached)
            ensurePageBuilt(target)
            cached.setPages(pageHolders, target)
            setPage(cached, cached)
            cached.post {
                ensurePageBuilt(target - 1); ensurePageBuilt(target + 1)
            }
        } else if (!rebuild && !dataDirty && cached != null && pageHolders.size == 4) {
            // volta de álbuns/configurações: reusa o pager pronto
            (cached.parent as? ViewGroup)?.removeView(cached)
            ensurePageBuilt(target)
            cached.setPages(pageHolders, target)
            setPage(cached, cached)
        } else {
            dataDirty = false
            pageHolders.clear()
            for (i in 0..3) {
                builtPages[i] = false
                dirtyPages[i] = true
                pageHolders.add(FrameLayout(this).apply {
                    clipChildren = true; clipToPadding = true
                })
            }
            ensurePageBuilt(target)
            val newPager = TabPagerView(this)
            cachedPager = newPager
            newPager.setPages(pageHolders, target)
            setPage(newPager, newPager)
            // vizinhas depois do primeiro quadro, sem travar a troca
            newPager.post {
                ensurePageBuilt(target - 1); ensurePageBuilt(target + 1)
            }
        }
        if (target == 3) fetchStatsAsync(force = false)
    }

    private fun saveOrWarn(): Boolean {
        markAllPagesDirty()
        val ok = store.save()
        if (!ok) toast("Não consegui salvar o registro: ${store.lastSaveError ?: "erro"}")
        return ok
    }

    private fun nextTrophy(): Pair<Band, Album>? =
        store.bands.flatMap { b -> b.albums.map { b to it } }
            .filter { it.second.isStudio && !it.second.complete && it.second.tracks.isNotEmpty() }
            .maxWithOrNull(
                compareBy<Pair<Band, Album>> { it.second.pct }
                    .thenBy { -(it.second.tracks.size - it.second.heardCount) }
            )

    private fun totals(): Triple<Int, Int, Int> {
        val total = store.bands.sumOf { it.totalTracks }
        val heard = store.bands.sumOf { it.heardTracks }
        return Triple(heard, total, pctOf(heard, total))
    }

    private fun buildHomePage(): LinearLayout {
        val root = rootLayout()
        val (heard, total, pct) = totals()
        // card da coleção sobre a arte de show
        val hero = ConcertFrame(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        val heroCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        heroCol.addView(text("Sua coleção musical", 15, Palette.MUTED))
        if (store.bands.isEmpty()) {
            heroCol.addView(text(
                "Nenhum artista ainda. Adicione o primeiro em Bandas.",
                17, Palette.TEXT, true
            ).apply { setPadding(0, dp(6), 0, 0) })
        } else {
            val big = SpannableString("$heard de $total faixas ouvidas")
            val heardEnd = heard.toString().length
            val totalStart = heardEnd + 4
            big.setSpan(ForegroundColorSpan(Palette.GOLD), 0, heardEnd,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            big.setSpan(ForegroundColorSpan(Palette.GOLD), totalStart,
                totalStart + total.toString().length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            heroCol.addView(TextView(this).apply {
                text = big; textSize = 21f; setTextColor(Palette.TEXT)
                typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(6), 0, 0)
            })
            heroCol.addView(text(
                "Continue explorando!", 14, Palette.MUTED
            ).apply { setPadding(0, dp(4), 0, 0) })
        }
        heroRow.addView(heroCol)
        val ringDp = if (resources.configuration.screenWidthDp in 1..359) 88
            else VisualDesign.RING_DP
        heroRow.addView(RingView(this, pct).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ringDp), dp(ringDp))
        })
        hero.addView(heroRow)
        root.addView(hero)

        if (store.bands.isEmpty()) {
            root.addView(button("+ Adicionar meu primeiro artista", Palette.GOLD,
                Color.parseColor("#3D2800")).apply {
                setOnClickListener { chooseAddBand() }
            })
        }

        // Continue de onde parou: álbum em andamento mais avançado
        val cont = store.bands.flatMap { b -> b.albums.map { b to it } }
            .filter { it.second.isStudio && it.second.heardCount in 1 until it.second.tracks.size }
            .maxByOrNull { it.second.pct }
        if (cont != null) {
            val (band, album) = cont
            root.addView(sectionTitle("play", "Continue de onde parou"))
            val c = card()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(coverView(albumCoverFile(band, album), album.title, 64))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(text(album.title, 17, Palette.TEXT, true))
            col.addView(text("${band.name} · ${album.heardCount}/${album.tracks.size} faixas",
                13, Palette.MUTED))
            val next = album.tracks.firstOrNull { !it.heard }
            if (next != null) col.addView(text("Próxima: ${next.title}", 13, Palette.GOLD))
            row.addView(col)
            row.addView(text("${album.pct}%", 16, Palette.BLUE, true))
            c.addView(row)
            c.addView(BarView(this, album.pct, Palette.GOLD).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                ).apply { topMargin = dp(10) }
            })
            c.setOnClickListener {
                showTracks(store.bands.indexOf(band), band.albums.indexOf(album))
            }
            root.addView(c)
        }

        // Sala de Troféus resumida
        val platinas = store.bands.filter { it.hasPlatina }
        val golds = store.bands.sumOf { it.goldCount }
        root.addView(sectionTitle("trophy", "Sala de Troféus", "Ver todos ›") { showMain(2) })
        val trophyCard = card(gold = platinas.isNotEmpty())
        if (platinas.isEmpty() && golds == 0) {
            trophyCard.addView(text(
                "Nenhum troféu ainda. Complete um álbum para ganhar o Disco de Ouro " +
                    "e a discografia inteira para a Platina.",
                14, Palette.MUTED
            ))
        } else {
            for (b in platinas) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(MedalView(this, null, bandImageFile(b), showName = false).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        dp(VisualDesign.MEDAL_HOME_DP), dp(116)
                    ).apply { rightMargin = dp(10) }
                })
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                col.addView(pill("♛ PLATINA"))
                col.addView(text(b.name, 18, Palette.TEXT, true).apply {
                    setPadding(0, dp(6), 0, 0); maxLines = 2
                })
                col.addView(text(
                    buildString {
                        append("Conquistada")
                        if (!b.trophyAt.isNullOrEmpty()) append(" em ${isoToBr(b.trophyAt)}")
                        if (!b.complete) append(" · Platina preservada · faltam EPs p/ completar de novo (${b.pct}%)")
                        else append(" · discografia completa!")
                    },
                    13, Palette.MUTED
                ))
                col.addView(outlineButton("⤴  Compartilhar conquista").apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
                    ).apply { topMargin = dp(8) }
                    setOnClickListener { shareAchievement(b, null) }
                })
                row.addView(col)
                row.setOnClickListener { celebrate(b, null) }
                trophyCard.addView(row)
            }
            trophyCard.addView(text(
                "$golds Disco(s) de Ouro · ${platinas.size} Platina(s)",
                14, Palette.MUTED
            ).apply { setPadding(0, dp(6), 0, 0) })
        }
        root.addView(trophyCard)
        // próximo troféu (mesma regra no Início e em Conquistas)
        val nextTrophy = nextTrophy()
        if (nextTrophy != null) {
            root.addView(sectionTitle("target", "Próximo troféu"))
            val nc = card()
            val nr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            nr.addView(coverView(albumCoverFile(nextTrophy.first, nextTrophy.second), nextTrophy.second.title, 62))
            val ncol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            ncol.addView(text(
                nextTrophy.second.title, 16, Palette.TEXT, true
            ).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            ncol.addView(text(
                nextTrophy.first.name, 13, Palette.MUTED
            ).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            ncol.addView(text(
                "Faltam ${nextTrophy.second.tracks.size - nextTrophy.second.heardCount} " +
                    "faixas para o Disco de Ouro",
                13, Palette.GOLD
            ))
            nr.addView(ncol)
            nr.addView(IconView(this, "chevron-right", Palette.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(26))
            })
            nc.addView(nr)
            nc.addView(BarView(this, nextTrophy.second.pct, Palette.GOLD).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                ).apply { topMargin = dp(10) }
            })
            nc.setOnClickListener {
                showTracks(
                    store.bands.indexOf(nextTrophy.first),
                    nextTrophy.first.albums.indexOf(nextTrophy.second)
                )
            }
            root.addView(nc)
        }

        // Descobertas (sempre visível)
        root.addView(sectionTitle("search", "Descobertas"))
        if (store.detected.isEmpty()) {
            val c = card()
            c.addView(text(
                "Quando você ouvir 5 ou mais músicas diferentes de um artista que " +
                    "não está no registro, ele aparece aqui para você decidir se adiciona. " +
                    "Nada entra sozinho.",
                14, Palette.MUTED
            ))
            // nunca em silêncio: se a sincronização não pode rodar ou
            // falhou, o motivo aparece aqui com o caminho para resolver
            when {
                !store.syncConfigured() -> {
                    c.addView(text(
                        "⚠ Sincronização parada: falta o usuário do " +
                            if (store.syncSource == "librefm") "Libre.fm"
                            else "ListenBrainz" +
                            ". Sem ele, as músicas ouvidas não chegam aqui.",
                        14, Palette.GOLD, true
                    ).apply { setPadding(0, dp(8), 0, 0) })
                    c.addView(button("Preencher nas configurações", Palette.GOLD,
                        Color.parseColor("#3D2800")).apply {
                        setOnClickListener { showSettings() }
                    })
                }
                store.lastSyncError.isNotEmpty() -> {
                    c.addView(text(
                        "⚠ Última sincronização falhou: ${store.lastSyncError}",
                        14, Palette.GOLD, true
                    ).apply { setPadding(0, dp(8), 0, 0) })
                    c.addView(button("Tentar sincronizar agora", Palette.GOLD,
                        Color.parseColor("#3D2800")).apply {
                        setOnClickListener { syncNow(silent = false) }
                    })
                }
                store.lastSync.isNotEmpty() -> c.addView(text(
                    "Última sincronização: ${store.lastSync} · " +
                        (if (store.syncSource == "librefm") "Libre.fm"
                        else "ListenBrainz") + " @${store.currentUser()}",
                    12, Palette.MUTED
                ).apply { setPadding(0, dp(8), 0, 0) })
            }
            root.addView(c)
        } else {
            for (d in store.detected) {
                val c = card()
                c.addView(text(d.name, 17, Palette.TEXT, true))
                c.addView(text(
                    "${d.count} músicas diferentes ouvidas: " +
                        d.trackTitles.take(5).joinToString(", ") +
                        if (d.trackTitles.size > 5) "…" else "",
                    13, Palette.MUTED
                ).apply { setPadding(0, dp(4), 0, dp(4)) })
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(button("Adicionar", Palette.GOLD, Color.parseColor("#3D2800")).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        rightMargin = dp(8)
                    }
                    setOnClickListener { addDetected(d) }
                })
                row.addView(button("Ignorar", Palette.CARD2, Palette.TEXT).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                    setOnClickListener {
                        store.ignoredArtists.add(normKey(d.name))
                        store.detected.remove(d)
                        saveOrWarn(); refreshCurrent()
                        toast("${d.name} ignorado. Não volta a aparecer.")
                    }
                })
                c.addView(row)
                root.addView(c)
            }
        }
        return root
    }

    private fun buildBandsPage(): LinearLayout {
        val root = rootLayout()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        row.addView(text("Bandas", 22, Palette.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(button("+ Adicionar banda", Color.parseColor("#1D5FD6"), Color.WHITE).apply {
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { chooseAddBand() }
        })
        root.addView(row)
        if (store.bands.isEmpty()) {
            val c = card()
            c.addView(text(
                "Nenhum artista no registro ainda.\n" +
                    "Toque em “+ Adicionar banda”, busque o artista e selecione: " +
                    "a discografia completa entra de uma vez, com capas e faixas.",
                15, Palette.MUTED
            ))
            root.addView(c)
        }
        store.bands.forEachIndexed { idx, band ->
            val c = card()
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(bandAvatar(band, 60))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val nameRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(text(band.name, 17, Palette.TEXT, true).apply {
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            nameRow.addView(text("${band.pct}%", 16,
                if (band.pct == 100) Palette.GOLD else Palette.BLUE, true))
            col.addView(nameRow)
            val nextAlbum = band.studioAlbums.firstOrNull { !it.complete }
            val nextTrack = nextAlbum?.tracks?.firstOrNull { !it.heard }
            if (nextAlbum != null && nextTrack != null) col.addView(text(
                "Próxima: ${nextTrack.title} — ${nextAlbum.title}",
                13, Palette.MUTED
            ).apply { maxLines = 1 })
            col.addView(text(
                "${band.heardTracks} de ${band.totalTracks} faixas · ${band.studioAlbums.size} álbuns",
                13, Palette.MUTED
            ))
            // conquistas resumidas do artista
            val wins = buildString {
                if (band.hasPlatina) append("Platina · ")
                if (band.goldCount > 0) append("${band.goldCount} Disco(s) de Ouro")
            }.trim().removeSuffix("·").trim()
            if (wins.isNotEmpty()) col.addView(text(wins, 13, Palette.GOLD))
            r.addView(col)
            r.addView(IconView(this, "chevron-right", Palette.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(26))
            })
            c.addView(r)
            c.addView(BarView(this, band.pct,
                if (band.pct == 100) Palette.GOLD else Palette.BLUE).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                ).apply { topMargin = dp(10) }
            })
            c.setOnClickListener { showAlbums(idx) }
            root.addView(c)
        }
        return root
    }

    private fun backRow(title: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(12))
        addView(text("‹ Voltar", 16, Palette.GOLD, true).apply {
            setPadding(0, dp(12), dp(14), dp(12))
            contentDescription = "Voltar"
            setOnClickListener { goBack() }
        })
        addView(text(title, 20, Palette.TEXT, true).apply {
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
    }

    private fun showAlbums(bandIdx: Int) {
        enterScreen(1, bandIdx, -1)
        val band = store.bands[bandIdx]
        val root = rootLayout()
        root.addView(backRow(band.name))
        val headFrame = ConcertFrame(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }
        val hr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        hr.addView(bandAvatar(band, 64))
        val hcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hcol.addView(text("${band.pct}% da discografia", 17, Palette.TEXT, true))
        hcol.addView(text(
            "${band.heardTracks} de ${band.totalTracks} faixas · ${band.studioAlbums.size} álbuns",
            13, Palette.MUTED
        ))
        if (band.hasPlatina) hcol.addView(text(
            buildString {
                append("Platina conquistada")
                if (!band.trophyAt.isNullOrEmpty()) append(" em ${isoToBr(band.trophyAt)}")
                if (!band.complete) append(" · Platina preservada · EPs novos p/ completar de novo")
            },
            13, Palette.GOLD))
        hr.addView(hcol)
        head.addView(hr)
        head.addView(BarView(this, band.pct,
            if (band.pct == 100) Palette.GOLD else Palette.BLUE).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
            ).apply { topMargin = dp(10) }
        })
        headFrame.addView(head)
        root.addView(headFrame)

        if (band.studioAlbums.isEmpty()) {
            val c = card()
            c.addView(text(
                "Discografia ainda não carregada. Conecte-se à internet e toque " +
                    "em atualizar, ou adicione álbuns manualmente.",
                14, Palette.MUTED
            ))
            c.addView(button("Atualizar discografia e capas", Palette.CARD2, Palette.TEXT).apply {
                setOnClickListener { autoCompleteAsync(force = true) }
            })
            root.addView(c)
        }
        // discografia exibida: só álbuns de estúdio + EPs oficiais
        // (especial não aparece; Ouro já ganho fica em Conquistas)
        band.albums.withIndex().filter { it.value.isStudio }
            .forEach { (aIdx, album) ->
            val c = card()
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(coverView(albumCoverFile(band, album), album.title, 60))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(text(album.title, 16, Palette.TEXT, true).apply { maxLines = 2 })
            col.addView(text(
                (if (album.year > 0) "${album.year} · " else "") +
                    "${album.heardCount}/${album.tracks.size} faixas",
                13, Palette.MUTED
            ))
            if (album.hasGold) col.addView(text("Disco de Ouro", 13, Palette.GOLD))
            r.addView(col)
            if (album.hasGold) {
                r.addView(TrophyIconView(this, false,
                    null, existingFile(album.cover), bandImageFile(band)).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(48))
                })
            }
            r.addView(text("${album.pct}%", 15,
                if (album.pct == 100) Palette.GOLD else Palette.BLUE, true))
            c.addView(r)
            c.addView(BarView(this, album.pct,
                if (album.pct == 100) Palette.GOLD else Palette.BLUE).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                ).apply { topMargin = dp(10) }
            })
            c.setOnClickListener { showTracks(bandIdx, aIdx) }
            c.setOnLongClickListener {
                confirm("Remover álbum?",
                    "Remover “${album.title}” do registro? Ele não volta sozinho.") {
                    store.removedItems.add("${normKey(band.name)}|${albumIdentityKey(album.title)}")
                    band.albums.remove(album)
                    saveOrWarn(); refreshCurrent()
                }
                true
            }
            root.addView(c)
        }
        root.addView(button("Remover banda do registro", Color.parseColor("#3A1220"),
            Color.parseColor("#FF8FA3")).apply {
            setOnClickListener {
                confirm("Remover banda?",
                    "Remover ${band.name} e toda a discografia do registro?") {
                    store.bands.remove(band)
                    // não volta sozinha como Descoberta no próximo sync
                    store.ignoredArtists.add(normKey(band.name))
                    store.detected.removeAll { normKey(it.name) == normKey(band.name) }
                    saveOrWarn()
                    navStack.clear(); showMain(1)
                    toast("${band.name} removida do registro.")
                }
            }
        })
        setPage(scrollPage("albums-${slug(band.name)}", root))
    }

    private fun showTracks(bandIdx: Int, albumIdx: Int) {
        enterScreen(2, bandIdx, albumIdx)
        val band = store.bands[bandIdx]
        val album = band.albums[albumIdx]
        val root = rootLayout()
        root.addView(backRow(album.title))
        val head = ConcertFrame(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val hr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        hr.addView(coverView(albumCoverFile(band, album), album.title, 84))
        val hcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hcol.addView(text(album.title, 19, Palette.TEXT, true))
        hcol.addView(text(
            band.name + if (album.year > 0) " · ${album.year}" else "", 14, Palette.MUTED))
        hcol.addView(text("${album.heardCount}/${album.tracks.size} faixas · ${album.pct}%",
            14, if (album.pct == 100) Palette.GOLD else Palette.BLUE, true))
        if (album.earned) hcol.addView(text(
            "Disco de Ouro" + if (!album.trophyAt.isNullOrEmpty())
                " · ${isoToBr(album.trophyAt)}" else "", 13, Palette.GOLD))
        hr.addView(hcol)
        head.addView(hr)
        root.addView(head)
        root.addView(text(
            "Toque na faixa para marcar como ouvida. O botão dourado abre a música " +
                "no seu serviço de streaming, sem marcar nada.",
            12, Palette.MUTED
        ).apply { setPadding(0, 0, 0, dp(10)) })

        album.tracks.forEachIndexed { tIdx, track ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = gradientBg(
                    if (track.heard) intArrayOf(
                        Color.parseColor("#241254"), Color.parseColor("#150B30")
                    ) else intArrayOf(Palette.CARD, Color.parseColor("#0D0620")),
                    16, if (track.heard) Palette.GOLD_DARK else Palette.BORDER
                )
                elevation = 0f
                setPadding(dp(12), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            row.addView(text("${tIdx + 1}", 13, Palette.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(text(track.title, 15,
                if (track.heard) Palette.MUTED else Palette.TEXT).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (track.heard) row.addView(IconView(this, "check", Palette.GOLD).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    rightMargin = dp(6)
                }
            })
            val play = FrameLayout(this).apply {
                background = goldBg(24)
                elevation = 0f
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                contentDescription = "Ouvir ${track.title} no serviço de streaming"
                foreground = ripple()
                setOnClickListener { playTrack(band.name, track.title) }
            }
            play.addView(IconView(this, "play", Color.parseColor("#3D2800")).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
            row.addView(play)
            row.setOnClickListener { toggleTrack(band, album, track) }
            root.addView(row)
        }
        if (album.tracks.isEmpty()) {
            val c = card()
            c.addView(text("Faixas ainda não carregadas para este álbum.", 14, Palette.MUTED))
            c.addView(button("Atualizar discografia e capas", Palette.CARD2, Palette.TEXT).apply {
                setOnClickListener { autoCompleteAsync(force = true) }
            })
            root.addView(c)
        }
        setPage(scrollPage("tracks-${slug(band.name)}-${slug(album.title)}", root))
    }

    private fun toggleTrack(band: Band, album: Album, track: Track) {
        val wins = mutableListOf<Album?>()
        synchronized(store.lock) {
            val wasAlbum = album.complete
            val wasBand = band.complete
            track.heard = !track.heard
            track.manualOff = !track.heard
            if (album.complete && !wasAlbum) {
                if (album.trophyAt == null) album.trophyAt = todayIso()
                wins.add(album)
            }
            if (band.complete && !wasBand) {
                if (band.trophyAt == null) band.trophyAt = todayIso()
                wins.add(null)
            }
        }
        saveOrWarn()
        refreshCurrent()
        // álbum + discografia juntos: celebra os DOIS, em sequência
        for (w in wins) celebrationQueue.add(band to w)
        if (celebrationQueue.isNotEmpty() && !celebrating) showNextCelebration()
    }

    private fun playTrack(bandName: String, trackTitle: String) {
        val q = Uri.encode("$bandName $trackTitle")
        try {
            when (store.streamingService) {
                "spotify" -> startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://open.spotify.com/search/$q")))
                "ytmusic" -> startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://music.youtube.com/search?q=$q")))
                else -> {
                    val intent = Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://music.youtube.com/search?q=$q"))
                        .setPackage("moe.rukamori.archivetune")
                    try { startActivity(intent) }
                    catch (e: Exception) {
                        startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://music.youtube.com/search?q=$q")))
                    }
                }
            }
        } catch (e: Exception) {
            toast("Não consegui abrir o serviço de streaming.")
        }
    }

    // ---------- Conquistas ----------

    private fun buildTrophiesPage(): LinearLayout {
        val root = rootLayout()
        root.addView(text("Conquistas", 22, Palette.TEXT, true).apply {
            setPadding(0, 0, 0, dp(4))
        })
        val platinas = store.bands.filter { it.hasPlatina }
        val golds = store.bands.flatMap { b -> b.albums.filter { it.hasGold }.map { b to it } }
        // Platina em destaque: card COMPACTO em linha (v2.4.0) —
        // disco com capa lateral à esquerda, informações à direita.
        // Antes cada Platina ocupava praticamente a tela inteira.
        for (b in platinas) {
            val frame = ConcertFrame(this, goldBorder = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                // sem elevação própria: nada passa por cima da lista
                // seguinte durante a rolagem (sobreposição v2.3.0)
                elevation = 0f
                clipChildren = true
                clipToPadding = true
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                clipChildren = true
            }
            row.addView(MedalView(this, null, bandImageFile(b), showName = false).apply {
                layoutParams = LinearLayout.LayoutParams(
                    dp(VisualDesign.MEDAL_TROPHIES_WIDTH_DP),
                    dp(VisualDesign.MEDAL_TROPHIES_HEIGHT_DP)
                ).apply { rightMargin = dp(12) }
                contentDescription = "Platina de ${b.name}"
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            col.addView(pill("♛ PLATINA"))
            col.addView(text(b.name, 20, Palette.TEXT, true).apply {
                setPadding(0, dp(8), 0, 0); maxLines = 2
            })
            col.addView(text(
                if (b.complete) "Discografia completa!"
                else "Platina preservada · faltam EPs p/ completar de novo (${b.pct}%)",
                13, Palette.GOLD))
            col.addView(text(
                "${b.studioAlbums.size} álbuns · ${b.totalTracks} faixas" +
                    if (!b.trophyAt.isNullOrEmpty()) " · ${isoToBr(b.trophyAt)}" else "",
                13, Palette.MUTED
            ))
            col.addView(outlineButton("⤴ Compartilhar").apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(44)
                ).apply { topMargin = dp(10) }
                setOnClickListener { shareAchievement(b, null) }
            })
            row.addView(col)
            row.setOnClickListener { celebrate(b, null) }
            frame.addView(row)
            root.addView(frame)
        }
        // próximo troféu (mesma regra no Início e em Conquistas)
        val nextTrophy = nextTrophy()
        if (nextTrophy != null) {
            root.addView(sectionTitle("target", "Próximo troféu"))
            val c = card()
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(coverView(albumCoverFile(nextTrophy.first, nextTrophy.second), nextTrophy.second.title, 56))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(text(nextTrophy.second.title, 16, Palette.TEXT, true).apply {
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                })
            col.addView(text(
                "${nextTrophy.first.name} · faltam " +
                    "${nextTrophy.second.tracks.size - nextTrophy.second.heardCount} faixa(s) " +
                    "para o Disco de Ouro",
                13, Palette.MUTED
            ))
            r.addView(col)
            r.addView(text("${nextTrophy.second.pct}%", 15, Palette.BLUE, true))
            c.addView(r)
            c.setOnClickListener {
                showTracks(store.bands.indexOf(nextTrophy.first),
                    nextTrophy.first.albums.indexOf(nextTrophy.second))
            }
            root.addView(c)
        }
        // Discos de Ouro recentes: 3 células cabem EXATAS na largura
        // útil (terceiro card nunca cortado, v2.4.0); o resto rola
        // na horizontal. Capa com reserva da foto da banda.
        if (golds.isNotEmpty()) {
            root.addView(sectionTitle("disc", "Discos de Ouro recentes"))
            val recent = golds.sortedByDescending { it.second.trophyAt ?: "" }.take(6)
            val cellDp = TrophyLayout.recentGoldCellDp(
                resources.configuration.screenWidthDp
            )
            val iconDp = TrophyLayout.recentGoldIconDp(
                resources.configuration.screenWidthDp
            )
            val scroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                clipToPadding = true
                clipChildren = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = true
            }
            for ((index, pair) in recent.withIndex()) {
                val (band, album) = pair
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    background = roundedBg(Palette.CARD, 16, Palette.BORDER)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    elevation = 0f
                    clipChildren = true
                    layoutParams = LinearLayout.LayoutParams(dp(cellDp),
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (index < recent.lastIndex) rightMargin = dp(10)
                    }
                    setOnClickListener { celebrate(band, album) }
                }
                cell.addView(TrophyIconView(this, false, null, existingFile(album.cover), bandImageFile(band)).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(iconDp), dp(iconDp + 12))
                    contentDescription = "Disco de Ouro de ${album.title}"
                })
                cell.addView(text(album.title, 13, Palette.TEXT, true).apply {
                    gravity = Gravity.CENTER; maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                })
                cell.addView(text(band.name, 12, Palette.MUTED).apply {
                    gravity = Gravity.CENTER; maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (!album.trophyAt.isNullOrEmpty())
                    cell.addView(text(isoToBr(album.trophyAt), 11, Palette.GOLD))
                row.addView(cell)
            }
            scroll.addView(row)
            root.addView(scroll)
        }
        // Prateleira resumida por banda: expande no lugar, sem pular p/ o topo
        root.addView(sectionTitle("music", "Prateleira por banda"))
        if (store.bands.isEmpty()) {
            val c = card()
            c.addView(text(
                "Nenhuma banda ainda. Adicione artistas em Bandas para começar a colecionar troféus.",
                14, Palette.MUTED
            ))
            root.addView(c)
        }
        for (band in store.bands) {
            val c = card()
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            header.addView(bandAvatar(band, 48))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(text(band.name, 16, Palette.TEXT, true))
            val summary = buildString {
                append("${band.studioAlbums.size} álbuns · ${band.pct}%")
                if (band.hasPlatina) append(" · Platina")
                if (band.goldCount > 0) append(" · ${band.goldCount} Disco(s) de Ouro")
            }
            col.addView(text(summary, 13, Palette.MUTED))
            header.addView(col)
            val chevron = IconView(this, "chevron-down", Palette.MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(26))
                rotation = if (expandedShelf.contains(band.name)) 180f else 0f
            }
            header.addView(chevron)
            c.addView(header)
            // detalhe construído sob demanda; expandir só mostra/esconde
            val detail = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (expandedShelf.contains(band.name)) View.VISIBLE else View.GONE
                setPadding(0, dp(10), 0, 0)
            }
            var detailBuilt = false
            fun buildDetail() {
                if (detailBuilt) return
                detailBuilt = true
                if (band.hasPlatina) {
                    val r = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    r.addView(TrophyIconView(this@MainActivity, true, null, bandImageFile(band)).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                            rightMargin = dp(10)
                        }
                    })
                    val dc = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                    }
                    dc.addView(text(
                        if (band.complete) "Platina — discografia completa"
                        else "Platina preservada — EPs p/ completar de novo",
                        14, Palette.GOLD, true))
                    if (!band.trophyAt.isNullOrEmpty())
                        dc.addView(text(isoToBr(band.trophyAt), 12, Palette.MUTED))
                    r.addView(dc)
                    r.setOnClickListener { celebrate(band, null) }
                    detail.addView(r)
                }
                // prateleira: só estúdio + EP oficial (especial não
                // aparece); Disco de Ouro já ganho é preservado
                for (album in band.albums.filter { it.isStudio || it.hasGold }) {
                    val r = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(5), 0, dp(5))
                    }
                    if (album.hasGold) {
                        r.addView(TrophyIconView(this@MainActivity, false, null, existingFile(album.cover), bandImageFile(band)).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(40), dp(48)).apply {
                                rightMargin = dp(10)
                            }
                        })
                    } else {
                        r.addView(coverView(albumCoverFile(band, album), album.title, 40))
                    }
                    val dc = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        )
                    }
                    dc.addView(text(album.title, 14, Palette.TEXT, album.hasGold).apply {
                        maxLines = 2
                    })
                    dc.addView(text(
                        when {
                            album.hasGold -> "Disco de Ouro" +
                                if (!album.trophyAt.isNullOrEmpty())
                                    " · ${isoToBr(album.trophyAt)}" else ""
                            else -> "${album.heardCount}/${album.tracks.size} faixas"
                        },
                        12, if (album.hasGold) Palette.GOLD else Palette.MUTED
                    ))
                    r.addView(dc)
                    r.addView(text("${album.pct}%", 13,
                        if (album.pct == 100) Palette.GOLD else Palette.BLUE, true))
                    r.setOnClickListener {
                        showTracks(store.bands.indexOf(band), band.albums.indexOf(album))
                    }
                    r.setOnLongClickListener {
                        if (album.hasGold) celebrate(band, album)
                        true
                    }
                    detail.addView(r)
                }
                if (band.studioAlbums.isEmpty())
                    detail.addView(text("Sem álbuns carregados ainda.", 13, Palette.MUTED))
            }
            if (detail.visibility == View.VISIBLE) buildDetail()
            c.addView(detail)
            header.setOnClickListener {
                // só mostra/esconde o detalhe: a página NÃO reconstrói nem pula
                if (detail.visibility == View.VISIBLE) {
                    detail.visibility = View.GONE
                    expandedShelf.remove(band.name)
                    chevron.animate().rotation(0f).setDuration(180).start()
                } else {
                    buildDetail()
                    detail.visibility = View.VISIBLE
                    expandedShelf.add(band.name)
                    chevron.animate().rotation(180f).setDuration(180).start()
                }
            }
            root.addView(c)
        }
        return root
    }

    // ---------- Perfil (só estatísticas) ----------

    private fun buildProfilePage(): LinearLayout {
        val root = rootLayout()
        val (heard, total, pct) = totals()
        val stats = try {
            if (store.statsJson.isNotEmpty()) {
                val parsed = JSONObject(store.statsJson)
                // estatísticas de outra fonte/usuário não são rotuladas como atuais
                if (parsed.optString("source") == store.syncSource &&
                    parsed.optString("user") == store.currentUser()
                ) parsed else null
            } else null
        } catch (e: Exception) { null }
        // avatar + nome
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, dp(6))
        }
        head.addView(LogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(150), dp(92))
        })
        val userLabel = when {
            store.syncSource == "librefm" && store.libreUser.isNotBlank() -> "@${store.libreUser}"
            store.lbUser.isNotBlank() -> "@${store.lbUser}"
            else -> "Meu perfil"
        }
        head.addView(text(userLabel, 19, Palette.TEXT, true).apply {
            setPadding(0, dp(8), 0, 0)
        })
        head.addView(text(
            when {
                store.syncSource == "librefm" && store.libreUser.isNotBlank() ->
                    "Estatísticas do Libre.fm · @${store.libreUser}"
                store.lbUser.isNotBlank() ->
                    "Estatísticas do ListenBrainz · @${store.lbUser}"
                else -> "Conecte ListenBrainz ou Libre.fm nas configurações"
            },
            13, Palette.MUTED
        ).apply { gravity = Gravity.CENTER })
        // janela honesta: conta nova = histórico curto, média é do período
        val firstAt = stats?.optLong("firstListenAt", 0) ?: 0
        val spanDays = stats?.optInt("avgSpanDays", 0) ?: 0
        if (firstAt > 0) {
            val fmt = SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR"))
            head.addView(text(
                "Histórico desde ${fmt.format(Date(firstAt * 1000))}" +
                    if (spanDays > 0) " · média calculada nesse período" else "",
                12, Palette.MUTED
            ).apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) })
        }
        root.addView(head)
        // grade de números
        val totalListens = stats?.optInt("totalListens", 0) ?: 0
        val durationMs = stats?.optLong("durationMs", 0) ?: 0
        val numbers = listOf(
            "Músicas ouvidas" to if (totalListens > 0) "$totalListens" else "—",
            "Faixas no registro" to "$heard/$total",
            "Coleção" to "$pct%",
            // Libre.fm não manda duração: em vez de "—" eterno, dias ativos
            (if (durationMs > 0) "Tempo ouvindo" else "Dias ouvindo") to
                if (durationMs > 0) {
                    val min = durationMs / 60000
                    if (min >= 60) "${min / 60}h${(min % 60).toString().padStart(2, '0')}"
                    else "${min}min"
                } else (stats?.optInt("activeDays", 0)?.takeIf { it > 0 }?.toString() ?: "—"),
            "Artistas distintos" to
                (stats?.optInt("distinctArtists", 0)?.takeIf { it > 0 }?.toString() ?: "—"),
            "Álbuns distintos" to
                (stats?.optInt("distinctAlbums", 0)?.takeIf { it > 0 }?.toString() ?: "—"),
            "Músicas distintas" to
                (stats?.optInt("distinctTracks", 0)?.takeIf { it > 0 }?.toString() ?: "—"),
            (if ((stats?.optInt("avgSpanDays", 0) ?: 0) > 0)
                "Média/dia (${stats!!.optInt("avgSpanDays")}d)" else "Média por dia") to
                (stats?.optDouble("avgPerDay", 0.0)?.takeIf { it > 0 }
                    ?.let { "%.1f".format(it).replace(".", ",") } ?: "—")
        )
        for (chunk in numbers.chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, value) in chunk) {
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    background = cardBg()
                    elevation = 0f
                    setPadding(dp(10), dp(14), dp(10), dp(14))
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        rightMargin = dp(6); leftMargin = dp(6); bottomMargin = dp(12)
                    }
                }
                cell.addView(text(value, 22, Palette.GOLD, true))
                cell.addView(text(label, 12, Palette.MUTED).apply { gravity = Gravity.CENTER })
                row.addView(cell)
            }
            root.addView(row)
        }
        // gênero mais ouvido
        val genre = stats?.optString("genre", "") ?: ""
        if (genre.isNotEmpty()) {
            val c = card()
            c.addView(text(
                if (stats?.optBoolean("genreSpecific", false) == true)
                    "SUBGÊNERO MAIS OUVIDO" else "GÊNERO MAIS OUVIDO",
                11, Palette.MUTED, true
            ))
            c.addView(text(genre, 19, Palette.TEXT, true).apply {
                setPadding(0, dp(4), 0, dp(8))
            })
            c.addView(BarView(this, stats?.optInt("genrePct", 100) ?: 100, Palette.GOLD).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                )
            })
            root.addView(c)
        }
        // gráficos e rankings (Perfil completo igual ao Muse)
        if (stats != null) {
            val days = stats.optJSONArray("listensByDay")
            if (days != null && days.length() > 0) {
                root.addView(sectionTitle("chart", "Escutas por dia"))
                val c = card()
                val values = (0 until days.length()).map {
                    days.optJSONObject(it)?.optInt("count", 0) ?: 0
                }
                val labels = (0 until days.length()).map {
                    days.optJSONObject(it)?.optString("label", "") ?: ""
                }
                c.addView(ColumnChartView(this, values, labels).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(150)
                    )
                    contentDescription = "Gráfico de escutas dos últimos 14 dias"
                })
                c.addView(text(
                    if ((stats.optInt("avgSpanDays", 0)) in 1..13)
                        "Histórico curto: o gráfico enche conforme você ouve · últimos 14 dias"
                    else "Últimos 14 dias · fonte de sincronização",
                    12, Palette.MUTED).apply { setPadding(0, dp(6), 0, 0) })
                root.addView(c)
            }
            fun rankingCard(title: String, key: String, withArtist: Boolean) {
                val arr = stats.optJSONArray(key) ?: return
                if (arr.length() == 0) return
                root.addView(sectionTitle("music", title))
                val c = card()
                val maxC = maxOf(1, (0 until arr.length()).maxOf {
                    arr.optJSONObject(it)?.optInt("count", 0) ?: 0
                })
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "")
                    val artist = o.optString("artist", "")
                    val count = o.optInt("count", 0)
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(5), 0, dp(5))
                    }
                    row.addView(text("${i + 1}º", 13, Palette.GOLD, true).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34),
                            ViewGroup.LayoutParams.WRAP_CONTENT)
                    })
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(text(
                        if (withArtist && artist.isNotEmpty()) "$name — $artist" else name,
                        14, Palette.TEXT, true
                    ).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                    col.addView(BarView(this, count * 100 / maxC, Palette.GOLD).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                        ).apply { topMargin = dp(4) }
                    })
                    row.addView(col)
                    row.addView(text("${count}x", 13, Palette.GOLD, true).apply {
                        setPadding(dp(8), 0, 0, 0)
                    })
                    c.addView(row)
                }
                root.addView(c)
            }
            // distribuição de subgêneros com barras e %
            val genres = stats.optJSONArray("genres")
            if (genres != null && genres.length() > 1) {
                root.addView(sectionTitle("disc", "Subgêneros que você ouve"))
                val c = card()
                for (i in 0 until genres.length()) {
                    val o = genres.optJSONObject(i) ?: continue
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(5), 0, dp(5))
                    }
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(text(o.optString("name", ""), 14, Palette.TEXT, true))
                    col.addView(BarView(this, o.optInt("pct", 0), Palette.PURPLE).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                        ).apply { topMargin = dp(4) }
                    })
                    row.addView(col)
                    row.addView(text("${o.optInt("pct", 0)}%", 13, Palette.GOLD, true)
                        .apply { setPadding(dp(8), 0, 0, 0) })
                    c.addView(row)
                }
                root.addView(c)
            }
            rankingCard("Artistas mais ouvidos", "topArtists", false)
            rankingCard("Álbuns mais ouvidos", "topAlbums", true)
            rankingCard("Músicas mais ouvidas", "topTracks", true)
        }
        // tops com imagem
        fun topRow(label: String, thumb: View, value: String, count: Int): LinearLayout {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            r.addView(thumb)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(text(label, 11, Palette.MUTED, true))
            col.addView(text(value, 16, Palette.TEXT, true).apply { maxLines = 2 })
            r.addView(col)
            if (count > 0) r.addView(text("${count}x", 14, Palette.GOLD, true))
            return r
        }
        if (stats != null) {
            val top = card()
            var any = false
            val topArtist = stats.optString("topArtist", "")
            if (topArtist.isNotEmpty()) {
                any = true
                val tb = store.bands.firstOrNull { normKey(it.name) == normKey(topArtist) }
                top.addView(topRow("BANDA MAIS OUVIDA",
                    if (tb != null) bandAvatar(tb, 56) else coverView(null, topArtist, 56, round = true),
                    topArtist, stats.optInt("topArtistCount", 0)))
            }
            val topAlbum = stats.optString("topAlbumTitle", "")
            if (topAlbum.isNotEmpty()) {
                any = true
                val albArtist = stats.optString("topAlbumArtist", "")
                val ab = store.bands.firstOrNull { normKey(it.name) == normKey(albArtist) }
                val alb = ab?.albums?.firstOrNull { normKey(it.title) == normKey(topAlbum) }
                top.addView(topRow("ÁLBUM MAIS OUVIDO",
                    coverView(alb?.let { albumCoverFile(ab!!, it) } ?: ab?.let { bandImageFile(it) }, topAlbum, 56),
                    if (albArtist.isEmpty()) topAlbum else "$topAlbum — $albArtist",
                    stats.optInt("topAlbumCount", 0)))
            }
            val topTrack = stats.optString("topTrackTitle", "")
            if (topTrack.isNotEmpty()) {
                any = true
                val trkArtist = stats.optString("topTrackArtist", "")
                val kb = store.bands.firstOrNull { normKey(it.name) == normKey(trkArtist) }
                // capa do álbum da música (registro ou fonte); sem álbum, foto da banda
                val trkAlbumName = stats.optString("topTrackAlbum", "")
                val trkAlbum = kb?.albums?.firstOrNull {
                    normKey(it.title) == normKey(trkAlbumName) ||
                        it.tracks.any { t -> trackKey(t.title) == trackKey(topTrack) }
                }
                top.addView(topRow("MÚSICA MAIS OUVIDA",
                    when {
                        trkAlbum != null && kb != null ->
                            coverView(albumCoverFile(kb, trkAlbum), trkAlbum.title, 56)
                        kb != null -> bandAvatar(kb, 56)
                        else -> coverView(null, topTrack, 56)
                    },
                    if (trkArtist.isEmpty()) topTrack else "$topTrack — $trkArtist",
                    stats.optInt("topTrackCount", 0)))
            }
            if (any) root.addView(top)
        } else if (store.syncConfigured()) {
            val c = card()
            c.addView(text("Carregando estatísticas da fonte de sincronização…", 14, Palette.MUTED))
            root.addView(c)
        }
        // progresso por banda
        root.addView(sectionTitle("chart", "Progresso por banda"))
        if (store.bands.isEmpty()) {
            val c = card()
            c.addView(text("Nenhuma banda ainda. Adicione artistas em Bandas.", 14, Palette.MUTED))
            root.addView(c)
        }
        for (band in store.bands) {
            val c = card()
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(bandAvatar(band, 52))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val nr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            nr.addView(text(band.name, 16, Palette.TEXT, true).apply {
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            nr.addView(text("${band.pct}%", 16,
                if (band.pct == 100) Palette.GOLD else Palette.BLUE, true))
            col.addView(nr)
            col.addView(text("${band.heardTracks} de ${band.totalTracks} faixas", 13, Palette.MUTED))
            r.addView(col)
            c.addView(r)
            c.addView(BarView(this, band.pct,
                if (band.pct == 100) Palette.GOLD else Palette.BLUE).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
                ).apply { topMargin = dp(10) }
            })
            root.addView(c)
        }
        return root
    }

    /**
     * Busca estatísticas UMA vez por entrada no Perfil (ou quando a fonte/
     * usuário muda ou o cache vence). Erro não re-dispara: nada aqui
     * reconstrói a página de um jeito que chame a busca de novo.
     */
    private fun fetchStatsAsync(force: Boolean) {
        if (!store.syncConfigured() || statsLoading) return
        val key = "${store.syncSource}|${store.currentUser()}"
        if (!force) {
            if (key == statsFetchKey) return
            try {
                val cached = JSONObject(store.statsJson)
                val at = cached.optLong("at", 0)
                if (cached.optString("source") == store.syncSource &&
                    cached.optString("user") == store.currentUser() &&
                    System.currentTimeMillis() - at < 30L * 60 * 1000
                ) { statsFetchKey = key; return }
            } catch (e: Exception) { /* recarrega */ }
        }
        statsFetchKey = key
        statsLoading = true
        Thread {
            var changed = false
            try {
                val (listens, total) = Sync.fetch(store, full = true)
                val fresh = Sync.buildStats(
                    listens, total, store.syncSource, store.currentUser()
                ).toString()
                // "at" muda sempre: compara o conteúdo, não o relógio
                val sameContent = try {
                    val a = JSONObject(fresh).apply { remove("at") }
                    val b = JSONObject(store.statsJson).apply { remove("at") }
                    a.toString() == b.toString()
                } catch (e: Exception) { false }
                if (!sameContent) {
                    store.statsJson = fresh
                    store.save()
                    changed = true
                }
            } catch (e: Exception) {
                android.util.Log.w("ZeraDisco", "fetchStats falhou", e)
            }
            statsLoading = false
            if (changed) postUi {
                dirtyPages[3] = true
                if (screen == 0 && mainTab == 3 && !celebrating) refreshCurrent()
            }
        }.start()
    }

    // ---------- Configurações ----------

    private fun inputField(hint: String, value: String, password: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            background = gradientBg(intArrayOf(Palette.CARD2, Color.parseColor("#120A24")), 14, Palette.BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            inputType = if (password)
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

    private fun choiceRow(
        options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        for ((value, label) in options) {
            val selected = value == current
            row.addView(button(label,
                if (selected) Palette.GOLD else Palette.CARD2,
                if (selected) Color.parseColor("#3D2800") else Palette.TEXT).apply {
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    rightMargin = dp(6); leftMargin = dp(6); topMargin = 0
                }
                setOnClickListener { onPick(value) }
            })
        }
        return row
    }

    private fun showSettings() {
        enterScreen(4, -1, -1)
        val root = rootLayout()
        root.addView(backRow("Configurações"))

        // Sincronização
        val sync = card()
        sync.addView(text("Sincronização", 18, Palette.TEXT, true))
        sync.addView(text(
            "Fonte do histórico de músicas ouvidas. O ArchiveTune envia para a " +
                "fonte e o ZeraDisco marca as faixas automaticamente.",
            13, Palette.MUTED
        ).apply { setPadding(0, dp(4), 0, 0) })
        sync.addView(choiceRow(
            listOf("listenbrainz" to "ListenBrainz", "librefm" to "Libre.fm"),
            store.syncSource
        ) { picked ->
            store.syncSource = picked; saveOrWarn(); refreshCurrent()
        })
        if (store.syncSource == "librefm") {
            val userInput = inputField(
                "Usuário do Libre.fm", settingsDrafts["librefm"] ?: store.libreUser
            )
            watchDraft(userInput, "librefm")
            sync.addView(userInput)
            sync.addView(text(
                "Conta grátis em libre.fm (código aberto, sem chave paga). " +
                    "No ArchiveTune, ligue o Libre.fm em Integrações com a mesma " +
                    "conta. Aqui vai só o usuário.",
                12, Palette.MUTED
            ).apply { setPadding(0, dp(8), 0, 0) })
            sync.addView(button("Salvar e sincronizar agora", Palette.GOLD,
                Color.parseColor("#3D2800")).apply {
                setOnClickListener {
                    store.libreUser = userInput.text.toString().trim()
                    settingsDrafts.remove("librefm"); settingsDraftDirty = false
                    statsFetchKey = ""
                    saveOrWarn()
                    if (store.syncConfigured()) syncNow(silent = false)
                    else toast("Preencha o usuário do Libre.fm.")
                }
            })
        } else {
            val userInput = inputField(
                "Usuário do ListenBrainz", settingsDrafts["listenbrainz"] ?: store.lbUser
            )
            watchDraft(userInput, "listenbrainz")
            sync.addView(userInput)
            sync.addView(text(
                "Token em listenbrainz.org/settings — cole o token só no " +
                    "ArchiveTune (Integrações → ListenBrainz). Aqui vai só o usuário.",
                12, Palette.MUTED
            ).apply { setPadding(0, dp(8), 0, 0) })
            sync.addView(button("Salvar e sincronizar agora", Palette.GOLD,
                Color.parseColor("#3D2800")).apply {
                setOnClickListener {
                    store.lbUser = userInput.text.toString().trim()
                    settingsDrafts.remove("listenbrainz"); settingsDraftDirty = false
                    statsFetchKey = ""
                    saveOrWarn()
                    if (store.syncConfigured()) syncNow(silent = false)
                    else toast("Preencha o usuário do ListenBrainz.")
                }
            })
        }
        if (store.lastSync.isNotEmpty())
            sync.addView(text("Última sincronização: ${store.lastSync}", 12, Palette.MUTED)
                .apply { setPadding(0, dp(8), 0, 0) })
        if (store.lastSyncError.isNotEmpty())
            sync.addView(text(
                "Última tentativa falhou: ${store.lastSyncError}",
                12, Color.parseColor("#FF8FA3")
            ).apply { setPadding(0, dp(6), 0, 0) })
        val autoCb = CheckBox(this).apply {
            text = "Sincronizar automaticamente (ao abrir e a cada 5 min)"
            setTextColor(Palette.TEXT)
            isChecked = store.autoSync
            setOnCheckedChangeListener { _, checked ->
                store.autoSync = checked; saveOrWarn()
            }
        }
        sync.addView(autoCb)
        if (store.ignoredArtists.isNotEmpty()) {
            sync.addView(button(
                "Limpar artistas ignorados (${store.ignoredArtists.size})",
                Palette.CARD2, Palette.TEXT
            ).apply {
                setOnClickListener {
                    store.ignoredArtists.clear(); saveOrWarn(); refreshCurrent()
                    toast("Artistas ignorados limpos.")
                }
            })
        }
        root.addView(sync)

        // Onde ouvir
        val play = card()
        play.addView(text("Onde ouvir", 18, Palette.TEXT, true))
        play.addView(text(
            "Serviço que o botão de play de cada faixa abre (não marca nada).",
            13, Palette.MUTED
        ).apply { setPadding(0, dp(4), 0, 0) })
        play.addView(choiceRow(
            listOf(
                "archivetune" to "ArchiveTune",
                "ytmusic" to "YouTube Music",
                "spotify" to "Spotify"
            ),
            store.streamingService
        ) { picked ->
            store.streamingService = picked; saveOrWarn(); refreshCurrent()
        })
        root.addView(play)

        // Capas/discografia
        val covers = card()
        covers.addView(text("Capas e discografia", 18, Palette.TEXT, true))
        covers.addView(text(
            "Atualização automática ao adicionar artistas e na sincronização. " +
                "Use o botão como reserva manual.",
            13, Palette.MUTED
        ).apply { setPadding(0, dp(4), 0, 0) })
        covers.addView(button("Atualizar capas agora", Palette.CARD2, Palette.TEXT).apply {
            setOnClickListener { autoCompleteAsync(force = true) }
        })
        root.addView(covers)

        // Backup
        val backup = card()
        backup.addView(text("Backup", 18, Palette.TEXT, true))
        backup.addView(button("Exportar backup (JSON)", Palette.CARD2, Palette.TEXT).apply {
            setOnClickListener { exportBackupPicker() }
        })
        backup.addView(button("Importar backup (JSON)", Palette.CARD2, Palette.TEXT).apply {
            setOnClickListener { importBackupPicker() }
        })
        root.addView(backup)

        // Sobre + apagar
        val about = card()
        about.addView(text("Sobre", 18, Palette.TEXT, true))
        val (heard, total, _) = totals()
        about.addView(text(
            "ZeraDisco $VERSION\n${store.bands.size} banda(s) · " +
                "${store.bands.sumOf { b -> b.albums.count { it.isStudio } }} álbuns de estúdio/EPs · $heard/$total faixas ouvidas",
            14, Palette.MUTED
        ).apply { setPadding(0, dp(4), 0, 0) })
        root.addView(about)

        root.addView(button("Apagar todos os dados", Color.parseColor("#3A1220"),
            Color.parseColor("#FF8FA3")).apply {
            setOnClickListener {
                confirm("Apagar dados?",
                    "Tem certeza? Todo o registro, usuários de sincronização, " +
                        "estatísticas e capas serão apagados deste celular.") {
                    store.wipeAll()
                    settingsDrafts.clear(); settingsDraftDirty = false
                    statsFetchKey = ""
                    expandedShelf.clear(); savedScroll.clear()
                    navStack.clear(); showWelcome()
                    toast("Dados apagados. Registro vazio.")
                }
            }
        })
        setPage(scrollPage("settings", root))
    }

    // ---------- adicionar artista ----------

    private fun chooseAddBand() {
        val input = inputField("Nome do artista", "")
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Adicionar banda")
            .setMessage("Busque e selecione o artista. A discografia completa entra de uma vez.")
            .setView(container)
            .setPositiveButton("Buscar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.setOnShowListener {
            input.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isEmpty()) { toast("Digite o nome do artista."); return@setOnClickListener }
                dialog.dismiss()
                searchAndPick(q)
            }
        }
        dialog.show()
    }

    private fun progressDialog(title: String): Pair<AlertDialog, TextView> {
        val msg = text("Aguarde…", 14, Palette.MUTED)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(16))
            addView(ProgressBar(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            })
            addView(msg.apply {
                gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
            })
        }
        importCancelled = false
        val dialog = AlertDialog.Builder(this)
            .setTitle(title).setView(container).setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> importCancelled = true }
            .create()
        dialog.show()
        return dialog to msg
    }

    private fun searchAndPick(query: String) {
        val (dialog, msg) = progressDialog("Buscando artista")
        msg.text = "Buscando “$query”…"
        Thread {
            var hits: List<Import.ArtistHit> = emptyList()
            var error: String? = null
            try { hits = Import.searchArtists(query) }
            catch (e: Exception) { error = e.message }
            postUi {
                dialog.dismiss()
                when {
                    error != null -> toast(
                        "Não consegui buscar (sem conexão?): $error"
                    )
                    hits.isEmpty() -> toast("Nenhum artista encontrado para “$query”.")
                    else -> {
                        val labels = hits.map {
                            if (it.detail.isEmpty()) it.name else "${it.name} — ${it.detail}"
                        }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("Selecione o artista")
                            .setItems(labels) { _, which -> importPicked(hits[which]) }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                }
            }
        }.start()
    }

    private fun importPicked(hit: Import.ArtistHit) {
        if (store.bands.any { normKey(it.name) == normKey(hit.name) }) {
            toast("${hit.name} já está no registro.")
            return
        }
        val (dialog, msg) = progressDialog("Adicionando ${hit.name}")
        Thread {
            var band: Band? = null
            var error: String? = null
            try {
                band = Import.importBand(this, hit, { step ->
                    postUi { msg.text = step }
                }) { importCancelled }
            } catch (e: Import.Cancelled) { error = "importação cancelada" }
            catch (e: Exception) { error = e.message }
            postUi {
                dialog.dismiss()
                if (band == null) {
                    toast("Não consegui importar ${hit.name}. ${error ?: ""}")
                    return@postUi
                }
                synchronized(store.lock) {
                    store.bands.add(band)
                    store.detected.removeAll { normKey(it.name) == normKey(band.name) }
                    store.ignoredArtists.remove(normKey(band.name))
                }
                saveOrWarn()
                toast("${band.name} adicionada: ${band.studioAlbums.size} álbuns, " +
                    "${band.totalTracks} faixas.")
                navStack.clear()
                showAlbums(store.bands.lastIndex)
                // marca o que já foi ouvido na fonte, se configurada
                if (store.syncConfigured()) syncNow(silent = true)
            }
        }.start()
    }

    private fun addDetected(d: Detected) {
        // homônimo: se houver mais de um artista exato, o usuário escolhe
        val (dialog, msg) = progressDialog("Adicionando ${d.name}")
        msg.text = "Procurando ${d.name}…"
        Thread {
            var hits: List<Import.ArtistHit> = emptyList()
            try {
                hits = Import.searchArtists(d.name)
                    .filter { normKey(it.name) == normKey(d.name) }
            } catch (e: Exception) { /* segue */ }
            postUi {
                dialog.dismiss()
                when {
                    hits.size == 1 -> importPicked(hits[0])
                    hits.size > 1 -> {
                        val labels = hits.map {
                            if (it.detail.isEmpty()) it.name else "${it.name} — ${it.detail}"
                        }.toTypedArray()
                        AlertDialog.Builder(this)
                            .setTitle("Qual ${d.name}?")
                            .setItems(labels) { _, which -> importPicked(hits[which]) }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                    else -> searchAndPick(d.name)
                }
            }
        }.start()
    }

    // ---------- sincronização ----------

    private fun syncNow(silent: Boolean) {
        if (syncing) {
            if (!silent) toast("Sincronização já está rodando…")
            return
        }
        if (!store.syncConfigured()) {
            if (!silent) toast(
                "Sincronização sem usuário: preencha o usuário do " +
                    if (store.syncSource == "librefm") "Libre.fm" else "ListenBrainz" +
                    " nas configurações (engrenagem)."
            )
            return
        }
        syncing = true
        if (!silent) toast(
            "Sincronizando com " +
                if (store.syncSource == "librefm") "Libre.fm" else "ListenBrainz" +
                " (@${store.currentUser()})…"
        )
        // manual sempre leitura completa: Descobertas recalcula na hora
        val full = !silent ||
            System.currentTimeMillis() - store.lastFullSyncTs > 24L * 60 * 60 * 1000
        Thread {
            var result: Sync.Result? = null
            var error: String? = null
            try {
                val (listens, total) = Sync.fetch(store, full)
                result = Sync.applyListens(store, listens, fullWindow = full)
                // janela parcial não sobrescreve estatística mais completa
                val cachedTotal = try {
                    JSONObject(store.statsJson).optInt("totalListens", 0)
                } catch (e: Exception) { 0 }
                if (full || listens.size >= cachedTotal) {
                    store.statsJson = Sync.buildStats(
                        listens, total, store.syncSource, store.currentUser()
                    ).toString()
                }
                store.lastSync = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
                    .format(Date())
                store.lastSyncError = ""
                store.lastSyncTs = System.currentTimeMillis()
                if (full) store.lastFullSyncTs = System.currentTimeMillis()
                store.save()
            } catch (e: Exception) {
                error = e.message ?: "erro de rede"
                store.lastSyncError = error
                store.save()
            }
            syncing = false
            postUi {
                if (!silent) {
                    when {
                        error != null -> toast("Sincronização falhou: $error")
                        result != null -> toast(
                            "Sincronizado: ${result.totalListens} escuta(s) lida(s) · " +
                                "${result.marked} faixa(s) marcada(s)" +
                                if (result.detectedNames.isNotEmpty())
                                    " · Descobertas: " +
                                        result.detectedNames.joinToString(", ")
                                else " · nenhuma descoberta com 5+ músicas ainda"
                        )
                    }
                }
                val visibleChange = result != null &&
                    (result.marked > 0 || result.detectedNames.isNotEmpty())
                if (visibleChange) markAllPagesDirty()
                // sync silencioso sem mudança não reconstrói nada
                if ((!silent || visibleChange) && !celebrating &&
                    !(screen == 4 && settingsDraftDirty)
                ) refreshCurrent()
                autoCompleteAsync(force = false)
            }
        }.start()
    }

    private var autoCompleteRunning = false
    private var pendingCoverManual = false
    private var pendingCoverAfterImport = false
    private var coverProgressDialog: AlertDialog? = null
    private var coverProgressText: TextView? = null

    private fun missingCoverTotal(): Int =
        store.bands.sumOf { it.missingCoverCount { f -> Net.coverExists(this, f) } }

    /**
     * Progresso discreto e NÃO bloqueante (delay v2.2.4: diálogo modal
     * travava a tela por ~30s e reaparecia). Chip flutuante que não
     * intercepta toque; some sozinho no fim, sem diálogo repetido.
     */
    private var coverChip: TextView? = null
    private fun showCoverProgress(message: String) {
        val decor = window.decorView as? ViewGroup ?: return
        var chip = coverChip
        if (chip == null || chip.parent == null) {
            chip = text(message, 13, Palette.TEXT, true).apply {
                background = gradientBg(
                    intArrayOf(Color.parseColor("#2A1458"), Color.parseColor("#12082B")),
                    18, Palette.GOLD_DARK
                )
                setPadding(dp(16), dp(10), dp(16), dp(10))
                elevation = dp(10).toFloat()
                isClickable = false; isFocusable = false
            }
            coverChip = chip
            decor.addView(chip, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(104) })
        }
        chip.text = message
        chip.visibility = View.VISIBLE
    }

    private fun hideCoverProgress() {
        coverChip?.let { (it.parent as? ViewGroup)?.removeView(it) }
        coverChip = null
        coverProgressDialog?.dismiss()
        coverProgressDialog = null
        coverProgressText = null
    }

    /**
     * Completude automática (capas/fotos/discografia). Faltando capa, a
     * trava de 6h não segura a busca — backup importado sem os arquivos
     * (coverBlobKey/imageBlobKey do Muse) ganha as capas ao importar e,
     * se falhar, de novo ao abrir.
     *
     * Botão manual ([force]) NUNCA fica em silêncio: mostra progresso na
     * hora, avisa se já há uma busca rodando (e reporta no fim dela) e
     * termina com quantas capas entraram / nenhuma faltando / erro com
     * opção de tentar de novo.
     */
    private fun autoCompleteAsync(force: Boolean, afterImport: Boolean = false) {
        val manual = force
        if (store.bands.isEmpty()) {
            if (manual) toast("Nenhuma banda ainda: adicione um artista primeiro.")
            return
        }
        if (autoCompleteRunning) {
            if (manual) {
                pendingCoverManual = true
                if (afterImport) pendingCoverAfterImport = true
                showCoverProgress("Já estou buscando capas e fotos…")
            } else if (afterImport) {
                pendingCoverManual = true
                pendingCoverAfterImport = true
            }
            return
        }
        if (!force && store.discographyVersion >= 4 && missingCoverTotal() == 0 &&
            System.currentTimeMillis() - store.lastAutoCompleteTs < 6L * 60 * 60 * 1000
        ) return
        autoCompleteRunning = true
        if (manual) showCoverProgress("Buscando capas e fotos…")
        Thread {
            val result = try {
                Import.autoComplete(this, store, force) { message ->
                    if (manual) postUi { showCoverProgress(message) }
                }
            } catch (e: Exception) { Import.AutoResult(0, 1, 0, missingCoverTotal()) }
            // só marca "tentou" quando conseguiu: falha não bloqueia por 6h
            if (result.attempted == 0 || result.succeeded > 0) {
                store.lastAutoCompleteTs = System.currentTimeMillis()
            }
            if (result.changed > 0 || store.discographyVersion >= 4) store.save()
            autoCompleteRunning = false
            postUi {
                hideCoverProgress()
                // tela atualiza com as capas/fotos que chegaram (inclusive
                // o centro da medalha Platina, que usa a foto da banda)
                if (result.changed > 0) dataDirty = true
                if (result.changed > 0 && !celebrating &&
                    !(screen == 4 && settingsDraftDirty)
                ) refreshCurrent()
                // migração da discografia: avisa o que saiu/foi fundido
                if (result.specialsRemoved > 0 || result.duplicatesMerged > 0) {
                    toast(buildString {
                        if (result.specialsRemoved > 0) append(
                            "${result.specialsRemoved} lançamento(s) especial(is) " +
                                "saiu(ram) do registro")
                        if (result.duplicatesMerged > 0) {
                            if (isNotEmpty()) append("; ")
                            append("${result.duplicatesMerged} edição(ões) " +
                                "duplicada(s) fundida(s), sem perder marcações")
                        }
                        append(" — só álbuns de estúdio e EPs oficiais " +
                            "aparecem e contam. Cópia de segurança guardada.")
                    })
                }
                val reportManual = manual || pendingCoverManual
                val reportAfterImport = afterImport || pendingCoverAfterImport
                val hadPending = pendingCoverManual || pendingCoverAfterImport
                pendingCoverManual = false
                pendingCoverAfterImport = false
                // clique durante uma busca de fundo que não resolveu:
                // roda de novo forçado, com o feedback pedido
                if (hadPending && !manual && result.missingAfter > 0 && result.changed == 0) {
                    autoCompleteAsync(force = true, afterImport = reportAfterImport)
                    return@postUi
                }
                // abertura/fundo: silêncio (sem diálogo de capas);
                // manual/importação: um aviso curto, sem modal repetido
                if (reportManual || reportAfterImport) {
                    val failed = result.attempted > 0 && result.succeeded == 0
                    when (coverFeedbackAction(result.changed, result.missingAfter, failed)) {
                        "retry-toast" -> toast(
                            "Ainda faltam ${result.missingAfter} capa(s)/foto(s) " +
                                "nas fontes. Tente de novo depois em " +
                                "Configurações → Atualizar capas."
                        )
                        "updated-all" ->
                            toast("${result.changed} capa(s)/foto(s) atualizada(s).")
                        "updated-partial" -> toast(
                            "${result.changed} capa(s)/foto(s) atualizada(s); " +
                                "ainda faltam ${result.missingAfter}."
                        )
                        else -> toast("Nenhuma capa faltando: está tudo atualizado.")
                    }
                }
            }
        }.start()
    }

    // ---------- celebração e compartilhamento ----------

    private fun celebrate(band: Band, album: Album?) {
        celebrationQueue.add(band to album)
        if (!celebrating) showNextCelebration()
    }

    private fun closeCelebration() {
        celebrating = false
        if (celebrationQueue.isNotEmpty()) showNextCelebration() else refreshCurrent()
    }

    private fun showNextCelebration() {
        val (band, album) = celebrationQueue.removeFirstOrNull() ?: run {
            celebrating = false; refreshCurrent(); return
        }
        celebrating = true
        val overlay = FrameLayout(this).apply { setBackgroundColor(Color.argb(200, 4, 1, 12)) }
        val frame = ConcertFrame(this, radiusDp = 24, veil = 0.30f, goldBorder = true).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { leftMargin = dp(18); rightMargin = dp(18) }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        if (album == null) {
            val medalDp = minOf(280, resources.configuration.screenWidthDp - 76)
                .coerceAtLeast(200)
            col.addView(MedalView(this, Net.coverBitmap(this, bandImageFile(band), 900)).apply {
                layoutParams = LinearLayout.LayoutParams(dp(medalDp), dp(medalDp + 30))
            })
            col.addView(text(band.name, 22, Palette.TEXT, true).apply {
                gravity = Gravity.CENTER
            })
            col.addView(text(
                if (band.complete) "Discografia completa!"
                else "Platina preservada · faltam EPs p/ completar de novo (${band.pct}%)",
                15, Palette.GOLD, true).apply { gravity = Gravity.CENTER })
            col.addView(text(
                "${band.studioAlbums.size} álbuns · ${band.totalTracks} faixas" +
                    if (!band.trophyAt.isNullOrEmpty()) " · ${isoToBr(band.trophyAt)}" else "",
                13, Palette.MUTED
            ).apply { gravity = Gravity.CENTER })
        } else {
            col.addView(TrophyIconView(this, false, Net.coverBitmap(this, albumCoverFile(band, album), 900)).apply {
                layoutParams = LinearLayout.LayoutParams(dp(190), dp(205))
            })
            col.addView(text(album.title, 21, Palette.TEXT, true).apply {
                gravity = Gravity.CENTER
            })
            col.addView(text(band.name, 15, Palette.MUTED).apply {
                gravity = Gravity.CENTER
            })
            col.addView(text("Disco de Ouro!", 15, Palette.GOLD, true).apply {
                gravity = Gravity.CENTER
            })
            if (!album.trophyAt.isNullOrEmpty())
                col.addView(text(isoToBr(album.trophyAt), 13, Palette.MUTED))
        }
        val logoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        }
        logoRow.addView(LogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(26))
        })
        logoRow.addView(text("ZeraDisco", 14, Palette.TEXT, true).apply {
            setPadding(dp(6), 0, 0, 0)
        })
        col.addView(logoRow)
        col.addView(button("Compartilhar conquista", Palette.GOLD,
            Color.parseColor("#3D2800")).apply {
            setOnClickListener { shareAchievement(band, album) }
        })
        col.addView(outlineButton("Ver detalhes do troféu").apply {
            setOnClickListener {
                celebrating = false
                celebrationQueue.clear()
                navStack.clear(); showMain(2)
            }
        })
        frame.addView(col)
        // rolável: em paisagem os botões continuam alcançáveis
        overlay.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                addView(frame)
            })
        })
        val close = IconView(this, "close", Palette.TEXT).apply {
            layoutParams = FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.TOP or Gravity.END).apply {
                topMargin = dp(18); rightMargin = dp(14)
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        overlay.addView(close)
        val confetti = ConfettiView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        overlay.addView(confetti)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        root.addView(header(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(MainLayout.HEADER_DP)
        ))
        root.addView(overlay, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(bottomMenu(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(MainLayout.MENU_OUTER_DP)
        ))
        val shell = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        shell.addView(ConcertBackdrop(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        shell.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        setContentView(shell)
        close.contentDescription = "Fechar celebração"
        close.setOnClickListener { closeCelebration() }
        overlay.setOnClickListener { /* toque fora do card não fecha sem querer */ }
        val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600
            addUpdateListener { confetti.progress = it.animatedValue as Float }
        }
        animator.start()
    }

    /** Gera a imagem da conquista (só a imagem, sem link) fora da thread da tela. */
    private fun shareAchievement(band: Band, album: Album?) {
        Thread {
            try {
                val w = 1080; val h = 1350
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.shader = android.graphics.LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    Color.parseColor("#2A1052"), Color.parseColor("#0D0524"),
                    android.graphics.Shader.TileMode.CLAMP
                )
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
                p.shader = null
                ConcertArt.get(this)?.let { art ->
                    val scale = maxOf(w.toFloat() / art.width, h.toFloat() / art.height)
                    val aw = art.width * scale; val ah = art.height * scale
                    c.drawBitmap(art, null,
                        RectF((w - aw) / 2, (h - ah) / 2, (w + aw) / 2, (h + ah) / 2), p)
                }
                p.color = Color.parseColor("#1B0B3D"); p.alpha = 120
                c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
                p.alpha = 255
                p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = Palette.GOLD
                c.drawRoundRect(RectF(36f, 36f, w - 36f, h - 36f), 40f, 40f, p)
                p.style = Paint.Style.FILL
                val cx = w / 2f
                // Platina: capa quadrada na lateral; Ouro: centro como estava, nítido
                if (album == null) {
                    drawTrophyComposition(c, cx, 390f, 280f, true,
                        Net.coverBitmap(this, bandImageFile(band), 1000), p, showName = true)
                } else {
                    val goldArt = Net.coverBitmap(this, albumCoverFile(band, album), 1000)
                    drawTrophyComposition(c, cx, 390f, 280f, false, goldArt, p, showName = true)
                }
                fun fitText(text: String, maxWidth: Float, startSize: Float): String {
                    p.textSize = startSize
                    while (p.measureText(text) > maxWidth && p.textSize > 30f) p.textSize *= 0.92f
                    var t = text
                    while (p.measureText(t) > maxWidth && t.length > 4)
                        t = t.dropLast(2).trimEnd() + "…"
                    return t
                }
                p.textAlign = Paint.Align.CENTER
                p.color = Palette.TEXT; p.isFakeBoldText = true
                val title = if (album == null) band.name else album.title
                c.drawText(fitText(title, w - 160f, 72f), cx, 880f, p)
                p.color = Palette.MUTED; p.isFakeBoldText = false
                val sub = if (album == null) "Discografia completa!" else band.name
                c.drawText(fitText(sub, w - 160f, 46f), cx, 950f, p)
                p.color = Palette.GOLD; p.isFakeBoldText = true; p.textSize = 52f
                c.drawText(if (album == null) "PLATINA" else "DISCO DE OURO", cx, 1030f, p)
                val date = isoToBr(if (album == null) band.trophyAt else album.trophyAt)
                if (date.isNotEmpty()) {
                    p.color = Palette.MUTED; p.isFakeBoldText = false; p.textSize = 40f
                    c.drawText(date, cx, 1095f, p)
                }
                p.color = Palette.TEXT; p.isFakeBoldText = true; p.textSize = 44f
                c.drawText("ZeraDisco", cx, h - 90f, p)

                val dir = File(cacheDir, "share").apply { mkdirs() }
                val file = File(dir, "conquista-${slug(band.name)}.png")
                FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val uri = Uri.parse(
                    "content://br.com.primecell.registrodealbuns.fileprovider/${file.name}"
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                postUi {
                    startActivity(Intent.createChooser(intent, "Compartilhar conquista"))
                }
            } catch (e: Exception) {
                postUi { toast("Não consegui gerar a imagem da conquista.") }
            }
        }.start()
    }

    // ---------- backup ----------

    private fun exportBackupPicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "zeradisco-backup.json")
        }
        try { startActivityForResult(intent, REQ_EXPORT) }
        catch (e: Exception) { toast("Nenhum app para salvar o backup.") }
    }

    private fun importBackupPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try { startActivityForResult(intent, REQ_IMPORT) }
        catch (e: Exception) { toast("Nenhum app para abrir o backup.") }
    }

    /** Backup exportado leva as capas (base64) para restaurar em outro celular. */
    private fun exportJsonWithCovers(): String {
        val root = store.toJson()
        val covers = JSONObject()
        var totalBytes = 0L
        val names = HashSet<String>()
        for (b in store.bands) {
            b.image?.let { names.add(it) }
            for (a in b.albums) a.cover?.let { names.add(it) }
        }
        for (name in names) {
            val f = Net.coverFile(this, name) ?: continue
            if (!f.exists() || f.length() == 0L) continue
            totalBytes += f.length()
            if (totalBytes > 24L * 1024 * 1024) break
            covers.put(name, Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
        }
        if (covers.length() > 0) root.put("covers", covers)
        return root.toString(2)
    }

    private fun restoreCovers(root: JSONObject) {
        val covers = root.optJSONObject("covers") ?: return
        val dir = File(filesDir, "covers").apply { mkdirs() }
        val keys = covers.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            if (!shareFileNameValid(name)) continue
            try {
                val bytes = Base64.decode(covers.optString(name), Base64.DEFAULT)
                if (bytes.size > 6 * 1024 * 1024 || !Net.isImageBytes(bytes)) continue
                FileOutputStream(File(dir, name)).use { it.write(bytes) }
            } catch (e: Exception) { /* capa inválida é ignorada */ }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            when (requestCode) {
                REQ_EXPORT -> {
                    val message = try {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(exportJsonWithCovers().toByteArray(Charsets.UTF_8))
                        } ?: throw Exception("não consegui abrir o arquivo")
                        "Backup exportado."
                    } catch (e: Exception) {
                        "Falhou: ${e.message ?: "erro ao exportar"}"
                    }
                    // exportar não expulsa para o Início: fica onde estava
                    postUi { toast(message) }
                }
                REQ_IMPORT -> {
                    try {
                        val bytes = contentResolver.openInputStream(uri)?.use {
                            it.readBytes()
                        } ?: throw Exception("não consegui ler o arquivo")
                        require(bytes.size <= Store.MAX_BACKUP_BYTES) {
                            "arquivo grande demais para ser um backup"
                        }
                        val root = JSONObject(String(bytes, Charsets.UTF_8))
                        // validação estrita ANTES de qualquer confirmação
                        Store.validate(root)
                        val incoming = Store.parseBands(root.getJSONArray("bands"))
                        val incomingAlbums = incoming.sumOf { it.albums.size }
                        postUi {
                            confirm(
                                "Importar backup?",
                                "O backup tem ${incoming.size} banda(s) e " +
                                    "$incomingAlbums álbum(ns). Ele substitui o registro " +
                                    "atual (${store.bands.size} banda(s)). " +
                                    "Uma cópia do registro atual fica guardada no aparelho."
                            ) {
                                Thread {
                                    store.safetyCopy()
                                    synchronized(store.lock) {
                                        store.apply(root)
                                        store.started = true
                                    }
                                    restoreCovers(root)
                                    val saved = store.save()
                                    postUi {
                                        toast(
                                            if (saved) "Backup importado: ${store.bands.size} banda(s)."
                                            else "Backup importado, mas falhou ao salvar."
                                        )
                                        statsFetchKey = ""
                                        settingsDrafts.clear(); settingsDraftDirty = false
                                        // fica na tela atual; boas-vindas vai ao Início
                                        if (screen < 0) {
                                            navStack.clear(); showMain(0)
                                        } else refreshCurrent()
                                        startBackground(autoComplete = false)
                                        // backup pode vir sem os arquivos de
                                        // capa/foto: busca agora, com aviso
                                        if (missingCoverTotal() > 0) {
                                            toast("Buscando capas e fotos…")
                                            autoCompleteAsync(force = true, afterImport = true)
                                        }
                                    }
                                }.start()
                            }
                        }
                    } catch (e: Exception) {
                        postUi {
                            toast("Backup inválido: ${e.message ?: "arquivo inválido"}")
                        }
                    }
                }
            }
        }.start()
    }
}
