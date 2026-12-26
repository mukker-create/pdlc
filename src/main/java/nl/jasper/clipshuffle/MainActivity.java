package nl.jasper.clipshuffle;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Pattern;

/**
 * PDLC — Play, Dance, Listen, Chill
 * Speelt lokale videoclips in willekeurige volgorde af, met een retro (jaren-90 videorecorder)
 * startscherm om de map te kiezen.
 * Gebruikt ExoPlayer (de standaardspeler van Android), zodat beeld en geluid via de TV zelf
 * worden afgestemd, net als in de eigen mediaspeler van de TV.
 *
 * Tijdens het afspelen:
 *   Rechts / Volgende      -> volgende clip
 *   Links / Vorige         -> vorige clip
 *   OK / Play-Pause        -> pauze / verder
 *   Omhoog / Omlaag / Info -> titel tonen
 *   Terug / Menu           -> ander kanaal (map) kiezen
 */
public class MainActivity extends Activity {

    private static final int REQ_PERMISSION = 1;
    private static final int MAX_HISTORY = 300;
    private static final int MAX_DEPTH = 15;
    private static final String PREFS = "clipshuffle";
    private static final String PREF_LAST = "last_folder";
    private static final String[] VIDEO_EXT = {
            ".mp4", ".m4v", ".mkv", ".webm", ".mov", ".avi", ".divx", ".xvid", ".wmv", ".asf",
            ".flv", ".ts", ".m2ts", ".mts", ".vob", ".mpg", ".mpeg", ".3gp", ".ogv", ".rm", ".rmvb"
    };

    // Jaren-90 kleuren
    private static final int C_MAGENTA = 0xFFE6007E;
    private static final int C_YELLOW = 0xFFFFE600;
    private static final int C_CYAN = 0xFF00E5FF;
    private static final int C_VCR_BLUE = 0xFF0018A8;
    private static final int C_VCR_GREEN = 0xFF39FF14;

    // 90s graffiti-stijl (kleuren uit het logo)
    // Kleuren van de huidige skin (standaard: 90s graffiti). Zie applySkin().
    private int G_PAPER = 0xFFFBFAF6;
    private int G_INK = 0xFF111111;
    private int G_YELLOW = 0xFFFFD21F;     // gemarkeerd kaartje / sticker
    private int G_CYAN = 0xFF1BA3C6;       // schaduw van gemarkeerd kaartje, kanalen
    private int G_RED = 0xFFE4252F;        // accenttekst (titels, "ALLES")
    private int G_CARD = 0xFFFFFFFF;       // gewoon kaartje
    private int G_TEXT = 0xFF111111;       // tekst op gewoon kaartje
    private int G_SEL_TEXT = 0xFF111111;   // tekst op gemarkeerd kaartje
    private int G_HEAD_ON_SEL = 0xFFE4252F;// kopje op gemarkeerd kaartje ("Wist je dat?")
    private int G_BGTEXT = 0xFF111111;     // tekst direct op de achtergrond
    private int G_HINT_BG = 0xFF111111;    // zwarte balkjes (onderbalk, klok)
    private int G_HINT_TEXT = 0xFFFFFFFF;
    private int G_STROKE = 0xFF111111;     // rand van kaartjes
    private int G_SHADOW = 0xFF111111;     // schaduw van gewone kaartjes
    private boolean skinGlow = false;      // neon-gloed op tekst
    private int skinBg = R.drawable.bg_graffiti;
    private int skin = 0;                  // 0 = 90s graffiti, 1 = 80s neon synthwave
    private static final String PREF_SKIN = "skin";
    private static final String[] SKIN_NAMES = {"90S GRAFFITI", "80S NEON"};

