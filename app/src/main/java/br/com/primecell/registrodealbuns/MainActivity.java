package br.com.primecell.registrodealbuns;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.os.Handler;
import android.os.Looper;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ImageView;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.LinearGradient;
import android.graphics.BitmapShader;
import android.graphics.Matrix;
import android.view.animation.DecelerateInterpolator;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * ZeraDisco — registro de discografias ouvidas.
 * Bandas, álbuns e faixas ouvidas, com porcentagem, Disco de Ouro por
 * álbum completo e Platina ao completar 100% da discografia de uma banda.
 * Dados salvos localmente em JSON no armazenamento interno.
 */
public class MainActivity extends Activity {

    // Paleta (tema escuro)
    static final int BG = Color.parseColor("#07030F");
    static final int CARD = Color.parseColor("#140A2B");
    static final int CARD2 = Color.parseColor("#211145");
    static final int BORDER = Color.parseColor("#3A226E");
    static final int TEXT = Color.parseColor("#FFFFFF");
    static final int MUTED = Color.parseColor("#C4B6E4");
    static final int ACCENT = Color.parseColor("#FFC21C");   // dourado vivo
    static final int BLUE = Color.parseColor("#4D8DFF");     // azul das porcentagens

    static class Track { String title; boolean heard; boolean manualOff; } // manualOff: desmarcada à mão, o sync não remarca
    static class Album {
        String title; int year; List<Track> tracks = new ArrayList<>(); String cover;
        String trophyAt; // null=não conquistado; ""=conquistado (data desconhecida); senão data ISO
    }
    /** Artista detectado no ListenBrainz aguardando decisão (5+ músicas distintas). */
    static class Detected {
        String name; int count; long recentTs; long crossTs;
        List<String> trackTitles = new ArrayList<>();
    }
    static class Band {
        String name; List<Album> albums = new ArrayList<>();
        String trophyAt; // data ISO da conquista, ou null
        String image; // arquivo local da imagem da banda (opcional)
    }

    // Listas/sets concorrentes: UI, sincronização, autoComplete e estatísticas
    // acessam os mesmos dados em threads diferentes sem ConcurrentModificationException.
    final List<Band> bands = new CopyOnWriteArrayList<>();
    final List<Detected> detected = new CopyOnWriteArrayList<>();
    final Set<String> ignoredArtists = Collections.newSetFromMap(new ConcurrentHashMap<>()); // normKey dos ignorados
    final Object dataLock = new Object(); // serializa save()/importação
    boolean started; // já escolheu como começar
    // navegação: telas internas 1=álbuns 2=faixas 4=configurações; menu inferior 0=Início 1=Bandas 2=Conquistas 3=Perfil
    int screen = -2, curBand = -1, curAlbum = -1;
    final List<int[]> navStack = new ArrayList<>(); // pilha p/ botão voltar
    boolean backNav = false;
    String lbUser = "", lastSync = "";
    String streamingService = "archivetune"; // archivetune | ytmusic | spotify
    final Set<String> removedItems = Collections.newSetFromMap(new ConcurrentHashMap<>()); // álbuns removidos à mão não voltam sozinhos
    long lastAutoCompleteTs = 0;
    final Set<String> expandedShelfBands = new HashSet<>(); // prateleira Conquistas: bandas ampliadas
    // Posição de rolagem por tela: cada reconstrução cria um ScrollView novo
    // (que nasce no topo); sem guardar/restaurar, ampliar uma banda, abrir
    // álbuns/faixas ou voltar jogava a página para o começo.
    final Map<String,Integer> savedScroll = new HashMap<>();
    String statsJson = ""; // cache das estatísticas do ListenBrainz (Perfil)
    boolean statsLoading = false;
    boolean autoSync = true; boolean syncing = false; int mainTab = 0;
    final Handler autoHandler = new Handler(Looper.getMainLooper());
    final Runnable autoRunnable = new Runnable() { public void run() {
        if (autoSync && !lbUser.isEmpty() && started) syncListenBrainz(lbUser, null, true);
        autoHandler.postDelayed(this, 5L*60*1000); } };
    long lastSyncTs = 0; // epoch ms da última sincronização OK
    long lastFullSyncTs = 0; // última varredura completa do histórico (janela ampliada)
    String pendingImport = null;
    static final int REQ_EXPORT = 41, REQ_IMPORT = 42;

