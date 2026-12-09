package nl.jasper.clipshuffle;

import android.Manifest;
import android.app.Activity;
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
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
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
 * Gebruikt libVLC, zodat vrijwel elk formaat werkt, met automatische volume-normalisatie.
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

    private static final Pattern JUNK = Pattern.compile(
            "\\s*[\\(\\[][^\\)\\]]*(official|video|clip|hd|hq|remaster|lyric|4k|1080|720|480|audio|vevo)[^\\)\\]]*[\\)\\]]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRACKNO = Pattern.compile("^\\d{1,3}[\\s.\\-_]+");

    // ---------- Model ----------

    private static final class Clip {
        final String path;
        final String artist;
        final String song; // kan null zijn
        final String key;  // artiest, genormaliseerd, voor genre-opzoeking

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
            this.artist = a.isEmpty() ? "Onbekend" : a;
            this.song = s;
            this.key = artistKey(this.artist);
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

    private LibVLC libVLC;
    private MediaPlayer player;
    private VLCVideoLayout videoLayout;

    private TextView info;
    private TextView status;

    private LinearLayout picker;
    private TextView pickerClock;
    private TextView pickerTitle;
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

    // Genres (MusicBrainz), per artiest opgeslagen op de TV
    private final Properties genreCache = new Properties();
    private File genreFile;
    private List<Clip> folderClips = new ArrayList<>(); // alle clips van de laatst gekozen map
    private String folderClipsPath;
    private volatile boolean fetcherRunning = false;
    private volatile boolean fetchAgain = false;
    private volatile int pendingArtists = 0;
    private volatile boolean genresDirty = false;
    private int refreshTicks = 0;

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
        heavy = Typeface.create("sans-serif-black", Typeface.ITALIC);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        vcr = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);

        setupPlayer();
        buildLayout();
        hideSystemUi();
        ui.post(tick);

        genreFile = new File(getFilesDir(), "genres.properties");
        loadGenres();

        if (hasPermission()) {
            openPicker(null, false);
            preloadLastFolder();
        } else {
            showStatus("TOEGANG TOT VIDEO'S NODIG…");
            requestVideoPermission();
        }
    }

    // ---------- Player ----------

    private void setupPlayer() {
        ArrayList<String> options = new ArrayList<>();
        // Volume gelijktrekken tussen clips
        options.add("--audio-filter=normvol");
        options.add("--norm-buff-size=20");
        options.add("--norm-max-level=2.0");
        // Geen ondertitels of OSD-tekst van VLC zelf
        options.add("--no-sub-autodetect-file");
        options.add("--no-spu");
        options.add("--no-osd");
        options.add("--no-video-title-show");
        // Ruimere buffer voor grote bestanden en trage externe schijven
        options.add("--file-caching=3000");

        libVLC = new LibVLC(this, options);
        player = new MediaPlayer(libVLC);
        player.setEventListener(new MediaPlayer.EventListener() {
            @Override
            public void onEvent(final MediaPlayer.Event event) {
                final int type = event.type;
                final float buffering = type == MediaPlayer.Event.Buffering ? event.getBuffering() : 0f;
                final int vouts = type == MediaPlayer.Event.Vout ? event.getVoutCount() : -1;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (type == MediaPlayer.Event.Buffering) {
                            onBuffering(buffering);
                        } else if (type == MediaPlayer.Event.Vout) {
                            voutCount = vouts;
                        } else {
                            handlePlayerEvent(type);
                        }
                    }
                });
            }
        });
    }

    private boolean loadingShown = false;
    private float lastBuffering = 0f;
    private final Runnable showLoading = new Runnable() {
        @Override
        public void run() {
            if (current() == null || isPickerOpen() || lastBuffering >= 100f) return;
            loadingShown = true;
            showStatus("LADEN… " + Math.round(lastBuffering) + "%");
        }
    };

    /** Laadmelding pas tonen als het laden langer dan 2,5 sec duurt (dus niet tussen gewone clips). */
    private void onBuffering(float pct) {
        lastBuffering = pct;
        if (current() == null || isPickerOpen()) return;
        if (pct < 100f) {
            if (loadingShown) {
                showStatus("LADEN… " + Math.round(pct) + "%");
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
        if (!player.isPlaying()) {
            // nog aan het laden (grote of trage schijf): even geduld, max ~40 sec
            if (videoChecks < 10) {
                ui.postDelayed(videoCheck, 4000);
            } else {
                showStatus("GEEN SIGNAAL\nVOLGENDE CLIP…");
                ui.postDelayed(playNext, 1500);
            }
            return;
        }
        if (!hwOff) {
            hwOff = true;
            long t = player.getTime();
            play(current(), t > 0 ? t : 0);
        } else {
            showStatus("GEEN BEELD\nVOLGENDE CLIP…");
            ui.postDelayed(playNext, 1500);
        }
    }

    private void handlePlayerEvent(int type) {
        switch (type) {
            case MediaPlayer.Event.Playing:
                errorsInRow = 0;
                lastBuffering = 100f;
                hideLoading();
                if (pendingSeek > 0) {
                    player.setTime(pendingSeek);
                    pendingSeek = 0;
                }
                if (paused || isPickerOpen()) player.pause();
                break;
            case MediaPlayer.Event.EndReached:
                ui.removeCallbacks(playNext);
                ui.post(playNext);
                break;
            case MediaPlayer.Event.EncounteredError:
                errorsInRow++;
                if (errorsInRow >= 10) {
                    showStatus("GEEN SIGNAAL\n\nDeze video's kunnen niet worden afgespeeld.\nDruk op TERUG voor een andere map.");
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

        videoLayout = new VLCVideoLayout(this);
        videoLayout.setFocusable(false);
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

        status = new TextView(this);
        status.setTypeface(vcr);
        status.setTextColor(Color.WHITE);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        status.setGravity(Gravity.CENTER);
        status.setBackgroundColor(C_VCR_BLUE);
        status.setPadding(dp(48), dp(28), dp(48), dp(28));
        status.setVisibility(View.GONE);
        root.addView(status, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        buildPicker(root);
        setContentView(root);
    }

    private void buildPicker(FrameLayout root) {
        picker = new LinearLayout(this);
        picker.setOrientation(LinearLayout.VERTICAL);
        picker.setBackgroundColor(C_VCR_BLUE);
        picker.setPadding(dp(64), dp(36), dp(64), dp(28));
        picker.setVisibility(View.GONE);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        logo.setAdjustViewBounds(true);
        logo.setScaleType(ImageView.ScaleType.FIT_START);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(0, dp(96), 1f);
        header.addView(logo, logoLp);
        header.setGravity(Gravity.TOP);

        pickerClock = new TextView(this);
        pickerClock.setText("--:--");
        pickerClock.setTypeface(vcr);
        pickerClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        pickerClock.setTextColor(C_VCR_GREEN);
        header.addView(pickerClock);
        picker.addView(header);

        TextView sub = new TextView(this);
        sub.setText("PLAY, DANCE, LISTEN, CHILL  ·  KANAAL KIEZEN");
        sub.setTypeface(vcr);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sub.setTextColor(C_CYAN);
        picker.addView(sub);

        pickerTitle = new TextView(this);
        pickerTitle.setTypeface(vcr);
        pickerTitle.setTextColor(Color.WHITE);
        pickerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        pickerTitle.setSingleLine(true);
        pickerTitle.setEllipsize(TextUtils.TruncateAt.START);
        pickerTitle.setPadding(0, dp(14), 0, dp(10));
        picker.addView(pickerTitle);

        View rule = new View(this);
        rule.setBackgroundColor(Color.WHITE);
        picker.addView(rule, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)));

        pickerList = new ListView(this);
        pickerList.setDivider(null);
        pickerList.setSelector(new ColorDrawable(Color.TRANSPARENT));
        pickerList.setItemsCanFocus(false);
        pickerList.setFocusable(true);
        pickerList.setPadding(0, dp(8), 0, dp(8));
        pickerList.setClipToPadding(false);
        pickerAdapter = new ArrayAdapter<Entry>(this, 0, new ArrayList<Entry>()) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = convertView instanceof TextView ? (TextView) convertView : new TextView(getContext());
                Entry e = getItem(position);
                tv.setText(e == null ? "" : e.label);
                tv.setTypeface(vcr);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                tv.setPadding(dp(14), dp(9), dp(14), dp(9));
                boolean sel = position == pickerSelected;
                tv.setBackgroundColor(sel ? Color.WHITE : Color.TRANSPARENT);
                tv.setTextColor(sel ? C_VCR_BLUE : (e != null && (e.type == E_PLAY_HERE || e.type == E_LAST)) ? C_YELLOW : Color.WHITE);
                return tv;
            }
        };
        pickerList.setAdapter(pickerAdapter);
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

        View rule2 = new View(this);
        rule2.setBackgroundColor(Color.WHITE);
        picker.addView(rule2, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2)));

        pickerHint = new TextView(this);
        pickerHint.setTypeface(vcr);
        pickerHint.setTextColor(Color.WHITE);
        pickerHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pickerHint.setPadding(0, dp(10), 0, 0);
        picker.addView(pickerHint);

        root.addView(picker, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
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

    private void showInfo(String text, boolean sticky) {
        ui.removeCallbacks(hideInfo);
        info.animate().cancel();
        info.setText(text);
        info.setAlpha(1f);
        if (!sticky) ui.postDelayed(hideInfo, 5000);
    }

    private void showCurrentInfo() {
        Clip c = current();
        if (c == null) return;
        String line2 = (paused ? "Gepauzeerd  ·  " : "")
                + (playingGenre != null ? playingGenre + "  ·  " : "")
                + library.size() + " clips";
        showInfo(c.oneLine() + "\n" + line2, paused);
    }

    private void hideInfoNow() {
        ui.removeCallbacks(hideInfo);
        info.animate().cancel();
        info.setAlpha(0f);
    }

    private void onTick() {
        // klok van de TV op het startscherm, met knipperende dubbele punt zoals een videorecorder
        if (isPickerOpen()) {
            clockBlink = !clockBlink;
            java.util.Calendar now = java.util.Calendar.getInstance();
            String sep = clockBlink ? ":" : " ";
            pickerClock.setText(String.format(Locale.ROOT, "%02d%s%02d",
                    now.get(java.util.Calendar.HOUR_OF_DAY), sep, now.get(java.util.Calendar.MINUTE)));
            // genre-kanalen bijwerken terwijl ze op de achtergrond worden opgezocht
            if (pickerDir == null && (genresDirty || fetcherRunning) && ++refreshTicks >= 6) {
                refreshTicks = 0;
                genresDirty = false;
                refreshPickerRoot();
            }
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
            return "INTERNE OPSLAG";
        }
        String desc = volumeNames.get(f.getAbsolutePath());
        if (desc != null && !desc.trim().isEmpty()) {
            return "USB: " + desc.trim().toUpperCase(Locale.ROOT) + " (" + f.getName() + ")";
        }
        return "USB / SD (" + f.getName() + ")";
    }

    private String prettyPath(File dir) {
        if (dir == null) return "BRON KIEZEN";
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
            if (fromPlayback && current() != null && player.isPlaying()) player.pause();
            hideInfoNow();
        }
        hideStatus();
        pickerDir = dir;
        List<Entry> entries = new ArrayList<>();
        int videoCount = 0;

        if (dir == null) {
            entries.addAll(rootEntries());
        } else {
            entries.add(new Entry(E_PLAY_HERE, "▶ AFSPELEN: DEZE MAP + SUBMAPPEN", dir));
            entries.add(new Entry(E_UP, "◀ TERUG", dir));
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
                    entries.add(new Entry(E_FOLDER, "□ " + f.getName().toUpperCase(Locale.ROOT), f));
                }
            }
        }

        pickerTitle.setText("> " + prettyPath(dir));
        if (dir == null) {
            pickerHint.setText(rootHint(entries.isEmpty()));
        } else {
            pickerHint.setText(videoCount + " CLIPS IN DEZE MAP   ▲▼ KIEZEN   OK OPENEN   ◀ TERUG");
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
            entries.add(new Entry(E_LAST, "▶ ALLES: " + prettyPath(lastDir), lastDir));
            if (last.equals(folderClipsPath)) {
                for (Map.Entry<String, Integer> g : genreCounts()) {
                    entries.add(new Entry(E_GENRE, "♫ KANAAL " + g.getKey().toUpperCase(Locale.ROOT)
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
        if (empty) return "GEEN OPSLAG GEVONDEN. SLUIT EEN USB-STICK AAN.";
        String base = "▲▼ KIEZEN   OK OPENEN   TERUG " + (pickerFromPlayback ? "VERDER KIJKEN" : "UIT");
        if (fetcherRunning && pendingArtists > 0) {
            base = "GENRES OPZOEKEN… NOG " + pendingArtists + " ARTIESTEN   " + base;
        }
        return base;
    }

    /** Lijst opnieuw opbouwen zonder de selectie kwijt te raken. */
    private void refreshPickerRoot() {
        if (!isPickerOpen() || pickerDir != null) return;
        List<Entry> entries = rootEntries();
        Entry sel = pickerSelected < pickerAdapter.getCount() ? pickerAdapter.getItem(pickerSelected) : null;
        int newSel = 0;
        if (sel != null) {
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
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
        if (playingFolder.equals(folderClipsPath) && !folderClips.isEmpty()) {
            onScanned(new ArrayList<>(folderClips));
        } else {
            scan(dir, true);
        }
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
            if (genre.equals(genreCache.getProperty(c.key))) list.add(c);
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
        if (dir.isDirectory()) scan(dir, false);
    }

    // ---------- Permissions ----------

    private String videoPermission() {
        return Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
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
        } else {
            showStatus("PDLC HEEFT TOEGANG TOT JE VIDEO'S NODIG\nDRUK OP OK OM HET OPNIEUW TE VRAGEN");
        }
    }

    // ---------- Scanning ----------

    /** Zoekt alle clips in een map; play=false zoekt stil op de achtergrond (voor de genre-kanalen). */
    private void scan(final File dir, final boolean play) {
        final int token = ++scanToken;
        liveStarted = false;
        scanning = false;
        if (play) {
            // Snelstart 1: lijst van de vorige keer gebruiken en meteen beginnen
            List<Clip> cached = loadClipCache(dir);
            if (!cached.isEmpty()) {
                liveStarted = true;
                onScanned(cached);
            } else {
                scanning = true;
                showStatus("ZENDER AFSTEMMEN…");
            }
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Clip> found = new ArrayList<>();
                walk(dir, found, 0, token, play);
                saveClipCache(dir, found);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != scanToken) return;
                        scanning = false;
                        folderClips = new ArrayList<>(found);
                        folderClipsPath = dir.getAbsolutePath();
                        startGenreFetcher();
                        if (play) {
                            if (liveStarted) {
                                if (playingGenre == null) mergeLibrary(found);
                                if (library.isEmpty()) onScanned(found);
                            } else {
                                onScanned(found);
                            }
                        } else {
                            refreshPickerRoot();
                        }
                    }
                });
            }
        }).start();
    }

    private boolean liveStarted = false;
    private static final int QUICKSTART = 30;

    private void walk(File dir, final List<Clip> out, int depth, final int token, final boolean play) {
        if (depth > MAX_DEPTH || dir == null || token != scanToken) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        // willekeurige volgorde, zodat de snelstart-clips uit verschillende mappen komen
        List<File> list = new ArrayList<>(Arrays.asList(files));
        Collections.shuffle(list, random);
        for (File f : list) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                walk(f, out, depth + 1, token, play);
            } else if (isVideo(name)) {
                out.add(new Clip(f.getAbsolutePath(), name));
                if (play && out.size() == QUICKSTART) {
                    // Snelstart 2: na de eerste clips al beginnen, de rest komt erbij
                    final List<Clip> first = new ArrayList<>(out);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token != scanToken || liveStarted) return;
                            liveStarted = true;
                            scanning = false;
                            onScanned(first);
                        }
                    });
                }
                if (out.size() % 250 == 0) {
                    final int n = out.size();
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (token == scanToken && scanning) showStatus("ZENDER AFSTEMMEN…\n" + n + " CLIPS GEVONDEN");
                        }
                    });
                }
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
            showStatus("GEEN SIGNAAL\n\nGeen video's gevonden in deze map.\nDruk op TERUG voor een ander kanaal.");
            return;
        }
        hideStatus();
        paused = false;
        next();
    }

    // ---------- Genres via MusicBrainz ----------

    private static String artistKey(String artist) {
        String a = artist.toLowerCase(Locale.ROOT);
        a = a.split("\\s+(feat\\.?|ft\\.?|featuring|vs\\.?|with)\\s+|\\s*,\\s*")[0];
        return a.trim();
    }

    private void loadGenres() {
        if (!genreFile.exists()) return;
        InputStream in = null;
        try {
            in = new FileInputStream(genreFile);
            genreCache.load(in);
        } catch (IOException ignored) {
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
    }

    private void saveGenres() {
        OutputStream out = null;
        try {
            out = new FileOutputStream(genreFile);
            genreCache.store(out, "PDLC genres per artiest (MusicBrainz)");
        } catch (IOException ignored) {
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) { }
        }
    }

    /** Genres met aantal clips in de huidige map, grootste eerst; "Overig" achteraan. */
    private List<Map.Entry<String, Integer>> genreCounts() {
        Map<String, Integer> counts = new HashMap<>();
        for (Clip c : folderClips) {
            String g = genreCache.getProperty(c.key);
            if (g == null) continue;
            Integer n = counts.get(g);
            counts.put(g, n == null ? 1 : n + 1);
        }
        List<Map.Entry<String, Integer>> list = new ArrayList<>(counts.entrySet());
        Collections.sort(list, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                boolean ao = a.getKey().equals(OTHER), bo = b.getKey().equals(OTHER);
                if (ao != bo) return ao ? 1 : -1;
                return b.getValue() - a.getValue();
            }
        });
        return list;
    }

    private void startGenreFetcher() {
        if (fetcherRunning) {
            fetchAgain = true;
            return;
        }
        final List<String> todo = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Clip c : folderClips) {
            if (c.key.isEmpty() || seen.contains(c.key)) continue;
            seen.add(c.key);
            if (genreCache.getProperty(c.key) == null) todo.add(c.key);
        }
        if (todo.isEmpty()) return;
        fetcherRunning = true;
        fetchAgain = false;
        pendingArtists = todo.size();
        new Thread(new Runnable() {
            @Override
            public void run() {
                int fails = 0;
                int sinceSave = 0;
                for (String key : todo) {
                    if (isDestroyed()) break;
                    try {
                        String g = lookupGenre(key);
                        genreCache.setProperty(key, g);
                        fails = 0;
                        genresDirty = true;
                        if (++sinceSave >= 10) {
                            saveGenres();
                            sinceSave = 0;
                        }
                    } catch (Exception e) {
                        // geen internet of MusicBrainz is druk: na 3 keer stoppen, volgende keer verder
                        if (++fails >= 3) break;
                    }
                    pendingArtists = Math.max(0, pendingArtists - 1);
                    try {
                        Thread.sleep(1100); // MusicBrainz staat max. 1 verzoek per seconde toe
                    } catch (InterruptedException ie) {
                        break;
                    }
                }
                saveGenres();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        fetcherRunning = false;
                        pendingArtists = 0;
                        genresDirty = true;
                        refreshPickerRoot();
                        if (fetchAgain) startGenreFetcher();
                    }
                });
            }
        }).start();
    }

    private static String lookupGenre(String artist) throws Exception {
        String q = "artist:\"" + artist.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        URL url = new URL("https://musicbrainz.org/ws/2/artist/?fmt=json&limit=3&query="
                + URLEncoder.encode(q, "UTF-8"));
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestProperty("User-Agent", "PDLC/1.0 ( Play, Dance, Listen, Chill - Android TV )");
        c.setRequestProperty("Accept", "application/json");
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        try {
            int code = c.getResponseCode();
            if (code == 503 || code == 429) throw new IOException("MusicBrainz druk");
            if (code != 200) return OTHER;
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            JSONArray artists = new JSONObject(sb.toString()).optJSONArray("artists");
            if (artists == null) return OTHER;
            for (int i = 0; i < artists.length(); i++) {
                JSONObject a = artists.getJSONObject(i);
                if (a.optInt("score", 0) < 85) continue;
                String g = genreFromTags(a.optJSONArray("tags"));
                if (g != null) return g;
            }
            return OTHER;
        } finally {
            c.disconnect();
        }
    }

    private static final String OTHER = "Overig";

    private static final String[][] EXACT_TAGS = {
            {"dance-pop", "Pop"}, {"synth-pop", "Pop"}, {"synthpop", "Pop"}, {"europop", "Pop"},
            {"teen pop", "Pop"}, {"pop rap", "Hip-Hop"}, {"new wave", "Alternative & Indie"},
            {"pop rock", "Rock"}, {"pop punk", "Punk"}, {"italo-disco", "Disco & Funk"},
            {"italo disco", "Disco & Funk"}, {"hi-nrg", "Dance & House"}, {"dubstep", "Dance & House"},
            {"electronic", "Electronic"}, {"trip hop", "Electronic"}, {"soft rock", "Rock"}
    };

    // Volgorde telt: specifieke genres eerst
    private static final String[][] TAG_RULES = {
            {"Nederpop", "nederpop", "levenslied", "nederlandstalig", "dutch"},
            {"Eurodance", "eurodance", "euro house", "happy hardcore", "hands up", "bubblegum dance"},
            {"Hip-Hop", "hip hop", "hip-hop", "rap", "grime"},
            {"R&B & Soul", "r&b", "rnb", "rhythm and blues", "soul", "new jack swing", "motown"},
            {"Disco & Funk", "disco", "funk", "boogie"},
            {"Latin", "latin", "reggaeton", "salsa", "bachata", "merengue", "flamenco", "cumbia", "spanish"},
            {"Reggae", "reggae", "dancehall", "ska", "dub"},
            {"Metal", "metal"},
            {"Alternative & Indie", "alternative", "indie", "grunge", "britpop", "shoegaze", "post-punk", "emo"},
            {"Punk", "punk"},
            {"Rock", "rock", "glam"},
            {"Dance & House", "house", "dance", "techno", "trance", "edm", "electro", "hardstyle", "drum and bass", "big beat"},
            {"Pop", "pop"},
            {"Electronic", "ambient", "idm", "synthwave", "downtempo"},
            {"Country & Folk", "country", "folk", "americana", "bluegrass"},
            {"Jazz & Blues", "jazz", "blues", "swing"},
            {"Klassiek", "classical", "opera", "orchestral"}
    };

    private static String genreFromTag(String tag) {
        for (String[] e : EXACT_TAGS) {
            if (tag.equals(e[0])) return e[1];
        }
        for (String[] rule : TAG_RULES) {
            for (int i = 1; i < rule.length; i++) {
                if (tag.contains(rule[i])) return rule[0];
            }
        }
        return null;
    }

    /** Neemt de tag met de meeste stemmen die bij een bekend genre past. */
    private static String genreFromTags(JSONArray tags) {
        if (tags == null) return null;
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < tags.length(); i++) {
            JSONObject t = tags.optJSONObject(i);
            if (t != null) list.add(t);
        }
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return b.optInt("count", 0) - a.optInt("count", 0);
            }
        });
        for (JSONObject t : list) {
            String g = genreFromTag(t.optString("name", "").toLowerCase(Locale.ROOT));
            if (g != null) return g;
        }
        return null;
    }

    // ---------- Playback ----------

    private Clip current() {
        if (historyPos < 0 || historyPos >= history.size()) return null;
        return history.get(historyPos);
    }

    private void fillQueueIfEmpty() {
        if (!queue.isEmpty() || library.isEmpty()) return;
        queue.addAll(library);
        Collections.shuffle(queue, random);
        // voorkom dat dezelfde clip twee keer achter elkaar komt
        Clip last = current();
        if (queue.size() > 1 && last != null && queue.get(0) == last) {
            Collections.swap(queue, 0, queue.size() - 1);
        }
    }

    private Clip peekNext() {
        if (historyPos < history.size() - 1) return history.get(historyPos + 1);
        fillQueueIfEmpty();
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
            player.setTime(0);
            showCurrentInfo();
        }
    }

    private void play(Clip clip, long startAt) {
        if (clip == null) return;
        hideStatus();
        if (!new File(clip.path).canRead()) {
            handlePlayerEvent(MediaPlayer.Event.EncounteredError);
            return;
        }
        Media media = new Media(libVLC, clip.path);
        if (hwOff) media.setHWDecoderEnabled(false, false);
        voutCount = 0;
        videoChecks = 0;
        ui.removeCallbacks(videoCheck);
        ui.postDelayed(videoCheck, 6000);
        pendingSeek = startAt;
        player.setMedia(media);
        media.release();
        player.play();
        showCurrentInfo();
    }

    private void togglePause() {
        if (current() == null) return;
        if (player.isPlaying()) {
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
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isPickerOpen()) {
            // De lijst regelt omhoog/omlaag/OK zelf; links = map omhoog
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
        player.attachViews(videoLayout, null, false, false);
        Clip c = current();
        if (c != null && pendingSeek > 0) {
            play(c, pendingSeek);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (current() != null) {
            long t = player.getTime();
            pendingSeek = t > 0 ? t : 1;
        }
        player.stop();
        player.detachViews();
    }

    @Override
    protected void onDestroy() {
        scanToken++;
        ui.removeCallbacksAndMessages(null);
        player.setEventListener(null);
        player.release();
        libVLC.release();
        super.onDestroy();
    }
}