    private static final Pattern JUNK = Pattern.compile(
            "\\s*[\\(\\[][^\\)\\]]*(official|video|clip|hd|hq|remaster|lyric|4k|1080|720|480|audio|vevo)[^\\)\\]]*[\\)\\]]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRACKNO = Pattern.compile("^\\d{1,3}[\\s.\\-_]+");

    // ---------- Talen (0 = Nederlands, 1 = English, 2 = Español) ----------

    private static final String PREF_LANG = "lang";
    private int lang = 1;

    private static final Map<String, String[]> TEXT = new HashMap<>();

    private static void tx(String key, String nl, String en, String es) {
        TEXT.put(key, new String[]{nl, en, es});
    }

    static {
        tx("access_short", "TOEGANG TOT VIDEO'S NODIG…", "ACCESS TO VIDEOS NEEDED…", "SE NECESITA ACCESO A LOS VÍDEOS…");
        tx("access", "PDLC HEEFT TOEGANG TOT JE VIDEO'S NODIG\nDRUK OP OK OM HET OPNIEUW TE VRAGEN",
                "PDLC NEEDS ACCESS TO YOUR VIDEOS\nPRESS OK TO ASK AGAIN",
                "PDLC NECESITA ACCESO A TUS VÍDEOS\nPULSA OK PARA VOLVER A PREGUNTAR");
        tx("loading", "LADEN…", "LOADING…", "CARGANDO…");
        tx("no_signal_next", "GEEN SIGNAAL\nVOLGENDE CLIP…", "NO SIGNAL\nNEXT CLIP…", "SIN SEÑAL\nSIGUIENTE CLIP…");
        tx("no_picture_next", "GEEN BEELD\nVOLGENDE CLIP…", "NO PICTURE\nNEXT CLIP…", "SIN IMAGEN\nSIGUIENTE CLIP…");
        tx("cant_play", "GEEN SIGNAAL\n\nDeze video's kunnen niet worden afgespeeld.\nDruk op TERUG voor een andere map.",
                "NO SIGNAL\n\nThese videos can't be played.\nPress BACK to choose another folder.",
                "SIN SEÑAL\n\nEstos vídeos no se pueden reproducir.\nPulsa ATRÁS para elegir otra carpeta.");
        tx("none_found", "GEEN SIGNAAL\n\nGeen video's gevonden in deze map.\nDruk op TERUG voor een ander kanaal.",
                "NO SIGNAL\n\nNo videos found in this folder.\nPress BACK for another channel.",
                "SIN SEÑAL\n\nNo se encontraron vídeos en esta carpeta.\nPulsa ATRÁS para otro canal.");
        tx("subtitle", "Kies je kanaal!", "Pick your channel!", "¡Elige tu canal!");
        tx("paused", "Gepauzeerd", "Paused", "En pausa");
        tx("internal", "INTERNE OPSLAG", "INTERNAL STORAGE", "ALMACENAMIENTO INTERNO");
        tx("choose_source", "BRON KIEZEN", "CHOOSE SOURCE", "ELEGIR ORIGEN");
        tx("play_here", "▶ AFSPELEN: DEZE MAP + SUBMAPPEN", "▶ PLAY: THIS FOLDER + SUBFOLDERS", "▶ REPRODUCIR: ESTA CARPETA + SUBCARPETAS");
        tx("back", "◀ TERUG", "◀ BACK", "◀ ATRÁS");
        tx("folder_hint", "%d CLIPS IN DEZE MAP   ▲▼ KIEZEN   OK OPENEN   ◀ TERUG",
                "%d CLIPS IN THIS FOLDER   ▲▼ SELECT   OK OPEN   ◀ BACK",
                "%d CLIPS EN ESTA CARPETA   ▲▼ ELEGIR   OK ABRIR   ◀ ATRÁS");
        tx("folder_hint_total", "%d CLIPS (MET SUBMAPPEN)   ▲▼ KIEZEN   OK OPENEN   ◀ TERUG",
                "%d CLIPS (INCL. SUBFOLDERS)   ▲▼ SELECT   OK OPEN   ◀ BACK",
                "%d CLIPS (CON SUBCARPETAS)   ▲▼ ELEGIR   OK ABRIR   ◀ ATRÁS");
        tx("all", "▶ ALLES: ", "▶ ALL: ", "▶ TODO: ");
        tx("channel", "♫ KANAAL ", "♫ CHANNEL ", "♫ CANAL ");
        tx("no_storage", "GEEN OPSLAG GEVONDEN. SLUIT EEN USB-STICK AAN.",
                "NO STORAGE FOUND. CONNECT A USB DRIVE.",
                "NO SE ENCONTRÓ ALMACENAMIENTO. CONECTA UN USB.");
        tx("root_hint", "▲▼ KIEZEN   OK OPENEN   TERUG ", "▲▼ SELECT   OK OPEN   BACK ", "▲▼ ELEGIR   OK ABRIR   ATRÁS ");
        tx("continue", "VERDER KIJKEN", "CONTINUE WATCHING", "SEGUIR VIENDO");
        tx("exit", "UIT", "EXIT", "SALIR");
        tx("tuning", "ZENDER AFSTEMMEN…", "TUNING IN…", "SINTONIZANDO…");
        tx("tuning_n", "ZENDER AFSTEMMEN…\n%d CLIPS GEVONDEN", "TUNING IN…\n%d CLIPS FOUND", "SINTONIZANDO…\n%d CLIPS ENCONTRADOS");
        tx("idx_title_check", "NIEUWE VIDEO'S INDEXEREN", "INDEXING NEW VIDEOS", "INDEXANDO VÍDEOS NUEVOS");
        tx("idx_note_check", "Even geduld: PDLC zoekt naar clips die erbij zijn gekomen.",
                "One moment: PDLC is looking for clips that were added.",
                "Un momento: PDLC busca los clips que se han añadido.");
        tx("checking_n", "CLIPS CONTROLEREN… %d   ", "CHECKING CLIPS… %d   ", "COMPROBANDO CLIPS… %d   ");
        tx("idx_title", "EERSTE KEER: VIDEO'S INDEXEREN", "FIRST TIME: INDEXING VIDEOS", "PRIMERA VEZ: INDEXANDO VÍDEOS");
        tx("idx_count", "%d CLIPS GEVONDEN", "%d CLIPS FOUND", "%d CLIPS ENCONTRADOS");
        tx("idx_note", "Dit gebeurt alleen de eerste keer. Daarna start PDLC direct.",
                "This only happens the first time. After that PDLC starts instantly.",
                "Esto solo ocurre la primera vez. Después PDLC arranca al instante.");
        tx("idx_hint", "OK = NU AL BEGINNEN   ·   TERUG = ANNULEREN",
                "OK = START NOW   ·   BACK = CANCEL",
                "OK = EMPEZAR YA   ·   ATRÁS = CANCELAR");
        tx("new_clips", "+%d NIEUWE CLIPS", "+%d NEW CLIPS", "+%d CLIPS NUEVOS");
        tx("checking", "NIEUWE CLIPS ZOEKEN…   ", "CHECKING FOR NEW CLIPS…   ", "BUSCANDO CLIPS NUEVOS…   ");
        tx("allfiles", "Zet PDLC aan bij 'Toegang tot alle bestanden'\nen druk daarna op TERUG.",
                "Turn on PDLC under 'All files access'\nthen press BACK.",
                "Activa PDLC en 'Acceso a todos los archivos'\ny pulsa ATRÁS.");
        tx("f_header", "Wist je dat?", "Did you know?", "¿Sabías que…?");
        tx("f_released_album", "Uitgebracht in %1$s, van het album \u201C%2$s\u201D.", "Released in %1$s, from the album \u201C%2$s\u201D.", "Publicada en %1$s, del álbum \u201C%2$s\u201D.");
        tx("f_released", "Uitgebracht in %1$s.", "Released in %1$s.", "Publicada en %1$s.");
        tx("f_album", "Van het album \u201C%1$s\u201D.", "From the album \u201C%1$s\u201D.", "Del álbum \u201C%1$s\u201D.");
        tx("f_written", "Geschreven door %1$s.", "Written by %1$s.", "Escrita por %1$s.");
        tx("f_from_since", "%1$s komt uit %2$s en begon in %3$s.", "%1$s is from %2$s and started in %3$s.", "%1$s es de %2$s y empezó en %3$s.");
        tx("f_from", "%1$s komt uit %2$s.", "%1$s is from %2$s.", "%1$s es de %2$s.");
        tx("f_since", "%1$s begon in %2$s.", "%1$s started in %2$s.", "%1$s empezó en %2$s.");
        tx("f_born", "%1$s werd geboren in %2$s.", "%1$s was born in %2$s.", "%1$s nació en %2$s.");
        tx("f_country", "Afkomstig uit %1$s.", "Comes from %1$s.", "Procede de %1$s.");
        tx("next", "HIERNA", "NEXT", "A CONTINUACIÓN");
        tx("skin", "◆ SKIN: %s   (OK = WISSELEN)", "◆ SKIN: %s   (OK = CHANGE)", "◆ ESTILO: %s   (OK = CAMBIAR)");
        tx("settings", "Instellingen", "Settings", "Ajustes");
        tx("settings_hint", "▲▼ KIEZEN   OK WISSELEN   TERUG = MENU", "▲▼ SELECT   OK CHANGE   BACK = MENU", "▲▼ ELEGIR   OK CAMBIAR   ATRÁS = MENÚ");
        tx("language", "◆ TAAL: NEDERLANDS   (OK = WISSELEN)", "◆ LANGUAGE: ENGLISH   (OK = CHANGE)", "◆ IDIOMA: ESPAÑOL   (OK = CAMBIAR)");
    }

    private String t(String key, Object... args) {
        String[] v = TEXT.get(key);
        String str = v == null ? key : v[lang];
        return args.length == 0 ? str : String.format(Locale.ROOT, str, args);
    }

    private void loadLanguage() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.contains(PREF_LANG)) {
            lang = prefs.getInt(PREF_LANG, 1);
        } else {
            String sys = Locale.getDefault().getLanguage();
            lang = sys.equals("nl") ? 0 : sys.equals("es") ? 2 : 1;
        }
        if (lang < 0 || lang > 2) lang = 1;
    }

    private void nextLanguage() {
        lang = (lang + 1) % 3;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(PREF_LANG, lang).apply();
        pickerTitle.setText("PLAY, DANCE, LISTEN, CHILL");
        if (settingsMode) {
            int sel = pickerSelected;
            pickerSelected = sel;
            openSettings();
        } else {
            pickerSub.setText(t("subtitle"));
            refreshPickerRoot();
        }
    }

    // ---------- Model ----------

    private static final class Clip {
        final String path;
        final String artist;
        final String song; // kan null zijn

        Clip(String path, String fileName) {
            this.path = path;
            String name = fileName;
            int dot = name.lastIndexOf('.');
            if (dot > 0) name = name.substring(0, dot);
            name = name.replace('_', ' ');
            name = JUNK.matcher(name).replaceAll("");
            name = TRACKNO.matcher(name.trim()).replaceFirst("");
            name = name.replaceAll("\\s+", " ").trim();
            String a = name;
            String s = null;
            int sep = indexOfSeparator(name);
            if (sep > 0) {
                a = name.substring(0, sep).trim();
                s = name.substring(sep).replaceFirst("^\\s*[-–—]\\s*", "").trim();
                if (s.isEmpty()) s = null;
            }
            this.artist = a.isEmpty() ? "?" : a;
            this.song = s;
        }

        private static int indexOfSeparator(String n) {
            int best = -1;
            for (String sep : new String[]{" - ", " – ", " — "}) {
                int i = n.indexOf(sep);
                if (i > 0 && (best < 0 || i < best)) best = i;
            }
            return best;
        }

        String oneLine() {
            return song == null ? artist : artist + " — " + song;
        }
    }

    private static final int E_PLAY_HERE = 0;
    private static final int E_UP = 1;
    private static final int E_FOLDER = 2;
    private static final int E_VOLUME = 3;
    private static final int E_LAST = 4;
    private static final int E_GENRE = 5;
    private static final int E_LANG = 6;
    private static final int E_SKIN = 8;
    private static final int E_SET_BACK = 9;

    private static final class Entry {
        final int type;
        final String label;
        final File file;
        final String genre;

        Entry(int type, String label, File file) {
            this(type, label, file, null);
        }

        Entry(int type, String label, File file, String genre) {
            this.type = type;
            this.label = label;
            this.file = file;
            this.genre = genre;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    // ---------- State ----------

    private ExoPlayer player;
    private PlayerView videoLayout;

    private static final int EV_PLAYING = 1;
    private static final int EV_END = 2;
    private static final int EV_ERROR = 3;

    private TextView info;
    private TextView status;

    private LinearLayout picker;
    private TextView pickerClock;
    private TextView pickerTitle;
    private TextView pickerSub;
    private TextView pickerHint;
    private ListView pickerList;
    private ArrayAdapter<Entry> pickerAdapter;
    private int pickerSelected = 0;
    private File pickerDir; // null = overzicht van opslag
    private boolean pickerFromPlayback = false;

    private final List<Clip> library = new ArrayList<>();
    private final List<Clip> queue = new ArrayList<>();
    private final List<Clip> history = new ArrayList<>();
    private int historyPos = -1;
    private String playingFolder;
    private String playingGenre;

    private List<Clip> folderClips = new ArrayList<>(); // alle clips van de laatst gekozen map
    private String folderClipsPath;

    // Beeldcontrole
    private int voutCount = 0;
    private int videoChecks = 0;
    private boolean hwOff = false;
    private final Runnable videoCheck = new Runnable() {
        @Override
        public void run() {
            checkVideo();
        }
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private int errorsInRow = 0;
    private long pendingSeek = 0;
    private boolean paused = false;
    private boolean scanning = false;
    private int scanToken = 0;
    private boolean clockBlink = false;

    private Typeface heavy;
    private Typeface condensed;
    private Typeface vcr;
    private Typeface marker; // Permanent Marker (spuitbus/stift)
    private Typeface block;  // Archivo Black (dikke blokletters)

    private final Runnable hideInfo = new Runnable() {
        @Override
        public void run() {
            if (!paused) info.animate().alpha(0f).setDuration(600).start();
        }
    };

    private final Runnable playNext = new Runnable() {
        @Override
        public void run() {
            next();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            onTick();
            ui.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        loadLanguage();
        loadPlayCounts();
        heavy = Typeface.create("sans-serif-black", Typeface.ITALIC);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        vcr = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
        try {
            marker = Typeface.createFromAsset(getAssets(), "fonts/marker.ttf");
        } catch (Exception e) {
            marker = heavy;
        }
        try {
            block = Typeface.createFromAsset(getAssets(), "fonts/archivo_black.ttf");
        } catch (Exception e) {
            block = Typeface.DEFAULT_BOLD;
        }

        skin = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(PREF_SKIN, 0);
        if (skin < 0 || skin >= SKIN_NAMES.length) skin = 0;
        applySkin();
        setupPlayer();
        buildLayout();
        hideSystemUi();
        ui.post(tick);


        if (hasPermission()) {
            openPicker(null, false);
            preloadLastFolder();
            askAllFilesAccessOnce();
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            if (sp.getBoolean("reopen_settings", false)) {
                sp.edit().putBoolean("reopen_settings", false).apply();
                openSettings();
            }
        } else {
            showStatus(t("access_short"));
            requestVideoPermission();
        }
    }

    // ---------- Player ----------

    private android.media.audiofx.DynamicsProcessing leveler;

    private void setupPlayer() {
        player = new ExoPlayer.Builder(this).build();
        setupVolumeLeveler();
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_BUFFERING) {
                    onBuffering(0f);
                } else if (state == Player.STATE_READY) {
                    handlePlayerEvent(EV_PLAYING);
                } else if (state == Player.STATE_ENDED) {
                    handlePlayerEvent(EV_END);
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                handlePlayerEvent(EV_ERROR);
            }

            @Override
            public void onRenderedFirstFrame() {
                voutCount = 1;
            }
        });
    }

    /**
     * Volume gelijktrekken tussen clips met Android's eigen geluidsbewerking (Android 9+):
     * compressor (harde clips zachter) + versterking (zachte clips harder) + limiter (geen vervorming).
     */
    private void setupVolumeLeveler() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            int session = am.generateAudioSessionId();
            player.setAudioSessionId(session);

            android.media.audiofx.DynamicsProcessing.Config cfg =
                    new android.media.audiofx.DynamicsProcessing.Config.Builder(
                            android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                            2,          // stereo
                            false, 0,   // geen pre-EQ
                            true, 1,    // compressor, 1 band (hele frequentiebereik)
                            false, 0,   // geen post-EQ
                            true)       // limiter
                            .build();
            android.media.audiofx.DynamicsProcessing.MbcBand comp =
                    new android.media.audiofx.DynamicsProcessing.MbcBand(
                            true,       // in gebruik
                            20000f,     // tot 20 kHz = alles
                            20f,        // attack (ms)
                            300f,       // release (ms)
                            4f,         // ratio
                            -30f,       // threshold (dB)
                            6f,         // knee (dB)
                            -90f,       // noise gate uit
                            1f,         // geen expander
                            0f,         // pre-gain
                            12f);       // post-gain: alles weer omhoog
            cfg.setMbcBandAllChannelsTo(0, comp);
            android.media.audiofx.DynamicsProcessing.Limiter lim =
                    new android.media.audiofx.DynamicsProcessing.Limiter(
                            true, true, 0,
                            1f,         // attack (ms)
                            60f,        // release (ms)
                            10f,        // ratio
                            -2f,        // nooit harder dan -2 dB
                            0f);
            cfg.setLimiterAllChannelsTo(lim);
            leveler = new android.media.audiofx.DynamicsProcessing(0, session, cfg);
            leveler.setEnabled(true);
        } catch (Throwable ignored) {
            // TV ondersteunt dit niet: dan gewoon zonder gelijktrekken afspelen
            leveler = null;
        }
    }

    private boolean loadingShown = false;
    private float lastBuffering = 0f;
    private final Runnable showLoading = new Runnable() {
        @Override
        public void run() {
            if (current() == null || isPickerOpen() || lastBuffering >= 100f) return;
            loadingShown = true;
            showStatus(t("loading"));
        }
    };

    /** Laadmelding pas tonen als het laden langer dan 2,5 sec duurt (dus niet tussen gewone clips). */
    private void onBuffering(float pct) {
        lastBuffering = pct;
        if (current() == null || isPickerOpen()) return;
        if (pct < 100f) {
            if (loadingShown) {
                showStatus(t("loading"));
            } else {
                ui.removeCallbacks(showLoading);
                ui.postDelayed(showLoading, 2500);
            }
        } else {
            hideLoading();
        }
    }

    private void hideLoading() {
        ui.removeCallbacks(showLoading);
        if (loadingShown) {
            loadingShown = false;
            hideStatus();
        }
    }

    /** Controleert een paar seconden na de start of er echt beeld is; zo niet: opnieuw zonder hardware-decoder. */
    private void checkVideo() {
        if (current() == null || paused || isPickerOpen()) return;
        if (voutCount > 0) return;
        videoChecks++;
        if (player.getPlaybackState() != Player.STATE_READY) {
            // nog aan het laden (grote of trage schijf): even geduld, max ~40 sec
            if (videoChecks < 10) {
                ui.postDelayed(videoCheck, 4000);
            } else {
                showStatus(t("no_signal_next"));
                ui.postDelayed(playNext, 1500);
            }
            return;
        }
        // Speelt hij wel? Dan niets doen: nooit automatisch naar de (trage) software-decoder,
        // want dan loopt het beeld op een TV achter op het geluid.
    }

    private void handlePlayerEvent(int type) {
        switch (type) {
            case EV_PLAYING:
                errorsInRow = 0;
                lastBuffering = 100f;
                hideLoading();
                if (paused || isPickerOpen()) player.pause();
                break;
            case EV_END:
                ui.removeCallbacks(playNext);
                ui.post(playNext);
                break;
            case EV_ERROR:
                errorsInRow++;
                if (errorsInRow >= 10) {
                    showStatus(t("cant_play"));
                } else {
                    ui.removeCallbacks(playNext);
                    ui.postDelayed(playNext, 400);
                }
                break;
            default:
                break;
        }
    }

    // ---------- Layout ----------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        videoLayout = new PlayerView(this);
        videoLayout.setUseController(false);
        videoLayout.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        videoLayout.setShutterBackgroundColor(Color.BLACK);
        videoLayout.setBackgroundColor(Color.BLACK);
        videoLayout.setFocusable(false);
        videoLayout.setPlayer(player);
        root.addView(videoLayout, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        info.setShadowLayer(8f, 0f, 2f, Color.BLACK);
        info.setBackgroundColor(0x99000000);
        info.setPadding(dp(24), dp(14), dp(24), dp(14));
        info.setAlpha(0f);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        ilp.setMargins(dp(48), 0, dp(48), dp(40));
        root.addView(info, ilp);
        info.setVisibility(View.GONE); // vervangen door de titelbalk hieronder

        lowerThird = new LinearLayout(this);
        lowerThird.setOrientation(LinearLayout.VERTICAL);
        lowerThird.setRotation(-1.5f);
        lowerThird.setVisibility(View.INVISIBLE);
        lowerThird.setClipChildren(false);
        lowerThird.setClipToPadding(false);

        ltArtist = new TextView(this);
        ltArtist.setTypeface(block);
        ltArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        ltArtist.setTextColor(G_SEL_TEXT);
        ltArtist.setAllCaps(true);
        ltArtist.setSingleLine(true);
        ltArtist.setEllipsize(TextUtils.TruncateAt.END);
        ltArtist.setMaxWidth(dp(720));
        ltArtist.setBackground(card(G_YELLOW, G_CYAN, 6));
        ltArtist.setPadding(dp(20), dp(8), dp(28), dp(14));
        lowerThird.addView(ltArtist, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        ltSong = new TextView(this);
        ltSong.setTypeface(block);
        ltSong.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
        ltSong.setTextColor(G_TEXT);
        ltSong.setSingleLine(true);
        ltSong.setEllipsize(TextUtils.TruncateAt.END);
        ltSong.setMaxWidth(dp(680));
        ltSong.setBackground(card(G_CARD, G_SHADOW, 4));
        ltSong.setPadding(dp(18), dp(6), dp(24), dp(11));
        LinearLayout.LayoutParams songLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        songLp.setMargins(dp(28), dp(2), 0, 0);
        lowerThird.addView(ltSong, songLp);

        ltChannel = new TextView(this);
        ltChannel.setTypeface(block);
        ltChannel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ltChannel.setTextColor(G_HINT_TEXT);
        android.graphics.drawable.GradientDrawable chBg = new android.graphics.drawable.GradientDrawable();
        chBg.setColor(G_HINT_BG);
        chBg.setCornerRadius(dp(5));
        ltChannel.setBackground(chBg);
        ltChannel.setPadding(dp(12), dp(4), dp(12), dp(6));
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chLp.setMargins(dp(10), dp(4), 0, 0);
        lowerThird.addView(ltChannel, chLp);

        FrameLayout.LayoutParams ltLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        ltLp.setMargins(dp(64), 0, dp(200), dp(56));
        root.addView(lowerThird, ltLp);

        upNext = new TextView(this);
        upNext.setTypeface(block);
        upNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        upNext.setTextColor(G_TEXT);
        upNext.setSingleLine(true);
        upNext.setEllipsize(TextUtils.TruncateAt.END);
        upNext.setMaxWidth(dp(440));
        upNext.setBackground(card(G_CARD, G_SHADOW, 4));
        upNext.setPadding(dp(16), dp(6), dp(22), dp(11));
        upNext.setRotation(1.5f);
        upNext.setVisibility(View.GONE);
        FrameLayout.LayoutParams unLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        unLp.setMargins(0, 0, dp(48), dp(60));
        root.addView(upNext, unLp);

        factCard = new LinearLayout(this);
        factCard.setOrientation(LinearLayout.VERTICAL);
        factCard.setBackground(card(G_YELLOW, G_SHADOW, 5));
        factCard.setPadding(dp(18), dp(10), dp(24), dp(16));
        factCard.setRotation(2f);
        factCard.setVisibility(View.GONE);
        factHeader = new TextView(this);
        factHeader.setTypeface(marker);
        factHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        factHeader.setTextColor(G_HEAD_ON_SEL);
        factCard.addView(factHeader);
        factBody = new TextView(this);
        factBody.setTypeface(block);
        factBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        factBody.setTextColor(G_SEL_TEXT);
        factBody.setMaxWidth(dp(460));
        factBody.setMaxLines(3);
        factBody.setEllipsize(TextUtils.TruncateAt.END);
        factBody.setLineSpacing(dp(2), 1f);
        factCard.addView(factBody);
        FrameLayout.LayoutParams fcLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        fcLp.setMargins(0, dp(40), dp(56), 0);
        root.addView(factCard, fcLp);

        status = new TextView(this);
        status.setTypeface(block);
        status.setTextColor(G_SEL_TEXT);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        status.setGravity(Gravity.CENTER);
        status.setBackground(card(G_YELLOW, G_SHADOW, 6));
        status.setPadding(dp(48), dp(28), dp(54), dp(34));
        status.setRotation(-1.5f);
        status.setVisibility(View.GONE);
        root.addView(status, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        buildPicker(root);
        buildIndexScreen(root);

        sticker = new TextView(this);
        sticker.setTypeface(block);
        sticker.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        sticker.setTextColor(G_SEL_TEXT);
        sticker.setBackground(card(G_YELLOW, G_SHADOW, 4));
        sticker.setPadding(dp(18), dp(8), dp(22), dp(12));
        sticker.setRotation(2f);
        sticker.setVisibility(View.GONE);
        FrameLayout.LayoutParams slp2 = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        slp2.setMargins(0, dp(130), dp(48), 0);
        root.addView(sticker, slp2);
        setContentView(root);
    }

    /** Neon-gloed op tekst (alleen in de neon-skin). color 0 = geen gloed. */
    private void glow(TextView tv, int color) {
        if (skinGlow && color != 0) tv.setShadowLayer(dp(7), 0, 0, color);
        else tv.setShadowLayer(0, 0, 0, 0);
    }

    /** Kleuren, lettertypes en achtergrond van de gekozen skin. */
    private void applySkin() {
        if (skin == 1) { // 80s neon synthwave
            G_PAPER = 0xFF1A0933;
            G_INK = 0xFF14062B;
            G_YELLOW = 0xFFFF2E97;      // neonroze
            G_CYAN = 0xFF00F0FF;        // neoncyaan
            G_RED = 0xFFFFB347;         // zonsondergang-oranje
            G_CARD = 0xCC1B0B3A;        // doorschijnend paars
            G_TEXT = 0xFFEDE7FF;
            G_SEL_TEXT = 0xFF14062B;
            G_HEAD_ON_SEL = 0xFF14062B;
            G_BGTEXT = 0xFF00F0FF;
            G_HINT_BG = 0xE0100520;
            G_HINT_TEXT = 0xFF00F0FF;
            G_STROKE = 0xFFFF2E97;
            G_SHADOW = 0xFF5A1E8C;
            skinGlow = true;
            skinBg = R.drawable.bg_synthwave;
            try {
                marker = Typeface.createFromAsset(getAssets(), "fonts/mr_dafoe.ttf");
            } catch (Exception ignored) {
            }
            try {
                block = Typeface.createFromAsset(getAssets(), "fonts/orbitron_black.ttf");
            } catch (Exception ignored) {
            }
        }
    }

    private void nextSkin() {
        skin = (skin + 1) % SKIN_NAMES.length;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt(PREF_SKIN, skin)
                .putBoolean("reopen_settings", true)
                .apply();
        recreate(); // alles opnieuw opbouwen in de nieuwe stijl
    }

    /** Kaartje met dikke zwarte rand en verschoven "schaduw" in 90s-stijl. */
    private android.graphics.drawable.Drawable card(int fill, int shadow, int shadowDp) {
        android.graphics.drawable.GradientDrawable sh = new android.graphics.drawable.GradientDrawable();
        sh.setColor(shadow);
        sh.setCornerRadius(dp(6));
        android.graphics.drawable.GradientDrawable main = new android.graphics.drawable.GradientDrawable();
        main.setColor(fill);
        main.setCornerRadius(dp(6));
        main.setStroke(dp(3), G_STROKE);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{sh, main});
        int o = dp(shadowDp);
        ld.setLayerInset(0, o, o, 0, 0);
        ld.setLayerInset(1, 0, 0, o, o);
        return ld;
    }

    private TextView gText(Typeface tf, float sp, int color) {
        TextView tv = new TextView(this);
        tv.setTypeface(tf);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        return tv;
    }

    private void buildPicker(FrameLayout root) {
        picker = new LinearLayout(this);
        picker.setOrientation(LinearLayout.VERTICAL);
        picker.setBackgroundResource(skinBg);
        picker.setPadding(dp(64), dp(28), dp(96), dp(24));
        picker.setVisibility(View.GONE);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        header.addView(logo, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(104)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(24), 0, dp(16), 0);
        pickerSub = gText(marker, 30, G_RED);
        pickerSub.setText(t("subtitle"));
        glow(pickerSub, G_RED);
        pickerSub.setRotation(-2f);
        titles.addView(pickerSub);
        pickerTitle = gText(block, 18, G_BGTEXT);
        pickerTitle.setSingleLine(true);
        pickerTitle.setEllipsize(TextUtils.TruncateAt.START);
        pickerTitle.setPadding(dp(4), dp(6), 0, 0);
        titles.addView(pickerTitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        pickerClock = gText(block, 28, G_YELLOW);
        pickerClock.setText("--:--");
        android.graphics.drawable.GradientDrawable clockBg = new android.graphics.drawable.GradientDrawable();
        clockBg.setColor(G_HINT_BG);
        clockBg.setCornerRadius(dp(8));
        pickerClock.setBackground(clockBg);
        pickerClock.setPadding(dp(16), dp(6), dp(16), dp(8));
        pickerClock.setRotation(3f);
        glow(pickerClock, G_YELLOW);

        // Instellingenknop rechtsboven (naast de klok)
        settingsBtn = new TextView(this);
        settingsBtn.setText("\u2699");
        settingsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        settingsBtn.setGravity(Gravity.CENTER);
        settingsBtn.setFocusable(true);
        settingsBtn.setClickable(true);
        settingsBtn.setPadding(dp(14), dp(2), dp(18), dp(8));
        styleSettingsBtn(false);
        settingsBtn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                styleSettingsBtn(hasFocus);
                if (hasFocus) {
                    pickerSelected = -1; // geen geel kaartje in de lijst zolang de knop gekozen is
                    pickerAdapter.notifyDataSetChanged();
                }
            }
        });
        settingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettings();
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbLp.setMargins(0, 0, dp(18), 0);
        header.addView(settingsBtn, sbLp);
        header.addView(pickerClock);
        picker.addView(header);

        pickerList = new ListView(this);
        pickerList.setDivider(null);
        pickerList.setDividerHeight(0);
        pickerList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        pickerList.setItemsCanFocus(false);
        pickerList.setFocusable(true);
        pickerList.setPadding(0, dp(14), 0, dp(10));
        pickerList.setClipToPadding(false);
        pickerAdapter = new ArrayAdapter<Entry>(this, 0, new ArrayList<Entry>()) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                FrameLayout wrap;
                TextView tv;
                if (convertView instanceof FrameLayout) {
                    wrap = (FrameLayout) convertView;
                    tv = (TextView) wrap.getChildAt(0);
                } else {
                    wrap = new FrameLayout(getContext());
                    wrap.setPadding(dp(6), dp(4), dp(12), dp(4));
                    wrap.setClipChildren(false);
                    tv = new TextView(getContext());
                    tv.setTypeface(block);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                    wrap.addView(tv, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
                }
                Entry e = getItem(position);
                tv.setText(e == null ? "" : e.label);
                boolean sel = position == pickerSelected;
                boolean action = e != null && (e.type == E_PLAY_HERE || e.type == E_LAST);
                boolean channel = e != null && e.type == E_GENRE;
                int fill = sel ? G_YELLOW : G_CARD;
                int shadow = sel ? G_CYAN : G_SHADOW;
                tv.setBackground(card(fill, shadow, sel ? 7 : 3));
                tv.setPadding(dp(18), dp(9), dp(24), dp(13));
                int tc = sel ? G_SEL_TEXT : action ? G_RED : channel ? G_CYAN : G_TEXT; tv.setTextColor(tc); glow(tv, sel ? 0 : tc);
                tv.setRotation(sel ? -0.6f : 0f);
                return wrap;
            }
        };
        pickerList.setAdapter(pickerAdapter);
        pickerList.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus && pickerSelected < 0) {
                    int pos = pickerList.getSelectedItemPosition();
                    pickerSelected = pos < 0 ? 0 : pos;
                    pickerAdapter.notifyDataSetChanged();
                }
            }
        });
        pickerList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (pickerSelected != position) {
                    pickerSelected = position;
                    pickerAdapter.notifyDataSetChanged();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        pickerList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                onPickerItem(pickerAdapter.getItem(position));
            }
        });
        picker.addView(pickerList, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        pickerHint = gText(block, 13, G_HINT_TEXT);
        android.graphics.drawable.GradientDrawable hintBg = new android.graphics.drawable.GradientDrawable();
        hintBg.setColor(G_HINT_BG);
        hintBg.setCornerRadius(dp(6));
        pickerHint.setBackground(hintBg);
        pickerHint.setPadding(dp(16), dp(8), dp(16), dp(10));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(dp(6), dp(6), 0, 0);
        picker.addView(pickerHint, hlp);

        root.addView(picker, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void buildIndexScreen(FrameLayout root) {
        indexScreen = new LinearLayout(this);
        indexScreen.setOrientation(LinearLayout.VERTICAL);
        indexScreen.setGravity(Gravity.CENTER);
        indexScreen.setBackgroundResource(skinBg);
        indexScreen.setPadding(dp(64), dp(32), dp(64), dp(32));
        indexScreen.setFocusable(true);
        indexScreen.setVisibility(View.GONE);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        indexScreen.addView(logo, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(130)));

        idxTitle = centered(gText(marker, 32, G_RED));
        idxTitle.setRotation(-2f);
        glow(idxTitle, G_RED);
        idxTitle.setPadding(0, dp(16), 0, dp(8));
        indexScreen.addView(idxTitle);

        idxCount = centered(gText(block, 44, G_BGTEXT));
        indexScreen.addView(idxCount);

        idxBar = centered(gText(Typeface.MONOSPACE, 26, G_CYAN));
        idxBar.setPadding(0, dp(8), 0, dp(8));
        indexScreen.addView(idxBar);

        idxFolder = centered(gText(block, 16, G_BGTEXT));
        idxFolder.setSingleLine(true);
        idxFolder.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        indexScreen.addView(idxFolder);

        idxNote = centered(gText(Typeface.DEFAULT, 16, G_BGTEXT));
        idxNote.setPadding(0, dp(22), 0, dp(10));
        indexScreen.addView(idxNote);

        idxHint = centered(gText(block, 14, G_HINT_TEXT));
        android.graphics.drawable.GradientDrawable hintBg = new android.graphics.drawable.GradientDrawable();
        hintBg.setColor(G_HINT_BG);
        hintBg.setCornerRadius(dp(6));
        idxHint.setBackground(hintBg);
        idxHint.setPadding(dp(16), dp(8), dp(16), dp(10));
        indexScreen.addView(idxHint);

        root.addView(indexScreen, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private TextView centered(TextView tv) {
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private TextView settingsBtn;
    private boolean settingsMode = false;

    private void styleSettingsBtn(boolean focused) {
        settingsBtn.setBackground(card(focused ? G_YELLOW : G_CARD, focused ? G_CYAN : G_SHADOW, focused ? 6 : 3));
        settingsBtn.setTextColor(focused ? G_SEL_TEXT : G_TEXT);
        settingsBtn.setRotation(focused ? -4f : 0f);
    }

    /** Instellingen: taal en skin (en later meer). Gebruikt dezelfde lijst als het menu. */
    private void openSettings() {
        settingsMode = true;
        pickerDir = null;
        pickerSub.setText(t("settings"));
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(E_LANG, t("language"), null));
        entries.add(new Entry(E_SKIN, t("skin", SKIN_NAMES[skin]), null));
        entries.add(new Entry(E_SET_BACK, t("back"), null));
        pickerHint.setText(t("settings_hint"));
        pickerSelected = Math.max(0, Math.min(pickerSelected, entries.size() - 1));
        pickerAdapter.clear();
        pickerAdapter.addAll(entries);
        pickerAdapter.notifyDataSetChanged();
        pickerList.requestFocus();
        pickerList.setSelection(pickerSelected);
    }

    private void closeSettings() {
        settingsMode = false;
        pickerSub.setText(t("subtitle"));
        openPicker(null, pickerFromPlayback);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
    }

    private void hideStatus() {
        status.setVisibility(View.GONE);
    }

    // ---------- Titel tijdens afspelen ----------

    // ---------- "Wist je dat?" — één weetje per clip, live van Wikidata/Wikipedia ----------
    // Niets wordt opgeslagen: alleen een kleine lijst in het geheugen zolang de app draait.

    private LinearLayout factCard;
    private TextView factHeader, factBody;
    private boolean factShown = false;
    private final java.util.concurrent.ExecutorService factExec = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Map<String, String> factMem = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> e) {
                    return size() > 150;
                }
            });
    private final Set<String> factBusy = java.util.Collections.synchronizedSet(new HashSet<String>());

    private final Runnable hideFact = new Runnable() {
        @Override
        public void run() {
            factCard.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(300)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            factCard.setVisibility(View.GONE);
                        }
                    }).start();
        }
    };

    private String factKey(Clip c) {
        return lang + "|" + c.artist.toLowerCase(Locale.ROOT) + "|" + (c.song == null ? "" : c.song.toLowerCase(Locale.ROOT));
    }

    /** Weetje op de achtergrond ophalen (als het nog niet in het geheugen staat). */
    private void requestFact(final Clip c) {
        if (c == null) return;
        final String key = factKey(c);
        if (factMem.containsKey(key) || factBusy.contains(key)) return;
        factBusy.add(key);
        final int l = lang;
        factExec.execute(new Runnable() {
            @Override
            public void run() {
                String fact = "";
                try {
                    fact = buildFact(c.artist, c.song, l);
                } catch (Throwable ignored) {
                }
                factMem.put(key, fact == null ? "" : fact);
                factBusy.remove(key);
            }
        });
    }

    private void showFact(String text) {
        ui.removeCallbacks(hideFact);
        factHeader.setText(t("f_header"));
        factBody.setText(text);
        factCard.animate().cancel();
        factCard.setAlpha(0f);
        factCard.setScaleX(0.6f);
        factCard.setScaleY(0.6f);
        factCard.setVisibility(View.VISIBLE);
        factCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(350)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
        ui.postDelayed(hideFact, 9000);
    }

    // --- Wikidata / Wikipedia ---

    private static final String[] LANGS = {"nl", "en", "es"};

    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "PDLC/1.0 (Android TV music video player; personal use)");
        c.setRequestProperty("Accept", "application/json");
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        try {
            if (c.getResponseCode() != 200) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return new JSONObject(sb.toString());
        } finally {
            c.disconnect();
        }
    }

    private static String enc(String v) throws Exception {
        return URLEncoder.encode(v, "UTF-8");
    }

    private static String norm(String v) {
        String n = v.toLowerCase(Locale.ROOT).replaceAll("^the\\s+", "");
        return n.replaceAll("[^\\p{L}\\p{Nd}]", "");
    }

    /** Zoekt een Wikidata-item; accept bepaalt welke beschrijving past. */
    private static String searchEntity(String query, String mustContain, String[] anyOf) throws Exception {
        JSONObject o = getJson("https://www.wikidata.org/w/api.php?action=wbsearchentities&format=json&type=item&limit=10&language=en&search=" + enc(query));
        if (o == null) return null;
        JSONArray res = o.optJSONArray("search");
        if (res == null) return null;
        for (int i = 0; i < res.length(); i++) {
            JSONObject r = res.getJSONObject(i);
            String d = r.optString("description", "").toLowerCase(Locale.ROOT);
            if (mustContain != null && !norm(d).contains(mustContain)) continue;
            if (anyOf != null) {
                boolean ok = false;
                for (String k : anyOf) if (d.contains(k)) { ok = true; break; }
                if (!ok) continue;
            }
            return r.optString("id", null);
        }
        return null;
    }

    private static JSONObject entity(String id) throws Exception {
        JSONObject o = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=claims|sitelinks&ids=" + id);
        if (o == null) return null;
        JSONObject ents = o.optJSONObject("entities");
        return ents == null ? null : ents.optJSONObject(id);
    }

    private static JSONArray claims(JSONObject ent, String prop) {
        JSONObject cl = ent.optJSONObject("claims");
        return cl == null ? null : cl.optJSONArray(prop);
    }

    private static String claimYear(JSONObject ent, String prop) {
        JSONArray a = claims(ent, prop);
        if (a == null || a.length() == 0) return null;
        try {
            String time = a.getJSONObject(0).getJSONObject("mainsnak").getJSONObject("datavalue")
                    .getJSONObject("value").getString("time");
            return time.substring(1, 5);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> claimIds(JSONObject ent, String prop, int max) {
        List<String> ids = new ArrayList<>();
        JSONArray a = claims(ent, prop);
        if (a == null) return ids;
        for (int i = 0; i < a.length() && ids.size() < max; i++) {
            try {
                ids.add(a.getJSONObject(i).getJSONObject("mainsnak").getJSONObject("datavalue")
                        .getJSONObject("value").getString("id"));
            } catch (Exception ignored) {
            }
        }
        return ids;
    }

    /** Namen van Wikidata-items in de gekozen taal (met Engels als reserve). */
    private static Map<String, String> labels(List<String> ids, String lang) throws Exception {
        Map<String, String> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (sb.length() > 0) sb.append('|');
            sb.append(id);
        }
        JSONObject o = getJson("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=labels&languages="
                + lang + "|en&ids=" + sb);
        if (o == null) return out;
        JSONObject ents = o.optJSONObject("entities");
        if (ents == null) return out;
        for (String id : ids) {
            JSONObject e = ents.optJSONObject(id);
            if (e == null) continue;
            JSONObject lb = e.optJSONObject("labels");
            if (lb == null) continue;
            JSONObject v = lb.optJSONObject(lang);
            if (v == null) v = lb.optJSONObject("en");
            if (v != null) out.put(id, v.optString("value"));
        }
        return out;
    }

    /** Eerste zin van het Wikipedia-artikel, alleen als die kort is. */
    private static String wikiSentence(JSONObject ent, String lang) {
        try {
            JSONObject sl = ent.optJSONObject("sitelinks");
            if (sl == null) return null;
            JSONObject link = sl.optJSONObject(lang + "wiki");
            String l = lang;
            if (link == null) {
                link = sl.optJSONObject("enwiki");
                l = "en";
            }
            if (link == null) return null;
            String title = link.getString("title").replace(' ', '_');
            JSONObject sum = getJson("https://" + l + ".wikipedia.org/api/rest_v1/page/summary/" + enc(title).replace("+", "%20"));
            if (sum == null) return null;
            String ex = sum.optString("extract", "");
            int dot = ex.indexOf(". ");
            String first = dot > 0 ? ex.substring(0, dot + 1) : ex;
            first = first.replaceAll("\\s*\\([^)]*\\)", "").trim(); // haakjes met uitspraak/data weg
            return first.length() > 20 && first.length() <= 150 ? first : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String fmt(int l, String key, Object... args) {
        String[] v = TEXT.get(key);
        return String.format(Locale.ROOT, v == null ? key : v[l], args);
    }

    /** Stelt één kort weetje samen (max. 2 regels). Leeg als er niets bruikbaars is. */
    private String buildFact(String artist, String song, int l) throws Exception {
        String wl = LANGS[l];
        String artistNorm = norm(artist);
        List<String> lines = new ArrayList<>();
        JSONObject songEnt = null;

        // 1. Het nummer zelf
        if (song != null && artistNorm.length() > 1) {
            String id = searchEntity(song, artistNorm, null);
            if (id == null) id = searchEntity(song + " " + artist, artistNorm, null);
            if (id != null) songEnt = entity(id);
        }
        if (songEnt != null) {
            String year = claimYear(songEnt, "P577");
            List<String> album = claimIds(songEnt, "P361", 1);
            List<String> writers = claimIds(songEnt, "P86", 2);
            if (writers.isEmpty()) writers = claimIds(songEnt, "P676", 2);
            List<String> all = new ArrayList<>(album);
            all.addAll(writers);
            Map<String, String> names = labels(all, wl);
            String albumName = album.isEmpty() ? null : names.get(album.get(0));
            if (albumName != null && norm(albumName).equals(norm(song))) albumName = null; // album = single zelf
            if (year != null && albumName != null) lines.add(fmt(l, "f_released_album", year, albumName));
            else if (year != null) lines.add(fmt(l, "f_released", year));
            else if (albumName != null) lines.add(fmt(l, "f_album", albumName));
            List<String> wn = new ArrayList<>();
            for (String w : writers) if (names.get(w) != null) wn.add(names.get(w));
            if (!wn.isEmpty()) lines.add(fmt(l, "f_written", TextUtils.join(" & ", wn)));
        }

        // 2. Anders: de artiest
        JSONObject artEnt = null;
        if (lines.isEmpty()) {
            String id = searchEntity(artist, null, new String[]{"band", "group", "singer", "musician", "rapper",
                    "duo", "trio", "dj", "songwriter", "vocalist", "artist", "composer", "producer"});
            if (id != null) artEnt = entity(id);
            if (artEnt != null) {
                boolean person = claims(artEnt, "P569") != null;
                String year = person ? claimYear(artEnt, "P569") : claimYear(artEnt, "P571");
                if (year == null) year = claimYear(artEnt, "P2031");
                List<String> country = claimIds(artEnt, person ? "P27" : "P495", 1);
                if (country.isEmpty() && !person) country = claimIds(artEnt, "P17", 1);
                String countryName = country.isEmpty() ? null : labels(country, wl).get(country.get(0));
                if (person && year != null) {
                    lines.add(fmt(l, "f_born", artist, year));
                    if (countryName != null) lines.add(fmt(l, "f_country", countryName));
                } else if (countryName != null && year != null) {
                    lines.add(fmt(l, "f_from_since", artist, countryName, year));
                } else if (countryName != null) {
                    lines.add(fmt(l, "f_from", artist, countryName));
                } else if (year != null) {
                    lines.add(fmt(l, "f_since", artist, year));
                }
            }
        }

        // 3. Anders: één kort zinnetje van Wikipedia
        if (lines.isEmpty()) {
            JSONObject src = songEnt != null ? songEnt : artEnt;
            if (src != null) {
                String w = wikiSentence(src, wl);
                if (w != null) lines.add(w);
            }
        }

        if (lines.isEmpty()) return "";
        if (lines.size() > 2) lines = lines.subList(0, 2);
        return TextUtils.join("\n", lines);
    }

    // ---------- Titelbalk in muziekzender-stijl (lower third) ----------

    private LinearLayout lowerThird;
    private TextView ltArtist, ltSong, ltChannel, upNext;
    private boolean ltIn = false, introShown = false, outroShown = false;

    private final Runnable hideLowerThird = new Runnable() {
        @Override
        public void run() {
            if (!paused) slideOutLowerThird();
        }
    };

    private String channelName() {
        if (playingGenre != null) return playingGenre.toUpperCase(Locale.ROOT);
        if (playingFolder != null) return new File(playingFolder).getName().toUpperCase(Locale.ROOT);
        return "";
    }

    /** Balk laten inschuiven; ms = hoe lang hij blijft staan (0 = blijven tot verder). */
    private void showLowerThird(long ms) {
        Clip c = current();
        if (c == null || isPickerOpen()) return;
        ui.removeCallbacks(hideLowerThird);
        ltArtist.setText(c.artist);
        if (c.song != null) {
            ltSong.setText("\u201C" + c.song + "\u201D");
            ltSong.setVisibility(View.VISIBLE);
        } else {
            ltSong.setVisibility(View.GONE);
        }
        ltChannel.setText((paused ? "\u258C\u258C " + t("paused").toUpperCase(Locale.ROOT) + "  ·  " : "♫ ")
                + channelName());
        if (!ltIn) {
            ltIn = true;
            lowerThird.animate().cancel();
            lowerThird.setAlpha(0f);
            lowerThird.setVisibility(View.VISIBLE);
            lowerThird.post(new Runnable() {
                @Override
                public void run() {
                    lowerThird.setTranslationX(-(lowerThird.getWidth() + dp(140)));
                    lowerThird.setAlpha(1f);
                    lowerThird.animate().translationX(0f).setDuration(450).start();
                }
            });
        }
        if (ms > 0) ui.postDelayed(hideLowerThird, ms);
    }

    private void slideOutLowerThird() {
        if (!ltIn) return;
        ltIn = false;
        lowerThird.animate().cancel();
        lowerThird.animate().translationX(-(lowerThird.getWidth() + dp(140))).setDuration(400)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (!ltIn) lowerThird.setVisibility(View.INVISIBLE);
                    }
                }).start();
    }

    /** Alles van de vorige clip weghalen (nieuwe clip, menu open). */
    private void resetGraphics() {
        ui.removeCallbacks(hideLowerThird);
        lowerThird.animate().cancel();
        lowerThird.setVisibility(View.INVISIBLE);
        ltIn = false;
        upNext.setVisibility(View.GONE);
        introShown = false;
        outroShown = false;
        countedThisClip = false;
        ui.removeCallbacks(hideFact);
        factCard.animate().cancel();
        factCard.setVisibility(View.GONE);
        factShown = false;
    }

    /** Titel tonen op verzoek (knop, pauze, terug uit het menu). */
    private void showCurrentInfo() {
        showLowerThird(paused ? 0 : 6000);
    }

    private void hideInfoNow() {
        resetGraphics();
    }

    /** Elke halve seconde: titelbalk bij begin en einde, en "NEXT" in de laatste 15 seconden. */
    private void tickLowerThird() {
        if (current() == null || isPickerOpen() || paused) return;
        if (player.getPlaybackState() != Player.STATE_READY) return;
        long t = player.getCurrentPosition();
        long len = player.getDuration();
        if (!countedThisClip && t >= 20000) {
            countedThisClip = true;
            countPlay(current());
        }
        if (!introShown && t >= 1500) {
            introShown = true;
            showLowerThird(7000);
        }
        // Weetje: één keer, halverwege (als het op tijd binnen is: tot 70% van de clip)
        if (!factShown && len > 30000 && t >= len / 2 && t < len * 7 / 10 && !ltIn) {
            String f = factMem.get(factKey(current()));
            if (f != null) {
                factShown = true;
                if (!f.isEmpty()) showFact(f);
            }
        }
        if (len > 0) {
            long left = len - t;
            if (!outroShown && len > 45000 && left <= 14000) {
                outroShown = true;
                showLowerThird(7000);
            }
            if (len > 25000 && left <= 15000 && left > 400) {
                if (upNext.getVisibility() != View.VISIBLE) {
                    Clip n = peekNext();
                    if (n != null) {
                        upNext.setText(t("next") + " \u25B6  " + n.oneLine());
                        upNext.setAlpha(0f);
                        upNext.setVisibility(View.VISIBLE);
                        upNext.animate().alpha(1f).setDuration(400).start();
                    }
                }
            } else if (upNext.getVisibility() == View.VISIBLE) {
                upNext.setVisibility(View.GONE);
            }
        }
    }

    private int hintTicks = 0;

    private void onTick() {
        if (preloadRunning && isPickerOpen() && pickerDir == null && ++hintTicks >= 2) {
            hintTicks = 0;
            pickerHint.setText(rootHint(pickerAdapter.isEmpty()));
        }
        if (++refreshTickCount >= 120) { // ~1 minuut
            refreshTickCount = 0;
            if (current() != null && System.currentTimeMillis() - lastRefresh > REFRESH_EVERY_MS) {
                refreshInBackground();
            }
        }
        if (isIndexScreenOpen()) {
            updateIndexScreen();
            return;
        }
        tickLowerThird();
        // klok van de TV op het startscherm, met knipperende dubbele punt zoals een videorecorder
        if (isPickerOpen()) {
            clockBlink = !clockBlink;
            java.util.Calendar now = java.util.Calendar.getInstance();
            String sep = clockBlink ? ":" : " ";
            pickerClock.setText(String.format(Locale.ROOT, "%02d%s%02d",
                    now.get(java.util.Calendar.HOUR_OF_DAY), sep, now.get(java.util.Calendar.MINUTE)));
        }
    }

    // ---------- Folder picker ----------

    private boolean isPickerOpen() {
        return picker.getVisibility() == View.VISIBLE;
    }

    private final Map<String, String> volumeNames = new HashMap<>();

    /** Interne opslag + alle USB-sticks/externe schijven, via meerdere methodes (TV's verschillen). */
    private List<File> storageRoots() {
        Map<String, File> roots = new java.util.LinkedHashMap<>();
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null && primary.isDirectory()) roots.put(primary.getAbsolutePath(), primary);

        // 1. Android 11+: officiële lijst van aangekoppelde schijven
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.os.storage.StorageManager sm = getSystemService(android.os.storage.StorageManager.class);
                for (android.os.storage.StorageVolume v : sm.getStorageVolumes()) {
                    File d = v.getDirectory();
                    if (d == null || !d.isDirectory()) continue;
                    roots.put(d.getAbsolutePath(), d);
                    if (!v.isPrimary()) {
                        String desc = v.getDescription(this);
                        if (desc != null) volumeNames.put(d.getAbsolutePath(), desc);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // 2. Via de app-mappen die Android op elke schijf aanmaakt
        try {
            File[] dirs = getExternalFilesDirs(null);
            if (dirs != null) {
                for (File d : dirs) {
                    if (d == null) continue;
                    String path = d.getAbsolutePath();
                    int k = path.indexOf("/Android/data/");
                    if (k > 0) {
                        File root = new File(path.substring(0, k));
                        if (root.isDirectory()) roots.put(root.getAbsolutePath(), root);
                    }
                }
            }
        } catch (Exception ignored) {
        }

        // 3. Ouderwets: mappen onder /storage, /mnt/usb en /mnt/media_rw
        for (String base : new String[]{"/storage", "/mnt/usb", "/mnt/media_rw"}) {
            File[] volumes = new File(base).listFiles();
            if (volumes == null) continue;
            Arrays.sort(volumes);
            for (File v : volumes) {
                String n = v.getName();
                if (n.equals("emulated") || n.equals("self")) continue;
                if (v.isDirectory() && v.canRead() && v.list() != null) {
                    roots.put(v.getAbsolutePath(), v);
                }
            }
        }
        return new ArrayList<>(roots.values());
    }

    private String volumeLabel(File f) {
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null && primary.getAbsolutePath().equals(f.getAbsolutePath())) {
            return t("internal");
        }
        String desc = volumeNames.get(f.getAbsolutePath());
        if (desc != null && !desc.trim().isEmpty()) {
            return "USB: " + desc.trim().toUpperCase(Locale.ROOT) + " (" + f.getName() + ")";
        }
        return "USB / SD (" + f.getName() + ")";
    }

    private String prettyPath(File dir) {
        if (dir == null) return t("choose_source");
        String path = dir.getAbsolutePath();
        for (File root : storageRoots()) {
            String rp = root.getAbsolutePath();
            if (path.equals(rp)) return volumeLabel(root);
            if (path.startsWith(rp + "/")) return volumeLabel(root) + path.substring(rp.length());
        }
        return path;
    }

    private void openPicker(File dir, boolean fromPlayback) {
        if (!isPickerOpen()) {
            pickerFromPlayback = fromPlayback;
            if (fromPlayback && current() != null) player.pause();
            hideInfoNow();
        }
        hideStatus();
        if (settingsMode) {
            settingsMode = false;
            pickerSub.setText(t("subtitle"));
        }
        pickerDir = dir;
        List<Entry> entries = new ArrayList<>();
        int videoCount = 0;

        if (dir == null) {
            entries.addAll(rootEntries());
        } else {
            entries.add(new Entry(E_PLAY_HERE, t("play_here"), dir));
            entries.add(new Entry(E_UP, t("back"), dir));
            File[] files = dir.listFiles();
            if (files != null) {
                List<File> folders = new ArrayList<>();
                for (File f : files) {
                    if (f.getName().startsWith(".")) continue;
                    if (f.isDirectory()) folders.add(f);
                    else if (isVideo(f.getName())) videoCount++;
                }
                Collections.sort(folders, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                for (File f : folders) {
                    int n = countUnder(f.getAbsolutePath());
                    String label = "□ " + f.getName().toUpperCase(Locale.ROOT) + (n >= 0 ? "  (" + n + ")" : "");
                    entries.add(new Entry(E_FOLDER, label, f));
                }
                countFoldersInBackground(dir, folders);
            }
        }

        pickerTitle.setText("PLAY, DANCE, LISTEN, CHILL");
        if (dir == null) {
            pickerHint.setText(rootHint(entries.isEmpty()));
        } else {
            int total = countUnder(dir.getAbsolutePath());
            pickerHint.setText("\u25A1 " + dir.getName().toUpperCase(Locale.ROOT) + "   ·   "
                    + (total >= 0 ? t("folder_hint_total", total) : t("folder_hint", videoCount)));
        }

        pickerSelected = 0;
        pickerAdapter.clear();
        pickerAdapter.addAll(entries);
        pickerAdapter.notifyDataSetChanged();
        picker.setVisibility(View.VISIBLE);
        pickerList.setSelection(0);
        pickerList.requestFocus();
    }

    private void closePicker() {
        picker.setVisibility(View.GONE);
    }

    private List<Entry> rootEntries() {
        List<Entry> entries = new ArrayList<>();
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String last = prefs.getString(PREF_LAST, null);
        if (last != null && new File(last).isDirectory()) {
            File lastDir = new File(last);
            entries.add(new Entry(E_LAST, t("all") + prettyPath(lastDir), lastDir));
            if (last.equals(folderClipsPath)) {
                for (Map.Entry<String, Integer> g : channelCounts()) {
                    entries.add(new Entry(E_GENRE, t("channel") + g.getKey().toUpperCase(Locale.ROOT)
                            + "  (" + g.getValue() + ")", lastDir, g.getKey()));
                }
            }
        }
        for (File root : storageRoots()) {
            entries.add(new Entry(E_VOLUME, "■ " + volumeLabel(root), root));
        }
        return entries;
    }

    private String rootHint(boolean empty) {
        if (empty) return t("no_storage");
        String base = t("root_hint") + (pickerFromPlayback ? t("continue") : t("exit"));
        if (preloadRunning) base = t("checking_n", scanCount) + base;
        else if (refreshing) base = t("checking") + base;
        return base;
    }

    private boolean refreshing = false;
    private TextView sticker;
    private final Runnable hideSticker = new Runnable() {
        @Override
        public void run() {
            sticker.animate().alpha(0f).setDuration(500).start();
        }
    };

    private void setRefreshing(boolean on) {
        if (refreshing == on) return;
        refreshing = on;
        if (isPickerOpen() && pickerDir == null) pickerHint.setText(rootHint(pickerAdapter.isEmpty()));
    }

    /** Klein geel stickertje rechtsboven, verdwijnt na 4 sec. */
    private void showSticker(String text) {
        ui.removeCallbacks(hideSticker);
        sticker.animate().cancel();
        sticker.setText(text);
        sticker.setAlpha(1f);
        sticker.setVisibility(View.VISIBLE);
        ui.postDelayed(hideSticker, 6000);
    }

    /** Het scherm dat nu open is bijwerken (hoofdscherm of een map), met behoud van de selectie. */
    private void refreshPickerCurrent() {
        if (!isPickerOpen() || settingsMode) return;
        if (pickerDir == null) {
            refreshPickerRoot();
            return;
        }
        int sel = pickerSelected;
        openPicker(pickerDir, pickerFromPlayback);
        int max = pickerAdapter.getCount() - 1;
        pickerSelected = Math.max(0, Math.min(sel, max));
        pickerAdapter.notifyDataSetChanged();
        pickerList.setSelection(pickerSelected);
    }

    /** Lijst opnieuw opbouwen zonder de selectie kwijt te raken. */
    private void refreshPickerRoot() {
        if (!isPickerOpen() || pickerDir != null || settingsMode) return;
        List<Entry> entries = rootEntries();
        Entry sel = pickerSelected >= 0 && pickerSelected < pickerAdapter.getCount() ? pickerAdapter.getItem(pickerSelected) : null;
        int newSel = 0;
        if (sel != null) {
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                if (e.type == E_LANG && sel.type == E_LANG) {
                    newSel = i;
                    break;
                }
                if (e.type == sel.type && e.file != null && sel.file != null
                        && e.file.equals(sel.file)
                        && (e.genre == null ? sel.genre == null : e.genre.equals(sel.genre))) {
                    newSel = i;
                    break;
                }
            }
        }
        pickerAdapter.clear();
        pickerAdapter.addAll(entries);
        pickerSelected = newSel;
        pickerAdapter.notifyDataSetChanged();
        pickerList.setSelection(newSel);
        pickerHint.setText(rootHint(entries.isEmpty()));
    }

    /**
     * Aantal clips in deze map inclusief submappen, uit de bekende lijst.
     * -1 als deze map buiten de geïndexeerde map valt (dan weten we het niet zonder te zoeken).
     */
    private int countUnder(String path) {
        if (folderClipsPath != null && (path.equals(folderClipsPath) || path.startsWith(folderClipsPath + "/"))) {
            String prefix = path + "/";
            int n = 0;
            for (Clip c : folderClips) if (c.path.startsWith(prefix)) n++;
            return n;
        }
        Integer known = countCache.get(path);
        return known == null ? -1 : known;
    }

    // Aantallen van mappen buiten de geïndexeerde map, op de achtergrond geteld
    private final java.util.concurrent.ConcurrentHashMap<String, Integer> countCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private int countToken = 0;

    /** Telt op de achtergrond de clips in mappen waarvan we het aantal nog niet weten, en ververst daarna het menu. */
    private void countFoldersInBackground(final File current, final List<File> folders) {
        final List<File> todo = new ArrayList<>();
        if (countUnder(current.getAbsolutePath()) < 0) todo.add(current);
        for (File f : folders) if (countUnder(f.getAbsolutePath()) < 0) todo.add(f);
        if (todo.isEmpty()) return;
        final int token = ++countToken;
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (File f : todo) {
                    if (token != countToken) return;
                    countCache.put(f.getAbsolutePath(), countVideos(f, 0));
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token == countToken && isPickerOpen() && current.equals(pickerDir)) {
                            refreshPickerCurrent();
                        }
                    }
                });
            }
        }).start();
    }

    private int countVideos(File dir, int depth) {
        if (depth > MAX_DEPTH) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int n = 0;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) n += countVideos(f, depth + 1);
            else if (isVideo(name)) n++;
        }
        return n;
    }

    private boolean isRoot(File dir) {
        String p = dir.getAbsolutePath();
        for (File r : storageRoots()) {
            if (r.getAbsolutePath().equals(p)) return true;
        }
        return false;
    }

    private void pickerUp() {
        if (pickerDir == null) return;
        if (isRoot(pickerDir) || pickerDir.getParentFile() == null) {
            openPicker(null, pickerFromPlayback);
        } else {
            openPicker(pickerDir.getParentFile(), pickerFromPlayback);
        }
    }

    private void onPickerItem(Entry e) {
        if (e == null) return;
        switch (e.type) {
            case E_LAST:
            case E_PLAY_HERE:
                startFolder(e.file);
                break;
            case E_UP:
                pickerUp();
                break;
            case E_FOLDER:
            case E_VOLUME:
                openPicker(e.file, pickerFromPlayback);
                break;
            case E_GENRE:
                startGenre(e.genre);
                break;
            case E_LANG:
                nextLanguage();
                break;
            case E_SKIN:
                nextSkin();
                break;
            case E_SET_BACK:
                closeSettings();
                break;

            default:
                break;
        }
    }

    private void startFolder(File dir) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(PREF_LAST, dir.getAbsolutePath()).apply();
        closePicker();
        player.stop();
        playingFolder = dir.getAbsolutePath();
        playingGenre = null;
        if (preloadRunning && dir.getAbsolutePath().equals(preloadPath)) {
            startAfterPreload = true;
            liveStarted = false;
            showIndexScreen(false);
            return;
        }
        scan(dir, true);
    }

    // ---------- Lijst van clips onthouden (snelstart) ----------

    private File cacheFile(File dir) {
        return new File(getFilesDir(), "scan_" + Integer.toHexString(dir.getAbsolutePath().hashCode()) + ".txt");
    }

    private List<Clip> loadClipCache(File dir) {
        List<Clip> list = new ArrayList<>();
        File f = cacheFile(dir);
        if (!f.exists()) return list;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                list.add(new Clip(line, new File(line).getName()));
            }
        } catch (IOException ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (IOException ignored) { }
        }
        return list;
    }

    /** Aantal clips dat niet in de opgeslagen lijst van de vorige keer stond (0 als er nog geen lijst was). */
    private int countNewSinceCache(File dir, List<Clip> all) {
        List<Clip> old = loadClipCache(dir);
        if (old.isEmpty()) return 0;
        Set<String> oldPaths = new HashSet<>();
        for (Clip c : old) oldPaths.add(c.path);
        int n = 0;
        for (Clip c : all) if (!oldPaths.contains(c.path)) n++;
        return n;
    }

    private void saveClipCache(File dir, List<Clip> clips) {
        OutputStream out = null;
        try {
            out = new FileOutputStream(cacheFile(dir));
            StringBuilder sb = new StringBuilder();
            for (Clip c : clips) sb.append(c.path).append('\n');
            out.write(sb.toString().getBytes("UTF-8"));
        } catch (IOException ignored) {
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) { }
        }
    }

    /** Nieuwe zoekresultaten verwerken zonder het afspelen te onderbreken. */
    private void mergeLibrary(List<Clip> found) {
        Set<String> foundPaths = new HashSet<>();
        for (Clip c : found) foundPaths.add(c.path);
        Set<String> have = new HashSet<>();
        for (int i = library.size() - 1; i >= 0; i--) {
            if (!foundPaths.contains(library.get(i).path)) library.remove(i);
            else have.add(library.get(i).path);
        }
        for (int i = queue.size() - 1; i >= 0; i--) {
            if (!foundPaths.contains(queue.get(i).path)) queue.remove(i);
        }
        for (Clip c : found) {
            if (have.contains(c.path)) continue;
            library.add(c);
            queue.add(random.nextInt(queue.size() + 1), c); // willekeurig in de wachtrij
        }
    }

    private void startGenre(String genre) {
        List<Clip> list = new ArrayList<>();
        for (Clip c : folderClips) {
            if (genre.equals(channelOf(c))) list.add(c);
        }
        closePicker();
        player.stop();
        playingFolder = folderClipsPath;
        playingGenre = genre;
        onScanned(list);
    }

    private void preloadLastFolder() {
        String last = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST, null);
        if (last == null || last.equals(folderClipsPath)) return;
        File dir = new File(last);
        if (!dir.isDirectory()) return;
        List<Clip> cached = loadClipCache(dir);
        if (!cached.isEmpty()) {
            folderClips = cached;
            folderClipsPath = dir.getAbsolutePath();
            refreshPickerCurrent();
        }
        scan(dir, false);
    }

    // ---------- Permissions ----------

    private String videoPermission() {
        return Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private boolean hasAllFilesAccess() {
        return Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager();
    }

    /** Eenmalig vragen om "Toegang tot alle bestanden", zodat nieuwe clips direct zichtbaar zijn. */
    private void askAllFilesAccessOnce() {
        if (Build.VERSION.SDK_INT < 30 || hasAllFilesAccess()) return;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (prefs.getBoolean("asked_all_files", false)) return;
        prefs.edit().putBoolean("asked_all_files", true).apply();
        try {
            startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName())));
            showSticker(t("allfiles"));
        } catch (Exception e) {
            try {
                startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                showSticker(t("allfiles"));
            } catch (Exception ignored) {
                // Deze TV heeft dat scherm niet: dan werkt het via het wachten op Android
            }
        }
    }

    private boolean hasPermission() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(videoPermission()) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestVideoPermission() {
        if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{videoPermission()}, REQ_PERMISSION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSION) return;
        if (hasPermission()) {
            openPicker(null, false);
            preloadLastFolder();
            askAllFilesAccessOnce();
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            if (sp.getBoolean("reopen_settings", false)) {
                sp.edit().putBoolean("reopen_settings", false).apply();
                openSettings();
            }
        } else {
            showStatus(t("access"));
        }
    }

    // ---------- Scanning ----------

    /** Zoekt alle clips in een map; play=false zoekt stil op de achtergrond (voor de genre-kanalen). */
    private void scan(final File dir, final boolean play) {
        final int token = ++scanToken;
        lastRefresh = System.currentTimeMillis();
        liveStarted = false;
        scanning = false;
        scanCount = 0;
        scanFolder = "";
        final List<Clip> found = Collections.synchronizedList(new ArrayList<Clip>());
        scanList = found;
        if (play) {
            List<Clip> cached = loadClipCache(dir);
            if (!cached.isEmpty()) {
                // Al eerder geïndexeerd: meteen beginnen, nieuwe clips zoeken op de achtergrond
                folderClips = new ArrayList<>(cached);
                folderClipsPath = dir.getAbsolutePath();
                liveStarted = true;
                onScanned(cached);
            } else {
                // Eerste keer: laadscherm tonen
                scanning = true;
                showIndexScreen();
            }
        }
        final boolean fromCache = liveStarted;
        if (fromCache) setRefreshing(true);
        if (!play) {
            preloadRunning = true;
            preloadPath = dir.getAbsolutePath();
        }
        Runnable work = new Runnable() {
            @Override
            public void run() {
                walk(dir, found, 0, token);
                final List<Clip> all;
                synchronized (found) {
                    all = new ArrayList<>(found);
                }
                final int newCount = token == scanToken ? countNewSinceCache(dir, all) : 0;
                if (token == scanToken) saveClipCache(dir, all);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        setRefreshing(false);
                        if (token != scanToken) return;
                        boolean wasPreload = preloadRunning;
                        preloadRunning = false;
                        scanning = false;
                        hideIndexScreen();
                        if (newCount > 0) showSticker(t("new_clips", newCount));
                        folderClips = new ArrayList<>(all);
                        folderClipsPath = dir.getAbsolutePath();
                        boolean startNowAfterPreload = wasPreload && startAfterPreload;
                        startAfterPreload = false;
                        if (play || startNowAfterPreload) {
                            if (liveStarted) {
                                if (playingGenre == null) mergeLibrary(all);
                                if (library.isEmpty()) onScanned(all);
                            } else {
                                onScanned(all);
                            }
                        } else {
                            if (wasPreload && liveStarted && playingGenre == null) mergeLibrary(all);
                            refreshPickerCurrent();
                        }
                    }
                });
            }
        };
        if (fromCache) {
            afterMediaScan(dir.getAbsolutePath(), work);
        } else {
            new Thread(work).start();
        }
    }

    private long lastRefresh = 0;
    private int refreshTickCount = 0;
    private static final long REFRESH_EVERY_MS = 10 * 60 * 1000; // elke 10 minuten tijdens het kijken

    /**
     * Kijkt op de achtergrond of er clips bij zijn gekomen of verwijderd, zonder het afspelen te onderbreken.
     * Vraagt Android eerst om de map opnieuw te registreren, zodat net gekopieerde bestanden zichtbaar zijn.
     */
    private void refreshInBackground() {
        final String path = folderClipsPath != null ? folderClipsPath
                : getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST, null);
        if (path == null || scanning || isIndexScreenOpen()) return;
        final File dir = new File(path);
        if (!dir.isDirectory()) return;
        lastRefresh = System.currentTimeMillis();
        final int token = ++scanToken;
        setRefreshing(true);
        afterMediaScan(path, new Runnable() {
            @Override
            public void run() {
                walkAndMerge(dir, token);
            }
        });
    }

    /**
     * Vraagt Android de map (met submappen) opnieuw te registreren en wacht daarop,
     * zodat net gekopieerde bestanden zichtbaar zijn. Na max. 20 sec gaat hij toch door.
     */
    private void afterMediaScan(String path, final Runnable then) {
        final java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable go = new Runnable() {
            @Override
            public void run() {
                if (done.compareAndSet(false, true)) new Thread(then).start();
            }
        };
        if (hasAllFilesAccess()) {
            go.run(); // met volledige toegang ziet de app alles direct
            return;
        }
        try {
            android.media.MediaScannerConnection.scanFile(this, new String[]{path}, null,
                    new android.media.MediaScannerConnection.OnScanCompletedListener() {
                        @Override
                        public void onScanCompleted(String p, android.net.Uri uri) {
                            go.run();
                        }
                    });
        } catch (Exception e) {
            go.run();
            return;
        }
        ui.postDelayed(go, 20000);
    }

    private void walkAndMerge(final File dir, final int token) {
        {
            {
                final List<Clip> found = Collections.synchronizedList(new ArrayList<Clip>());
                walk(dir, found, 0, token);
                if (token != scanToken) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            setRefreshing(false);
                        }
                    });
                    return;
                }
                final List<Clip> all;
                synchronized (found) {
                    all = new ArrayList<>(found);
                }
                final int newCount = countNewSinceCache(dir, all);
                saveClipCache(dir, all);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        setRefreshing(false);
                        if (token != scanToken) return;
                        folderClips = new ArrayList<>(all);
                        folderClipsPath = dir.getAbsolutePath();
                        if (current() != null && dir.getAbsolutePath().equals(playingFolder)) {
                            if (playingGenre == null) {
                                mergeLibrary(all);
                            } else {
                                List<Clip> inChannel = new ArrayList<>();
                                for (Clip c : all) {
                                    if (playingGenre.equals(channelOf(c))) inChannel.add(c);
                                }
                                mergeLibrary(inChannel);
                            }
                        }
                        if (newCount > 0) {
                            showSticker(t("new_clips", newCount));
                            countCache.clear();
                        }
                        refreshPickerCurrent();
                    }
                });
            }
        }
    }



    /** USB-stick of harde schijf aangesloten/verwijderd: lijsten bijwerken. */
    private final android.content.BroadcastReceiver mediaReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(Context context, android.content.Intent intent) {
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    refreshPickerRoot();
                    refreshInBackground();
                }
            }, 2000);
        }
    };

    /** OK tijdens de eerste indexering: beginnen met wat er al gevonden is. */
    private void startNow() {
        if (liveStarted || scanList == null) return;
        List<Clip> snapshot;
        synchronized (scanList) {
            snapshot = new ArrayList<>(scanList);
        }
        if (snapshot.isEmpty()) return;
        liveStarted = true;
        scanning = false;
        hideIndexScreen();
        onScanned(snapshot);
    }

    private void cancelIndexing() {
        scanToken++;
        scanning = false;
        preloadRunning = false;
        startAfterPreload = false;
        hideIndexScreen();
        openPicker(null, false);
    }

    private boolean isIndexScreenOpen() {
        return indexScreen != null && indexScreen.getVisibility() == View.VISIBLE;
    }

    private void showIndexScreen() {
        showIndexScreen(true);
    }

    private void showIndexScreen(boolean firstTime) {
        hideStatus();
        idxTitle.setText(t(firstTime ? "idx_title" : "idx_title_check"));
        idxNote.setText(t(firstTime ? "idx_note" : "idx_note_check"));
        idxHint.setText(t("idx_hint"));
        idxCount.setText(t("idx_count", scanCount));
        idxFolder.setText("");
        indexScreen.setVisibility(View.VISIBLE);
        indexScreen.requestFocus();
    }

    private void hideIndexScreen() {
        if (indexScreen != null) indexScreen.setVisibility(View.GONE);
    }

    private void updateIndexScreen() {
        idxCount.setText(t("idx_count", scanCount));
        idxFolder.setText(scanFolder);
        // looplicht in videorecorder-stijl
        StringBuilder sb = new StringBuilder();
        int n = 20;
        barPos = (barPos + 1) % n;
        for (int i = 0; i < n; i++) {
            int d = (i - barPos + n) % n;
            sb.append(d < 5 ? '\u2588' : '\u2591');
        }
        idxBar.setText(sb.toString());
    }

    private boolean liveStarted = false;
    private boolean preloadRunning = false;   // stille controle bij het opstarten
    private String preloadPath = null;
    private boolean startAfterPreload = false;

    // Laadscherm voor de eerste indexering
    private LinearLayout indexScreen;
    private TextView idxTitle, idxCount, idxBar, idxFolder, idxNote, idxHint;
    private volatile int scanCount = 0;
    private volatile String scanFolder = "";
    private List<Clip> scanList; // gedeeld met de zoek-thread (gesynchroniseerd)
    private int barPos = 0;

    private void walk(File dir, final List<Clip> out, int depth, final int token) {
        if (depth > MAX_DEPTH || dir == null || token != scanToken) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        scanFolder = dir.getName().toUpperCase(Locale.ROOT);
        // willekeurige volgorde, zodat "nu al beginnen" clips uit verschillende mappen geeft
        List<File> list = new ArrayList<>(Arrays.asList(files));
        Collections.shuffle(list, random);
        for (File f : list) {
            if (token != scanToken) return;
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                walk(f, out, depth + 1, token);
            } else if (isVideo(name)) {
                out.add(new Clip(f.getAbsolutePath(), name));
                scanCount = out.size();
            }
        }
    }

    private static boolean isVideo(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : VIDEO_EXT) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    private void onScanned(List<Clip> found) {
        library.clear();
        library.addAll(found);
        queue.clear();
        history.clear();
        historyPos = -1;
        errorsInRow = 0;

        if (library.isEmpty()) {
            showStatus(t("none_found"));
            return;
        }
        hideStatus();
        paused = false;
        next();
    }

    // ---------- Kanalen = submappen ----------

    /** Eerste submap onder de gekozen map, of null als de clip er direct in staat. */
    private String channelOf(Clip c) {
        if (folderClipsPath == null) return null;
        String base = folderClipsPath + "/";
        if (!c.path.startsWith(base)) return null;
        String rest = c.path.substring(base.length());
        int slash = rest.indexOf('/');
        return slash > 0 ? rest.substring(0, slash) : null;
    }

    /** Submappen met het aantal clips, op alfabet. */
    private List<Map.Entry<String, Integer>> channelCounts() {
        Map<String, Integer> counts = new HashMap<>();
        for (Clip c : folderClips) {
            String ch = channelOf(c);
            if (ch == null) continue;
            Integer n = counts.get(ch);
            counts.put(ch, n == null ? 1 : n + 1);
        }
        List<Map.Entry<String, Integer>> list = new ArrayList<>(counts.entrySet());
        Collections.sort(list, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return a.getKey().compareToIgnoreCase(b.getKey());
            }
        });
        return list;
    }

    // ---------- Playback ----------

    private Clip current() {
        if (historyPos < 0 || historyPos >= history.size()) return null;
        return history.get(historyPos);
    }

    // ---------- Slim shuffelen ----------
    // 1. Minder gespeelde clips komen eerder aan de beurt (gewogen willekeurige volgorde).
    // 2. Nooit twee keer achter elkaar dezelfde artiest.

    private final Map<String, Integer> playCounts = new HashMap<>();
    private File playCountFile;
    private boolean countedThisClip = false;

    private void loadPlayCounts() {
        playCountFile = new File(getFilesDir(), "playcounts.txt");
        if (!playCountFile.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(playCountFile), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.lastIndexOf('\t');
                if (tab <= 0) continue;
                try {
                    playCounts.put(line.substring(0, tab), Integer.parseInt(line.substring(tab + 1)));
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (IOException ignored) { }
        }
    }

    private void savePlayCounts() {
        final StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : playCounts.entrySet()) {
            sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                OutputStream out = null;
                try {
                    out = new FileOutputStream(playCountFile);
                    out.write(sb.toString().getBytes("UTF-8"));
                } catch (IOException ignored) {
                } finally {
                    if (out != null) try { out.close(); } catch (IOException ignored) { }
                }
            }
        }).start();
    }

    private int plays(Clip c) {
        Integer n = playCounts.get(c.path);
        return n == null ? 0 : n;
    }

    /** Telt een clip als "gespeeld" na 20 seconden kijken. */
    private void countPlay(Clip c) {
        playCounts.put(c.path, plays(c) + 1);
        savePlayCounts();
    }

    private static String artistKey(Clip c) {
        return norm(c.artist.split("\\s+(feat\\.?|ft\\.?|featuring|vs\\.?|&|and|x)\\s+")[0]);
    }

    private void fillQueueIfEmpty() {
        if (!queue.isEmpty() || library.isEmpty()) return;
        // Gewogen volgorde: hoe vaker gespeeld, hoe kleiner de kans om vooraan te komen
        final Map<Clip, Double> keys = new HashMap<>();
        for (Clip c : library) {
            double weight = 1.0 / (1 + plays(c));
            double u = random.nextDouble();
            if (u <= 0) u = 1e-9;
            keys.put(c, -Math.log(u) / weight); // kleiner = eerder
        }
        queue.addAll(library);
        Collections.sort(queue, new Comparator<Clip>() {
            @Override
            public int compare(Clip a, Clip b) {
                return Double.compare(keys.get(a), keys.get(b));
            }
        });
        // voorkom dat dezelfde clip twee keer achter elkaar komt
        Clip last = current();
        if (queue.size() > 1 && last != null && queue.get(0) == last) {
            Collections.swap(queue, 0, queue.size() - 1);
        }
    }

    /** Zorgt dat de eerstvolgende clip niet van dezelfde artiest is als de huidige. */
    private void avoidSameArtist() {
        Clip cur = current();
        if (cur == null || queue.size() < 2) return;
        String a = artistKey(cur);
        if (a.isEmpty() || !artistKey(queue.get(0)).equals(a)) return;
        for (int i = 1; i < queue.size(); i++) {
            if (!artistKey(queue.get(i)).equals(a)) {
                Clip c = queue.remove(i);
                queue.add(0, c);
                return;
            }
        }
    }

    private Clip peekNext() {
        if (historyPos < history.size() - 1) return history.get(historyPos + 1);
        fillQueueIfEmpty();
        avoidSameArtist();
        return queue.isEmpty() ? null : queue.get(0);
    }

    private void next() {
        if (library.isEmpty()) return;
        ui.removeCallbacks(playNext);
        ui.removeCallbacks(videoCheck);
        if (historyPos < history.size() - 1) {
            historyPos++;
        } else {
            fillQueueIfEmpty();
            avoidSameArtist();
            history.add(queue.remove(0));
            if (history.size() > MAX_HISTORY) history.remove(0);
            historyPos = history.size() - 1;
        }
        paused = false;
        hwOff = false;
        play(current(), 0);
    }

    private void previous() {
        if (library.isEmpty()) return;
        ui.removeCallbacks(playNext);
        if (historyPos > 0) {
            historyPos--;
            paused = false;
            hwOff = false;
            play(current(), 0);
        } else {
            player.seekTo(0);
            showCurrentInfo();
        }
    }

    private void play(Clip clip, long startAt) {
        if (clip == null) return;
        hideStatus();
        if (!new File(clip.path).canRead()) {
            handlePlayerEvent(EV_ERROR);
            return;
        }
        voutCount = 0;
        videoChecks = 0;
        ui.removeCallbacks(videoCheck);
        ui.postDelayed(videoCheck, 6000);
        pendingSeek = 0;
        player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(new File(clip.path))));
        player.prepare();
        if (startAt > 0) player.seekTo(startAt);
        player.setPlayWhenReady(!paused && !isPickerOpen());
        resetGraphics();
        requestFact(clip);
        requestFact(peekNext());
    }

    private void togglePause() {
        if (current() == null) return;
        if (player.getPlayWhenReady()) {
            player.pause();
            paused = true;
        } else {
            paused = false;
            player.play();
        }
        showCurrentInfo();
    }

    // ---------- Remote control ----------

    @Override
    public void onBackPressed() {
        if (isIndexScreenOpen()) {
            cancelIndexing();
            return;
        }
        if (isPickerOpen() && settingsMode) {
            closeSettings();
            return;
        }
        if (isPickerOpen()) {
            if (pickerDir != null) {
                pickerUp();
            } else if (pickerFromPlayback && current() != null) {
                closePicker();
                if (!paused) player.play();
                showCurrentInfo();
            } else {
                finish();
            }
        } else {
            File start = playingFolder != null ? new File(playingFolder) : null;
            openPicker(start != null && start.isDirectory() ? start : null, current() != null);
            refreshInBackground();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isIndexScreenOpen()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
                startNow();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MENU) {
                cancelIndexing();
                return true;
            }
            return true;
        }
        if (isPickerOpen()) {
            // De lijst regelt omhoog/omlaag/OK zelf; links = map omhoog
            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_SETTINGS) {
                if (settingsMode) closeSettings(); else openSettings();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && pickerDir != null) {
                pickerUp();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                next();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                previous();
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (!hasPermission()) {
                    requestVideoPermission();
                } else if (current() == null) {
                    if (!scanning) openPicker(null, false);
                } else {
                    togglePause();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_INFO:
                showCurrentInfo();
                return true;
            case KeyEvent.KEYCODE_MENU:
                onBackPressed();
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    // ---------- Lifecycle ----------

    @Override
    protected void onStart() {
        super.onStart();
        try {
            android.content.IntentFilter filter = new android.content.IntentFilter();
            filter.addAction(android.content.Intent.ACTION_MEDIA_MOUNTED);
            filter.addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED);
            filter.addAction(android.content.Intent.ACTION_MEDIA_SCANNER_FINISHED);
            filter.addDataScheme("file");
            registerReceiver(mediaReceiver, filter);
        } catch (Exception ignored) {
        }
        // Terug naar de app (bijv. na het kopiëren van nieuwe clips): even opnieuw kijken
        if (lastRefresh > 0 && System.currentTimeMillis() - lastRefresh > 30000) {
            refreshInBackground();
        }
        // Terug in de app (bijv. TV uit stand-by): opnieuw schudden en met een willekeurige clip beginnen
        if (current() != null && !library.isEmpty()) {
            restartShuffle();
        }
    }

    private void restartShuffle() {
        queue.clear(); // nieuwe willekeurige volgorde
        pendingSeek = 0;
        hwOff = false;
        if (isPickerOpen()) return; // in het menu: de nieuwe volgorde begint zodra je verder kijkt
        history.clear();
        historyPos = -1;
        paused = false;
        next();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(mediaReceiver);
        } catch (Exception ignored) {
        }
        player.stop();
    }

    @Override
    protected void onDestroy() {
        scanToken++;
        ui.removeCallbacksAndMessages(null);
        if (leveler != null) {
            try { leveler.release(); } catch (Throwable ignored) { }
        }
        factExec.shutdownNow();
        player.release();
        super.onDestroy();
    }
}