    // ---------- ciclo de vida ----------
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        load();
        if (!started) { showWelcome(); return; }
        showMain(0); // abre no Início (Descobertas fica visível ali)
        autoComplete(false); // completa banda parcial/capas (freio de 6h)
        // Sincronização automática ao abrir e a cada 5 min com o app aberto (desligável).
        if (autoSync && !lbUser.isEmpty()) syncListenBrainz(lbUser, null, true);
        autoHandler.postDelayed(autoRunnable, 5L*60*1000);
    }

    @Override protected void onDestroy() { autoHandler.removeCallbacks(autoRunnable); super.onDestroy(); }

    /** Registra a tela atual na pilha antes de trocar (voltar = um nível por vez). */
    void enterScreen(int next, int band, int album) {
        if (!backNav && screen >= 0 && (screen != next || curBand != band || curAlbum != album))
            navStack.add(new int[]{screen, curBand, curAlbum});
        screen = next; curBand = band; curAlbum = album;
    }

    void refreshCurrent() {
        backNav = true;
        if (screen == 1 && curBand >= 0 && curBand < bands.size()) showAlbums(curBand);
        else if (screen == 2 && curBand >= 0 && curBand < bands.size()
                && curAlbum >= 0 && curAlbum < bands.get(curBand).albums.size())
            showTracks(curBand, curAlbum);
        else if (screen == 4) showSettings();
        else showMain(mainTab);
        backNav = false;
    }

    /** Voltar um nível (botão do celular e botões "Voltar" do app). */
    void goBack() {
        if (navStack.isEmpty()) { showMain(0); return; }
        int[] prev = navStack.remove(navStack.size() - 1);
        backNav = true;
        if (prev[0] == 1 && prev[1] >= 0 && prev[1] < bands.size()) showAlbums(prev[1]);
        else if (prev[0] == 2 && prev[1] >= 0 && prev[1] < bands.size()
                && prev[2] >= 0 && prev[2] < bands.get(prev[1]).albums.size())
            showTracks(prev[1], prev[2]);
        else if (prev[0] == 4) showSettings();
        else showMain(mainTab);
        backNav = false;
    }

    @Override public void onBackPressed() {
        if (navStack.isEmpty()) super.onBackPressed();
        else goBack();
    }

    // ---------- persistência ----------
    File dataFile() { return new File(getFilesDir(), "registro.json"); }

    void load() {
        try {
            File f = dataFile();
            if (!f.exists()) { started = false; return; }
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) { int r = in.read(buf); }
            JSONObject root = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            started = root.optBoolean("started", false);
            lbUser = root.optString("lbUser", "");
            lastSync = root.optString("lastSync", "");
            lastSyncTs = root.optLong("lastSyncTs", 0);
            lastFullSyncTs = root.optLong("lastFullSyncTs", 0);
            autoSync = root.optBoolean("autoSync", true);
            streamingService = root.optString("streamingService", "archivetune");
            lastAutoCompleteTs = root.optLong("lastAutoCompleteTs", 0);
            statsJson = root.optString("statsJson", "");
            removedItems.clear();
            JSONArray rem = root.optJSONArray("removedItems");
            if (rem != null) for (int i = 0; i < rem.length(); i++)
                removedItems.add(rem.optString(i));
            parseBands(root.optJSONArray("bands"));
            parseDetected(root.optJSONArray("detected"));
            ignoredArtists.clear();
            JSONArray ign = root.optJSONArray("ignoredArtists");
            if (ign != null) for (int i = 0; i < ign.length(); i++)
                ignoredArtists.add(ign.optString(i));
            migrateTrophies();
        } catch (Exception e) { started = false; }
    }

    /** Valida e monta a lista inteira sem tocar no registro atual. */
    List<Band> parseBandsList(JSONArray arr) throws Exception {
        List<Band> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject bo = arr.getJSONObject(i); // lança se não for objeto
            Band band = new Band();
            band.name = bo.optString("name");
            if (band.name == null || band.name.trim().isEmpty())
                throw new Exception("banda sem nome no arquivo");
            band.trophyAt = bo.isNull("trophyAt") ? null : bo.optString("trophyAt", null);
            band.image = bo.isNull("image") ? null : bo.optString("image", null);
            Object albumsObj = bo.opt("albums");
            if (albumsObj != null && !(albumsObj instanceof JSONArray))
                throw new Exception("álbuns inválidos no arquivo");
            JSONArray albums = bo.optJSONArray("albums");
            if (albums != null) for (int j = 0; j < albums.length(); j++) {
                JSONObject ao = albums.getJSONObject(j);
                Album al = new Album();
                al.title = ao.optString("title"); al.year = ao.optInt("year", 0);
                if (al.title == null || al.title.trim().isEmpty())
                    throw new Exception("álbum sem título no arquivo");
                al.cover = ao.isNull("cover") ? null : ao.optString("cover", null);
                al.trophyAt = ao.isNull("trophyAt") ? null : ao.optString("trophyAt", null);
                Object tracksObj = ao.opt("tracks");
                if (tracksObj != null && !(tracksObj instanceof JSONArray))
                    throw new Exception("faixas inválidas no arquivo");
                JSONArray tracks = ao.optJSONArray("tracks");
                if (tracks != null) for (int k = 0; k < tracks.length(); k++) {
                    JSONObject to = tracks.getJSONObject(k);
                    Track t = new Track();
                    t.title = to.optString("title"); t.heard = to.optBoolean("heard");
                    t.manualOff = to.optBoolean("manualOff", false);
                    al.tracks.add(t);
                }
                band.albums.add(al);
            }
            out.add(band);
        }
        return out;
    }

    void parseBands(JSONArray arr) throws Exception {
        List<Band> parsed = parseBandsList(arr); // valida tudo antes de substituir
        synchronized (dataLock) { bands.clear(); bands.addAll(parsed); }
    }

    List<Detected> parseDetectedList(JSONArray arr) {
        List<Detected> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Detected d = new Detected();
            d.name = o.optString("name");
            d.count = o.optInt("count", 0);
            d.recentTs = o.optLong("recentTs", 0);
            d.crossTs = o.optLong("crossTs", 0);
            JSONArray tt = o.optJSONArray("tracks");
            if (tt != null) for (int k = 0; k < tt.length(); k++)
                d.trackTitles.add(tt.optString(k));
            if (!d.name.isEmpty()) out.add(d);
        }
        return out;
    }

    static Set<String> parseStringSet(JSONArray arr) {
        Set<String> out = new HashSet<>();
        if (arr != null) for (int i = 0; i < arr.length(); i++) {
            String v = arr.optString(i, "");
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    void parseDetected(JSONArray arr) {
        List<Detected> parsed = parseDetectedList(arr);
        synchronized (dataLock) { detected.clear(); detected.addAll(parsed); }
    }

    /** Álbuns/bandas já completos em dados antigos contam como conquistados (sem data). */
    void migrateTrophies() {
        for (Band b : bands) {
            for (Album a : b.albums)
                if (albumComplete(a) && a.trophyAt == null) a.trophyAt = "";
            if (complete(b) && b.trophyAt == null) b.trophyAt = "";
        }
    }

    void save() {
        synchronized (dataLock) {
        try {
            JSONObject root = new JSONObject();
            root.put("started", started);
            root.put("lbUser", lbUser);
            root.put("lastSync", lastSync);
            root.put("lastSyncTs", lastSyncTs);
            root.put("lastFullSyncTs", lastFullSyncTs);
            root.put("autoSync", autoSync);
            root.put("streamingService", streamingService);
            root.put("lastAutoCompleteTs", lastAutoCompleteTs);
            root.put("statsJson", statsJson);
            JSONArray rem = new JSONArray();
            for (String k : removedItems) rem.put(k);
            root.put("removedItems", rem);
            JSONArray det = new JSONArray();
            for (Detected d : detected) {
                JSONObject o = new JSONObject();
                o.put("name", d.name); o.put("count", d.count);
                o.put("recentTs", d.recentTs); o.put("crossTs", d.crossTs);
                JSONArray tt = new JSONArray();
                for (String t : d.trackTitles) tt.put(t);
                o.put("tracks", tt); det.put(o);
            }
            root.put("detected", det);
            JSONArray ign = new JSONArray();
            for (String k : ignoredArtists) ign.put(k);
            root.put("ignoredArtists", ign);
            JSONArray arr = new JSONArray();
            for (Band band : bands) {
                JSONObject bo = new JSONObject();
                bo.put("name", band.name);
                bo.put("trophyAt", band.trophyAt == null ? JSONObject.NULL : band.trophyAt);
                bo.put("image", band.image == null ? JSONObject.NULL : band.image);
                JSONArray albums = new JSONArray();
                for (Album al : band.albums) {
                    JSONObject ao = new JSONObject();
                    ao.put("title", al.title); ao.put("year", al.year);
                    ao.put("cover", al.cover == null ? JSONObject.NULL : al.cover);
                    ao.put("trophyAt", al.trophyAt == null ? JSONObject.NULL : al.trophyAt);
                    JSONArray tracks = new JSONArray();
                    for (Track t : al.tracks) {
                        JSONObject to = new JSONObject();
                        to.put("title", t.title); to.put("heard", t.heard);
                        to.put("manualOff", t.manualOff);
                        tracks.put(to);
                    }
                    ao.put("tracks", tracks); albums.put(ao);
                }
                bo.put("albums", albums); arr.put(bo);
            }
            root.put("bands", arr);
            // gravação atômica: temporário + fsync + rename (nunca arquivo pela metade)
            File tmp = new File(getFilesDir(), "registro.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            }
            if (!tmp.renameTo(dataFile())) {
                // reserva: alguns sistemas de arquivos não renomeiam por cima
                try (FileInputStream in = new FileInputStream(tmp);
                     FileOutputStream out = new FileOutputStream(dataFile())) {
                    byte[] buf = new byte[8192]; int r;
                    while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                    out.flush(); out.getFD().sync();
                }
                tmp.delete();
            }
        } catch (Exception e) {
            android.util.Log.e("ZeraDisco", "Falha ao salvar registro", e);
        }
        }
    }

    // ---------- cálculos ----------
    static int totalTracks(Band b) { int n = 0; for (Album a : b.albums) n += a.tracks.size(); return n; }
    static int heardTracks(Band b) {
        int n = 0; for (Album a : b.albums) for (Track t : a.tracks) if (t.heard) n++; return n;
    }
    static int heardTracks(Album a) { int n = 0; for (Track t : a.tracks) if (t.heard) n++; return n; }
    static int pct(int heard, int total) { return total == 0 ? 0 : Math.round(100f * heard / total); }
    static boolean complete(Band b) { return totalTracks(b) > 0 && heardTracks(b) == totalTracks(b); }
    static boolean albumComplete(Album a) {
        return !a.tracks.isEmpty() && heardTracks(a) == a.tracks.size();
    }
    static String todayIso() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    /** Uma conquista para celebrar (Disco de Ouro ou Platina). */
    static class Win { Band band; Album album; } // album==null => Platina

    /**
     * Confere conquistas após uma mudança manual. wasAlbum/wasBand dizem se já estava
     * completo ANTES da mudança: só celebra na transição para 100%.
     */
    // A data da conquista é histórica: desmarcar/recompletar nunca apaga nem
    // regrava trophyAt. "Conquistado" na tela exige também estar 100% agora
    // (albumEarned/bandEarned), mas a data original fica guardada.
    static boolean albumEarned(Album a) { return albumComplete(a) && a.trophyAt != null; }
    static boolean bandEarned(Band b) { return complete(b) && b.trophyAt != null; }

    void checkTrophies(Band band, Album album, boolean wasAlbum, boolean wasBand) {
        List<Win> wins = new ArrayList<>();
        if (album != null && albumComplete(album)) {
            if (album.trophyAt == null) album.trophyAt = todayIso();
            if (!wasAlbum) { Win w = new Win(); w.band = band; w.album = album; wins.add(w); }
        }
        if (complete(band)) {
            if (band.trophyAt == null) band.trophyAt = todayIso();
            if (!wasBand) { Win w = new Win(); w.band = band; wins.add(w); }
        }
        save();
        celebrate(wins);
    }

    /** Compat: mudanças estruturais (adicionar/excluir) sem celebração indevida. */
    void checkTrophy(Band band) {
        for (Album a : band.albums)
            if (albumComplete(a) && a.trophyAt == null) a.trophyAt = "";
        if (complete(band) && band.trophyAt == null) band.trophyAt = "";
        save();
    }

    /** Mostra as celebrações em sequência (Discos de Ouro primeiro, Platina por último). */
    void celebrate(List<Win> wins) {
        if (wins.isEmpty()) return;
        List<Win> albumWins = new ArrayList<>(), masterWins = new ArrayList<>();
        for (Win w : wins) (w.album == null ? masterWins : albumWins).add(w);
        List<Runnable> queue = new ArrayList<>();
        if (albumWins.size() > 6) {
            StringBuilder names = new StringBuilder();
            for (Win w : albumWins) names.append("• ").append(w.album.title)
                    .append(" (").append(w.band.name).append(")\n");
            queue.add(() -> showCelebration(null, null,
                    albumWins.size() + " álbuns completados!",
                    names.toString().trim(), null));
        } else {
            for (Win w : albumWins) {
                final Win fw = w;
                queue.add(() -> showCelebration(fw.band, fw.album,
                        "Disco de Ouro conquistado!",
                        fw.album.title + " — " + fw.band.name, fw.album.trophyAt));
            }
        }
        for (Win w : masterWins) {
            final Win fw = w;
            queue.add(() -> showCelebration(fw.band, null,
                    "PLATINA!",
                    "Discografia completa: " + fw.band.name, fw.band.trophyAt));
        }
        runCelebrationQueue(queue, 0);
    }

    void runCelebrationQueue(List<Runnable> queue, int idx) {
        if (idx >= queue.size()) return;
        celebrationNext = () -> runCelebrationQueue(queue, idx + 1);
        queue.get(idx).run();
    }
    Runnable celebrationNext = null;

    // ---------- componentes ----------
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    LinearLayout rootLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        return root;
    }

    ScrollView scroll(View content, String key) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.addView(content);
        // Guarda a posição enquanto rola e restaura ao reconstruir a tela
        // (abrir banda/álbum, voltar um nível, refresh). A restauração não
        // pode confiar num único layout: no primeiro, o pager ainda pode
        // não ter fixado larguras/alturas e o scrollTo é "clampado" para
        // perto do topo — e o listener gravava esse valor por cima da
        // posição salva, perdendo-a de vez (bug da prateleira na v1.14).
        // Por isso: enquanto restaura, o listener não grava; e a tentativa
        // se repete nos layouts seguintes até alcançar a posição (ou até
        // o conteúdo provar que é mais curto que ela).
        int y = savedScroll.getOrDefault(key, 0);
        boolean[] restoring = {y > 0};
        sv.setOnScrollChangeListener((v, x, yy, ox, oy) -> {
            if (!restoring[0]) savedScroll.put(key, yy);
        });
        if (y > 0) {
            int[] attempts = {0};
            android.view.ViewTreeObserver.OnGlobalLayoutListener[] holder =
                new android.view.ViewTreeObserver.OnGlobalLayoutListener[1];
            holder[0] =
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() {
                        attempts[0]++;
                        sv.scrollTo(0, y);
                        int maxScroll = Math.max(0,
                            content.getHeight() - sv.getHeight());
                        boolean reached = sv.getScrollY() >= Math.min(y, maxScroll)
                            && maxScroll >= y;
                        if (reached || attempts[0] >= 12) {
                            sv.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                            sv.post(() -> restoring[0] = false);
                        }
                    }
                };
            sv.getViewTreeObserver().addOnGlobalLayoutListener(holder[0]);
            // Se os layouts seguintes não vierem (conteúdo mais curto que a
            // posição salva), encerra a restauração mesmo assim para o
            // listener voltar a guardar a rolagem do usuário.
            sv.postDelayed(() -> {
                if (restoring[0]) {
                    sv.getViewTreeObserver().removeOnGlobalLayoutListener(holder[0]);
                    restoring[0] = false;
                }
            }, 800);
        }
        return sv;
    }

    TextView text(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s); tv.setTextSize(sp); tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radiusDp));
        g.setStroke(Math.max(1, dp(1)), BORDER);
        return g;
    }
    GradientDrawable roundedStroke(int color, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }
    GradientDrawable gradient(int c1, int c2, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(Math.max(1, dp(1)), strokeColor);
        return g;
    }

    // ---------- arte de show (plateia roxa, feixes de luz) ----------
    Bitmap concertBmp;
    Bitmap concertBitmap() {
        if (concertBmp == null) {
            try (InputStream in = getAssets().open("art/concert_bg.jpg")) {
                concertBmp = BitmapFactory.decodeStream(in);
            } catch (Exception ignored) { concertBmp = null; }
            if (concertBmp == null) {
                // cópia em base64 (texto) p/ o repositório público, que só
                // versiona arquivos de texto
                try (InputStream in = getAssets().open("art/concert_bg.b64")) {
                    java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                    byte[] chunk = new byte[8192]; int r;
                    while ((r = in.read(chunk)) > 0) buf.write(chunk, 0, r);
                    byte[] raw = android.util.Base64.decode(buf.toByteArray(),
                            android.util.Base64.DEFAULT);
                    concertBmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                } catch (Exception ignored) { concertBmp = null; }
            }
        }
        return concertBmp;
    }
    /** Desenha a arte de show cobrindo (w,h) com véu escuro p/ o texto ler. */
    void drawConcert(Canvas c, float w, float h, float veil) {
        Bitmap bmp = concertBitmap();
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (bmp != null) {
            float scale = Math.max(w / bmp.getWidth(), h / bmp.getHeight());
            float dw = bmp.getWidth() * scale, dh = bmp.getHeight() * scale;
            c.drawBitmap(bmp, null, new RectF((w - dw) / 2f, h - dh, (w + dw) / 2f, h), p);
        } else {
            p.setShader(new LinearGradient(0, 0, 0, h,
                    Color.parseColor("#2A0E5E"), BG, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p); p.setShader(null);
        }
        p.setShader(new LinearGradient(0, 0, 0, h,
                Color.argb((int) (veil * 255), 7, 3, 15),
                Color.argb((int) (Math.min(1f, veil + 0.30f) * 255), 7, 3, 15),
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p); p.setShader(null);
    }
    /** Card/moldura com a arte de show ao fundo e borda arredondada. */
    class ConcertFrame extends FrameLayout {
        final int radiusDp, strokeColor; final float veil;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        ConcertFrame(int radiusDp, int strokeColor, float veil) {
            super(MainActivity.this);
            this.radiusDp = radiusDp; this.strokeColor = strokeColor; this.veil = veil;
            setWillNotDraw(false);
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = dp(radiusDp);
            Path clip = new Path();
            clip.addRoundRect(new RectF(0, 0, w, h), rad, rad, Path.Direction.CW);
            c.save(); c.clipPath(clip);
            drawConcert(c, w, h, veil);
            c.restore();
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1f, dp(1)));
            p.setColor(strokeColor);
            c.drawRoundRect(new RectF(1, 1, w - 1, h - 1), rad, rad, p);
        }
    }
    ConcertFrame concertCard(int strokeColor, float veil) {
        ConcertFrame f = new ConcertFrame(18, strokeColor, veil);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        f.setLayoutParams(lp);
        return f;
    }

    /** Ícones desenhados por código, no estilo do Muse (sem emoji). */
    class IconView extends View {
        final String kind; int color; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        IconView(String kind, int color) { super(MainActivity.this); this.kind = kind; this.color = color; }
        void setColor(int c) { color = c; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w/2f, cy = h/2f, r = Math.min(w,h)/2f;
            p.setColor(color); p.setStyle(Paint.Style.FILL); p.setStrokeCap(Paint.Cap.ROUND);
            switch (kind) {
                case "gear": {
                    // engrenagem reconhecível: 8 dentes trapezoidais + anel + furo
                    Path gear=new Path(); gear.setFillType(Path.FillType.EVEN_ODD);
                    for (int i=0;i<8;i++){
                        double a=Math.PI*i/4, tw=0.20, bw=0.34;
                        float x1=cx+(float)Math.cos(a-bw)*r*0.66f, y1=cy+(float)Math.sin(a-bw)*r*0.66f;
                        float x2=cx+(float)Math.cos(a-tw)*r*0.97f, y2=cy+(float)Math.sin(a-tw)*r*0.97f;
                        float x3=cx+(float)Math.cos(a+tw)*r*0.97f, y3=cy+(float)Math.sin(a+tw)*r*0.97f;
                        float x4=cx+(float)Math.cos(a+bw)*r*0.66f, y4=cy+(float)Math.sin(a+bw)*r*0.66f;
                        if(i==0) gear.moveTo(x1,y1); else gear.lineTo(x1,y1);
                        gear.lineTo(x2,y2); gear.lineTo(x3,y3); gear.lineTo(x4,y4);
                    }
                    gear.close();
                    gear.addCircle(cx,cy,r*0.30f,Path.Direction.CW);
                    p.setStyle(Paint.Style.FILL); c.drawPath(gear,p); break; }
                case "home": {
                    Path roof=new Path(); roof.moveTo(cx,cy-r*0.85f); roof.lineTo(cx+r*0.85f,cy-r*0.05f);
                    roof.lineTo(cx+r*0.58f,cy-r*0.05f); roof.lineTo(cx+r*0.58f,cy+r*0.78f);
                    roof.lineTo(cx+r*0.20f,cy+r*0.78f); roof.lineTo(cx+r*0.20f,cy+r*0.25f);
                    roof.lineTo(cx-r*0.20f,cy+r*0.25f); roof.lineTo(cx-r*0.20f,cy+r*0.78f);
                    roof.lineTo(cx-r*0.58f,cy+r*0.78f); roof.lineTo(cx-r*0.58f,cy-r*0.05f);
                    roof.lineTo(cx-r*0.85f,cy-r*0.05f); roof.close(); c.drawPath(roof,p); break; }
                case "music": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.20f);
                    c.drawLine(cx+r*0.42f,cy-r*0.78f,cx+r*0.42f,cy+r*0.48f,p);
                    c.drawLine(cx-r*0.42f,cy-r*0.58f,cx-r*0.42f,cy+r*0.66f,p);
                    p.setStyle(Paint.Style.FILL);
                    Path beam=new Path(); beam.moveTo(cx-r*0.52f,cy-r*0.88f); beam.lineTo(cx+r*0.52f,cy-r*1.0f);
                    beam.lineTo(cx+r*0.52f,cy-r*0.62f); beam.lineTo(cx-r*0.52f,cy-r*0.50f); beam.close();
                    c.drawPath(beam,p);
                    c.save(); c.rotate(-18,cx-r*0.55f,cy+r*0.66f);
                    c.drawOval(cx-r*0.88f,cy+r*0.42f,cx-r*0.22f,cy+r*0.90f,p); c.restore();
                    c.save(); c.rotate(-18,cx+r*0.30f,cy+r*0.48f);
                    c.drawOval(cx-r*0.02f,cy+r*0.24f,cx+r*0.62f,cy+r*0.72f,p); c.restore(); break; }
                case "trophy": drawCup(c,cx,cy,r*0.92f,color,p); break;
                case "person": {
                    c.drawCircle(cx,cy-r*0.38f,r*0.36f,p);
                    Path body=new Path(); body.moveTo(cx-r*0.72f,cy+r*0.88f);
                    body.cubicTo(cx-r*0.72f,cy+r*0.25f,cx-r*0.35f,cy+r*0.05f,cx,cy+r*0.05f);
                    body.cubicTo(cx+r*0.35f,cy+r*0.05f,cx+r*0.72f,cy+r*0.25f,cx+r*0.72f,cy+r*0.88f);
                    body.close(); c.drawPath(body,p); break; }
                case "target": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.22f);
                    p.setColor(Color.parseColor("#FF3B30")); c.drawCircle(cx,cy,r*0.80f,p);
                    p.setColor(Color.WHITE); c.drawCircle(cx,cy,r*0.50f,p);
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.parseColor("#FF3B30"));
                    c.drawCircle(cx,cy,r*0.24f,p); break; }
                case "star": {
                    Path st=new Path();
                    for(int i=0;i<10;i++){ double a=-Math.PI/2+i*Math.PI/5; float rr=(i%2==0)?r*0.92f:r*0.42f;
                        float x=cx+(float)Math.cos(a)*rr, y=cy+(float)Math.sin(a)*rr;
                        if(i==0)st.moveTo(x,y); else st.lineTo(x,y); }
                    st.close(); c.drawPath(st,p); break; }
                case "chart": {
                    c.drawRoundRect(new RectF(cx-r*0.85f,cy+r*0.05f,cx-r*0.38f,cy+r*0.85f),r*0.12f,r*0.12f,p);
                    c.drawRoundRect(new RectF(cx-r*0.22f,cy-r*0.45f,cx+r*0.25f,cy+r*0.85f),r*0.12f,r*0.12f,p);
                    c.drawRoundRect(new RectF(cx+r*0.42f,cy-r*0.85f,cx+r*0.88f,cy+r*0.85f),r*0.12f,r*0.12f,p); break; }
                case "headphones": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.20f);
                    c.drawArc(cx-r*0.78f,cy-r*0.85f,cx+r*0.78f,cy+r*0.65f,180,180,false,p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx-r*0.95f,cy-r*0.10f,cx-r*0.58f,cy+r*0.72f),r*0.18f,r*0.18f,p);
                    c.drawRoundRect(new RectF(cx+r*0.58f,cy-r*0.10f,cx+r*0.95f,cy+r*0.72f),r*0.18f,r*0.18f,p); break; }
                case "lock": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.20f);
                    c.drawArc(cx-r*0.48f,cy-r*0.85f,cx+r*0.48f,cy+r*0.15f,180,180,false,p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(cx-r*0.68f,cy-r*0.12f,cx+r*0.68f,cy+r*0.85f),r*0.16f,r*0.16f,p);
                    p.setColor(BG); c.drawCircle(cx,cy+r*0.32f,r*0.14f,p); break; }
                case "check": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.26f); p.setStrokeJoin(Paint.Join.ROUND);
                    Path ck=new Path(); ck.moveTo(cx-r*0.72f,cy+r*0.02f); ck.lineTo(cx-r*0.22f,cy+r*0.55f);
                    ck.lineTo(cx+r*0.78f,cy-r*0.62f); c.drawPath(ck,p); break; }
                case "share": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.18f);
                    c.drawLine(cx-r*0.42f,cy,cx+r*0.45f,cy-r*0.52f,p);
                    c.drawLine(cx-r*0.42f,cy,cx+r*0.45f,cy+r*0.52f,p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(cx-r*0.55f,cy,r*0.26f,p);
                    c.drawCircle(cx+r*0.58f,cy-r*0.62f,r*0.26f,p);
                    c.drawCircle(cx+r*0.58f,cy+r*0.62f,r*0.26f,p); break; }
                case "crown": {
                    Path cr=new Path(); cr.moveTo(cx-r*0.85f,cy+r*0.62f); cr.lineTo(cx-r*0.85f,cy-r*0.45f);
                    cr.lineTo(cx-r*0.35f,cy-r*0.05f); cr.lineTo(cx,cy-r*0.78f);
                    cr.lineTo(cx+r*0.35f,cy-r*0.05f); cr.lineTo(cx+r*0.85f,cy-r*0.45f);
                    cr.lineTo(cx+r*0.85f,cy+r*0.62f); cr.close(); c.drawPath(cr,p);
                    c.drawRect(cx-r*0.85f,cy+r*0.72f,cx+r*0.85f,cy+r*0.88f,p); break; }
                case "play": {
                    Path pl=new Path(); pl.moveTo(cx-r*0.45f,cy-r*0.72f); pl.lineTo(cx+r*0.75f,cy);
                    pl.lineTo(cx-r*0.45f,cy+r*0.72f); pl.close(); c.drawPath(pl,p); break; }
                case "chevron": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.24f); p.setStrokeJoin(Paint.Join.ROUND);
                    Path ch=new Path(); ch.moveTo(cx-r*0.35f,cy-r*0.72f); ch.lineTo(cx+r*0.42f,cy);
                    ch.lineTo(cx-r*0.35f,cy+r*0.72f); c.drawPath(ch,p); break; }
                case "link": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.20f);
                    c.save(); c.rotate(-45,cx,cy);
                    c.drawRoundRect(new RectF(cx-r*0.95f,cy-r*0.42f,cx+r*0.10f,cy+r*0.42f),r*0.42f,r*0.42f,p);
                    c.drawRoundRect(new RectF(cx-r*0.10f,cy-r*0.42f,cx+r*0.95f,cy+r*0.42f),r*0.42f,r*0.42f,p);
                    c.restore(); break; }
                case "image": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.18f);
                    c.drawRoundRect(new RectF(cx-r*0.88f,cy-r*0.72f,cx+r*0.88f,cy+r*0.72f),r*0.16f,r*0.16f,p);
                    p.setStyle(Paint.Style.FILL); c.drawCircle(cx-r*0.42f,cy-r*0.28f,r*0.16f,p);
                    Path mt=new Path(); mt.moveTo(cx-r*0.80f,cy+r*0.62f); mt.lineTo(cx-r*0.18f,cy-r*0.05f);
                    mt.lineTo(cx+r*0.22f,cy+r*0.30f); mt.lineTo(cx+r*0.48f,cy+r*0.05f);
                    mt.lineTo(cx+r*0.80f,cy+r*0.62f); mt.close(); c.drawPath(mt,p); break; }
                case "save": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.18f);
                    c.drawRoundRect(new RectF(cx-r*0.78f,cy-r*0.85f,cx+r*0.78f,cy+r*0.85f),r*0.14f,r*0.14f,p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(cx-r*0.42f,cy-r*0.85f,cx+r*0.42f,cy-r*0.22f,p);
                    c.drawRect(cx-r*0.48f,cy+r*0.18f,cx+r*0.48f,cy+r*0.85f,p); break; }
                case "info": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.18f); c.drawCircle(cx,cy,r*0.82f,p);
                    p.setStyle(Paint.Style.FILL); c.drawCircle(cx,cy-r*0.38f,r*0.13f,p);
                    c.drawRoundRect(new RectF(cx-r*0.11f,cy-r*0.08f,cx+r*0.11f,cy+r*0.55f),r*0.11f,r*0.11f,p); break; }
                case "trash": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.18f);
                    c.drawLine(cx-r*0.85f,cy-r*0.55f,cx+r*0.85f,cy-r*0.55f,p);
                    c.drawLine(cx-r*0.30f,cy-r*0.85f,cx+r*0.30f,cy-r*0.85f,p);
                    Path bin=new Path(); bin.moveTo(cx-r*0.62f,cy-r*0.38f); bin.lineTo(cx-r*0.48f,cy+r*0.85f);
                    bin.lineTo(cx+r*0.48f,cy+r*0.85f); bin.lineTo(cx+r*0.62f,cy-r*0.38f); c.drawPath(bin,p);
                    c.drawLine(cx-r*0.22f,cy-r*0.05f,cx-r*0.18f,cy+r*0.55f,p);
                    c.drawLine(cx+r*0.22f,cy-r*0.05f,cx+r*0.18f,cy+r*0.55f,p); break; }
                case "sync": {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r*0.20f);
                    c.drawArc(cx-r*0.72f,cy-r*0.72f,cx+r*0.72f,cy+r*0.72f,-40,250,false,p);
                    p.setStyle(Paint.Style.FILL);
                    Path ah=new Path(); ah.moveTo(cx+r*0.95f,cy-r*0.15f); ah.lineTo(cx+r*0.38f,cy-r*0.28f);
                    ah.lineTo(cx+r*0.72f,cy-r*0.85f); ah.close(); c.drawPath(ah,p); break; }
                default: c.drawCircle(cx,cy,r*0.5f,p);
            }
        }
    }
    IconView icon(String kind, int color, int sizeDp) {
        IconView v = new IconView(kind, color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(8); v.setLayoutParams(lp); return v;
    }
    /** Linha de título de seção com ícone desenhado. */
    LinearLayout sectionTitle(String iconKind, int iconColor, String title, int sp) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(icon(iconKind, iconColor, sp + 5));
        TextView t = text(title, sp, TEXT, true);
        t.setIncludeFontPadding(true);
        t.setPadding(0, dp(2), 0, dp(2));
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(t);
        row.setPadding(0, dp(12), 0, dp(10));
        return row;
    }
    static void drawCup(Canvas c, float cx, float cy, float r, int color, Paint p) {
        p.setStyle(Paint.Style.FILL); p.setColor(color);
        float w = r*0.60f, top = cy - r*0.88f;
        Path cup = new Path();
        cup.moveTo(cx-w, top); cup.lineTo(cx+w, top);
        cup.cubicTo(cx+w, cy+r*0.05f, cx+w*0.55f, cy+r*0.30f, cx+r*0.16f, cy+r*0.38f);
        cup.lineTo(cx-r*0.16f, cy+r*0.38f);
        cup.cubicTo(cx-w*0.55f, cy+r*0.30f, cx-w, cy+r*0.05f, cx-w, top);
        cup.close(); c.drawPath(cup, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(2f, r*0.11f));
        c.drawArc(cx-w*1.62f, top+r*0.04f, cx-w*0.70f, cy+r*0.24f, 90, 180, false, p);
        c.drawArc(cx+w*0.70f, top+r*0.04f, cx+w*1.62f, cy+r*0.24f, 270, 180, false, p);
        p.setStyle(Paint.Style.FILL);
        c.drawRect(cx-r*0.13f, cy+r*0.38f, cx+r*0.13f, cy+r*0.68f, p);
        c.drawRoundRect(new RectF(cx-r*0.52f, cy+r*0.68f, cx+r*0.52f, cy+r*0.88f), r*0.06f, r*0.06f, p);
    }


    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 18));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    class BarView extends View {
        final int percent, color; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        BarView(int percent, int color) { super(MainActivity.this); this.percent = percent; this.color = color; }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            p.setStyle(Paint.Style.FILL); p.setColor(Color.parseColor("#2A1B4D"));
            c.drawRoundRect(new RectF(0, 0, w, h), h/2f, h/2f, p);
            if (percent > 0) { p.setColor(color);
                c.drawRoundRect(new RectF(0, 0, Math.max(h, w*percent/100f), h), h/2f, h/2f, p); }
        }
    }
    View bar(int percent, int color) {
        BarView bv = new BarView(percent, color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        lp.topMargin = dp(9);
        bv.setLayoutParams(lp);
        return bv;
    }

    Button button(String label, int bg, int fg) {
        Button btn = new Button(this);
        btn.setText(label); btn.setTextColor(fg); btn.setTextSize(16);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setBackground(rounded(bg, 16));
        btn.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        lp.topMargin = dp(10);
        btn.setLayoutParams(lp);
        return btn;
    }

    LinearLayout headerBox(String title, String subtitle) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(text(title, 26, TEXT, true));
        if (subtitle != null) {
            TextView st = text(subtitle, 14, MUTED, false);
            st.setPadding(0, dp(4), 0, dp(14));
            box.addView(st);
        } else {
            box.setPadding(0, 0, 0, dp(14));
        }
        return box;
    }

    // ---------- telas ----------
    void showWelcome() {
        screen = -1; navStack.clear();
        LinearLayout root = rootLayout();
        root.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout logoRow=new LinearLayout(this); logoRow.setGravity(Gravity.CENTER_HORIZONTAL);
        View lg=logo(96); ((LinearLayout.LayoutParams)lg.getLayoutParams()).rightMargin=0;
        logoRow.addView(lg); root.addView(logoRow);
        TextView title = text("ZeraDisco", 30, TEXT, true);
        title.setGravity(Gravity.CENTER); title.setPadding(0, dp(12), 0, dp(6));
        root.addView(title);
        TextView sub = text("Registre os álbuns que você já ouviu, acompanhe a porcentagem "
                + "de cada banda e ganhe um troféu ao completar a discografia.",
                15, MUTED, false);
        sub.setGravity(Gravity.CENTER); sub.setPadding(dp(8), 0, dp(8), dp(20));
        root.addView(sub);

        Button exemplo = button("Usar registro de exemplo", ACCENT, Color.BLACK);
        exemplo.setOnClickListener(v -> {
            try {
                JSONObject seed = new JSONObject(SeedData.JSON);
                parseBands(seed.optJSONArray("bands"));
                // Username do ListenBrainz pode vir no seed local (opcional;
                // o seed público/genérico não traz nenhum).
                String seedUser = seed.optString("lbUser", "").trim();
                if (!seedUser.isEmpty()) lbUser = seedUser;
                // Álbuns/discografias já completos no exemplo entram conquistados,
                // preservando a data do seed quando ela existe.
                for (Band b : bands) {
                    for (Album a : b.albums)
                        if (albumComplete(a) && a.trophyAt == null) a.trophyAt = "";
                    if (complete(b) && b.trophyAt == null) b.trophyAt = "";
                }
            } catch (Exception ignored) {}
            started = true; save(); showMain(0);
            // Instalação limpa já sincroniza e agenda o sync de 5 min.
            if (autoSync && !lbUser.isEmpty()) syncListenBrainz(lbUser, null, true);
            autoHandler.removeCallbacks(autoRunnable);
            autoHandler.postDelayed(autoRunnable, 5L*60*1000);
        });
        root.addView(exemplo);

        Button zero = button("Começar do zero", CARD2, TEXT);
        zero.setOnClickListener(v -> { bands.clear(); started = true; save(); showMain(0); });
        root.addView(zero);

        TextView note = text("O registro de exemplo é opcional. "
                + "\"Começar do zero\" abre o aplicativo limpo.",
                13, MUTED, false);
        note.setGravity(Gravity.CENTER); note.setPadding(dp(8), dp(16), dp(8), 0);
        root.addView(note);
        setContentView(scroll(root, "welcome"));
    }

    // ---------- logo vinil + troféu ----------
    class LogoView extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        LogoView() { super(MainActivity.this); }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth()/2f, cy = getHeight()/2f, r = Math.min(cx, cy)-1;
            p.setStyle(Paint.Style.FILL); p.setColor(ACCENT); p.setAlpha(70);
            c.drawCircle(cx, cy, r, p); p.setAlpha(255);
            p.setColor(Color.parseColor("#0A0A12"));
            c.drawCircle(cx, cy, r*0.94f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, r*0.045f)); p.setColor(ACCENT);
            c.drawCircle(cx, cy, r*0.97f, p);
            for (int i=0;i<3;i++){ p.setColor(Color.parseColor("#2B2B38"));
                p.setStrokeWidth(Math.max(1f, r*0.03f));
                c.drawCircle(cx, cy, r*(0.62f+0.11f*i), p); }
            p.setStyle(Paint.Style.FILL); p.setColor(ACCENT);
            c.drawCircle(cx, cy, r*0.46f, p);
            p.setColor(Color.parseColor("#FFD95E")); c.drawCircle(cx, cy, r*0.40f, p);
            drawCup(c, cx, cy, r*0.30f, Color.parseColor("#6B4A08"), p);
        }
    }
    LogoView logo(int sizeDp){ LogoView v=new LogoView();
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(sizeDp),dp(sizeDp));
        lp.rightMargin=dp(10); v.setLayoutParams(lp); v.setContentDescription("ZeraDisco"); return v; }

    // ---------- pager do menu inferior: Início | Bandas | Conquistas | Perfil ----------
    class PagerView extends FrameLayout {
        final LinearLayout strip = new LinearLayout(MainActivity.this);
        int page; float downX, downY, startScroll; boolean dragging;
        PagerView(List<View> pages, int initial) {
            super(MainActivity.this);
            page=initial;
            strip.setOrientation(LinearLayout.HORIZONTAL);
            for (View pg: pages) strip.addView(pg);
            // A faixa precisa ter a largura de TODAS as páginas. Com
            // WRAP_CONTENT o FrameLayout a media limitada à largura de uma
            // página só, e as páginas 2/3 eram recortadas (abas vazias).
            addView(strip, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setBackgroundColor(BG);
        }
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            super.onMeasure(widthSpec,heightSpec);
            int w=getMeasuredWidth(), h=getMeasuredHeight();
            if(w==0 || strip.getChildCount()==0) return;
            // Cada página ocupa exatamente a largura do pager e a faixa
            // ocupa página × quantidade, mesmo passando da largura do pai.
            for(int i=0;i<strip.getChildCount();i++){
                View ch=strip.getChildAt(i);
                ViewGroup.LayoutParams lp=ch.getLayoutParams();
                if(lp==null){
                    ch.setLayoutParams(new LinearLayout.LayoutParams(
                        w, ViewGroup.LayoutParams.MATCH_PARENT));
                } else {
                    lp.width=w; lp.height=ViewGroup.LayoutParams.MATCH_PARENT;
                }
            }
            ViewGroup.LayoutParams slp=strip.getLayoutParams();
            if(slp!=null){
                slp.width=w*strip.getChildCount();
                slp.height=ViewGroup.LayoutParams.MATCH_PARENT;
            }
            strip.measure(
                MeasureSpec.makeMeasureSpec(w*strip.getChildCount(),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY));
        }
        @Override protected void onSizeChanged(int w,int h,int ow,int oh){
            super.onSizeChanged(w,h,ow,oh);
            if (w==0) return;
            for(int i=0;i<strip.getChildCount();i++){
                View ch=strip.getChildAt(i);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT);
                ch.setLayoutParams(lp);
            }
            FrameLayout.LayoutParams slp=new FrameLayout.LayoutParams(
                w*strip.getChildCount(), ViewGroup.LayoutParams.MATCH_PARENT);
            strip.setLayoutParams(slp);
            strip.requestLayout();
            scrollTo(page*w,0);
        }
        void goTo(int target, boolean animate){
            page=Math.max(0,Math.min(strip.getChildCount()-1,target));
            mainTab=page;
            if(navCols!=null) for(int i=0;i<navCols.length;i++){
                navIcons[i].setColor(i==page?ACCENT:MUTED);
                navTexts[i].setTextColor(i==page?ACCENT:MUTED);
                navLines[i].setBackgroundColor(i==page?ACCENT:Color.TRANSPARENT);
                navCols[i].setBackground(i==page
                    ? roundedStroke(Color.parseColor("#2E2008"),20,Color.parseColor("#8A6414"),1)
                    : null);
            }
            screen = 0; curBand=-1; curAlbum=-1;
            if(page==3) fetchStats(false);
            int dest=page*getWidth();
            if(animate && getWidth()>0){
                ValueAnimator a=ValueAnimator.ofInt(getScrollX(),dest);
                a.setDuration(260); a.setInterpolator(new DecelerateInterpolator());
                a.addUpdateListener(v->scrollTo((int)v.getAnimatedValue(),0)); a.start();
            } else scrollTo(dest,0);
        }
        @Override public boolean onInterceptTouchEvent(MotionEvent e){
            if(e.getAction()==MotionEvent.ACTION_DOWN){downX=e.getX();downY=e.getY();dragging=false;}
            else if(e.getAction()==MotionEvent.ACTION_MOVE){
                float dx=Math.abs(e.getX()-downX), dy=Math.abs(e.getY()-downY);
                if(dx>dp(14) && dx>dy*1.4f){dragging=true;startScroll=getScrollX();
                    getParent().requestDisallowInterceptTouchEvent(true);return true;}
            }
            return false;
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            int w=getWidth(); if(w==0) return true;
            switch(e.getAction()){
                case MotionEvent.ACTION_DOWN: downX=e.getX(); startScroll=getScrollX(); return true;
                case MotionEvent.ACTION_MOVE:
                    float dx=downX-e.getX();
                    int target=(int)(startScroll+dx);
                    int max=(strip.getChildCount()-1)*w;
                    // resistência nas pontas
                    if(target<0) target=(int)(target*0.35f);
                    if(target>max) target=max+(int)((target-max)*0.35f);
                    scrollTo(target,0); return true;
                case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                    float moved=downX-e.getX();
                    int targetPage=page;
                    if(moved>w*0.18f) targetPage=page+1;
                    else if(moved<-w*0.18f) targetPage=page-1;
                    goTo(targetPage,true); dragging=false; return true;
            }
            return true;
        }
    }
    PagerView pager;
    LinearLayout[] navCols; TextView[] navTexts; IconView[] navIcons; View[] navLines;

    void showMain(int tab){
        mainTab=tab;
        screen = 0; curBand=-1; curAlbum=-1;
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        // cabeçalho sobre a plateia: logo + nome em duas cores + engrenagem
        ConcertFrame headFrame=new ConcertFrame(0,Color.TRANSPARENT,0.45f);
        LinearLayout head=new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16),dp(16),dp(16),dp(12));
        headFrame.addView(head);
        head.addView(logo(56));
        LinearLayout hc=new LinearLayout(this); hc.setOrientation(LinearLayout.VERTICAL);
        hc.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        LinearLayout nameRow=new LinearLayout(this);
        nameRow.addView(text("Zera",26,TEXT,true));
        nameRow.addView(text("Disco",26,ACCENT,true));
        hc.addView(nameRow);
        hc.addView(text("Sua jornada musical em conquistas",12,MUTED,false));
        head.addView(hc);
        LinearLayout gearBox=new LinearLayout(this); gearBox.setGravity(Gravity.CENTER);
        gearBox.setBackground(roundedStroke(Color.parseColor("#12082A"),24,BORDER,1));
        gearBox.setLayoutParams(new LinearLayout.LayoutParams(dp(46),dp(46)));
        IconView gear=icon("gear",Color.parseColor("#E8E2F7"),26);
        ((LinearLayout.LayoutParams)gear.getLayoutParams()).rightMargin=0;
        gearBox.addView(gear);
        gearBox.setContentDescription("Configurações");
        gearBox.setOnClickListener(v->showSettings());
        head.addView(gearBox); root.addView(headFrame);
        // páginas do menu inferior
        String[] labels={"Início","Bandas","Conquistas","Perfil"};
        String[] icons={"home","music","trophy","person"};
        List<View> pages=new ArrayList<>();
        pages.add(scroll(buildHomePage(), "main:0"));
        pages.add(scroll(buildBandsPage(), "main:1"));
        pages.add(scroll(buildTrophiesPage(), "main:2"));
        pages.add(scroll(buildProfilePage(), "main:3"));
        pager=new PagerView(pages,tab);
        root.addView(pager,new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,0,1));
        // menu inferior flutuante arredondado, ativo dourado com brilho
        LinearLayout navWrap=new LinearLayout(this);
        navWrap.setPadding(dp(14),dp(6),dp(14),dp(12));
        navWrap.setBackgroundColor(BG);
        LinearLayout nav=new LinearLayout(this);
        navCols=new LinearLayout[4]; navTexts=new TextView[4];
        navIcons=new IconView[4]; navLines=new View[4];
        nav.setBackground(gradient(Color.parseColor("#1B0F3D"),Color.parseColor("#0D0620"),26,BORDER));
        nav.setPadding(dp(6),dp(6),dp(6),dp(6));
        nav.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        navWrap.addView(nav);
        for(int i=0;i<4;i++){
            final int idx=i;
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            col.setPadding(0,dp(5),0,dp(5));
            if(i==tab) col.setBackground(roundedStroke(
                Color.parseColor("#2E2008"),20,Color.parseColor("#8A6414"),1));
            View line=new View(this);
            LinearLayout.LayoutParams llp=new LinearLayout.LayoutParams(dp(34),dp(3));
            llp.bottomMargin=dp(5); line.setLayoutParams(llp);
            line.setBackgroundColor(i==tab?ACCENT:Color.TRANSPARENT);
            col.addView(line); navLines[i]=line;
            IconView ic=icon(icons[i],i==tab?ACCENT:MUTED,25);
            ((LinearLayout.LayoutParams)ic.getLayoutParams()).rightMargin=0;
            col.addView(ic); navIcons[i]=ic;
            TextView t=text(labels[i],12,i==tab?ACCENT:MUTED,true);
            t.setGravity(Gravity.CENTER); t.setPadding(0,dp(3),0,0); col.addView(t);
            navCols[i]=col; navTexts[i]=t;
            col.setContentDescription(labels[i]);
            col.setOnClickListener(v->{ if(pager!=null) pager.goTo(idx,true); });
            nav.addView(col);
        }
        root.addView(navWrap);
        setContentView(root);
    }
    void showBands(){ showMain(1); }
    void showDetected(){ showMain(0); } // Descobertas é seção do Início

    /** Próximo álbum/faixa não ouvido da banda, ou null se zerada. */
    Object[] nextOf(Band b){
        for(Album a:b.albums) for(int i=0;i<a.tracks.size();i++)
            if(!a.tracks.get(i).heard) return new Object[]{a,i};
        return null;
    }


    // ---------- anel da coleção e medalha Platina ----------
    class RingView extends View {
        final int percent; final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        RingView(int percent){ super(MainActivity.this); this.percent=percent; }
        @Override protected void onDraw(Canvas c){
            float cx=getWidth()/2f, cy=getHeight()/2f, r=Math.min(cx,cy)-dp(10);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(dp(11)); p.setColor(Color.parseColor("#33215E"));
            c.drawCircle(cx,cy,r,p);
            p.setColor(ACCENT);
            c.drawArc(cx-r,cy-r,cx+r,cy+r,-90,360f*percent/100f,false,p);
            p.setStyle(Paint.Style.FILL); p.setColor(TEXT);
            p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(dp(27)); c.drawText(percent+"%",cx,cy+dp(9),p);

        }
    }
    /** Medalha Platina igual à referência: coroa prateada, louros detalhados,
     *  anel prateado com brilho, arte da banda no círculo dourado e faixa
     *  PLATINA legível. Usada igual em Início, Conquistas e celebração. */
    static void drawMedalArt(Canvas c, float cx, float cy, float r, Bitmap art, Paint p) {
        // brilho dourado atrás
        p.setStyle(Paint.Style.FILL);
        for (int i = 3; i >= 1; i--) {
            p.setColor(ACCENT); p.setAlpha(16 + (3 - i) * 16);
            c.drawCircle(cx, cy, r * (1.05f + 0.22f * i), p);
        }
        p.setAlpha(255);
        // louros: duas ramas de folhas douradas/prateadas subindo dos lados
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 9; i++) {
                double ang = Math.toRadians(215 - i * 16.5); // da base ao topo lateral
                float lx = cx + side * (float) Math.abs(Math.cos(ang)) * r * 1.30f;
                float ly = cy - (float) Math.sin(ang) * r * 1.18f;
                p.setColor(i % 2 == 0 ? Color.parseColor("#E8B33C") : Color.parseColor("#C7CEDD"));
                c.save(); c.translate(lx, ly); c.rotate(side * (58 - i * 15));
                Path leaf = new Path();
                leaf.moveTo(0, -r * 0.36f);
                leaf.quadTo(r * 0.15f, -r * 0.05f, 0, r * 0.30f);
                leaf.quadTo(-r * 0.15f, -r * 0.05f, 0, -r * 0.36f);
                leaf.close(); c.drawPath(leaf, p); c.restore();
            }
        }
        // coroa prateada no topo, com esferas nas pontas
        p.setColor(Color.parseColor("#D9DEE8"));
        float cw = r * 0.56f, cTop = cy - r * 1.62f, cBot = cy - r * 1.10f;
        Path crown = new Path();
        crown.moveTo(cx - cw, cBot); crown.lineTo(cx - cw * 0.94f, cTop + r * 0.24f);
        crown.lineTo(cx - cw * 0.44f, cBot - r * 0.18f); crown.lineTo(cx, cTop);
        crown.lineTo(cx + cw * 0.44f, cBot - r * 0.18f); crown.lineTo(cx + cw * 0.94f, cTop + r * 0.24f);
        crown.lineTo(cx + cw, cBot); crown.close(); c.drawPath(crown, p);
        p.setColor(Color.parseColor("#F2F5FA"));
        c.drawCircle(cx - cw * 0.94f, cTop + r * 0.18f, r * 0.10f, p);
        c.drawCircle(cx, cTop - r * 0.06f, r * 0.11f, p);
        c.drawCircle(cx + cw * 0.94f, cTop + r * 0.18f, r * 0.10f, p);
        p.setColor(Color.parseColor("#AEB6C6"));
        c.drawRoundRect(new RectF(cx - cw, cBot - r * 0.03f, cx + cw, cBot + r * 0.15f), r * 0.05f, r * 0.05f, p);
        // anel prateado com brilho (gradiente) + aro dourado fino
        p.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[]{Color.parseColor("#F2F5FA"), Color.parseColor("#8B93A5"),
                        Color.parseColor("#E9EDF5"), Color.parseColor("#7C8496")},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 1.04f, p); p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1.5f, r * 0.045f));
        p.setColor(ACCENT); c.drawCircle(cx, cy, r * 0.90f, p);
        p.setStyle(Paint.Style.FILL);
        // círculo dourado com a arte da banda dentro
        p.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[]{Color.parseColor("#FFD95E"), Color.parseColor("#F5B81E"),
                        Color.parseColor("#C98A10")}, null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 0.86f, p); p.setShader(null);
        if (art != null) {
            c.save();
            Path clip = new Path();
            clip.addCircle(cx, cy, r * 0.80f, Path.Direction.CW);
            c.clipPath(clip);
            int side = Math.min(art.getWidth(), art.getHeight());
            Rect src = new Rect((art.getWidth() - side) / 2, (art.getHeight() - side) / 2,
                    (art.getWidth() + side) / 2, (art.getHeight() + side) / 2);
            Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(art, src, new RectF(cx - r * 0.80f, cy - r * 0.80f,
                    cx + r * 0.80f, cy + r * 0.80f), bp);
            // véu dourado leve para casar com a medalha
            p.setColor(ACCENT); p.setAlpha(46);
            c.drawCircle(cx, cy, r * 0.80f, p); p.setAlpha(255);
            c.restore();
        } else {
            drawCup(c, cx, cy + r * 0.02f, r * 0.54f, Color.parseColor("#6B4A08"), p);
        }
        // faixa PLATINA prateada, inteira e legível
        float bw = r * 1.22f, by = cy + r * 0.74f, bh = r * 0.44f;
        p.setColor(Color.parseColor("#9AA3B5"));
        Path tailL = new Path(); tailL.moveTo(cx - bw, by + bh * 0.22f);
        tailL.lineTo(cx - bw - r * 0.30f, by + bh * 0.55f);
        tailL.lineTo(cx - bw, by + bh * 0.98f); tailL.close(); c.drawPath(tailL, p);
        Path tailR = new Path(); tailR.moveTo(cx + bw, by + bh * 0.22f);
        tailR.lineTo(cx + bw + r * 0.30f, by + bh * 0.55f);
        tailR.lineTo(cx + bw, by + bh * 0.98f); tailR.close(); c.drawPath(tailR, p);
        p.setShader(new LinearGradient(cx - bw, by, cx + bw, by + bh,
                new int[]{Color.parseColor("#F2F5FA"), Color.parseColor("#C7CEDD"),
                        Color.parseColor("#E9EDF5")}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(cx - bw, by, cx + bw, by + bh), r * 0.08f, r * 0.08f, p);
        p.setShader(null);
        p.setColor(Color.parseColor("#23202E")); p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        float ts = r * 0.32f; p.setTextSize(ts);
        while (p.measureText("PLATINA") > bw * 1.72f && ts > 6) { ts -= 1; p.setTextSize(ts); }
        c.drawText("PLATINA", cx, by + bh * 0.72f, p);
    }
    class MedalView extends View {
        final Band band; final Bitmap art; // decodificada 1x, não a cada redesenho
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MedalView(Band band) {
            super(MainActivity.this); this.band = band;
            this.art = band != null ? coverBitmap(band, null) : null;
        }
        @Override protected void onDraw(Canvas c) {
            float r = Math.min(getWidth(), getHeight()) * 0.33f;
            drawMedalArt(c, getWidth() / 2f, getHeight() * 0.48f, r, art, p);
        }
    }
    View medal(int sizeDp, Band band) {
        MedalView v = new MedalView(band);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(10); v.setLayoutParams(lp);
        v.setContentDescription("Medalha Platina" + (band != null ? " de " + band.name : ""));
        return v;
    }

    /** Pílula "PLATINA" com coroa, como no Muse. */
    LinearLayout platinaPill(){
        LinearLayout pill=new LinearLayout(this); pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(roundedStroke(Color.parseColor("#1A1206"),20,ACCENT,1));
        pill.setPadding(dp(10),dp(4),dp(12),dp(4));
        pill.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        IconView cr=icon("crown",ACCENT,15);
        ((LinearLayout.LayoutParams)cr.getLayoutParams()).rightMargin=dp(5);
        pill.addView(cr);
        pill.addView(text("PLATINA",12,ACCENT,true));
        return pill;
    }

    LinearLayout buildHomePage(){
        LinearLayout root=rootLayout(); root.setPadding(dp(16),dp(10),dp(16),dp(24));
        TextView sub=text("Sua coleção em andamento",14,MUTED,false);
        sub.setPadding(0,dp(2),0,dp(12)); root.addView(sub);
        int tot=0,hea=0,masters=0,golds=0,albums=0;
        for(Band b:bands){ tot+=totalTracks(b); hea+=heardTracks(b); albums+=b.albums.size();
            if(bandEarned(b))masters++;
            for(Album a:b.albums) if(albumEarned(a))golds++; }
        // coleção: texto à esquerda, anel à direita (como no Muse/referências)
        ConcertFrame ringCard=concertCard(BORDER,0.42f);
        LinearLayout ringInner=new LinearLayout(this);
        ringInner.setOrientation(LinearLayout.VERTICAL);
        ringInner.setPadding(dp(18),dp(18),dp(18),dp(18));
        ringCard.addView(ringInner);
        LinearLayout rr=new LinearLayout(this); rr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout rcol=new LinearLayout(this); rcol.setOrientation(LinearLayout.VERTICAL);
        rcol.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        rcol.addView(text("Sua coleção musical",14,MUTED,false));
        LinearLayout bigRow=new LinearLayout(this); bigRow.setGravity(Gravity.CENTER_VERTICAL);
        bigRow.setPadding(0,dp(4),0,dp(2));
        bigRow.addView(text(hea+" de "+tot,24,ACCENT,true));
        TextView bigRest=text(" faixas ouvidas",17,TEXT,true);
        bigRest.setMaxLines(2); bigRow.addView(bigRest);
        rcol.addView(bigRow);
        rcol.addView(text("Continue explorando!",14,MUTED,false));
        LinearLayout trophRow=new LinearLayout(this); trophRow.setGravity(Gravity.CENTER_VERTICAL);
        trophRow.setPadding(0,dp(8),0,0);
        trophRow.addView(icon("trophy",ACCENT,17));
        trophRow.addView(text(masters+" Platina"+(masters==1?"":"s")+"  •  "+golds+" Discos de Ouro",13,ACCENT,true));
        rcol.addView(trophRow);
        rr.addView(rcol);
        RingView ring=new RingView(pct(hea,tot));
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(dp(104),dp(104));
        rlp.leftMargin=dp(10); ring.setLayoutParams(rlp); rr.addView(ring);
        ringInner.addView(rr); root.addView(ringCard);
        // Continue de onde parou
        int contBand=-1, contAlbum=-1, contTrack=-1, contHeard=-1;
        for(int i=0;i<bands.size();i++){
            Band b=bands.get(i);
            if(totalTracks(b)==0 || heardTracks(b)>=totalTracks(b)) continue;
            Object[] nx=nextOf(b); if(nx==null) continue;
            Album a=(Album)nx[0]; int heard=heardTracks(a);
            if(heard>0 && heard<a.tracks.size() && heard>contHeard){
                contBand=i; contAlbum=b.albums.indexOf(a); contTrack=(int)nx[1]; contHeard=heard;
            }
        }
        if(contBand>=0){
            final int fb=contBand, fa=contAlbum;
            Band b=bands.get(contBand); Album a=b.albums.get(contAlbum);
            int heard=heardTracks(a), total=a.tracks.size(), rem=total-heard;
            LinearLayout c=card(); c.setPadding(dp(16),dp(16),dp(16),dp(16));
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(coverView(a.cover,slug(b.name)+"__"+slug(a.title)+".jpg",a.title,88));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            LinearLayout contLabel=new LinearLayout(this); contLabel.setGravity(Gravity.CENTER_VERTICAL);
            contLabel.addView(icon("play",ACCENT,13));
            contLabel.addView(text("CONTINUE DE ONDE PAROU",12,ACCENT,true));
            col.addView(contLabel);
            TextView track=text((contTrack+1)+". "+a.tracks.get(contTrack).title,20,TEXT,true);
            track.setMaxLines(2); track.setEllipsize(android.text.TextUtils.TruncateAt.END);
            track.setPadding(0,dp(4),0,dp(2)); col.addView(track);
            TextView alb=text(a.title+(a.year>0?" ("+a.year+")":"")+" — "+b.name,14,MUTED,false);
            alb.setMaxLines(2); col.addView(alb);
            col.addView(text(heard+" de "+total+" faixas ouvidas • "
                +(rem==1?"falta 1 faixa":"faltam "+rem+" faixas"),13,ACCENT,false));
            r.addView(col); c.addView(r);
            c.addView(bar(pct(heard,total),ACCENT));
            c.setOnClickListener(v->showTracks(fb,fa));
            root.addView(c);
        }
        // Sala de Troféus resumida (medalha Platina) + próximo troféu
        LinearLayout secRow=sectionTitle("trophy",ACCENT,"Sala de Troféus",18);
        TextView verTodos=text("Ver todos ›",13,ACCENT,true);
        secRow.addView(verTodos);
        secRow.setOnClickListener(v->showMain(2));
        root.addView(secRow);
        boolean anyPlat=false;
        for(Band b:bands) if(bandEarned(b)){
            anyPlat=true;
            ConcertFrame c=concertCard(Color.parseColor("#8A6414"),0.30f);
            LinearLayout cInner=new LinearLayout(this);
            cInner.setOrientation(LinearLayout.VERTICAL);
            cInner.setPadding(dp(16),dp(14),dp(16),dp(14));
            c.addView(cInner);
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(medal(110,b));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            col.addView(platinaPill());
            TextView nm=text(b.name,20,TEXT,true); nm.setMaxLines(2);
            nm.setPadding(0,dp(5),0,dp(2)); col.addView(nm);
            col.addView(text(b.trophyAt.isEmpty()?"Discografia completa"
                :"Conquistada em "+formatDate(b.trophyAt),13,MUTED,false));
            r.addView(col); cInner.addView(r);
            c.setOnClickListener(v->showMain(2));
            root.addView(c);
        }
        if(!anyPlat) root.addView(text("Nenhuma Platina ainda — complete uma discografia para conquistar a primeira.",14,MUTED,false));
        Band nb=null; Album na=null; int bestRem=Integer.MAX_VALUE;
        for(Band b:bands) for(Album a:b.albums){
            int rem=a.tracks.size()-heardTracks(a);
            if(rem>0 && heardTracks(a)>0 && rem<bestRem){bestRem=rem;nb=b;na=a;}
        }
        if(na!=null){
            root.addView(sectionTitle("target",ACCENT,"Próximo troféu",18));
            LinearLayout c=card();
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(coverView(na.cover,slug(nb.name)+"__"+slug(na.title)+".jpg",na.title,56));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            TextView nm=text(na.title+" — "+nb.name,16,TEXT,true); nm.setMaxLines(2); col.addView(nm);
            col.addView(text("Faltam "+bestRem+(bestRem==1?" faixa":" faixas")
                +" para o Disco de Ouro",13,ACCENT,false));
            r.addView(col);
            IconView chev=icon("chevron",MUTED,18);
            ((LinearLayout.LayoutParams)chev.getLayoutParams()).rightMargin=0;
            r.addView(chev); c.addView(r);
            c.addView(bar(pct(heardTracks(na),na.tracks.size()),ACCENT));
            int bi=bands.indexOf(nb), ai=nb.albums.indexOf(na);
            c.setOnClickListener(v->showTracks(bi,ai));
            root.addView(c);
        }
        // Descobertas: seção fixa do Início (não é aba), visível mesmo vazia
        root.addView(sectionTitle("headphones",ACCENT,"Descobertas",18));
        if(detected.isEmpty()){
            LinearLayout empty=card();
            empty.addView(text("Nenhuma banda descoberta ainda. Ouça 5 ou mais músicas "
                +"diferentes de um artista fora do registro e ele aparece aqui para você "
                +"decidir se adiciona.",14,MUTED,false));
            root.addView(empty);
        } else {
            TextView dsub=text("Artistas fora do registro com 5 ou mais músicas ouvidas. Você decide:",13,MUTED,false);
            dsub.setPadding(0,0,0,dp(10)); root.addView(dsub);
            addDetectedCards(root);
        }
        return root;
    }

    /** Card de número da grade do Perfil. */
    LinearLayout statCard(String value, String label, int valueColor) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setBackground(gradient(Color.parseColor("#211145"), CARD, 16, BORDER));
        c.setPadding(dp(8), dp(14), dp(8), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        c.setLayoutParams(lp);
        TextView v = text(value, 22, valueColor, true);
        v.setGravity(Gravity.CENTER); v.setMaxLines(1);
        c.addView(v);
        TextView l = text(label, 11, MUTED, false);
        l.setGravity(Gravity.CENTER); l.setMaxLines(2);
        l.setPadding(0, dp(3), 0, 0);
        c.addView(l);
        return c;
    }
    LinearLayout statRow(LinearLayout a, LinearLayout b) {
        LinearLayout row = new LinearLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        row.setLayoutParams(lp);
        ((LinearLayout.LayoutParams) a.getLayoutParams()).rightMargin = dp(10);
        row.addView(a); row.addView(b);
        return row;
    }
    /** Banda do registro pelo nome (para foto/capa dos mais ouvidos). */
    Band findBand(String name) {
        if (name == null) return null;
        for (Band b : bands) if (normKey(b.name).equals(normKey(name))) return b;
        return null;
    }
    /** Linha "mais ouvido" com foto/capa, nome e contagem. */
    LinearLayout topRow(String label, View thumb, String name, int count) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        row.addView(thumb);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        col.addView(text(label, 11, MUTED, true));
        TextView nm = text(name, 15, TEXT, true);
        nm.setMaxLines(2); nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(nm);
        row.addView(col);
        if (count > 0) row.addView(text(count + "x", 15, ACCENT, true));
        return row;
    }

    LinearLayout buildProfilePage(){
        LinearLayout root=rootLayout(); root.setPadding(dp(16),dp(10),dp(16),dp(24));
        int tot=0,hea=0,albums=0,albumsDone=0;
        for(Band b:bands){ tot+=totalTracks(b); hea+=heardTracks(b); albums+=b.albums.size();
            for(Album a:b.albums) if(albumComplete(a)) albumsDone++; }
        JSONObject st=null;
        try{ if(!statsJson.isEmpty()) st=new JSONObject(statsJson); }catch(Exception ignored){}
        // topo: avatar + nome sobre a plateia
        ConcertFrame topFrame=concertCard(BORDER,0.40f);
        LinearLayout topInner=new LinearLayout(this);
        topInner.setOrientation(LinearLayout.VERTICAL);
        topInner.setGravity(Gravity.CENTER_HORIZONTAL);
        topInner.setPadding(dp(16),dp(18),dp(16),dp(16));
        topFrame.addView(topInner);
        String displayName=lbUser.trim().isEmpty()?"Colecionador":lbUser.trim();
        TextView avatar=text(displayName.substring(0,1).toUpperCase(Locale.US),30,Color.BLACK,true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(roundedStroke(ACCENT,36,Color.parseColor("#FFE9A8"),2));
        LinearLayout.LayoutParams avLp=new LinearLayout.LayoutParams(dp(72),dp(72));
        avatar.setLayoutParams(avLp);
        topInner.addView(avatar);
        TextView nm=text(displayName,21,TEXT,true);
        nm.setGravity(Gravity.CENTER); nm.setPadding(0,dp(9),0,dp(2));
        topInner.addView(nm);
        TextView role=text("Suas estatísticas de música",13,MUTED,false);
        role.setGravity(Gravity.CENTER);
        topInner.addView(role);
        root.addView(topFrame);
        // grade de números
        String listens=(st!=null && st.optInt("totalListens",-1)>=0)
            ? String.valueOf(st.optInt("totalListens")) : "—";
        root.addView(statRow(
            statCard(listens,"músicas ouvidas (ListenBrainz)",ACCENT),
            statCard(pct(hea,tot)+"%","da coleção • "+hea+" de "+tot+" faixas",BLUE)));
        root.addView(statRow(
            statCard(String.valueOf(albumsDone),"álbuns completos de "+albums,TEXT),
            statCard(String.valueOf(bands.size()),bands.size()==1?"banda no registro":"bandas no registro",TEXT)));
        if(lbUser.isEmpty()){
            LinearLayout c=card();
            c.addView(text("Conecte seu usuário do ListenBrainz nas Configurações para ver "
                +"quantas músicas você ouviu no total e os mais ouvidos.",14,MUTED,false));
            root.addView(c);
        } else if(st==null){
            LinearLayout c=card();
            c.addView(text(statsLoading?"Buscando suas estatísticas no ListenBrainz…"
                :"Estatísticas do ListenBrainz ainda não carregadas.",14,MUTED,false));
            root.addView(c);
        }
        if(st!=null){
            // gênero em destaque com barra
            String genre=st.optString("genre","");
            if(!genre.isEmpty()){
                LinearLayout gc=card();
                LinearLayout gt=sectionTitle("music",ACCENT,"Gênero mais ouvido",15);
                gt.setPadding(0,0,0,dp(4)); gc.addView(gt);
                LinearLayout grow=new LinearLayout(this);
                grow.setGravity(Gravity.CENTER_VERTICAL);
                TextView gname=text(genre,20,ACCENT,true);
                gname.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,1));
                grow.addView(gname);
                int gp=st.optInt("genrePct",0);
                if(gp>0) grow.addView(text(gp+"%",16,TEXT,true));
                gc.addView(grow);
                if(gp>0) gc.addView(bar(gp,ACCENT));
                root.addView(gc);
            }
            // mais ouvidos com foto/capa
            LinearLayout top=card();
            LinearLayout topTitle=sectionTitle("star",ACCENT,"Mais ouvidos",17);
            topTitle.setPadding(0,0,0,dp(2)); top.addView(topTitle);
            String topArtist=st.optString("topArtist","");
            if(!topArtist.isEmpty()){
                Band tb=findBand(topArtist);
                View thumb=tb!=null?bandAvatar(tb,48)
                    :coverView(null,"",topArtist,48);
                top.addView(topRow("BANDA MAIS OUVIDA",thumb,topArtist,
                    st.optInt("topArtistCount",0)));
            }
            String topAlbum=st.optString("topAlbumTitle","");
            if(topAlbum.isEmpty()) topAlbum=st.optString("topAlbum","");
            if(!topAlbum.isEmpty()){
                String albArtist=st.optString("topAlbumArtist","");
                Band ab=findBand(albArtist);
                View thumb=coverView(null,
                    ab!=null?slug(ab.name)+"__"+slug(topAlbum)+".jpg":"",topAlbum,48);
                top.addView(topRow("ÁLBUM MAIS OUVIDO",thumb,
                    albArtist.isEmpty()?topAlbum:topAlbum+" — "+albArtist,
                    st.optInt("topAlbumCount",0)));
            }
            String topTrack=st.optString("topTrackTitle","");
            if(topTrack.isEmpty()) topTrack=st.optString("topTrack","");
            if(!topTrack.isEmpty()){
                String trkArtist=st.optString("topTrackArtist","");
                Band kb=findBand(trkArtist);
                View thumb=kb!=null?bandAvatar(kb,48):coverView(null,"",topTrack,48);
                top.addView(topRow("MÚSICA MAIS OUVIDA",thumb,
                    trkArtist.isEmpty()?topTrack:topTrack+" — "+trkArtist,
                    st.optInt("topTrackCount",0)));
            }
            root.addView(top);
        }
        // progresso por banda em cards com foto e barra
        root.addView(sectionTitle("chart",ACCENT,"Progresso por banda",18));
        if(bands.isEmpty()) root.addView(text("Nenhuma banda ainda.",14,MUTED,false));
        for(Band b:bands){
            int bt=totalTracks(b), bh=heardTracks(b), p=pct(bh,bt);
            LinearLayout bc=card();
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(bandAvatar(b,52));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            LinearLayout nr=new LinearLayout(this); nr.setGravity(Gravity.CENTER_VERTICAL);
            TextView bnm=text(b.name,16,TEXT,true); bnm.setMaxLines(2);
            bnm.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            nr.addView(bnm);
            nr.addView(text(p+"%",16,p==100?ACCENT:BLUE,true));
            col.addView(nr);
            col.addView(text(bh+" de "+bt+" faixas",13,MUTED,false));
            r.addView(col); bc.addView(r);
            bc.addView(bar(p,p==100?ACCENT:BLUE));
            root.addView(bc);
        }
        if(!lbUser.isEmpty() && !statsLoading) fetchStats(false);
        return root;
    }

    /** Estatísticas do ListenBrainz p/ o Perfil: total, tops e gênero (iTunes). */
    void fetchStats(boolean force){
        if(lbUser.isEmpty() || statsLoading) return;
        try{
            if(!force && !statsJson.isEmpty()){
                long at=new JSONObject(statsJson).optLong("at",0);
                if(System.currentTimeMillis()-at < 30L*60*1000) return;
            }
        }catch(Exception ignored){}
        statsLoading=true;
        final String user=lbUser;
        new Thread(()->{
            try{
                Map<String,Integer> artists=new HashMap<>(), albumsM=new HashMap<>(), tracksM=new HashMap<>();
                Map<String,String> artistDisp=new HashMap<>(), albumDisp=new HashMap<>(), trackDisp=new HashMap<>();
                int total=0; long maxTs=0;
                for(int page=0;page<5;page++){
                    String url="https://api.listenbrainz.org/1/user/"
                        +URLEncoder.encode(user,"UTF-8")+"/listens?count=1000"
                        +(maxTs>0?"&max_ts="+maxTs:"");
                    JSONObject payload=new JSONObject(httpGet(url,false)).optJSONObject("payload");
                    if(payload==null) break;
                    if(page==0) total=payload.optInt("count",0);
                    JSONArray listens=payload.optJSONArray("listens");
                    if(listens==null||listens.length()==0) break;
                    long oldest=Long.MAX_VALUE;
                    for(int i=0;i<listens.length();i++){
                        JSONObject item=listens.getJSONObject(i);
                        long ts=item.optLong("listened_at",0);
                        if(ts>0&&ts<oldest)oldest=ts;
                        JSONObject meta=item.optJSONObject("track_metadata");
                        if(meta==null)continue;
                        String artist=meta.optString("artist_name","");
                        String track=meta.optString("track_name","");
                        String release=meta.optString("release_name","");
                        if(!artist.isEmpty()){
                            String k=normKey(artist);
                            artists.put(k,artists.getOrDefault(k,0)+1);
                            if(!artistDisp.containsKey(k))artistDisp.put(k,artist);
                            if(!release.isEmpty()){
                                String ak=k+"|"+normKey(release);
                                albumsM.put(ak,albumsM.getOrDefault(ak,0)+1);
                                if(!albumDisp.containsKey(ak))albumDisp.put(ak,release);
                            }
                            if(!track.isEmpty()){
                                String tk=k+"|"+normKey(track);
                                tracksM.put(tk,tracksM.getOrDefault(tk,0)+1);
                                if(!trackDisp.containsKey(tk))trackDisp.put(tk,track);
                            }
                        }
                    }
                    if(listens.length()<1000||oldest==Long.MAX_VALUE)break;
                    maxTs=oldest;
                }
                if(total<=0){ int sum=0; for(int v:artists.values())sum+=v; total=sum; }
                JSONObject st=new JSONObject();
                st.put("totalListens",total); st.put("at",System.currentTimeMillis());
                String topArtistKey=null; int topArtistCount=0;
                for(Map.Entry<String,Integer> e:artists.entrySet())
                    if(e.getValue()>topArtistCount){topArtistCount=e.getValue();topArtistKey=e.getKey();}
                if(topArtistKey!=null){
                    st.put("topArtist",artistDisp.get(topArtistKey));
                    st.put("topArtistCount",topArtistCount);
                    // gênero: soma as escutas dos artistas mais ouvidos por
                    // primaryGenreName do iTunes (homônimo exato), com % real
                    try{
                        List<Map.Entry<String,Integer>> byCount=
                            new ArrayList<>(artists.entrySet());
                        Collections.sort(byCount,(x,y)->y.getValue()-x.getValue());
                        Map<String,Integer> genreCounts=new HashMap<>();
                        int genreTotal=0;
                        for(int i=0;i<Math.min(8,byCount.size());i++){
                            String ak2=byCount.get(i).getKey();
                            for(ArtistHit h:searchArtistsItunes(artistDisp.get(ak2)))
                                if(normKey(h.name).equals(ak2) && h.detail!=null
                                        && !h.detail.isEmpty()){
                                    genreCounts.put(h.detail,
                                        genreCounts.getOrDefault(h.detail,0)
                                            +byCount.get(i).getValue());
                                    genreTotal+=byCount.get(i).getValue();
                                    break;
                                }
                        }
                        String bestGenre=null; int bestGenreCount=0;
                        for(Map.Entry<String,Integer> e:genreCounts.entrySet())
                            if(e.getValue()>bestGenreCount){
                                bestGenreCount=e.getValue(); bestGenre=e.getKey(); }
                        if(bestGenre!=null){
                            st.put("genre",bestGenre);
                            if(genreTotal>0) st.put("genrePct",
                                Math.round(100f*bestGenreCount/genreTotal));
                        }
                    }catch(Exception ignored){}
                }
                // álbum/música mais ouvidos (nome a partir da chave normalizada é feio;
                // guarda também o nome de exibição via segunda passada simples)
                String bestAlbum=null; int bestAlbumCount=0;
                for(Map.Entry<String,Integer> e:albumsM.entrySet())
                    if(e.getValue()>bestAlbumCount){bestAlbumCount=e.getValue();bestAlbum=e.getKey();}
                if(bestAlbum!=null){
                    String ak=bestAlbum.substring(0,bestAlbum.indexOf('|'));
                    st.put("topAlbumTitle",albumDisp.getOrDefault(bestAlbum,bestAlbum));
                    st.put("topAlbumArtist",artistDisp.getOrDefault(ak,ak));
                    st.put("topAlbum",albumDisp.getOrDefault(bestAlbum,bestAlbum)
                        +" — "+artistDisp.getOrDefault(ak,ak));
                    st.put("topAlbumCount",bestAlbumCount);
                }
                String bestTrack=null; int bestTrackCount=0;
                for(Map.Entry<String,Integer> e:tracksM.entrySet())
                    if(e.getValue()>bestTrackCount){bestTrackCount=e.getValue();bestTrack=e.getKey();}
                if(bestTrack!=null){
                    String ak=bestTrack.substring(0,bestTrack.indexOf('|'));
                    st.put("topTrackTitle",trackDisp.getOrDefault(bestTrack,bestTrack));
                    st.put("topTrackArtist",artistDisp.getOrDefault(ak,ak));
                    st.put("topTrack",trackDisp.getOrDefault(bestTrack,bestTrack)
                        +" — "+artistDisp.getOrDefault(ak,ak));
                    st.put("topTrackCount",bestTrackCount);
                }
                statsJson=st.toString(); save();
            }catch(Exception e){ android.util.Log.w("ZeraDisco","fetchStats falhou",e); }
            statsLoading=false;
            runOnUiThread(()->{ if(mainTab==3 && screen==0) refreshCurrent(); });
        }).start();
    }

    LinearLayout buildBandsPage(){
        LinearLayout root=rootLayout(); root.setPadding(dp(16),dp(10),dp(16),dp(24));
        LinearLayout row=new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        TextView sb=text("Bandas",22,TEXT,true);
        sb.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
        row.addView(sb);
        Button add=button("+ Adicionar banda",Color.parseColor("#2F7BFF"),Color.WHITE);
        add.setTextSize(14);
        LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,dp(44)); alp.topMargin=0;
        add.setLayoutParams(alp); add.setPadding(dp(14),0,dp(14),0);
        add.setOnClickListener(v->chooseAddBand()); row.addView(add);
        row.setPadding(0,0,0,dp(12)); root.addView(row);
        if(bands.isEmpty())
            root.addView(text("Nenhuma banda ainda. Toque em \"Adicionar banda\" para começar.",15,MUTED,false));
        for(int i=0;i<bands.size();i++){
            final int idx=i; Band b=bands.get(i);
            int total=totalTracks(b),heard=heardTracks(b),p=pct(heard,total);
            LinearLayout c=card();
            LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(bandAvatar(b,56));
            LinearLayout info=new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL);
            info.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            LinearLayout nr=new LinearLayout(this); nr.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=text(b.name,18,TEXT,true);
            name.setMaxLines(2); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            nr.addView(name);
            if(bandEarned(b)){ IconView cr=icon("crown",ACCENT,18);
                ((LinearLayout.LayoutParams)cr.getLayoutParams()).rightMargin=dp(6); nr.addView(cr); }
            nr.addView(text(p+"%",18,p==100?ACCENT:BLUE,true));
            info.addView(nr);
            Object[] nx=nextOf(b);
            String detail;
            if(nx==null && total>0) detail="Platina conquistada — discografia zerada!";
            else if(nx!=null){ Album a=(Album)nx[0]; int ti=(int)nx[1];
                detail="Próxima: "+(ti+1)+". "+a.tracks.get(ti).title+" — "+a.title; }
            else detail=b.albums.size()+" álbuns";
            TextView dt=text(detail,13,p==100?ACCENT:MUTED,false); dt.setMaxLines(2);
            info.addView(dt);
            info.addView(text(heard+" de "+total+" faixas • "+b.albums.size()+" álbuns",12,MUTED,false));
            info.addView(achievementsSummary(b));
            top.addView(info);
            IconView chev=icon("chevron",MUTED,18);
            ((LinearLayout.LayoutParams)chev.getLayoutParams()).rightMargin=0;
            top.addView(chev); c.addView(top);
            c.addView(bar(p,p==100?ACCENT:BLUE));
            c.setOnClickListener(v->showAlbums(idx));
            c.setOnLongClickListener(v->{confirmDeleteBand(idx);return true;});
            root.addView(c);
        }
        return root;
    }

    /** Detalhe ampliado de uma banda na prateleira de Conquistas
     *  (Platina + álbuns). Montado sob demanda e inserido logo abaixo do
     *  card resumido; ampliar/recolher só alterna a visibilidade deste
     *  container, sem reconstruir a página — assim o card fica onde
     *  estava na tela e a rolagem não volta para o começo. */
    LinearLayout buildShelfDetail(Band b){
        LinearLayout detail=new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        int bp=pct(heardTracks(b),totalTracks(b));
        // detalhe ampliado da banda
        if(bandEarned(b)){
            LinearLayout pc=card();
            LinearLayout pr=new LinearLayout(this); pr.setGravity(Gravity.CENTER_VERTICAL);
            pr.addView(medal(84,b));
            LinearLayout pcol=new LinearLayout(this); pcol.setOrientation(LinearLayout.VERTICAL);
            pcol.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            pcol.addView(platinaPill());
            pcol.addView(text(b.trophyAt.isEmpty()?"Discografia completa"
                :"Conquistada em "+formatDate(b.trophyAt),13,MUTED,false));
            pr.addView(pcol); pc.addView(pr);
            LinearLayout share=shareButton();
            share.setOnClickListener(v->shareAchievement(b,null));
            pc.addView(share);
            pc.setOnClickListener(v->showCelebration(b,null,"PLATINA!",
                "Discografia completa: "+b.name,b.trophyAt));
            detail.addView(pc);
        }
        for(Album a:b.albums){
            boolean has=albumEarned(a);
            int heard=heardTracks(a),total=a.tracks.size(),pp=pct(heard,total);
            LinearLayout ac=card();
            LinearLayout ar=new LinearLayout(this); ar.setGravity(Gravity.CENTER_VERTICAL);
            ar.addView(coverView(a.cover,slug(b.name)+"__"+slug(a.title)+".jpg",a.title,48));
            LinearLayout acol=new LinearLayout(this); acol.setOrientation(LinearLayout.VERTICAL);
            acol.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            LinearLayout nmRow=new LinearLayout(this); nmRow.setGravity(Gravity.CENTER_VERTICAL);
            if(!has){ IconView lk=icon("lock",MUTED,15);
                ((LinearLayout.LayoutParams)lk.getLayoutParams()).rightMargin=dp(6); nmRow.addView(lk); }
            TextView anm=text(a.title+(a.year>0?" ("+a.year+")":""),15,has?TEXT:MUTED,true);
            anm.setMaxLines(2); nmRow.addView(anm); acol.addView(nmRow);
            acol.addView(text(has?(a.trophyAt.isEmpty()?"Disco de Ouro"
                :"Disco de Ouro em "+formatDate(a.trophyAt))
                :heard+" de "+total+" faixas • "+pp+"%",13,MUTED,false));
            ar.addView(acol);
            if(has) ar.addView(trophyIcon(false,44));
            ac.addView(ar);
            if(has){ final Album fa2=a;
                LinearLayout share=shareButton();
                share.setOnClickListener(v->shareAchievement(b,fa2));
                ac.addView(share); }
            ac.addView(bar(pp,has?ACCENT:BLUE));
            if(has) ac.setOnClickListener(v->showCelebration(b,a,"Disco de Ouro conquistado!",
                a.title+" — "+b.name,a.trophyAt));
            detail.addView(ac);
        }
        if(!bandEarned(b)){
            int rem=totalTracks(b)-heardTracks(b);
            TextView t=text("Platina de "+b.name+": "+bp+"% • faltam "+rem
                +(rem==1?" faixa":" faixas"),13,MUTED,false);
            t.setPadding(0,0,0,dp(10)); detail.addView(t);
        }
        return detail;
    }

    LinearLayout buildTrophiesPage(){
        LinearLayout root=rootLayout(); root.setPadding(dp(16),dp(10),dp(16),dp(24));
        int masters=0,albumGot=0,albumTotal=0;
        for(Band b:bands){ if(bandEarned(b))masters++;
            for(Album a:b.albums){albumTotal++; if(albumEarned(a))albumGot++;} }
        LinearLayout salaTitle=sectionTitle("trophy",ACCENT,"Sala de Troféus",22);
        root.addView(salaTitle);
        TextView sub=text(masters+" Platina"+(masters==1?"":"s")+" • "+albumGot+" de "+albumTotal
            +" Discos de Ouro",14,MUTED,false);
        sub.setPadding(0,dp(3),0,dp(14)); root.addView(sub);
        if(bands.isEmpty()){
            root.addView(text("Adicione uma banda e complete álbuns para ganhar os primeiros troféus.",15,MUTED,false));
            return root;
        }
        // Platinas em destaque
        for(Band b:bands) if(bandEarned(b)){
            ConcertFrame c=concertCard(Color.parseColor("#8A6414"),0.30f);
            LinearLayout cInner=new LinearLayout(this);
            cInner.setOrientation(LinearLayout.VERTICAL);
            cInner.setPadding(dp(16),dp(14),dp(16),dp(14));
            c.addView(cInner);
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(medal(110,b));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            col.addView(platinaPill());
            TextView nm=text(b.name,20,TEXT,true); nm.setMaxLines(2);
            nm.setPadding(0,dp(5),0,dp(2)); col.addView(nm);
            col.addView(text(b.trophyAt.isEmpty()?"Discografia completa"
                :"Conquistada em "+formatDate(b.trophyAt),13,MUTED,false));
            r.addView(col); cInner.addView(r);
            LinearLayout share=shareButton(); share.setOnClickListener(v->shareAchievement(b,null));
            cInner.addView(share);
            c.setOnClickListener(v->showCelebration(b,null,"PLATINA!",
                "Discografia completa: "+b.name,b.trophyAt));
            root.addView(c);
        }
        // Próximo troféu
        Band nb=null; Album na=null; int bestRem=Integer.MAX_VALUE;
        for(Band b:bands) for(Album a:b.albums){
            int rem=a.tracks.size()-heardTracks(a);
            if(rem>0 && heardTracks(a)>0 && rem<bestRem){bestRem=rem;nb=b;na=a;}
        }
        if(na!=null){
            final Band fb=nb; final Album fa=na;
            root.addView(sectionTitle("target",ACCENT,"Próximo troféu",18));
            LinearLayout c=card();
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(coverView(na.cover,slug(nb.name)+"__"+slug(na.title)+".jpg",na.title,56));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            TextView nm=text(na.title+" — "+nb.name,16,TEXT,true); nm.setMaxLines(2); col.addView(nm);
            col.addView(text("Faltam "+bestRem+(bestRem==1?" faixa":" faixas")
                +" para o Disco de Ouro",13,ACCENT,false));
            r.addView(col);
            IconView chev=icon("chevron",MUTED,18);
            ((LinearLayout.LayoutParams)chev.getLayoutParams()).rightMargin=0;
            r.addView(chev); c.addView(r);
            c.addView(bar(pct(heardTracks(na),na.tracks.size()),ACCENT));
            int bi=bands.indexOf(nb), ai=nb.albums.indexOf(na);
            c.setOnClickListener(v->showTracks(bi,ai));
            root.addView(c);
        }
        // Discos de Ouro recentes
        List<Object[]> recent=new ArrayList<>();
        for(Band b:bands) for(Album a:b.albums) if(albumEarned(a)) recent.add(new Object[]{b,a});
        Collections.sort(recent,(x,y)->((Album)y[1]).trophyAt.compareTo(((Album)x[1]).trophyAt));
        if(!recent.isEmpty()){
            root.addView(sectionTitle("trophy",ACCENT,"Discos de Ouro recentes",18));
            HorizontalScrollView hs=new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout shelf=new LinearLayout(this);
            for(int i=0;i<Math.min(8,recent.size());i++){
                Band b=(Band)recent.get(i)[0]; Album a=(Album)recent.get(i)[1];
                LinearLayout item=new LinearLayout(this); item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER_HORIZONTAL);
                item.setPadding(0,0,dp(12),dp(4));
                View cov=coverView(a.cover,slug(b.name)+"__"+slug(a.title)+".jpg",a.title,72);
                ((LinearLayout.LayoutParams)cov.getLayoutParams()).rightMargin=0;
                item.addView(cov);
                View ic=trophyIcon(false,30);
                ((LinearLayout.LayoutParams)ic.getLayoutParams()).rightMargin=0;
                item.addView(ic);
                TextView t=text(a.title,11,TEXT,true); t.setMaxLines(2);
                t.setGravity(Gravity.CENTER);
                t.setLayoutParams(new LinearLayout.LayoutParams(dp(84),ViewGroup.LayoutParams.WRAP_CONTENT));
                item.addView(t);
                item.setOnClickListener(v->showCelebration(b,a,"Disco de Ouro conquistado!",
                    a.title+" — "+b.name,a.trophyAt));
                shelf.addView(item);
            }
            hs.addView(shelf); root.addView(hs);
        }
        // Prateleira por banda: um card resumido por artista; apertar amplia
        // no lugar (Platina + álbuns daquela banda), apertar de novo recolhe.
        root.addView(sectionTitle("music",ACCENT,"Prateleira por banda",18));
        for(Band b:bands){
            final Band fb=b;
            boolean expanded=expandedShelfBands.contains(normKey(b.name));
            LinearLayout c=card();
            LinearLayout r=new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(bandAvatar(b,52));
            LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            TextView nm=text(b.name,17,TEXT,true); nm.setMaxLines(2); col.addView(nm);
            col.addView(achievementsSummary(b));
            int bp=pct(heardTracks(b),totalTracks(b));
            col.addView(text(b.albums.size()+" álbuns • "+bp+"% da discografia ouvida",12,MUTED,false));
            r.addView(col);
            IconView chev=icon("chevron",ACCENT,20);
            ((LinearLayout.LayoutParams)chev.getLayoutParams()).rightMargin=0;
            if(expanded) chev.setRotation(90);
            r.addView(chev);
            c.addView(r);
            c.addView(bar(bp,bandEarned(b)?ACCENT:BLUE));
            c.setContentDescription(b.name+": "+(expanded?"recolher":"ampliar")+" conquistas");
            root.addView(c);
            // Container do detalhe logo abaixo do card: ampliar/recolher
            // só alterna visibilidade (montando o detalhe na 1ª vez), SEM
            // refreshCurrent/showMain — reconstruir a página criava um
            // ScrollView novo no topo e jogava a tela para o começo de
            // Conquistas, mesmo com guardar/restaurar scrollY.
            LinearLayout detail=new LinearLayout(this);
            detail.setOrientation(LinearLayout.VERTICAL);
            detail.setVisibility(expanded?View.VISIBLE:View.GONE);
            if(expanded) detail.addView(buildShelfDetail(fb));
            root.addView(detail);
            c.setOnClickListener(v->{
                String k=normKey(fb.name);
                boolean nowExpanded;
                if(expandedShelfBands.remove(k)) nowExpanded=false;
                else { expandedShelfBands.add(k); nowExpanded=true; }
                if(nowExpanded && detail.getChildCount()==0)
                    detail.addView(buildShelfDetail(fb));
                detail.setVisibility(nowExpanded?View.VISIBLE:View.GONE);
                chev.setRotation(nowExpanded?90:0);
                c.setContentDescription(fb.name+": "
                    +(nowExpanded?"recolher":"ampliar")+" conquistas");
            });
            if(!expanded) continue;
        }
        TextView hint=text("Toque num troféu conquistado para rever a celebração.",12,MUTED,false);
        hint.setPadding(0,dp(8),0,0); root.addView(hint);
        return root;
    }

    void addDetectedCards(LinearLayout root){
        for(Detected d:new ArrayList<>(detected)){
            LinearLayout c=card();
            TextView nm=text(d.name,19,TEXT,true); nm.setMaxLines(2); c.addView(nm);
            String when=d.recentTs>0?" • última ouvida em "+formatDate(
                new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(new Date(d.recentTs*1000))):"";
            c.addView(text(d.count+" músicas ouvidas"+when,13,MUTED,false));
            if(!d.trackTitles.isEmpty()){
                StringBuilder sample=new StringBuilder();
                for(int i=0;i<Math.min(5,d.trackTitles.size());i++){
                    if(i>0)sample.append(" • "); sample.append(d.trackTitles.get(i)); }
                if(d.trackTitles.size()>5)sample.append("…");
                TextView sm=text(sample.toString(),13,MUTED,false);
                sm.setPadding(0,dp(4),0,0); c.addView(sm);
            }
            LinearLayout btnRow=new LinearLayout(this);
            Button add=button("+ Adicionar",ACCENT,Color.BLACK);
            add.setLayoutParams(new LinearLayout.LayoutParams(0,dp(50),1));
            add.setOnClickListener(v->acceptDetected(d)); btnRow.addView(add);
            Button ign=button("Ignorar",CARD2,TEXT);
            LinearLayout.LayoutParams ignLp=new LinearLayout.LayoutParams(0,dp(50),1);
            ignLp.leftMargin=dp(10); ignLp.topMargin=dp(10); ign.setLayoutParams(ignLp);
            ign.setOnClickListener(v->{
                ignoredArtists.add(normKey(d.name)); detected.remove(d); save();
                Toast.makeText(this,"\""+d.name+"\" ignorada: não será sugerida de novo.",
                    Toast.LENGTH_LONG).show();
                showMain(0);
            });
            btnRow.addView(ign); c.addView(btnRow); root.addView(c);
        }
    }

    void showAlbums(int bandIdx) {
        enterScreen(1, bandIdx, -1);
        Band b = bands.get(bandIdx);
        LinearLayout root = rootLayout();
        int p = pct(heardTracks(b), totalTracks(b));
        root.addView(headerBox(b.name,
                p + "% da discografia ouvida • " + b.albums.size() + " álbuns"));

        if (b.albums.isEmpty())
            root.addView(text("Nenhum álbum ainda. Adicione o primeiro abaixo.", 15, MUTED, false));

        for (int i = 0; i < b.albums.size(); i++) {
            final int idx = i; Album a = b.albums.get(i);
            int heard = heardTracks(a), total = a.tracks.size(), ap = pct(heard, total);
            LinearLayout c = card();
            LinearLayout topRow = new LinearLayout(this);
            topRow.setGravity(Gravity.CENTER_VERTICAL);
            topRow.addView(coverView(a.cover, slug(b.name) + "__" + slug(a.title) + ".jpg", a.title, 64));
            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout row = new LinearLayout(this);
            TextView name = text(a.title + (a.year > 0 ? " (" + a.year + ")" : ""), 17, TEXT, true);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(name);
            row.addView(text(ap + "%", 17, ap == 100 ? ACCENT : BLUE, true));
            infoCol.addView(row);
            String detail = heard + " de " + total + " faixas";
            if (ap < 100) {
                for (Track t : a.tracks) if (!t.heard) { detail += " • próxima: " + t.title; break; }
            }
            infoCol.addView(text(detail, 13, MUTED, false));
            topRow.addView(infoCol);
            c.addView(topRow);
            c.addView(bar(ap, ap == 100 ? ACCENT : BLUE));
            c.setOnClickListener(v -> showTracks(bandIdx, idx));
            c.setOnLongClickListener(v -> { confirmDeleteAlbum(bandIdx, idx); return true; });
            root.addView(c);
        }

        Button add = button("+ Adicionar álbum", Color.parseColor("#2F7BFF"), Color.WHITE);
        add.setOnClickListener(v -> promptAlbum(bandIdx));
        root.addView(add);

        Button remove = button("Remover banda do registro",
                Color.parseColor("#5A1F1F"), Color.parseColor("#FF9B9B"));
        remove.setOnClickListener(v -> confirmDeleteBand(bandIdx));
        root.addView(remove);

        Button back = button("← Voltar", CARD2, TEXT);
        back.setOnClickListener(v -> goBack());
        root.addView(back);
        setContentView(scroll(root, "albums:" + normKey(b.name)));
    }

    void showTracks(int bandIdx, int albumIdx) {
        enterScreen(2, bandIdx, albumIdx);
        Band b = bands.get(bandIdx); Album a = b.albums.get(albumIdx);
        LinearLayout root = rootLayout();
        int heard = heardTracks(a), total = a.tracks.size();
        LinearLayout coverRow = new LinearLayout(this);
        coverRow.setGravity(Gravity.CENTER_HORIZONTAL);
        coverRow.setPadding(0, 0, 0, dp(12));
        coverRow.addView(coverView(a.cover, slug(b.name) + "__" + slug(a.title) + ".jpg", a.title, 150));
        root.addView(coverRow);
        root.addView(headerBox(a.title,
                b.name + (a.year > 0 ? " • " + a.year : "") + " • " + heard + " de " + total
                        + " faixas (" + pct(heard, total) + "%)"));

        for (int i = 0; i < a.tracks.size(); i++) {
            final int idx = i; Track t = a.tracks.get(i);
            LinearLayout c = card();
            c.setPadding(dp(10), dp(6), dp(16), dp(6));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            CheckBox cb = new CheckBox(this);
            cb.setChecked(t.heard);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            cb.setOnCheckedChangeListener((v, checked) -> {
                boolean wasAlbum = albumComplete(a), wasBand = complete(b);
                t.heard = checked; t.manualOff = !checked; save();
                showTracks(bandIdx, albumIdx);
                checkTrophies(b, a, wasAlbum, wasBand);
            });
            row.addView(cb);
            TextView name = text((idx + 1) + ". " + t.title, 16,
                    t.heard ? MUTED : TEXT, false);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(name);
            LinearLayout play=new LinearLayout(this); play.setGravity(Gravity.CENTER);
            play.setBackground(roundedStroke(ACCENT,22,ACCENT,1));
            IconView playIc=icon("play",Color.BLACK,19);
            ((LinearLayout.LayoutParams)playIc.getLayoutParams()).rightMargin=0;
            play.addView(playIc);
            LinearLayout.LayoutParams plp=new LinearLayout.LayoutParams(dp(44),dp(44));
            plp.leftMargin=dp(8); play.setLayoutParams(plp);
            play.setContentDescription("Ouvir "+t.title+", de "+b.name+", no "+streamingLabel());
            final String ft=t.title;
            play.setOnClickListener(v->openStreaming(b.name,ft));
            row.addView(play);
            c.addView(row);
            c.setOnClickListener(v -> cb.setChecked(!cb.isChecked()));
            c.setOnLongClickListener(v -> { confirmDeleteTrack(bandIdx, albumIdx, idx); return true; });
            root.addView(c);
        }

        boolean allHeard = total > 0 && heard == total;
        Button markAll = button(allHeard ? "Desmarcar álbum inteiro" : "Marcar álbum inteiro como ouvido",
                allHeard ? CARD2 : ACCENT, allHeard ? TEXT : Color.BLACK);
        markAll.setOnClickListener(v -> {
            boolean wasAlbum = albumComplete(a), wasBand = complete(b);
            for (Track t : a.tracks) { t.heard = !allHeard; t.manualOff = allHeard; }
            save();
            showTracks(bandIdx, albumIdx);
            checkTrophies(b, a, wasAlbum, wasBand);
        });
        root.addView(markAll);

        Button add = button("+ Adicionar faixa", Color.parseColor("#2F7BFF"), Color.WHITE);
        add.setOnClickListener(v -> promptText("Nova faixa", "Nome da faixa", name -> {
            Track t = new Track(); t.title = name; a.tracks.add(t);
            save(); checkTrophy(b); showTracks(bandIdx, albumIdx); autoComplete(true);
        }));
        root.addView(add);

        Button back = button("← Voltar", CARD2, TEXT);
        back.setOnClickListener(v -> goBack());
        root.addView(back);
        setContentView(scroll(root, "tracks:" + normKey(b.name) + ":" + normKey(a.title)));
    }

    /** Pontua um candidato pela sobreposição das faixas ouvidas com a discografia dele. */
    int overlapScore(Band cand, Set<String> heardTitles) {
        if (cand == null) return -1;
        Set<String> titles = new HashSet<>();
        for (Album a : cand.albums) for (Track t : a.tracks) titles.add(normKey(t.title));
        int score = 0;
        for (String h : heardTitles) if (titles.contains(h)) score++;
        return score;
    }

    Band fetchCandidate(ArtistHit h, Progress progress) {
        try {
            if (h.mbid != null && !h.mbid.isEmpty()) {
                Band b = importFromMb(h, progress, false);
                if (b != null && !b.albums.isEmpty()) return b;
            }
        } catch (Exception e) {
            android.util.Log.w("ZeraDisco", "Candidato MusicBrainz falhou: " + h.name, e);
        }
        try {
            long id = h.itunesId;
            if (id == 0) {
                for (ArtistHit alt : searchArtistsItunes(h.name))
                    if (normKey(alt.name).equals(normKey(h.name))) { id = alt.itunesId; break; }
            }
            if (id > 0) return importFromItunes(h.name, id, progress, false);
        } catch (Exception e) {
            android.util.Log.w("ZeraDisco", "Candidato iTunes falhou: " + h.name, e);
        }
        return null;
    }

    /**
     * Aceitar uma detectada: nome exato NÃO basta quando há homônimos.
     * Com 1 candidato, importa. Com vários, escolhe pela sobreposição das
     * músicas ouvidas com a discografia de cada um; empate ou zero
     * sobreposição = avisa e mantém o card, sem importar o artista errado.
     */
    void acceptDetected(Detected d) {
        for (Band b : bands) {
            if (normKey(b.name).equals(normKey(d.name))) {
                detected.remove(d); save();
                Toast.makeText(this, "\"" + d.name + "\" já está no seu registro.",
                        Toast.LENGTH_LONG).show();
                refreshCurrent();
                return;
            }
        }
        TextView[] msg = new TextView[1];
        AlertDialog prog = progressDialog("Procurando " + d.name, msg);
        Progress progress = m -> runOnUiThread(() -> msg[0].setText(m));
        new Thread(() -> {
            List<ArtistHit> candidates = new ArrayList<>();
            Set<String> seenIds = new HashSet<>();
            try {
                for (ArtistHit h : searchArtistsMb(d.name))
                    if (normKey(h.name).equals(normKey(d.name))
                            && seenIds.add("mb:" + h.mbid)) candidates.add(h);
            } catch (Exception e) {
                android.util.Log.w("ZeraDisco", "Busca MusicBrainz falhou", e);
            }
            try {
                for (ArtistHit h : searchArtistsItunes(d.name))
                    if (normKey(h.name).equals(normKey(d.name))
                            && seenIds.add("it:" + h.itunesId)) candidates.add(h);
            } catch (Exception e) {
                android.util.Log.w("ZeraDisco", "Busca iTunes falhou", e);
            }
            ArtistHit chosen = null;
            Band prebuilt = null;
            boolean ambiguous = false;
            if (candidates.size() == 1) {
                chosen = candidates.get(0);
            } else if (candidates.size() > 1) {
                Set<String> heardTitles = new HashSet<>();
                for (String t : d.trackTitles) heardTitles.add(normKey(t));
                int bestScore = 0; boolean tie = false;
                for (ArtistHit h : candidates) {
                    progress.update("Conferindo homônimos de " + d.name + "…");
                    Band cand = fetchCandidate(h, progress);
                    int score = overlapScore(cand, heardTitles);
                    if (score > bestScore) {
                        bestScore = score; chosen = h; prebuilt = cand; tie = false;
                    } else if (score == bestScore && score > 0) {
                        tie = true;
                    }
                }
                if (chosen == null || tie) { ambiguous = true; chosen = null; prebuilt = null; }
            }
            final ArtistHit found = chosen;
            final Band ready = prebuilt;
            final boolean amb = ambiguous;
            runOnUiThread(() -> {
                prog.dismiss();
                if (amb) {
                    AlertDialog dlg = new AlertDialog.Builder(this,
                            android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Mais de um artista com esse nome")
                            .setMessage("Achei mais de um \"" + d.name + "\" nas APIs e não "
                                    + "consegui confirmar qual é o que você ouviu. Para não "
                                    + "importar a discografia errada, mantive o card em "
                                    + "Descobertas. Você pode escolher a banda certa pela busca "
                                    + "manual em \"+ Adicionar banda\".")
                            .setPositiveButton("Entendi", null).create();
                    dlg.show(); styleDialog(dlg);
                    return;
                }
                if (found == null) {
                    AlertDialog dlg = new AlertDialog.Builder(this,
                            android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Não encontrei a banda")
                            .setMessage("Não achei \"" + d.name + "\" com esse nome exato nas APIs "
                                    + "de música (rede ou grafia diferente). Você pode adicioná-la "
                                    + "pela busca manual em \"+ Adicionar banda\".")
                            .setPositiveButton("Entendi", null).create();
                    dlg.show(); styleDialog(dlg);
                    return;
                }
                importBandFlow(found, d, ready);
            });
        }).start();
    }

    String formatDate(String iso) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso);
            return new SimpleDateFormat("dd/MM/yyyy", new Locale("pt", "BR")).format(d);
        } catch (Exception e) { return iso; }
    }

    /** Celebração igual à referência: moldura dourada sobre a plateia,
     *  medalha em placa emoldurada, botão amarelo de compartilhar,
     *  "Ver detalhes do troféu" e X para fechar. */
    void showCelebration(Band band, Album album, String headline, String detail, String dateIso) {
        boolean master = album == null && band != null;
        ConcertFrame frame = new ConcertFrame(24, Color.parseColor("#8A6414"), 0.28f);
        ConfettiView confetti = new ConfettiView(this);
        frame.addView(confetti, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(22), dp(18), dp(22), dp(20));
        sv.addView(box);
        frame.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setView(frame)
                .create();
        dialog.setOnDismissListener(d -> {
            Runnable next = celebrationNext; celebrationNext = null;
            if (next != null) next.run();
        });

        // X para fechar, no canto
        LinearLayout xRow = new LinearLayout(this);
        xRow.setGravity(Gravity.END);
        TextView x = text("✕", 17, TEXT, true);
        x.setGravity(Gravity.CENTER);
        x.setBackground(roundedStroke(Color.parseColor("#1B0F3D"), 20, BORDER, 1));
        x.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        x.setContentDescription("Fechar");
        x.setOnClickListener(v -> dialog.dismiss());
        xRow.addView(x);
        xRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(xRow);

        // placa emoldurada com a medalha/disco
        LinearLayout plaque = new LinearLayout(this);
        plaque.setOrientation(LinearLayout.VERTICAL);
        plaque.setGravity(Gravity.CENTER_HORIZONTAL);
        plaque.setBackground(roundedStroke(Color.parseColor("#0D0620"), 20,
                master ? Color.parseColor("#D9DEE8") : ACCENT, 2));
        plaque.setPadding(dp(18), dp(8), dp(18), dp(10));
        View icon = master ? medal(190, band) : trophyIcon(false, 150);
        ((LinearLayout.LayoutParams) icon.getLayoutParams()).rightMargin = 0;
        plaque.addView(icon);
        box.addView(plaque);

        String title = master ? band.name
                : (album != null ? album.title : headline);
        TextView t1 = text(title, 26, TEXT, true);
        t1.setGravity(Gravity.CENTER); t1.setPadding(0, dp(14), 0, dp(2));
        box.addView(t1);
        TextView t2 = text(master ? "Discografia completa!"
                : (album != null ? "Disco de Ouro conquistado!" : detail), 17, ACCENT, true);
        t2.setGravity(Gravity.CENTER);
        box.addView(t2);
        String sub;
        if (master) sub = band.albums.size() + (band.albums.size() == 1 ? " álbum, " : " álbuns, ")
                + totalTracks(band) + " faixas";
        else if (album != null) sub = band.name + " • " + album.tracks.size() + " faixas";
        else sub = detail;
        if (dateIso != null && !dateIso.isEmpty())
            sub += "\nConquistada em " + formatDateLong(dateIso);
        TextView t3 = text(sub, 14, MUTED, false);
        t3.setGravity(Gravity.CENTER); t3.setPadding(0, dp(6), 0, dp(10));
        box.addView(t3);
        // logo ZeraDisco
        LinearLayout logoRow = new LinearLayout(this);
        logoRow.setGravity(Gravity.CENTER);
        View lg = logo(34);
        ((LinearLayout.LayoutParams) lg.getLayoutParams()).rightMargin = dp(8);
        logoRow.addView(lg);
        LinearLayout logoCol = new LinearLayout(this);
        logoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.addView(text("Zera", 17, TEXT, true));
        nameRow.addView(text("Disco", 17, ACCENT, true));
        logoCol.addView(nameRow);
        logoCol.addView(text("Sua jornada musical em conquistas", 10, MUTED, false));
        logoRow.addView(logoCol);
        box.addView(logoRow);

        if (band != null) {
            Button share = button("Compartilhar conquista", ACCENT, Color.BLACK);
            share.setOnClickListener(v -> shareAchievement(band, album));
            box.addView(share);
            Button details = button("Ver detalhes do troféu",
                    Color.parseColor("#12082A"), TEXT);
            details.setBackground(roundedStroke(Color.parseColor("#12082A"), 16, BORDER, 1));
            details.setOnClickListener(v -> {
                celebrationNext = null;
                dialog.dismiss();
                if (album != null) {
                    int bi = bands.indexOf(band), ai = band.albums.indexOf(album);
                    if (bi >= 0 && ai >= 0) showTracks(bi, ai); else showMain(2);
                } else showMain(2);
            });
            box.addView(details);
        } else {
            Button ok = button("Demais!", ACCENT, Color.BLACK);
            ok.setOnClickListener(v -> dialog.dismiss());
            box.addView(ok);
        }
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(rounded(BG, 24));
            dialog.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.94),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        icon.setScaleX(0.2f); icon.setScaleY(0.2f); icon.setAlpha(0f);
        icon.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(650)
                .setInterpolator(new DecelerateInterpolator()).start();
        ObjectAnimator swing = ObjectAnimator.ofFloat(icon, "rotation", -6f, 6f, -3f, 3f, 0f);
        swing.setDuration(1100); swing.setStartDelay(500); swing.start();
        confetti.start();
    }

    /** Confete + raios dourados desenhados por código (sem biblioteca). */
    class ConfettiView extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] colors = {ACCENT, Color.parseColor("#FFD95E"), BLUE,
                Color.parseColor("#B388FF"), TEXT};
        float progress = 0f;
        ConfettiView(android.content.Context c) { super(c); }
        void start() {
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(2600);
            anim.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        float rnd(int seed) { // pseudo-aleatório estável por peça
            float x = (float) Math.sin(seed * 127.1) * 43758.5453f;
            return x - (float) Math.floor(x);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            // brilho radial + raios dourados atrás do troféu
            float cx = w / 2f, cy = h * 0.30f;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 5; i >= 1; i--) {
                paint.setColor(ACCENT);
                paint.setAlpha(10 + (5 - i) * 9);
                canvas.drawCircle(cx, cy, dp(38) * i * (0.55f + 0.45f * progress), paint);
            }
            paint.setColor(ACCENT);
            for (int i = 0; i < 16; i++) {
                double ang = Math.PI * 2 * i / 16 + progress * 0.35;
                float r1 = dp(62), r2 = dp(62) + dp(58) * (0.4f + 0.6f * progress);
                paint.setAlpha((int) (150 * (1f - progress * 0.45f)));
                paint.setStrokeWidth(dp(4));
                canvas.drawLine(cx + (float) Math.cos(ang) * r1, cy + (float) Math.sin(ang) * r1,
                        cx + (float) Math.cos(ang) * r2, cy + (float) Math.sin(ang) * r2, paint);
            }
            // confete caindo
            for (int i = 0; i < 64; i++) {
                float x0 = rnd(i) * w;
                float speed = 0.55f + rnd(i + 500) * 0.7f;
                float y = ((rnd(i + 1000) + progress * speed) % 1.15f) * h;
                float sway = (float) Math.sin(progress * 9 + i) * dp(10);
                paint.setColor(colors[i % colors.length]);
                paint.setAlpha(230);
                float size = dp(4) + rnd(i + 2000) * dp(5);
                canvas.save();
                canvas.translate(x0 + sway, y);
                canvas.rotate(progress * 540 + i * 37);
                canvas.drawRect(-size / 2, -size / 4, size / 2, size / 4, paint);
                canvas.restore();
            }
            paint.setAlpha(255);
        }
    }


    // ---------- ícones distintos: Disco de Ouro x Platina ----------
    /** Disco de Ouro = disco de vinil dourado; Platina = taça prateada maior. */
    static void drawGoldDisc(Canvas c, float cx, float cy, float r, Paint p) {
        // brilho atrás
        p.setStyle(Paint.Style.FILL);
        for (int i = 3; i >= 1; i--) {
            p.setColor(ACCENT); p.setAlpha(14 + (3 - i) * 14);
            c.drawCircle(cx, cy, r * (1.02f + 0.16f * i), p);
        }
        p.setAlpha(255);
        // corpo dourado em gradiente
        p.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                new int[]{Color.parseColor("#FFE9A8"), Color.parseColor("#F5B81E"),
                        Color.parseColor("#B9831C")}, null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, p); p.setShader(null);
        // sulcos de vinil
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 7; i++) {
            p.setStrokeWidth(Math.max(1f, r * 0.022f));
            p.setColor(i % 2 == 0 ? Color.parseColor("#B9831C") : Color.parseColor("#FFD95E"));
            p.setAlpha(150);
            c.drawCircle(cx, cy, r * (0.42f + 0.075f * i), p);
        }
        p.setAlpha(255);
        // reflexo diagonal
        p.setStyle(Paint.Style.FILL); p.setColor(Color.WHITE); p.setAlpha(52);
        Path shine = new Path();
        shine.moveTo(cx - r * 0.95f, cy + r * 0.25f);
        shine.lineTo(cx - r * 0.25f, cy - r * 0.95f);
        shine.lineTo(cx + r * 0.18f, cy - r * 0.95f);
        shine.lineTo(cx - r * 0.52f, cy + r * 0.25f);
        shine.close();
        c.save();
        Path clip = new Path(); clip.addCircle(cx, cy, r, Path.Direction.CW);
        c.clipPath(clip); c.drawPath(shine, p); c.restore();
        p.setAlpha(255);
        // rótulo central + furo
        p.setShader(new LinearGradient(cx - r * 0.3f, cy - r * 0.3f, cx + r * 0.3f, cy + r * 0.3f,
                new int[]{Color.parseColor("#8A6414"), Color.parseColor("#5E430C")},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * 0.30f, p); p.setShader(null);
        p.setColor(Color.parseColor("#0B0B10"));
        c.drawCircle(cx, cy, r * 0.07f, p);
    }

    static void drawSilverCup(Canvas c, float cx, float cy, float r, Paint p) {
        int silver = Color.parseColor("#D9DEE8"), dark = Color.parseColor("#8B93A5");
        p.setStyle(Paint.Style.FILL); p.setColor(silver);
        float w = r * 0.62f, top = cy - r * 0.85f;
        Path cup = new Path();
        cup.moveTo(cx - w, top); cup.lineTo(cx + w, top);
        cup.lineTo(cx + w * 0.62f, cy + r * 0.28f);
        cup.lineTo(cx - w * 0.62f, cy + r * 0.28f); cup.close();
        c.drawPath(cup, p);
        // alças
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(2f, r * 0.09f));
        p.setColor(dark);
        c.drawArc(cx - w * 1.55f, top + r * 0.05f, cx - w * 0.72f, cy + r * 0.22f, 90, 180, false, p);
        c.drawArc(cx + w * 0.72f, top + r * 0.05f, cx + w * 1.55f, cy + r * 0.22f, 270, 180, false, p);
        // haste e base
        p.setStyle(Paint.Style.FILL); p.setColor(silver);
        c.drawRect(cx - r * 0.13f, cy + r * 0.28f, cx + r * 0.13f, cy + r * 0.68f, p);
        p.setColor(dark);
        c.drawRect(cx - r * 0.52f, cy + r * 0.68f, cx + r * 0.52f, cy + r * 0.88f, p);
        // brilho na taça
        p.setColor(Color.WHITE); p.setAlpha(110);
        c.drawRect(cx - w * 0.62f, top + r * 0.10f, cx - w * 0.38f, cy + r * 0.10f, p);
        p.setAlpha(255);
    }

    class TrophyIconView extends View {
        final boolean platina; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        TrophyIconView(boolean platina) { super(MainActivity.this); this.platina = platina; }
        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy) * (platina ? 0.92f : 0.88f);
            if (platina) drawSilverCup(c, cx, cy, r, p);
            else drawGoldDisc(c, cx, cy, r, p);
        }
    }

    TrophyIconView trophyIcon(boolean platina, int sizeDp) {
        TrophyIconView v = new TrophyIconView(platina);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(10);
        v.setLayoutParams(lp);
        v.setContentDescription(platina ? "Platina" : "Disco de Ouro");
        return v;
    }

    /** Botão de compartilhar compacto e discreto (como no Muse): pílula
     *  pequena em CARD2 com texto dourado, nunca barra larga amarela. */
    LinearLayout shareButton() {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(roundedStroke(ACCENT,22,Color.parseColor("#FFE9A8"),1));
        b.setPadding(dp(16), dp(9), dp(18), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        IconView sh = icon("share", Color.BLACK, 17);
        ((LinearLayout.LayoutParams)sh.getLayoutParams()).rightMargin = dp(8);
        b.addView(sh);
        b.addView(text("Compartilhar conquista", 14, Color.BLACK, true));
        b.setContentDescription("Compartilhar conquista");
        return b;
    }

    // ---------- compartilhar conquista (só a imagem, sem link/texto) ----------
    Bitmap coverBitmap(Band band, Album album) {
        String local = album != null ? album.cover : band.image;
        String asset = album != null
                ? slug(band.name) + "__" + slug(album.title) + ".jpg"
                : "band__" + slug(band.name) + ".jpg";
        try {
            if (local != null) {
                File f = new File(coversDir(), local);
                if (f.exists()) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                    if (bmp != null) return bmp;
                }
            }
        } catch (Exception ignored) {}
        try (InputStream in = getAssets().open("covers/" + asset)) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception ignored) { return null; }
    }

    String formatDateLong(String iso) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso);
            return new SimpleDateFormat("d 'de' MMMM 'de' yyyy", new Locale("pt", "BR")).format(d);
        } catch (Exception e) { return iso; }
    }

    /** Desenha texto centralizado cabendo em maxW (reduz a fonte se preciso). */
    float drawFit(Canvas c, String txt, float cx, float y, float size, int color,
                  boolean bold, float maxW, Paint p) {
        p.setColor(color);
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        p.setTextAlign(Paint.Align.CENTER);
        float sz = size;
        p.setTextSize(sz);
        while (p.measureText(txt) > maxW && sz > 20) { sz -= 2; p.setTextSize(sz); }
        c.drawText(txt, cx, y, p);
        return sz;
    }

    /** Título centralizado com quebra em até 2 linhas, sem cortar nas bordas. */
    void drawTitle(Canvas c, String txt, float cx, float y, float maxW, Paint p) {
        p.setColor(TEXT); p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        float sz = 66; p.setTextSize(sz);
        if (p.measureText(txt) <= maxW) { c.drawText(txt, cx, y, p); return; }
        String[] words = txt.split(" ");
        String l1 = "", l2 = "";
        for (String w : words) {
            if (l2.isEmpty() && p.measureText((l1 + " " + w).trim()) <= maxW)
                l1 = (l1 + " " + w).trim();
            else l2 = (l2 + " " + w).trim();
        }
        if (l2.isEmpty()) { drawFit(c, txt, cx, y, sz, TEXT, true, maxW, p); return; }
        drawFit(c, l1, cx, y - 8, 60, TEXT, true, maxW, p);
        drawFit(c, l2, cx, y + 62, 60, TEXT, true, maxW, p);
    }

    Bitmap achievementCard(Band band, Album album) {
        boolean platina = album == null;
        int W = 1080, H = 1350;
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // fundo: plateia roxa de show + véu
        p.setColor(BG); c.drawRect(0, 0, W, H, p);
        drawConcert(c, W, H, 0.30f);
        int edge = platina ? Color.parseColor("#D9DEE8") : ACCENT;
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(7); p.setColor(edge);
        c.drawRoundRect(new RectF(34, 34, W - 34, H - 34), 52, 52, p);
        p.setStyle(Paint.Style.FILL);
        float cx = W / 2f, maxW = W - 220;
        if (platina) {
            // placa emoldurada com a medalha (arte da banda dentro)
            p.setColor(Color.parseColor("#0D0620")); p.setAlpha(215);
            c.drawRoundRect(new RectF(cx - 330, 92, cx + 330, 648), 44, 44, p);
            p.setAlpha(255);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5); p.setColor(edge);
            c.drawRoundRect(new RectF(cx - 330, 92, cx + 330, 648), 44, 44, p);
            p.setStyle(Paint.Style.FILL);
            drawMedalArt(c, cx, 382, 168, coverBitmap(band, null), p);
            drawTitle(c, band.name, cx, 756, maxW, p);
            drawFit(c, "Discografia completa!", cx, 836, 52, ACCENT, true, maxW, p);
            drawFit(c, band.albums.size() + (band.albums.size() == 1 ? " álbum, " : " álbuns, ")
                    + totalTracks(band) + " faixas", cx, 912, 44, TEXT, false, maxW, p);
        } else {
            drawGoldDisc(c, cx, 330, 205, p);
            drawFit(c, "DISCO DE OURO", cx, 618, 54, ACCENT, true, maxW, p);
            Bitmap cov = coverBitmap(band, album);
            int cover = 330, coverX = (W - cover) / 2, coverY = 664;
            if (cov != null) {
                int side = Math.min(cov.getWidth(), cov.getHeight());
                Rect src = new Rect((cov.getWidth() - side) / 2, (cov.getHeight() - side) / 2,
                        (cov.getWidth() + side) / 2, (cov.getHeight() + side) / 2);
                c.save();
                Path clip = new Path();
                clip.addRoundRect(new RectF(coverX, coverY, coverX + cover, coverY + cover),
                        36, 36, Path.Direction.CW);
                c.clipPath(clip);
                Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                c.drawBitmap(cov, src, new Rect(coverX, coverY, coverX + cover, coverY + cover), bp);
                c.restore();
            }
            drawTitle(c, album.title, cx, 1086, maxW, p);
            drawFit(c, band.name + " • Álbum completo • " + album.tracks.size() + " faixas",
                    cx, 1158, 42, MUTED, false, maxW, p);
        }
        String dateIso = platina ? band.trophyAt : album.trophyAt;
        if (dateIso != null && !dateIso.isEmpty())
            drawFit(c, "Conquistada em " + formatDateLong(dateIso), cx,
                    platina ? 986 : 1226, 42, MUTED, false, maxW, p);
        // logo ZeraDisco
        float ly = platina ? 1112 : 1296;
        p.setColor(Color.parseColor("#0A0A12")); c.drawCircle(cx - 128, ly - 16, 34, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4); p.setColor(ACCENT);
        c.drawCircle(cx - 128, ly - 16, 32, p);
        p.setStyle(Paint.Style.FILL); p.setColor(ACCENT);
        c.drawCircle(cx - 128, ly - 16, 17, p);
        drawCup(c, cx - 128, ly - 16, 11, Color.parseColor("#6B4A08"), p);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextSize(44);
        p.setColor(TEXT); c.drawText("Zera", cx - 78, ly, p);
        float zw = p.measureText("Zera");
        p.setColor(ACCENT); c.drawText("Disco", cx - 78 + zw, ly, p);
        if (platina)
            drawFit(c, "Sua jornada musical em conquistas", cx, 1172, 32, MUTED, false, maxW, p);
        return bmp;
    }

    void shareAchievement(Band band, Album album) {
        try {
            Bitmap card = achievementCard(band, album);
            File dir = new File(getCacheDir(), "shared");
            if (!dir.exists()) dir.mkdirs();
            String name = "zeradisco-conquista-" + System.currentTimeMillis() + ".png";
            File f = new File(dir, name);
            try (FileOutputStream out = new FileOutputStream(f)) {
                card.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            Uri uri = Uri.parse("content://br.com.primecell.registrodealbuns.fileprovider/shared/" + name);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, uri); // somente a imagem: sem texto, sem link
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "Compartilhar conquista"));
        } catch (Exception e) {
            Toast.makeText(this, "Não consegui gerar a imagem da conquista.",
                    Toast.LENGTH_LONG).show();
        }
    }

    String streamingLabel(){
        if("spotify".equals(streamingService)) return "Spotify";
        if("ytmusic".equals(streamingService)) return "YouTube Music";
        return "ArchiveTune";
    }
    /** Play separado: abre a busca banda+música no serviço escolhido, sem marcar a faixa. */
    void openStreaming(String band, String track){
        try{
            String q=URLEncoder.encode(band+" "+track,"UTF-8");
            if("spotify".equals(streamingService)){
                startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://open.spotify.com/search/"+q)));
                return;
            }
            Uri uri=Uri.parse("https://music.youtube.com/search?q="+q);
            if("ytmusic".equals(streamingService)){
                startActivity(new Intent(Intent.ACTION_VIEW,uri));
                return;
            }
            // ArchiveTune: intent direcionado ao pacote, com fallback web
            Intent i=new Intent(Intent.ACTION_VIEW,uri);
            i.setPackage("moe.rukamori.archivetune");
            try{ startActivity(i); }
            catch(Exception e){ startActivity(new Intent(Intent.ACTION_VIEW,uri)); }
        }catch(Exception e){
            Toast.makeText(this,"Não consegui abrir o "+streamingLabel()+".",Toast.LENGTH_LONG).show();
        }
    }

    // ---------- diálogos ----------
    interface OnText { void accept(String value); }

    void promptText(String title, String hint, OnText onText) {
        EditText input = new EditText(this);
        input.setHint(hint); input.setTextColor(TEXT); input.setHintTextColor(MUTED);
        input.setSingleLine(true);
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title).setView(input)
                .setPositiveButton("Adicionar", (dlg, w) -> {
                    String v = input.getText().toString().trim();
                    if (!v.isEmpty()) onText.accept(v);
                })
                .setNegativeButton("Cancelar", null).create();
        d.show();
        styleDialog(d);
    }

    void promptAlbum(int bandIdx) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText title = new EditText(this);
        title.setHint("Nome do álbum"); title.setTextColor(TEXT); title.setHintTextColor(MUTED);
        box.addView(title);
        EditText year = new EditText(this);
        year.setHint("Ano (opcional)"); year.setTextColor(TEXT); year.setHintTextColor(MUTED);
        year.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(year);
        EditText tracks = new EditText(this);
        tracks.setHint("Faixas, uma por linha (opcional)");
        tracks.setTextColor(TEXT); tracks.setHintTextColor(MUTED);
        tracks.setMinLines(3);
        box.addView(tracks);

        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Novo álbum").setView(box)
                .setPositiveButton("Adicionar", (dlg, w) -> {
                    String name = title.getText().toString().trim();
                    if (name.isEmpty()) return;
                    Album a = new Album(); a.title = name;
                    try { a.year = Integer.parseInt(year.getText().toString().trim()); }
                    catch (Exception ignored) { a.year = 0; }
                    for (String line : tracks.getText().toString().split("\n")) {
                        String s = line.trim();
                        if (!s.isEmpty()) { Track t = new Track(); t.title = s; a.tracks.add(t); }
                    }
                    bands.get(bandIdx).albums.add(a);
                    removedItems.remove(normKey(bands.get(bandIdx).name)+"|"+normKey(a.title));
                    save(); checkTrophy(bands.get(bandIdx)); showAlbums(bandIdx); autoComplete(true);
                })
                .setNegativeButton("Cancelar", null).create();
        d.show();
        styleDialog(d);
    }

    void styleDialog(AlertDialog d) {
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(rounded(CARD, 16));
        Button pos = d.getButton(AlertDialog.BUTTON_POSITIVE);
        Button neg = d.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (pos != null) pos.setTextColor(ACCENT);
        if (neg != null) neg.setTextColor(MUTED);
    }

    void confirmDeleteBand(int idx) {
        Band b = bands.get(idx);
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Remover banda do registro?")
                .setMessage("Tem certeza que quer remover \"" + b.name
                        + "\" do registro? Todos os álbuns, faixas e troféus dela serão apagados.")
                .setPositiveButton("Sim, remover", (dlg, w) -> {
                    for(Album a:b.albums) removedItems.add(normKey(b.name)+"|"+normKey(a.title));
                    bands.remove(idx); save(); showBands(); })
                .setNegativeButton("Não, cancelar", null).create();
        d.show(); styleDialog(d);
    }

    void confirmDeleteAlbum(int bandIdx, int albumIdx) {
        Album a = bands.get(bandIdx).albums.get(albumIdx);
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Excluir álbum?")
                .setMessage("Excluir \"" + a.title + "\"?")
                .setPositiveButton("Sim, excluir", (dlg, w) -> {
                    removedItems.add(normKey(bands.get(bandIdx).name)+"|"+normKey(a.title));
                    bands.get(bandIdx).albums.remove(albumIdx);
                    save(); checkTrophy(bands.get(bandIdx)); showAlbums(bandIdx);
                })
                .setNegativeButton("Cancelar", null).create();
        d.show(); styleDialog(d);
    }

    void confirmDeleteTrack(int bandIdx, int albumIdx, int trackIdx) {
        Track t = bands.get(bandIdx).albums.get(albumIdx).tracks.get(trackIdx);
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Excluir faixa?")
                .setMessage("Excluir \"" + t.title + "\"?")
                .setPositiveButton("Sim, excluir", (dlg, w) -> {
                    bands.get(bandIdx).albums.get(albumIdx).tracks.remove(trackIdx);
                    save(); checkTrophy(bands.get(bandIdx)); showTracks(bandIdx, albumIdx);
                })
                .setNegativeButton("Cancelar", null).create();
        d.show(); styleDialog(d);
    }

    // ---------- capas ----------
    static String slug(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.US);
        return n.replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    void roundCorners(View v, int radiusDp) {
        final float rad = dp(radiusDp);
        v.setClipToOutline(true);
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rad);
            }
        });
    }

    View coverView(String localFile, String asset, String title, int sizeDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(12);
        if (localFile != null) {
            try {
                File f = new File(coversDir(), localFile);
                if (f.exists()) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                    if (bmp != null) {
                        ImageView iv = new ImageView(this);
                        iv.setImageBitmap(bmp);
                        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        iv.setLayoutParams(lp);
                        roundCorners(iv, 12);
                        iv.setContentDescription("Capa de " + title);
                        return iv;
                    }
                }
            } catch (Exception ignored) {}
        }
        try (InputStream in = getAssets().open("covers/" + asset)) {
            Bitmap bmp = BitmapFactory.decodeStream(in);
            if (bmp != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setLayoutParams(lp);
                roundCorners(iv, 12);
                iv.setContentDescription("Capa de " + title);
                return iv;
            }
        } catch (Exception ignored) {}
        // placeholder elegante com iniciais
        StringBuilder ini = new StringBuilder();
        for (String w : title.trim().split("\\s+")) {
            if (!w.isEmpty() && Character.isLetterOrDigit(w.charAt(0))) ini.append(Character.toUpperCase(w.charAt(0)));
            if (ini.length() >= 2) break;
        }
        TextView ph = text(ini.length() == 0 ? "ZD" : ini.toString(), sizeDp / 3, ACCENT, true);
        ph.setGravity(Gravity.CENTER);
        ph.setBackground(rounded(CARD2, 10));
        ph.setLayoutParams(lp);
        return ph;
    }

    /** Avatar circular da banda (como no Muse); anel dourado quando Platina. */
    View bandAvatar(Band b, int sizeDp) {
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(12);
        wrap.setLayoutParams(lp);
        View img = coverView(b.image, "band__" + slug(b.name) + ".jpg", b.name, sizeDp);
        ((LinearLayout.LayoutParams) img.getLayoutParams()).rightMargin = 0;
        img.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        img.setClipToOutline(true);
        wrap.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View ring = new View(this);
        ring.setBackground(roundedStroke(Color.TRANSPARENT, sizeDp / 2,
                bandEarned(b) ? ACCENT : BORDER, bandEarned(b) ? 2 : 1));
        wrap.addView(ring, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wrap.setContentDescription(b.name);
        return wrap;
    }
    /** Conquistas resumidas da banda: "2/10 Discos de Ouro" (+ Platina). */
    LinearLayout achievementsSummary(Band b) {
        int golds = 0;
        for (Album a : b.albums) if (albumEarned(a)) golds++;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, 0);
        View disc = trophyIcon(false, 16);
        ((LinearLayout.LayoutParams) disc.getLayoutParams()).rightMargin = dp(5);
        row.addView(disc);
        row.addView(text(golds + "/" + b.albums.size() + " Discos de Ouro",
                12, golds > 0 ? ACCENT : MUTED, golds > 0));
        if (bandEarned(b)) {
            IconView cr = icon("crown", ACCENT, 15);
            ((LinearLayout.LayoutParams) cr.getLayoutParams()).leftMargin = dp(10);
            ((LinearLayout.LayoutParams) cr.getLayoutParams()).rightMargin = dp(4);
            row.addView(cr);
            row.addView(text("Platina", 12, ACCENT, true));
        }
        return row;
    }

    // ---------- configurações ----------
    void showSettings() {
        enterScreen(4, -1, -1);
        LinearLayout root = rootLayout();
        LinearLayout setTitle=sectionTitle("gear",ACCENT,"Configurações",26);
        setTitle.setPadding(0,0,0,0); root.addView(setTitle);
        TextView setSub=text("Conexão, backup e sobre o aplicativo",14,MUTED,false);
        setSub.setPadding(0,dp(3),0,dp(14)); root.addView(setSub);

        // Conexão API (ListenBrainz)
        LinearLayout api = card();
        LinearLayout apiTitle=sectionTitle("link",ACCENT,"Conexão com o ArchiveTune (API ListenBrainz)",17);
        apiTitle.setPadding(0,0,0,dp(2)); api.addView(apiTitle);
        TextView apiTxt = text("No ArchiveTune, cole o token da sua conta ListenBrainz para ele "
                + "registrar o que você ouve. Aqui basta o seu nome de usuário do ListenBrainz "
                + "(leitura pública — sem token e sem senha neste aplicativo). Ao sincronizar, as "
                + "faixas ouvidas são marcadas automaticamente, sem desmarcar nada — e faixa "
                + "que você desmarcou à mão não é remarcada.",
                13, MUTED, false);
        apiTxt.setPadding(0, dp(6), 0, dp(4));
        api.addView(apiTxt);
        EditText userInput = new EditText(this);
        userInput.setHint("Nome de usuário do ListenBrainz");
        userInput.setText(lbUser);
        userInput.setTextColor(TEXT); userInput.setHintTextColor(MUTED);
        userInput.setSingleLine(true);
        api.addView(userInput);
        if (!lastSync.isEmpty())
            api.addView(text("Última sincronização: " + lastSync, 12, MUTED, false));
        Button sync = button("Sincronizar agora", ACCENT, Color.BLACK);
        sync.setOnClickListener(v -> {
            String u = userInput.getText().toString().trim();
            if (u.isEmpty()) {
                Toast.makeText(this, "Digite seu nome de usuário do ListenBrainz.", Toast.LENGTH_LONG).show();
                return;
            }
            lbUser = u; save();
            sync.setEnabled(false); sync.setText("Sincronizando…");
            syncListenBrainz(u, sync, false);
        });
        api.addView(sync);
        CheckBox autoCb = new CheckBox(this);
        autoCb.setText("Sincronizar automaticamente (ao abrir e a cada 5 minutos)");
        autoCb.setTextColor(TEXT); autoCb.setTextSize(14); autoCb.setChecked(autoSync);
        autoCb.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        autoCb.setPadding(0, dp(8), 0, 0);
        autoCb.setOnCheckedChangeListener((v, checked) -> { autoSync = checked; save(); });
        api.addView(autoCb);
        if (!ignoredArtists.isEmpty()) {
            Button clearIgn = button("Limpar bandas ignoradas (" + ignoredArtists.size() + ")",
                    CARD2, MUTED);
            clearIgn.setOnClickListener(v -> {
                ignoredArtists.clear(); save();
                Toast.makeText(this, "Lista de ignoradas limpa: elas podem ser sugeridas de novo.",
                        Toast.LENGTH_LONG).show();
                refreshCurrent();
            });
            api.addView(clearIgn);
        }
        root.addView(api);

        // Onde ouvir (play por faixa)
        LinearLayout where = card();
        LinearLayout whereTitle=sectionTitle("play",ACCENT,"Onde ouvir",17);
        whereTitle.setPadding(0,0,0,dp(2)); where.addView(whereTitle);
        TextView whereTxt = text("O botão de play de cada faixa abre a busca da música neste "
                + "serviço, sem marcar nada no registro.", 13, MUTED, false);
        whereTxt.setPadding(0, dp(6), 0, dp(4));
        where.addView(whereTxt);
        String[][] services={{"archivetune","ArchiveTune"},{"ytmusic","YouTube Music"},{"spotify","Spotify"}};
        for(String[] sv:services){
            CheckBox cb=new CheckBox(this);
            cb.setText(sv[1]); cb.setTextColor(TEXT); cb.setTextSize(15);
            cb.setChecked(sv[0].equals(streamingService));
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            final String val=sv[0];
            cb.setOnClickListener(v->{ streamingService=val; save(); refreshCurrent(); });
            where.addView(cb);
        }
        root.addView(where);

        // Capas e discografia (APIs públicas de música)
        LinearLayout cov = card();
        LinearLayout covTitle=sectionTitle("image",ACCENT,"Capas e discografia (APIs de música)",17);
        covTitle.setPadding(0,0,0,dp(2)); cov.addView(covTitle);
        TextView covTxt = text("Capas e discografia se completam automaticamente ao adicionar "
                + "banda, álbum ou música e na sincronização (álbum novo só entra sozinho se for "
                + "lançamento posterior ao mais novo da banda; homônimo de outro artista não entra). "
                + "Ao adicionar uma banda, você pode buscar pelo nome: o aplicativo "
                + "importa os álbuns de estúdio, as faixas e as capas usando APIs públicas "
                + "gratuitas (MusicBrainz/Cover Art Archive e iTunes). As capas baixadas ficam "
                + "salvas no celular e funcionam sem internet depois.",
                13, MUTED, false);
        covTxt.setPadding(0, dp(6), 0, dp(4));
        cov.addView(covTxt);
        Button upd = button("Atualizar capas", Color.parseColor("#2F7BFF"), Color.WHITE);
        upd.setOnClickListener(v -> updateCovers(upd));
        cov.addView(upd);
        root.addView(cov);

        // Backup
        LinearLayout bk = card();
        LinearLayout bkTitle=sectionTitle("save",ACCENT,"Backup do registro",17);
        bkTitle.setPadding(0,0,0,dp(2)); bk.addView(bkTitle);
        TextView bkTxt = text("Exporte seu registro para um arquivo JSON (guardar ou mandar para "
                + "outro celular) e importe quando precisar. Importar substitui o registro atual.",
                13, MUTED, false);
        bkTxt.setPadding(0, dp(6), 0, dp(4));
        bk.addView(bkTxt);
        Button exp = button("Exportar registro", Color.parseColor("#2F7BFF"), Color.WHITE);
        exp.setOnClickListener(v -> {
            save();
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "registro-de-albuns-backup.json");
            try { startActivityForResult(i, REQ_EXPORT); }
            catch (Exception e) { Toast.makeText(this, "Não consegui abrir o seletor de arquivos.", Toast.LENGTH_LONG).show(); }
        });
        bk.addView(exp);
        Button imp = button("Importar registro", CARD2, TEXT);
        imp.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            try { startActivityForResult(i, REQ_IMPORT); }
            catch (Exception e) { Toast.makeText(this, "Não consegui abrir o seletor de arquivos.", Toast.LENGTH_LONG).show(); }
        });
        bk.addView(imp);
        root.addView(bk);

        // Sobre
        LinearLayout about = card();
        LinearLayout aboutTitle=sectionTitle("info",ACCENT,"Sobre",17);
        aboutTitle.setPadding(0,0,0,dp(2)); about.addView(aboutTitle);
        int abAlbums = 0, abTracks = 0, abHeard = 0, abGold = 0, abPlat = 0;
        for (Band b : bands) {
            abAlbums += b.albums.size(); abTracks += totalTracks(b); abHeard += heardTracks(b);
            if (bandEarned(b)) abPlat++;
            for (Album a : b.albums) if (albumEarned(a)) abGold++;
        }
        TextView abTxt = text("ZeraDisco — versão 1.14\n"
                + "Seu registro: " + bands.size() + (bands.size() == 1 ? " banda" : " bandas")
                + " • " + abAlbums + " álbuns • " + abHeard + " de " + abTracks + " faixas ouvidas\n"
                + "Conquistas: " + abGold + (abGold == 1 ? " Disco de Ouro" : " Discos de Ouro")
                + " • " + abPlat + (abPlat == 1 ? " Platina" : " Platinas") + "\n\n"
                + "Registre os álbuns que você já ouviu, acompanhe a porcentagem de cada banda "
                + "e ganhe um troféu ao completar a discografia. Seus dados ficam salvos só "
                + "neste celular; a internet é usada na sincronização com o ListenBrainz e na "
                + "busca de discografia/capas nas APIs públicas de música.",
                13, MUTED, false);
        abTxt.setPadding(0, dp(6), 0, 0);
        about.addView(abTxt);
        root.addView(about);

        // Apagar dados
        Button wipe = button("Apagar todos os dados locais", Color.parseColor("#5A1F1F"),
                Color.parseColor("#FF9B9B"));
        wipe.setOnClickListener(v -> confirmWipe());
        root.addView(wipe);

        Button back = button("← Voltar", CARD2, TEXT);
        back.setOnClickListener(v -> goBack());
        root.addView(back);
        setContentView(scroll(root, "settings"));
    }

    void confirmWipe() {
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Apagar dados")
                .setMessage("Tem certeza que quer apagar todos os dados do ZeraDisco? "
                        + "Isso apaga o registro salvo neste celular (bandas, álbuns, faixas, "
                        + "troféus e configurações) e volta à tela inicial. Não tem volta.")
                .setPositiveButton("Sim, apagar", (dlg, w) -> {
                    try { dataFile().delete(); } catch (Exception ignored) {}
                    try { File[] fs = coversDir().listFiles();
                        if (fs != null) for (File f : fs) f.delete();
                    } catch (Exception ignored) {}
                    bands.clear(); detected.clear(); ignoredArtists.clear();
                    navStack.clear();
                    started = false; lbUser = ""; lastSync = ""; lastSyncTs = 0;
                    lastFullSyncTs = 0; removedItems.clear(); statsJson = "";
                    showWelcome();
                })
                .setNegativeButton("Não, cancelar", null).create();
        d.show(); styleDialog(d);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_EXPORT) {
            try {
                byte[] buf = new byte[(int) dataFile().length()];
                try (FileInputStream in = new FileInputStream(dataFile())) { int r = in.read(buf); }
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(buf);
                }
                Toast.makeText(this, "Backup exportado!", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Não consegui exportar o backup.", Toast.LENGTH_LONG).show();
            }
        } else if (req == REQ_IMPORT) {
            try {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(
                        getContentResolver().openInputStream(uri), StandardCharsets.UTF_8))) {
                    String line; while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONObject test = new JSONObject(sb.toString());
                if (test.optJSONArray("bands") == null) throw new Exception("sem bandas");
                pendingImport = sb.toString();
                AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle("Importar registro?")
                        .setMessage("O arquivo vai substituir o registro atual deste celular. Continuar?")
                        .setPositiveButton("Importar", (dlg, w) -> {
                            try {
                                JSONObject root = new JSONObject(pendingImport);
                                // valida TUDO em estruturas temporárias antes de tocar no registro
                                List<Band> newBands = parseBandsList(root.optJSONArray("bands"));
                                List<Detected> newDetected = parseDetectedList(root.optJSONArray("detected"));
                                Set<String> newIgnored = parseStringSet(root.optJSONArray("ignoredArtists"));
                                Set<String> newRemoved = parseStringSet(root.optJSONArray("removedItems"));
                                String newLbUser = root.optString("lbUser", lbUser);
                                String newLastSync = root.optString("lastSync", lastSync);
                                long newLastSyncTs = root.optLong("lastSyncTs", lastSyncTs);
                                long newLastFullSyncTs = root.optLong("lastFullSyncTs", lastFullSyncTs);
                                String newStreaming = root.optString("streamingService", streamingService);
                                if (!newStreaming.equals("archivetune") && !newStreaming.equals("ytmusic")
                                        && !newStreaming.equals("spotify"))
                                    newStreaming = "archivetune";
                                boolean newAutoSync = root.optBoolean("autoSync", autoSync);
                                String newStats = root.optString("statsJson", statsJson);
                                long newAutoCompleteTs = root.optLong("lastAutoCompleteTs", lastAutoCompleteTs);
                                synchronized (dataLock) {
                                    bands.clear(); bands.addAll(newBands);
                                    detected.clear(); detected.addAll(newDetected);
                                    ignoredArtists.clear(); ignoredArtists.addAll(newIgnored);
                                    removedItems.clear(); removedItems.addAll(newRemoved);
                                    lbUser = newLbUser; lastSync = newLastSync;
                                    lastSyncTs = newLastSyncTs; lastFullSyncTs = newLastFullSyncTs;
                                    streamingService = newStreaming; autoSync = newAutoSync;
                                    statsJson = newStats; lastAutoCompleteTs = newAutoCompleteTs;
                                    migrateTrophies();
                                    started = true;
                                }
                                save();
                                Toast.makeText(this, "Registro importado!", Toast.LENGTH_LONG).show();
                                showMain(0);
                            } catch (Exception e) {
                                android.util.Log.e("ZeraDisco", "Importação recusada", e);
                                Toast.makeText(this, "Arquivo inválido, nada foi importado.", Toast.LENGTH_LONG).show();
                            }
                            pendingImport = null;
                        })
                        .setNegativeButton("Cancelar", (dlg, w) -> pendingImport = null).create();
                d.show(); styleDialog(d);
            } catch (Exception e) {
                Toast.makeText(this, "Arquivo inválido, nada foi importado.", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- sincronização ListenBrainz ----------
    /** Nome limpo do álbum: fora sufixo de reedição ("[2001 Remaster]",
     *  "(Deluxe Edition)", "- Remastered" etc.); a edição original fica. */
    static String cleanAlbumTitle(String s) {
        if (s == null) return "";
        String t = s.replaceAll("(?i)\\s*[\\(\\[][^\\)\\]]*(remaster|deluxe|special|bonus|expanded|anniversary|collector|edition|version|mix|stereo|mono)[^\\)\\]]*[\\)\\]]", "");
        t = t.replaceAll("(?i)\\s*-\\s*(remaster(ed)?|deluxe|special|bonus|expanded|anniversary|collector).*", "");
        return t.replaceAll("\\s+", " ").trim();
    }

    static String normKey(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.US);
        n = n.replaceAll("\\(.*?\\)|\\[.*?\\]", " ");
        n = n.replaceAll("\\b(feat|ft|featuring|remaster(ed)?|remix|live|ao vivo|bonus track|deluxe|explicit)\\b.*$", " ");
        return n.replaceAll("[^a-z0-9]", "");
    }

    void syncListenBrainz(String user, Button syncBtn, boolean auto) {
        if (syncing) { if (syncBtn != null) { syncBtn.setEnabled(true); syncBtn.setText("Sincronizar agora"); } return; }
        syncing = true;
        new Thread(() -> {
            String error = null;
            Set<String> heard = new HashSet<>();
            // eventos p/ detectadas: [artista, faixa, ts]
            List<Object[]> events = new ArrayList<>();
            // Janela do histórico: varredura completa (até 20 mil listens) na
            // sincronização manual e 1x por dia na automática; nas demais
            // automáticas, 5 mil bastam e não pesam a cada 5 minutos.
            boolean fullScan = !auto
                    || System.currentTimeMillis() - lastFullSyncTs > 24L*60*60*1000;
            int maxPages = fullScan ? 20 : 5;
            boolean scanComplete = false;
            try {
                long maxTs = 0;
                for (int page = 0; page < maxPages; page++) {
                    String url = "https://api.listenbrainz.org/1/user/"
                            + URLEncoder.encode(user, "UTF-8") + "/listens?count=1000"
                            + (maxTs > 0 ? "&max_ts=" + maxTs : "");
                    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(15000); conn.setReadTimeout(20000);
                    conn.setRequestProperty("User-Agent", "ZeraDisco/1.14 (Android)");
                    int code = conn.getResponseCode();
                    if (code == 404) { error = "Usuário \"" + user + "\" não encontrado no ListenBrainz. Confira o nome."; break; }
                    if (code != 200) { error = "O ListenBrainz respondeu com erro (" + code + "). Tente de novo mais tarde."; break; }
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(
                            conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line; while ((line = br.readLine()) != null) sb.append(line);
                    }
                    JSONObject payload = new JSONObject(sb.toString()).optJSONObject("payload");
                    JSONArray listens = payload == null ? null : payload.optJSONArray("listens");
                    if (listens == null || listens.length() == 0) break;
                    long oldest = Long.MAX_VALUE;
                    for (int i = 0; i < listens.length(); i++) {
                        JSONObject item = listens.getJSONObject(i);
                        long ts = item.optLong("listened_at", 0);
                        if (ts > 0 && ts < oldest) oldest = ts;
                        JSONObject meta = item.optJSONObject("track_metadata");
                        if (meta == null) continue;
                        String artist = meta.optString("artist_name", "");
                        String track = meta.optString("track_name", "");
                        if (!artist.isEmpty() && !track.isEmpty()) {
                            heard.add(normKey(artist) + "|" + normKey(track));
                            events.add(new Object[]{artist, track, ts});
                        }
                    }
                    if (listens.length() < 1000 || oldest == Long.MAX_VALUE) {
                        scanComplete = true; break;
                    }
                    if (maxTs > 0 && oldest >= maxTs) { scanComplete = true; break; } // sem avanço
                    maxTs = oldest; // max_ts é exclusivo: pega os anteriores ao mais antigo desta página
                    if (page == maxPages - 1) scanComplete = true; // janela ampliada esgotada
                }
            } catch (Exception e) {
                error = "Sem conexão ou erro de rede. Confira a internet e tente de novo.";
            }
            if (error == null && fullScan && scanComplete)
                lastFullSyncTs = System.currentTimeMillis();
            final String err = error;
            runOnUiThread(() -> {
                syncing = false;
                if (syncBtn != null) {
                    syncBtn.setEnabled(true); syncBtn.setText("Sincronizar agora");
                }
                if (err != null) {
                    if (auto) return; // automática: silenciosa, tenta na próxima abertura
                    AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Não consegui sincronizar").setMessage(err)
                            .setPositiveButton("Entendi", null).create();
                    d.show(); styleDialog(d);
                    return;
                }
                // marca faixas (nunca desmarca) e coleta conquistas novas
                int newly = 0;
                List<Win> wins = new ArrayList<>();
                for (Band b : bands) {
                    boolean wasBand = complete(b);
                    Map<Album, Boolean> wasAlbum = new HashMap<>();
                    for (Album a : b.albums) wasAlbum.put(a, albumComplete(a));
                    for (Album a : b.albums) for (Track t : a.tracks) {
                        if (!t.heard && !t.manualOff && heard.contains(normKey(b.name) + "|" + normKey(t.title))) {
                            t.heard = true; newly++;
                        }
                    }
                    for (Album a : b.albums) if (albumComplete(a)) {
                        if (a.trophyAt == null) a.trophyAt = todayIso();
                        if (!wasAlbum.get(a)) {
                            Win w = new Win(); w.band = b; w.album = a; wins.add(w);
                        }
                    }
                    if (complete(b)) {
                        if (b.trophyAt == null) b.trophyAt = todayIso();
                        if (!wasBand) { Win w = new Win(); w.band = b; wins.add(w); }
                    }
                }
                // bandas detectadas: 5+ músicas distintas, fora do registro e não ignoradas
                detected.clear();
                detected.addAll(computeDetected(events));
                lastSync = new SimpleDateFormat("dd/MM/yyyy HH:mm", new Locale("pt", "BR")).format(new Date());
                lastSyncTs = System.currentTimeMillis();
                save();
                autoComplete(false);
                fetchStats(true);
                if (auto) {
                    if (newly > 0 || !detected.isEmpty())
                        Toast.makeText(this, "Sincronizado: " + newly
                                + (newly == 1 ? " faixa nova marcada" : " faixas novas marcadas")
                                + (detected.isEmpty() ? "."
                                        : " • " + detected.size() + " banda(s) descoberta(s)."),
                                Toast.LENGTH_LONG).show();
                    refreshCurrent();
                    celebrate(wins);
                    return;
                }
                String msg = newly > 0
                        ? newly + (newly == 1 ? " faixa nova foi marcada" : " faixas novas foram marcadas")
                                + " como ouvidas."
                        : "Nenhuma novidade nas bandas do registro.";
                if (!detected.isEmpty())
                    msg += "\n\n" + detected.size() + (detected.size() == 1
                            ? " banda nova descoberta" : " bandas novas descobertas")
                            + " (5+ músicas ouvidas). Veja em Descobertas, no Início, e decida se adiciona.";
                AlertDialog.Builder builder = new AlertDialog.Builder(this,
                        android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle("Sincronização concluída").setMessage(msg)
                        .setPositiveButton("Beleza", (dlg, w) -> {
                            refreshCurrent();
                            celebrate(wins);
                        });
                if (!detected.isEmpty())
                    builder.setNegativeButton("Ver descobertas", (dlg, w) -> {
                        showDetected();
                        celebrate(wins);
                    });
                AlertDialog d = builder.create();
                d.show(); styleDialog(d);
            });
        }).start();
    }

    /**
     * Detectadas a partir dos eventos ouvidos: artista fora do registro, não ignorado,
     * com 5+ músicas DISTINTAS. Prioriza quem cruzou o limite mais recentemente; teto 20.
     */
    List<Detected> computeDetected(List<Object[]> events) {
        Set<String> registered = new HashSet<>();
        for (Band b : bands) registered.add(normKey(b.name));
        Map<String, List<Object[]>> byArtist = new HashMap<>();
        Map<String, String> display = new HashMap<>();
        for (Object[] e : events) {
            String key = normKey((String) e[0]);
            if (key.isEmpty() || registered.contains(key) || ignoredArtists.contains(key))
                continue;
            if (!byArtist.containsKey(key)) byArtist.put(key, new ArrayList<>());
            byArtist.get(key).add(e);
            if (!display.containsKey(key)) display.put(key, (String) e[0]);
        }
        List<Detected> out = new ArrayList<>();
        for (Map.Entry<String, List<Object[]>> en : byArtist.entrySet()) {
            List<Object[]> evs = en.getValue();
            Collections.sort(evs, Comparator.comparingLong(e -> (Long) e[2])); // cronológico
            Map<String, String> distinct = new java.util.LinkedHashMap<>(); // norm -> título
            long crossTs = 0, recentTs = 0;
            for (Object[] e : evs) {
                long ts = (Long) e[2];
                if (ts > recentTs) recentTs = ts;
                String tk = normKey((String) e[1]);
                if (!distinct.containsKey(tk)) {
                    distinct.put(tk, (String) e[1]);
                    if (distinct.size() == 5) crossTs = ts; // quando cruzou o limite
                }
            }
            if (distinct.size() < 5) continue; // avulsas não são sugeridas
            Detected d = new Detected();
            d.name = display.get(en.getKey());
            d.count = distinct.size();
            d.recentTs = recentTs;
            d.crossTs = crossTs;
            d.trackTitles.addAll(distinct.values());
            out.add(d);
        }
        Collections.sort(out, (a, b) -> Long.compare(
                b.crossTs != 0 ? b.crossTs : b.recentTs,
                a.crossTs != 0 ? a.crossTs : a.recentTs));
        if (out.size() > 20) out = new ArrayList<>(out.subList(0, 20));
        return out;
    }

    // ---------- APIs públicas de música (discografia e capas) ----------
    // MusicBrainz + Cover Art Archive primeiro; iTunes como reserva automática;
    // Deezer como última tentativa para imagem da banda. Sem chave/senha.
    static final String UA = "ZeraDisco/1.14 (Android)";
    static long lastMbCall = 0;

    File coversDir() {
        File d = new File(getFilesDir(), "covers");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** MusicBrainz pede no máximo ~1 requisição por segundo. */
    static synchronized void throttleMb() {
        long wait = lastMbCall + 1100 - System.currentTimeMillis();
        if (wait > 0) try { Thread.sleep(wait); } catch (Exception ignored) {}
        lastMbCall = System.currentTimeMillis();
    }

    String httpGet(String url, boolean musicBrainz) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (musicBrainz) throttleMb();
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000); conn.setReadTimeout(25000);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept", "application/json");
                int code = conn.getResponseCode();
                if (code == 503 || code == 429) { // servidor ocupado/limite: espera e tenta 1 vez
                    Thread.sleep(2500);
                    last = new Exception("HTTP " + code);
                    continue;
                }
                if (code != 200) throw new Exception("HTTP " + code);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(
                        conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line; while ((line = br.readLine()) != null) sb.append(line);
                }
                return sb.toString();
            } catch (Exception e) { last = e; }
        }
        throw last == null ? new Exception("rede") : last;
    }

    /** Baixa uma imagem e salva no cache local. Retorna o nome do arquivo ou null. */
    String downloadImage(String url, String fileName) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000); conn.setReadTimeout(25000);
            conn.setRequestProperty("User-Agent", UA);
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200) return null;
            File dest = new File(coversDir(), fileName);
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[8192]; int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            }
            if (dest.length() < 500 || BitmapFactory.decodeFile(dest.getAbsolutePath()) == null) {
                dest.delete(); return null;
            }
            return fileName;
        } catch (Exception e) { return null; }
    }

    boolean hasCover(String localFile, String asset) {
        if (localFile != null && new File(coversDir(), localFile).exists()) return true;
        try (InputStream in = getAssets().open("covers/" + asset)) { return true; }
        catch (Exception e) { return false; }
    }

    static class ArtistHit {
        String name, mbid, detail; long itunesId;
    }

    interface Progress { void update(String msg); }

    AlertDialog progressDialog(String title, TextView[] msgOut) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(20), dp(24), dp(20));
        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminate(true);
        box.addView(pb);
        TextView msg = text("Buscando…", 15, MUTED, false);
        msg.setPadding(0, dp(14), 0, 0);
        box.addView(msg);
        msgOut[0] = msg;
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title).setView(box).setCancelable(false).create();
        d.show(); styleDialog(d);
        return d;
    }

    void chooseAddBand() {
        String[] options = {"Buscar banda (discografia e capas automáticas)",
                "Cadastrar manualmente"};
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Adicionar banda")
                .setItems(options, (dlg, which) -> {
                    if (which == 0) {
                        promptText("Buscar banda", "Nome da banda", this::searchBandFlow);
                    } else {
                        promptText("Nova banda", "Nome da banda", name -> {
                            Band b = new Band(); b.name = name; bands.add(b); save(); showBands(); autoComplete(true);
                        });
                    }
                })
                .setNegativeButton("Cancelar", null).create();
        d.show(); styleDialog(d);
    }

    void searchBandFlow(String query) {
        TextView[] msg = new TextView[1];
        AlertDialog prog = progressDialog("Buscando banda", msg);
        new Thread(() -> {
            List<ArtistHit> hits = new ArrayList<>();
            String error = null;
            try { hits = searchArtistsMb(query); } catch (Exception ignored) {}
            if (hits.isEmpty()) {
                try { hits = searchArtistsItunes(query); }
                catch (Exception e) { error = "Sem conexão ou as APIs de música não responderam. "
                        + "Confira a internet e tente de novo — ou cadastre manualmente."; }
            }
            final List<ArtistHit> found = hits; final String err = error;
            runOnUiThread(() -> {
                prog.dismiss();
                if (found.isEmpty()) {
                    AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Nada encontrado")
                            .setMessage(err != null ? err
                                    : "Não achei nenhuma banda com esse nome. Confira a grafia ou cadastre manualmente.")
                            .setPositiveButton("Cadastrar manualmente", (dlg, w) ->
                                    promptText("Nova banda", "Nome da banda", name -> {
                                        Band b = new Band(); b.name = name; bands.add(b); save(); showBands(); autoComplete(true);
                                    }))
                            .setNegativeButton("Cancelar", null).create();
                    d.show(); styleDialog(d);
                    return;
                }
                String[] labels = new String[found.size()];
                for (int i = 0; i < found.size(); i++) {
                    ArtistHit h = found.get(i);
                    labels[i] = h.name + (h.detail == null || h.detail.isEmpty() ? "" : "\n" + h.detail);
                }
                AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle("Qual é a banda certa?")
                        .setItems(labels, (dlg, which) -> importBandFlow(found.get(which), null))
                        .setNegativeButton("Cancelar", null).create();
                d.show(); styleDialog(d);
            });
        }).start();
    }

    List<ArtistHit> searchArtistsMb(String query) throws Exception {
        String url = "https://musicbrainz.org/ws/2/artist/?query="
                + URLEncoder.encode("artist:\"" + query + "\"", "UTF-8")
                + "&fmt=json&limit=8";
        JSONObject root = new JSONObject(httpGet(url, true));
        JSONArray arr = root.optJSONArray("artists");
        List<ArtistHit> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.getJSONObject(i);
            if (a.optInt("score", 0) < 60) continue;
            ArtistHit h = new ArtistHit();
            h.name = a.optString("name"); h.mbid = a.optString("id");
            StringBuilder det = new StringBuilder();
            String type = a.optString("type", "");
            if (!type.isEmpty()) det.append(type.equals("Group") ? "Banda" : type);
            String country = a.optString("country", "");
            if (!country.isEmpty()) det.append(det.length() > 0 ? " • " : "").append(country);
            JSONObject life = a.optJSONObject("life-span");
            if (life != null && !life.optString("begin", "").isEmpty())
                det.append(det.length() > 0 ? " • " : "").append("desde ")
                        .append(life.optString("begin").substring(0, Math.min(4, life.optString("begin").length())));
            String dis = a.optString("disambiguation", "");
            if (!dis.isEmpty()) det.append(det.length() > 0 ? " • " : "").append(dis);
            h.detail = det.toString();
            out.add(h);
        }
        return out;
    }

    List<ArtistHit> searchArtistsItunes(String query) throws Exception {
        String url = "https://itunes.apple.com/search?term="
                + URLEncoder.encode(query, "UTF-8") + "&entity=musicArtist&limit=8";
        JSONObject root = new JSONObject(httpGet(url, false));
        JSONArray arr = root.optJSONArray("results");
        List<ArtistHit> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.getJSONObject(i);
            ArtistHit h = new ArtistHit();
            h.name = a.optString("artistName");
            h.itunesId = a.optLong("artistId", 0);
            h.detail = a.optString("primaryGenreName", "");
            if (h.itunesId > 0 && !h.name.isEmpty()) out.add(h);
        }
        return out;
    }

    void importBandFlow(ArtistHit hit, Detected fromDetected) {
        importBandFlow(hit, fromDetected, null);
    }

    void importBandFlow(ArtistHit hit, Detected fromDetected, Band prebuilt) {
        for (Band b : bands) {
            if (normKey(b.name).equals(normKey(hit.name))) {
                Toast.makeText(this, "\"" + hit.name + "\" já está no seu registro.",
                        Toast.LENGTH_LONG).show();
                return;
            }
        }
        TextView[] msg = new TextView[1];
        AlertDialog prog = progressDialog("Importando " + hit.name, msg);
        Progress progress = m -> runOnUiThread(() -> msg[0].setText(m));
        new Thread(() -> {
            Band band = prebuilt; String error = null;
            try {
                if (band != null && !band.albums.isEmpty()) {
                    // candidato já conferido na desambiguação: só faltam as capas
                    progress.update("Baixando capas…");
                    for (Album al : band.albums) {
                        if (al.cover != null) continue;
                        String file = slug(band.name) + "__" + slug(al.title) + ".jpg";
                        al.cover = fetchAlbumCoverItunes(band.name, al.title, file);
                    }
                } else if (hit.mbid != null && !hit.mbid.isEmpty()) {
                    try { band = importFromMb(hit, progress); }
                    catch (Exception e) { band = null; }
                }
                if (band == null || band.albums.isEmpty()) {
                    long id = hit.itunesId;
                    if (id == 0) {
                        // fallback iTunes: nome exato; com homônimos, só usa se
                        // a sobreposição com o ouvido apontar um único candidato
                        List<ArtistHit> exact = new ArrayList<>();
                        for (ArtistHit alt : searchArtistsItunes(hit.name))
                            if (normKey(alt.name).equals(normKey(hit.name))) exact.add(alt);
                        if (exact.size() == 1) id = exact.get(0).itunesId;
                        else if (exact.size() > 1 && fromDetected != null) {
                            Set<String> heardTitles = new HashSet<>();
                            for (String t : fromDetected.trackTitles) heardTitles.add(normKey(t));
                            int bestScore = 0; boolean tie = false;
                            for (ArtistHit alt : exact) {
                                int score = overlapScore(
                                        importFromItunes(hit.name, alt.itunesId, progress, false),
                                        heardTitles);
                                if (score > bestScore) { bestScore = score; id = alt.itunesId; tie = false; }
                                else if (score == bestScore && score > 0) tie = true;
                            }
                            if (tie) id = 0;
                        }
                    }
                    if (id > 0) band = importFromItunes(hit.name, id, progress);
                }
                // MB fora do ar ou parcial (catálogo grande): completa com o
                // iTunes, unindo sem duplicar e sem importar homônimo.
                if (band == null || band.albums.size() < 3) {
                    long id = hit.itunesId;
                    if (id == 0) {
                        List<ArtistHit> exact = new ArrayList<>();
                        for (ArtistHit alt : searchArtistsItunes(hit.name))
                            if (normKey(alt.name).equals(normKey(hit.name))) exact.add(alt);
                        if (exact.size() == 1) id = exact.get(0).itunesId;
                        else if (exact.size() > 1 && band != null && !band.albums.isEmpty()) {
                            Set<String> mine = new HashSet<>();
                            for (Album a : band.albums) mine.add(normKey(a.title));
                            int bestOv = 0; boolean tie = false;
                            for (ArtistHit alt : exact) {
                                Band cand = importFromItunes(hit.name, alt.itunesId, progress, false);
                                int ov = 0;
                                if (cand != null) for (Album a : cand.albums)
                                    if (mine.contains(normKey(a.title))) ov++;
                                if (ov > bestOv) { bestOv = ov; id = alt.itunesId; tie = false; }
                                else if (ov == bestOv && ov > 0) tie = true;
                            }
                            if (tie) id = 0;
                        }
                    }
                    if (id > 0) {
                        Band extra = importFromItunes(hit.name, id, progress);
                        if (extra != null && !extra.albums.isEmpty()) {
                            if (band == null || band.albums.isEmpty()) band = extra;
                            else {
                                Set<String> mine = new HashSet<>();
                                for (Album a : band.albums) mine.add(normKey(a.title));
                                for (Album a : extra.albums)
                                    if (mine.add(normKey(a.title))) band.albums.add(a);
                                Collections.sort(band.albums,
                                        Comparator.comparingInt(a -> a.year == 0 ? 9999 : a.year));
                            }
                        }
                    }
                }
                if (band != null && !band.albums.isEmpty()) {
                    progress.update("Baixando imagem da banda…");
                    band.image = fetchBandImage(band.name);
                }
            } catch (Exception e) {
                error = "Não consegui importar agora (rede ou API fora do ar). "
                        + "Nada foi alterado no seu registro. Tente de novo ou cadastre manualmente.";
            }
            final Band imported = band; final String err = error;
            runOnUiThread(() -> {
                prog.dismiss();
                if (imported == null || imported.albums.isEmpty()) {
                    AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Não consegui importar")
                            .setMessage(err != null ? err
                                    : "Não encontrei álbuns de estúdio dessa banda nas APIs. "
                                            + "Você pode cadastrá-la manualmente.")
                            .setPositiveButton("Entendi", null).create();
                    d.show(); styleDialog(d);
                    return;
                }
                int marked = 0;
                List<Win> wins = new ArrayList<>();
                if (fromDetected != null) {
                    Set<String> heardTitles = new HashSet<>();
                    for (String t : fromDetected.trackTitles) heardTitles.add(normKey(t));
                    for (Album a : imported.albums) for (Track t : a.tracks)
                        if (!t.heard && heardTitles.contains(normKey(t.title))) {
                            t.heard = true; marked++;
                        }
                    for (Album a : imported.albums) if (albumComplete(a)) {
                        a.trophyAt = todayIso();
                        Win w = new Win(); w.band = imported; w.album = a; wins.add(w);
                    }
                    if (complete(imported)) {
                        imported.trophyAt = todayIso();
                        Win w = new Win(); w.band = imported; wins.add(w);
                    }
                    detected.remove(fromDetected);
                }
                bands.add(imported); save(); autoComplete(true);
                int tracks = totalTracks(imported);
                String extra = fromDetected != null
                        ? " " + marked + (marked == 1
                                ? " faixa que você já ouviu foi marcada."
                                : " faixas que você já ouviu foram marcadas.")
                        : " É só ir marcando o que você ouvir.";
                AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(imported.name + " adicionada!")
                        .setMessage(imported.albums.size() + " álbuns de estúdio e " + tracks
                                + " faixas importados, com capas." + extra)
                        .setPositiveButton("Beleza", (dlg, w) -> {
                            showAlbums(bands.size() - 1);
                            celebrate(wins);
                        })
                        .create();
                d.show(); styleDialog(d);
            });
        }).start();
    }

    /** Discografia de estúdio via MusicBrainz (release-groups tipo Album, sem secundários). */
    Band importFromMb(ArtistHit hit, Progress progress) throws Exception {
        return importFromMb(hit, progress, true);
    }

    Band importFromMb(ArtistHit hit, Progress progress, boolean downloadCovers) throws Exception {
        progress.update("Buscando discografia no MusicBrainz…");
        // paginado: artista com catálogo grande passa de 100 release-groups
        // (singles, live, coletâneas contam no total) e a 1ª página sozinha
        // trazia só um pedaço da discografia de estúdio.
        List<JSONObject> studio = new ArrayList<>();
        int offset = 0;
        while (true) {
            String url = "https://musicbrainz.org/ws/2/release-group/?artist=" + hit.mbid
                    + "&type=album&fmt=json&limit=100&offset=" + offset;
            JSONObject root = new JSONObject(httpGet(url, true));
            JSONArray groups = root.optJSONArray("release-groups");
            if (groups == null || groups.length() == 0) break;
            for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.getJSONObject(i);
                if (!"Album".equals(g.optString("primary-type"))) continue;
                JSONArray sec = g.optJSONArray("secondary-types");
                if (sec != null && sec.length() > 0) continue; // fora live, coletânea etc.
                studio.add(g);
            }
            offset += groups.length();
            if (offset >= root.optInt("release-group-count", offset)) break;
        }
        if (studio.isEmpty()) return null;
        Collections.sort(studio, Comparator.comparing(
                g -> g.optString("first-release-date", "9999")));
        Band band = new Band(); band.name = hit.name;
        Set<String> seen = new HashSet<>();
        int n = 0;
        for (JSONObject g : studio) {
            if (band.albums.size() >= 40) break;
            String title = cleanAlbumTitle(g.optString("title"));
            if (title.isEmpty() || !seen.add(normKey(title))) continue;
            n++;
            progress.update("Álbum " + n + " de " + studio.size() + ": " + title + "…");
            Album al = new Album(); al.title = title;
            String date = g.optString("first-release-date", "");
            if (date.length() >= 4) try { al.year = Integer.parseInt(date.substring(0, 4)); }
                    catch (Exception ignored) {}
            // faixas: lançamento mais antigo do grupo
            try {
                String relUrl = "https://musicbrainz.org/ws/2/release/?release-group="
                        + g.optString("id") + "&fmt=json&limit=25";
                JSONArray rels = new JSONObject(httpGet(relUrl, true)).optJSONArray("releases");
                String bestId = null; String bestDate = "9999";
                if (rels != null) for (int i = 0; i < rels.length(); i++) {
                    JSONObject r = rels.getJSONObject(i);
                    String d = r.optString("date", "9999");
                    boolean official = "Official".equals(r.optString("status"));
                    if (bestId == null || (official && d.compareTo(bestDate) < 0)) {
                        bestId = r.optString("id"); bestDate = d;
                    }
                }
                if (bestId != null) {
                    String trUrl = "https://musicbrainz.org/ws/2/release/" + bestId
                            + "?inc=recordings+media&fmt=json";
                    JSONArray media = new JSONObject(httpGet(trUrl, true)).optJSONArray("media");
                    if (media != null) for (int i = 0; i < media.length(); i++) {
                        JSONArray tracks = media.getJSONObject(i).optJSONArray("tracks");
                        if (tracks == null) continue;
                        for (int k = 0; k < tracks.length(); k++) {
                            Track t = new Track();
                            t.title = tracks.getJSONObject(k).optString("title");
                            if (!t.title.isEmpty()) al.tracks.add(t);
                        }
                    }
                }
            } catch (Exception ignored) {}
            if (al.tracks.isEmpty()) continue;
            if (downloadCovers) {
                // capa: Cover Art Archive, depois iTunes
                String file = slug(band.name) + "__" + slug(al.title) + ".jpg";
                al.cover = downloadImage("https://coverartarchive.org/release-group/"
                        + g.optString("id") + "/front-500", file);
                if (al.cover == null) al.cover = fetchAlbumCoverItunes(band.name, al.title, file);
            }
            band.albums.add(al);
        }
        Collections.sort(band.albums, Comparator.comparingInt(a -> a.year == 0 ? 9999 : a.year));
        return band;
    }

    /** Discografia via iTunes (reserva quando o MusicBrainz não responde). */
    Band importFromItunes(String artistName, long artistId, Progress progress) throws Exception {
        return importFromItunes(artistName, artistId, progress, true);
    }

    Band importFromItunes(String artistName, long artistId, Progress progress, boolean downloadCovers) throws Exception {
        progress.update("Buscando discografia no iTunes…");
        String url = "https://itunes.apple.com/lookup?id=" + artistId
                + "&entity=album&limit=200";
        JSONArray arr = new JSONObject(httpGet(url, false)).optJSONArray("results");
        if (arr == null) return null;
        Map<String, JSONObject> byTitle = new HashMap<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.getJSONObject(i);
            if (!"Album".equals(a.optString("collectionType"))) continue;
            String name = a.optString("collectionName");
            String low = name.toLowerCase(Locale.US);
            int relYear = 0;
            try { relYear = Integer.parseInt(a.optString("releaseDate", "0").substring(0, 4)); }
            catch (Exception ignored) {}
            int maxYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1;
            if (low.contains("single") || low.endsWith(" - ep") || low.contains("live")
                    || low.contains("greatest hit") || low.contains("best of")
                    || low.contains("lost not forgotten") || low.contains("archives")
                    || low.contains("demos") || low.contains("instrumental versions")
                    || low.contains("collection") || low.contains("album set")
                    || low.contains("original masters") || low.contains("anniversary")
                    || relYear > maxYear
                    || a.optInt("trackCount", 0) < 4) continue;
            String base = normKey(name.replaceAll("\\(.*?\\)|\\[.*?\\]", " "));
            JSONObject prev = byTitle.get(base);
            if (prev == null || a.optString("releaseDate", "9999")
                    .compareTo(prev.optString("releaseDate", "9999")) < 0)
                byTitle.put(base, a);
        }
        List<JSONObject> albums = new ArrayList<>(byTitle.values());
        Collections.sort(albums, Comparator.comparing(
                a -> a.optString("releaseDate", "9999")));
        Band band = new Band(); band.name = artistName;
        int n = 0;
        for (JSONObject a : albums) {
            if (band.albums.size() >= 40) break;
            n++;
            String title = cleanAlbumTitle(a.optString("collectionName"));
            progress.update("Álbum " + n + " de " + albums.size() + ": " + title + "…");
            Album al = new Album(); al.title = title;
            String date = a.optString("releaseDate", "");
            if (date.length() >= 4) try { al.year = Integer.parseInt(date.substring(0, 4)); }
                    catch (Exception ignored) {}
            try {
                String songsUrl = "https://itunes.apple.com/lookup?id="
                        + a.optLong("collectionId") + "&entity=song&limit=200";
                JSONArray songs = new JSONObject(httpGet(songsUrl, false)).optJSONArray("results");
                List<JSONObject> trackList = new ArrayList<>();
                if (songs != null) for (int i = 0; i < songs.length(); i++) {
                    JSONObject sObj = songs.getJSONObject(i);
                    if ("track".equals(sObj.optString("wrapperType"))) trackList.add(sObj);
                }
                Collections.sort(trackList, Comparator
                        .comparingInt((JSONObject o) -> o.optInt("discNumber", 1))
                        .thenComparingInt(o -> o.optInt("trackNumber", 0)));
                for (JSONObject sObj : trackList) {
                    Track t = new Track(); t.title = sObj.optString("trackName");
                    if (!t.title.isEmpty()) al.tracks.add(t);
                }
            } catch (Exception ignored) {}
            if (al.tracks.isEmpty()) continue;
            String art = a.optString("artworkUrl100", "");
            if (downloadCovers && !art.isEmpty()) {
                String file = slug(band.name) + "__" + slug(al.title) + ".jpg";
                al.cover = downloadImage(art.replace("100x100", "600x600"), file);
            }
            band.albums.add(al);
        }
        return band;
    }

    String fetchAlbumCoverItunes(String artist, String album, String file) {
        try {
            String url = "https://itunes.apple.com/search?term="
                    + URLEncoder.encode(artist + " " + album, "UTF-8")
                    + "&entity=album&limit=5";
            JSONArray arr = new JSONObject(httpGet(url, false)).optJSONArray("results");
            if (arr == null) return null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                if (normKey(a.optString("artistName")).equals(normKey(artist))
                        && normKey(a.optString("collectionName")).contains(normKey(album))) {
                    String art = a.optString("artworkUrl100", "");
                    if (!art.isEmpty())
                        return downloadImage(art.replace("100x100", "600x600"), file);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Imagem da banda: Deezer (foto do artista). Pode falhar; placeholder cobre. */
    String fetchBandImage(String artist) {
        try {
            String url = "https://api.deezer.com/search/artist?q="
                    + URLEncoder.encode(artist, "UTF-8") + "&limit=5";
            JSONArray arr = new JSONObject(httpGet(url, false)).optJSONArray("data");
            if (arr == null) return null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                if (normKey(a.optString("name")).equals(normKey(artist))) {
                    String pic = a.optString("picture_xl", a.optString("picture_medium", ""));
                    if (!pic.isEmpty())
                        return downloadImage(pic, "band__" + slug(artist) + ".jpg");
                }
            }
        } catch (Exception ignored) {}
        return null;
    }


    // ---------- complementação automática de capas/discografia ----------
    boolean autoCompleting=false;
    /**
     * Completa capas/imagens/faixas faltantes e álbuns novos de cada banda.
     * Regras (paridade Muse 2.1.1): álbum fora do registro só entra sozinho se
     * for lançamento POSTERIOR ao mais novo da banda; homônimo de outro artista
     * não entra (artista iTunes escolhido por sobreposição de álbuns; empate sem
     * sobreposição = não mexe); item removido à mão não volta; marcações intactas.
     * Freio de 6h nas chamadas automáticas (force ignora, ex.: após adicionar).
     */
    void autoComplete(boolean force){
        if(autoCompleting || bands.isEmpty()) return;
        if(!force && System.currentTimeMillis()-lastAutoCompleteTs < 6L*60*60*1000) return;
        autoCompleting=true;
        new Thread(()->{
            boolean changed=false;
            try{
                for(Band b:new ArrayList<>(bands)){
                    // imagem da banda e capas faltantes
                    if(!hasCover(b.image,"band__"+slug(b.name)+".jpg")){
                        String img=fetchBandImage(b.name);
                        if(img!=null){ b.image=img; changed=true; }
                    }
                    for(Album a:b.albums){
                        if(!hasCover(a.cover,slug(b.name)+"__"+slug(a.title)+".jpg")){
                            String file=slug(b.name)+"__"+slug(a.title)+".jpg";
                            String cov=fetchAlbumCoverItunes(b.name,a.title,file);
                            if(cov!=null){ a.cover=cov; changed=true; }
                        }
                    }
                    // discografia nova via iTunes com separação de homônimos
                    try{
                        List<ArtistHit> hits=new ArrayList<>();
                        for(ArtistHit h:searchArtistsItunes(b.name))
                            if(normKey(h.name).equals(normKey(b.name))) hits.add(h);
                        if(hits.isEmpty()) continue;
                        Set<String> mine=new HashSet<>();
                        int newest=0;
                        for(Album a:b.albums){ mine.add(normKey(a.title));
                            if(a.year>newest)newest=a.year; }
                        ArtistHit best=null; int bestOverlap=-1; boolean tie=false;
                        Map<ArtistHit,Band> fetched=new HashMap<>();
                        for(ArtistHit h:hits){
                            Band cand=importFromItunes(b.name,h.itunesId,m->{},false);
                            if(cand==null) continue;
                            fetched.put(h,cand);
                            int ov=0;
                            for(Album a:cand.albums) if(mine.contains(normKey(a.title))) ov++;
                            if(ov>bestOverlap){bestOverlap=ov;best=h;tie=false;}
                            else if(ov==bestOverlap) tie=true;
                        }
                        if(best==null) continue;
                        if(hits.size()>1 && (tie || bestOverlap==0)) continue; // homônimo incerto
                        Band cand=fetched.get(best);
                        // banda parcial: prefere a discografia de estúdio do
                        // MusicBrainz (paginada) à lista do iTunes, que mistura
                        // coletâneas; homônimo só com sobreposição ou nome único.
                        if(b.albums.size()*2 < cand.albums.size()){
                            try{
                                List<ArtistHit> mbHits=new ArrayList<>();
                                for(ArtistHit h:searchArtistsMb(b.name))
                                    if(normKey(h.name).equals(normKey(b.name))) mbHits.add(h);
                                Band mbBest=null; int mbOv=-1; boolean mbTie=false;
                                for(ArtistHit h:mbHits){
                                    Band mc=importFromMb(h,m->{},false);
                                    if(mc==null||mc.albums.isEmpty()) continue;
                                    int ov=0;
                                    for(Album a:mc.albums) if(mine.contains(normKey(a.title))) ov++;
                                    if(ov>mbOv){mbOv=ov;mbBest=mc;mbTie=false;}
                                    else if(ov==mbOv) mbTie=true;
                                }
                                if(mbBest!=null && !mbTie && (mbOv>0 || mbHits.size()==1))
                                    cand=mbBest;
                            }catch(Exception e){ android.util.Log.w("ZeraDisco","autoComplete MB: "+b.name,e); }
                        }
                        // banda vazia ou parcial (importação que trouxe 1 álbum):
                        // completa a discografia inteira, não só lançamentos novos.
                        boolean partial = b.albums.size() * 2 < cand.albums.size();
                        // nome com sufixo de reedição vira o nome limpo, sem
                        // mexer em marcações nem na capa já baixada
                        for(Album a:b.albums){
                            String clean=cleanAlbumTitle(a.title);
                            if(!clean.isEmpty() && !clean.equals(a.title)
                                    && !mine.contains(normKey(clean))){
                                mine.remove(normKey(a.title));
                                a.title=clean; mine.add(normKey(clean)); changed=true;
                            }
                        }
                        for(Album ca:cand.albums){
                            if(mine.contains(normKey(ca.title))) {
                                // completa faixas de álbum manual vazio, sem mexer em marcações
                                for(Album a:b.albums)
                                    if(normKey(a.title).equals(normKey(ca.title)) && a.tracks.isEmpty()
                                            && !ca.tracks.isEmpty()){
                                        a.tracks.addAll(ca.tracks);
                                        if(a.year==0)a.year=ca.year;
                                        if(a.cover==null)a.cover=ca.cover;
                                        changed=true;
                                    }
                                continue;
                            }
                            if(removedItems.contains(normKey(b.name)+"|"+normKey(ca.title))) continue;
                            if(!partial && newest>0 && ca.year<=newest) continue; // só lançamento posterior
                            if(!partial && newest==0 && !b.albums.isEmpty()) continue;
                            b.albums.add(ca); mine.add(normKey(ca.title)); changed=true;
                        }
                        Collections.sort(b.albums,Comparator.comparingInt(a->a.year==0?9999:a.year));
                    }catch(Exception e){ android.util.Log.w("ZeraDisco","autoComplete: "+b.name,e); }
                }
            }catch(Exception e){ android.util.Log.e("ZeraDisco","autoComplete falhou",e); }
            lastAutoCompleteTs=System.currentTimeMillis();
            autoCompleting=false;
            if(changed){ save(); runOnUiThread(()->refreshCurrent()); }
            else save();
        }).start();
    }

    // ---------- atualizar capas faltantes ----------
    void updateCovers(Button btn) {
        btn.setEnabled(false); btn.setText("Procurando capas…");
        new Thread(() -> {
            int updated = 0, missing = 0; boolean netError = false;
            try {
                for (Band b : new ArrayList<>(bands)) {
                    if (!hasCover(b.image, "band__" + slug(b.name) + ".jpg")) {
                        String img = fetchBandImage(b.name);
                        if (img != null) { b.image = img; updated++; } else missing++;
                    }
                    for (Album a : b.albums) {
                        if (hasCover(a.cover, slug(b.name) + "__" + slug(a.title) + ".jpg"))
                            continue;
                        String file = slug(b.name) + "__" + slug(a.title) + ".jpg";
                        String cov = fetchAlbumCoverItunes(b.name, a.title, file);
                        if (cov != null) { a.cover = cov; updated++; } else missing++;
                    }
                }
            } catch (Exception e) { netError = true; }
            final int upd = updated, miss = missing; final boolean err = netError;
            runOnUiThread(() -> {
                btn.setEnabled(true); btn.setText("Atualizar capas");
                if (upd > 0) save();
                String title, msg;
                if (err && upd == 0) {
                    title = "Sem conexão";
                    msg = "Não consegui falar com as APIs de música. Confira a internet e tente de novo.";
                } else if (upd == 0 && miss == 0) {
                    title = "Tudo certo";
                    msg = "Nenhuma capa faltando: todas as bandas e álbuns já têm imagem.";
                } else {
                    title = "Capas atualizadas";
                    msg = upd + (upd == 1 ? " imagem nova foi baixada" : " imagens novas foram baixadas")
                            + " e já estão salvas no celular."
                            + (miss > 0 ? "\n" + miss + (miss == 1
                                    ? " imagem não foi encontrada nas APIs (fica o placeholder com iniciais)."
                                    : " imagens não foram encontradas nas APIs (fica o placeholder com iniciais).")
                                    : "");
                }
                AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(title).setMessage(msg)
                        .setPositiveButton("Beleza", null).create();
                d.show(); styleDialog(d);
            });
        }).start();
    }
}
