// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.ra2native.RA2;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Full-fledged CnCNet-style Mod Shell (landscape):
 * - View 1: Mod Main Menu (mod's own mainmenubg*.png, logo, palette, and button art,
 *   showing only supported options: Skirmish, Campaign, Load Game, Classic Menu, Exit).
 * - View 2: Full 3-pane Skirmish Lobby (mod's own gamelobbybg.png, Game Mode filter,
 *   searchable map list with PNG preview, player/AI slots with faction/color/start/team,
 *   core & dynamic GameOptions.ini controls, launching directly into the match via
 *   RA2_NATIVE_SKIRMISH_LAUNCH).
 *
 * 100% generic across all CnCNet/DTA mods with zero mod-name hardcoding.
 */
public class ModShellActivity extends Activity {
    static final String EXTRA_MOD_DIR = "ra2_mod_dir";
    static final String EXTRA_MOD_TITLE = "ra2_mod_title";

    private static final int[] CREDIT_STEPS = {2500, 5000, 7500, 10000, 15000, 20000, 30000, 50000};
    private static final String[] SPEED_LABELS = {"Fastest", "Faster", "Fast", "Medium", "Slow", "Slower", "Slowest"};
    private static final String[] AI_DIFF_LABELS = {"Closed", "Easy", "Medium", "Brutal"};
    private static final int[] AI_DIFF_CODES = {-1, 2, 1, 0}; // YR: -1=none, 2=easy, 1=normal, 0=hard
    private static final String[] TEAM_LABELS = {"-", "A", "B", "C", "D"};

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Random rng = new Random();

    private enum ViewMode { MENU, LOBBY, OPTIONS, CAMPAIGN, LAN_LOBBY, LAN_WAITING }

    private ModShellConfig cfg;
    private String gameArg = "yr";
    private FrameLayout root;
    private ViewMode viewMode = ViewMode.MENU;
    private View launchOverlay;
    // Restored after Android recreates this activity (e.g. its process ended while the game ran):
    // the player comes back to the screen they launched from (Skirmish Lobby or Main Menu).
    private boolean restoreLobby = false;
    private static final String STATE_LOBBY = "ra2_shell_lobby";

    // Theme music & UI SFX
    private MediaPlayer musicPlayer;
    private MixWaveMusicPlayer mixMusicPlayer;
    private SoundPool soundPool;
    private int sfxBtnId;
    private int sfxChkId;
    private int sfxRetId;
    private int sfxDropId;
    private int sfxLaunchId;
    private boolean musicEnabled = true;
    private boolean sfxEnabled = true;

    // Decoded backgrounds and faction flags cached across menu <-> lobby <-> options swaps
    private Bitmap mainBgBmp;
    private Bitmap lobbyBgBmp;
    private Bitmap cncnetBgBmp;
    private Bitmap optionsBgBmp;
    private Bitmap campaignBgBmp;
    private Bitmap logoBmp;
    private Bitmap cursorBmp;
    private Bitmap previewBmp;
    private int previewLoadGen = 0;
    private Bitmap randomFlagBmp;
    private final List<Bitmap> sideFlagBmps = new ArrayList<>();
    private final Map<String, Bitmap> menuIconCache = new LinkedHashMap<>();
    private final List<Bitmap> sideFallbackBmps = new ArrayList<>();
    private Bitmap randomFallbackBmp;
    private int cachedIconAccent = -1;

    // Campaign state
    private ModShellConfig.CampaignEntry selectedCampaign;

    // LAN Lobby & Waiting Room state
    private LanLobbyManager lanManager;
    private final List<LanLobbyProtocol.DiscoveredRoom> lanRooms = new ArrayList<>();
    private final List<LanLobbyProtocol.LanPeerPresence> lanPeers = new ArrayList<>();
    private LanLobbyProtocol.DiscoveredRoom selectedLanRoom;
    private final List<String> lanLobbyChatLog = new ArrayList<>();
    private final List<String> lanRoomChatLog = new ArrayList<>();
    private LinearLayout lanRoomsContainer;
    private LinearLayout lanPeersContainer;
    private LinearLayout lanLobbyChatContainer;
    private TextView lanSelectedRoomInfo;
    private EditText lanLobbyNameEdit;
    private boolean lanIsHost;
    private int lanMySlot = -1;
    private boolean lanMyReady;
    private boolean lanSuppressSync;
    private LanLobbyProtocol.RoomSettings lanSettings = new LanLobbyProtocol.RoomSettings();
    private final LanLobbyProtocol.RoomSlot[] lanSlots = new LanLobbyProtocol.RoomSlot[8];
    private final List<ModShellConfig.MapEntry> lanWaitingFilteredMaps = new ArrayList<>();
    private String lanWaitingMapFilter = "";
    private int lanPlayersFilter = 0; // 0 = All, else 2/3/4/6/8
    private String lanRenderedMapFilter = null;
    private String lanRenderedMapMode = null;
    private int lanRenderedMapPlayers = -1;
    private TextView lanRoomHeaderTitle;
    private EditText lanRoomNameEdit;
    private Spinner lanModeSp;
    private LinearLayout lanSlotsContainer;
    private final LinearLayout[] lanSlotRows = new LinearLayout[8];
    private final View[] lanSlotBars = new View[8];
    private final TextView[] lanSlotNameViews = new TextView[8];
    private final Spinner[] lanAiSpinners = new Spinner[8];
    private final Spinner[] lanSideSpinners = new Spinner[8];
    private final Spinner[] lanColorSpinners = new Spinner[8];
    private final Spinner[] lanStartSpinners = new Spinner[8];
    private final Spinner[] lanTeamSpinners = new Spinner[8];
    private final TextView[] lanKickBtns = new TextView[8];
    private LinearLayout lanRoomChatContainer;
    private ListView lanRoomMapListView;
    private BaseAdapter lanRoomMapAdapter;
    private TextView lanMapCountView;
    private LinearLayout lanPlayerFilterBar;
    private TextView lanRoomStatusView;
    private TextView lanActionBtnView;
    private TextView lanRoomMapSummaryView;
    private Spinner lanSpeedSp;
    private Spinner lanCreditsSp;
    private Spinner lanUnitsSp;
    private CheckBox lanCbShort;
    private CheckBox lanCbSw;
    private CheckBox lanCbMcv;
    private CheckBox lanCbCrates;
    private CheckBox lanCbAlly;
    private CheckBox lanCbBases;
    private final Map<String, CheckBox> lanDynamicChecks = new LinkedHashMap<>();
    private final Map<String, Spinner> lanDynamicDropdowns = new LinkedHashMap<>();
    private boolean lanFromOnlineBtn;

    // Lobby state
    private String lastGuestHashMapKey = "";
    private final List<ModShellConfig.MapEntry> filteredMaps = new ArrayList<>();
    private ModShellConfig.MapEntry selectedMap;
    private String mapCatalog;
    private String debugBenchEnv;
    private String selectedMode = "Standard";
    private String mapFilter = "";
    private int selectedPlayersFilter = 0; // 0 = All, else 2/3/4/6/8
    private ListView mapListView;
    private BaseAdapter mapListAdapter;
    private TextView mapCountView;
    private LinearLayout mapPlayerFilterBar;
    private MapPlacementPreviewView mapPreviewView;
    private MapPlacementPreviewView fullscreenPreviewView;
    private TextView mapTitleView;
    private TextView mapMetaView;

    // Slot widgets: index 0 = human, 1..7 = AI
    private final Spinner[] diffSpinners = new Spinner[8];
    private final Spinner[] sideSpinners = new Spinner[8];
    private final Spinner[] colorSpinners = new Spinner[8];
    private final Spinner[] startSpinners = new Spinner[8];
    private final Spinner[] teamSpinners = new Spinner[8];
    private final View[] slotRows = new View[8];
    private final View[] slotColorBars = new View[8];
    private EditText playerNameEdit;

    // Core options
    private Spinner creditsSpinner;
    private Spinner unitsSpinner;
    private Spinner speedSpinner;
    private CheckBox cbShortGame;
    private CheckBox cbSuperweapons;
    private CheckBox cbMcvRepacks;
    private CheckBox cbCrates;
    private CheckBox cbBuildOffAlly;
    private CheckBox cbBases;

    // Dynamic mod options
    private final Map<String, CheckBox> dynamicChecks = new LinkedHashMap<>();
    private final Map<String, Spinner> dynamicDropdowns = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        restoreLobby = savedInstanceState != null && savedInstanceState.getBoolean(STATE_LOBBY, false);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        hideSystemUi();

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A0D12);
        setContentView(root);

        String modDirPath = getIntent().getStringExtra(EXTRA_MOD_DIR);
        String modTitle = getIntent().getStringExtra(EXTRA_MOD_TITLE);
        String g = getIntent().getStringExtra(RA2Activity.EXTRA_ANDROID_GAME);
        if ("ra2".equals(g) || "yr".equals(g)) gameArg = g;
        if (BuildConfig.DEBUG) debugBenchEnv = getIntent().getStringExtra("ra2_bench_env");
        final String debugBenchMap = BuildConfig.DEBUG ? getIntent().getStringExtra("ra2_bench_map") : null;

        if (modDirPath == null || modDirPath.isEmpty()) {
            launchEngine(null, null, null, null);
            finish();
            return;
        }
        File modDir = new File(modDirPath);
        if (!modDir.isDirectory()) {
            launchEngine(null, null, null, null);
            finish();
            return;
        }

        TextView loading = new TextView(this);
        loading.setText("Loading " + (modTitle != null && !modTitle.isEmpty() ? modTitle : modDir.getName()) + "\u2026");
        loading.setTextColor(0xFFE8ECF0);
        loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        loading.setGravity(Gravity.CENTER);
        root.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        new Thread(() -> {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
            } catch (Throwable ignored) {
            }
            ModShellConfig loaded = ModShellConfig.load(modDir, modTitle);
            String catalog = ModShellConfig.writeCatalog(modDir, loaded.maps, getCacheDir());
            int poolSize = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
            ExecutorService pool = Executors.newFixedThreadPool(poolSize);
            final boolean startInLobby = restoreLobby;
            Future<Bitmap> fMainBg = pool.submit(() -> decodeBounded(
                    startInLobby && loaded.lobbyBg != null ? loaded.lobbyBg : loaded.mainMenuBg, 1920));
            Future<Bitmap> fLogo = pool.submit(() -> decodeBounded(loaded.logoPng, 1024));
            Future<Bitmap> fCursor = pool.submit(() -> decodeBounded(loaded.cursorPng, 64));
            Future<Bitmap> fRand = pool.submit(() -> decodeBounded(loaded.randomSideIcon, 96));
            List<Future<Bitmap>> fSides = new ArrayList<>(loaded.sides.size());
            for (ModShellConfig.SideEntry s : loaded.sides) {
                final File icon = s.iconPng;
                fSides.add(pool.submit(() -> decodeBounded(icon, 96)));
            }
            Bitmap primaryBg = null;
            Bitmap lg = null;
            Bitmap cur = null;
            Bitmap rFlag = null;
            List<Bitmap> sFlags = new ArrayList<>(loaded.sides.size());
            try {
                primaryBg = fMainBg.get();
                lg = fLogo.get();
                cur = fCursor.get();
                rFlag = fRand.get();
                for (Future<Bitmap> fs : fSides) {
                    sFlags.add(fs.get());
                }
            } catch (Throwable ignored) {
            } finally {
                pool.shutdownNow();
            }
            final Bitmap finalPrimaryBg = primaryBg;
            final Bitmap finalLg = lg;
            final Bitmap finalCur = cur;
            final Bitmap finalRFlag = rFlag;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    if (finalPrimaryBg != null) finalPrimaryBg.recycle();
                    if (finalLg != null) finalLg.recycle();
                    if (finalCur != null) finalCur.recycle();
                    if (finalRFlag != null) finalRFlag.recycle();
                    for (Bitmap b : sFlags) if (b != null) b.recycle();
                    return;
                }
                cfg = loaded;
                mapCatalog = catalog;
                if (startInLobby && loaded.lobbyBg != null) {
                    lobbyBgBmp = finalPrimaryBg;
                } else {
                    mainBgBmp = finalPrimaryBg;
                }
                logoBmp = finalLg;
                cursorBmp = finalCur;
                applyCustomPointerIcon();
                randomFlagBmp = finalRFlag;
                sideFlagBmps.clear();
                sideFlagBmps.addAll(sFlags);
                musicEnabled = prefs().getBoolean("shell_music", true);
                sfxEnabled = prefs().getBoolean("shell_sfx", true);
                initSoundEffects();
                if (musicEnabled) startMenuMusic();
                selectedMode = loaded.gameModes.get(0);
                String savedMode = prefs().getString("mode", "");
                for (String gm : loaded.gameModes) {
                    if (gm.equals(savedMode)) {
                        selectedMode = gm;
                        break;
                    }
                }
                if (restoreLobby) {
                    showSkirmishLobby();
                } else {
                    showMainMenu();
                }
                if (debugBenchEnv != null && !debugBenchEnv.isEmpty()
                        && debugBenchMap != null && !debugBenchMap.isEmpty()) {
                    startDebugBenchmark(debugBenchMap);
                }
            });
        }, "ModShellLoader").start();
    }

    private void startDebugBenchmark(String mapPath) {
        if (!BuildConfig.DEBUG || cfg == null) return;
        ModShellConfig.MapEntry requested = null;
        for (ModShellConfig.MapEntry map : cfg.maps) {
            if (map.filePath.equalsIgnoreCase(mapPath)) {
                requested = map;
                break;
            }
        }
        if (requested == null) {
            SessionLog.i(this, "Benchmark: shell map not found: " + mapPath);
            return;
        }
        showSkirmishLobby();
        selectMap(requested);
        mainHandler.post(() -> {
            if (!isFinishing() && !isDestroyed()) onLaunchClicked();
        });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    public void onBackPressed() {
        if (viewMode == ViewMode.LOBBY) {
            playSfxReturn();
            saveLobbyPrefs();
            showMainMenu();
        } else if (viewMode == ViewMode.LAN_WAITING) {
            playSfxReturn();
            if (lanManager != null) lanManager.leaveRoom();
            showLanLobby(lanFromOnlineBtn);
        } else if (viewMode == ViewMode.LAN_LOBBY) {
            playSfxReturn();
            stopLanManager();
            showMainMenu();
        } else if (viewMode == ViewMode.OPTIONS || viewMode == ViewMode.CAMPAIGN) {
            playSfxReturn();
            showMainMenu();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_LOBBY, viewMode == ViewMode.LOBBY);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        if (launchOverlay != null && root != null) {
            root.removeView(launchOverlay);
            launchOverlay = null;
        }
        if (cfg != null && musicEnabled) {
            startMenuMusic();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (viewMode == ViewMode.LOBBY) saveLobbyPrefs();
        pauseMenuMusic();
    }

    @Override
    protected void onDestroy() {
        stopLanManager();
        releaseAudio();
        recyclePreview();
        if (cncnetBgBmp != null && cncnetBgBmp != lobbyBgBmp && cncnetBgBmp != mainBgBmp) {
            cncnetBgBmp.recycle();
        }
        cncnetBgBmp = null;
        if (campaignBgBmp != null && campaignBgBmp != optionsBgBmp && campaignBgBmp != lobbyBgBmp && campaignBgBmp != mainBgBmp) {
            campaignBgBmp.recycle();
        }
        campaignBgBmp = null;
        if (optionsBgBmp != null && optionsBgBmp != lobbyBgBmp && optionsBgBmp != mainBgBmp) {
            optionsBgBmp.recycle();
        }
        optionsBgBmp = null;
        if (lobbyBgBmp != null && lobbyBgBmp != mainBgBmp) {
            lobbyBgBmp.recycle();
        }
        lobbyBgBmp = null;
        if (mainBgBmp != null) {
            mainBgBmp.recycle();
            mainBgBmp = null;
        }
        if (logoBmp != null) {
            logoBmp.recycle();
            logoBmp = null;
        }
        if (cursorBmp != null) {
            cursorBmp.recycle();
            cursorBmp = null;
        }
        if (randomFlagBmp != null) {
            randomFlagBmp.recycle();
            randomFlagBmp = null;
        }
        for (Bitmap b : sideFlagBmps) {
            if (b != null) b.recycle();
        }
        sideFlagBmps.clear();
        invalidateFallbackIcons();
        super.onDestroy();
    }

    private void applyCustomPointerIcon() {
        if (Build.VERSION.SDK_INT >= 24 && cursorBmp != null && !cursorBmp.isRecycled() && root != null) {
            try {
                root.setPointerIcon(PointerIcon.create(cursorBmp, 0f, 0f));
            } catch (Throwable ignored) {
            }
        }
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private int rgb(int color24, int alpha) {
        return (alpha << 24) | (color24 & 0xFFFFFF);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private float uiScale() {
        if (cfg == null) return 1.0f;
        int pct = prefs().getInt("shell_ui_scale", 100);
        return Math.max(0.80f, Math.min(1.35f, pct / 100.0f));
    }

    private int dpUi(int baseDp) {
        return Math.round(dp(baseDp) * uiScale());
    }

    private float spUi(float baseSp) {
        return baseSp * uiScale();
    }

    private static void setPosIfChanged(Spinner sp, int target) {
        if (sp != null && target >= 0 && target < sp.getCount()
                && sp.getSelectedItemPosition() != target) {
            sp.setSelection(target, false);
        }
    }

    private Bitmap getLobbyBg() {
        if (lobbyBgBmp != null && !lobbyBgBmp.isRecycled()) return lobbyBgBmp;
        if (cfg == null) return mainBgBmp;
        if (cfg.lobbyBg != null && cfg.lobbyBg.equals(cfg.mainMenuBg) && mainBgBmp != null) {
            lobbyBgBmp = mainBgBmp;
        } else if (cfg.lobbyBg != null) {
            lobbyBgBmp = decodeBounded(cfg.lobbyBg, 1920);
        }
        if (lobbyBgBmp == null) lobbyBgBmp = mainBgBmp;
        return lobbyBgBmp;
    }

    private Bitmap getCncnetBg() {
        if (cncnetBgBmp != null && !cncnetBgBmp.isRecycled()) return cncnetBgBmp;
        if (cfg == null) return getLobbyBg();
        if (cfg.cncnetLobbyBg != null && cfg.cncnetLobbyBg.equals(cfg.lobbyBg)) {
            cncnetBgBmp = getLobbyBg();
        } else if (cfg.cncnetLobbyBg != null && cfg.cncnetLobbyBg.equals(cfg.mainMenuBg) && mainBgBmp != null) {
            cncnetBgBmp = mainBgBmp;
        } else if (cfg.cncnetLobbyBg != null) {
            cncnetBgBmp = decodeBounded(cfg.cncnetLobbyBg, 1920);
        }
        if (cncnetBgBmp == null) cncnetBgBmp = getLobbyBg();
        return cncnetBgBmp;
    }

    private Bitmap getOptionsBg() {
        if (optionsBgBmp != null && !optionsBgBmp.isRecycled()) return optionsBgBmp;
        if (cfg == null) return getLobbyBg();
        if (cfg.optionsBg != null && cfg.optionsBg.equals(cfg.lobbyBg)) {
            optionsBgBmp = getLobbyBg();
        } else if (cfg.optionsBg != null && cfg.optionsBg.equals(cfg.mainMenuBg) && mainBgBmp != null) {
            optionsBgBmp = mainBgBmp;
        } else if (cfg.optionsBg != null) {
            optionsBgBmp = decodeBounded(cfg.optionsBg, 1920);
        }
        if (optionsBgBmp == null) optionsBgBmp = getLobbyBg();
        return optionsBgBmp;
    }

    private Bitmap getCampaignBg() {
        if (campaignBgBmp != null && !campaignBgBmp.isRecycled()) return campaignBgBmp;
        if (cfg == null) return getLobbyBg();
        if (cfg.campaignBg != null && cfg.campaignBg.equals(cfg.lobbyBg)) {
            campaignBgBmp = getLobbyBg();
        } else if (cfg.campaignBg != null && cfg.campaignBg.equals(cfg.mainMenuBg) && mainBgBmp != null) {
            campaignBgBmp = mainBgBmp;
        } else if (cfg.campaignBg != null) {
            campaignBgBmp = decodeBounded(cfg.campaignBg, 1920);
        }
        if (campaignBgBmp == null) campaignBgBmp = getLobbyBg();
        return campaignBgBmp;
    }

    private int accentColor() {
        if (cfg == null) return 0xFFA8DF79;
        int idx = prefs().getInt("shell_accent_idx", 0);
        if (idx > 0 && idx - 1 < cfg.colors.size()) {
            return cfg.colors.get(idx - 1).rgb;
        }
        return cfg.windowBorderColor;
    }

    private void invalidateFallbackIcons() {
        for (Bitmap b : menuIconCache.values()) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        menuIconCache.clear();
        for (Bitmap b : sideFallbackBmps) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        sideFallbackBmps.clear();
        if (randomFallbackBmp != null && !randomFallbackBmp.isRecycled()) {
            randomFallbackBmp.recycle();
        }
        randomFallbackBmp = null;
        cachedIconAccent = -1;
    }

    private void ensureFallbackIconAccent() {
        int acc = accentColor();
        if (cachedIconAccent != acc) {
            invalidateFallbackIcons();
            cachedIconAccent = acc;
        }
    }

    private Bitmap fallbackMenuIcon(String actionId, int sizeDp) {
        if (cfg == null) return null;
        ensureFallbackIconAccent();
        String key = (actionId != null ? actionId : "") + "@" + sizeDp;
        Bitmap cached = menuIconCache.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        Bitmap bmp = ModIconFactory.menuIcon(actionId, dp(sizeDp), accentColor(), cfg.labelColor);
        menuIconCache.put(key, bmp);
        return bmp;
    }

    private Bitmap sideBadgeBitmap(int sidePos) {
        if (cfg == null) return null;
        if (sidePos == 0) {
            if (randomFlagBmp != null && !randomFlagBmp.isRecycled()) return randomFlagBmp;
            ensureFallbackIconAccent();
            if (randomFallbackBmp == null || randomFallbackBmp.isRecycled()) {
                randomFallbackBmp = ModIconFactory.randomBadge(dp(30), accentColor(), cfg.labelColor);
            }
            return randomFallbackBmp;
        }
        int idx = sidePos - 1;
        if (idx >= 0 && idx < sideFlagBmps.size()) {
            Bitmap modFlag = sideFlagBmps.get(idx);
            if (modFlag != null && !modFlag.isRecycled()) return modFlag;
        }
        if (idx >= 0 && idx < cfg.sides.size()) {
            ensureFallbackIconAccent();
            while (sideFallbackBmps.size() <= idx) sideFallbackBmps.add(null);
            Bitmap fb = sideFallbackBmps.get(idx);
            if (fb == null || fb.isRecycled()) {
                fb = ModIconFactory.factionBadge(idx, cfg.sides.get(idx).name,
                        dp(30), accentColor(), cfg.labelColor);
                sideFallbackBmps.set(idx, fb);
            }
            return fb;
        }
        return null;
    }

    private int campaignSidePos(ModShellConfig.CampaignEntry e) {
        if (e == null || cfg == null) return 0;
        if (e.side >= 0) {
            for (int i = 0; i < cfg.sides.size(); ++i) {
                if (cfg.sides.get(i).internalIndex == e.side) return i + 1;
            }
        }
        if (e.sideName != null && !e.sideName.isEmpty()) {
            String sn = e.sideName.trim().toLowerCase(Locale.ROOT);
            for (int i = 0; i < cfg.sides.size(); ++i) {
                String n = cfg.sides.get(i).name.toLowerCase(Locale.ROOT);
                if (n.equals(sn) || n.contains(sn) || sn.contains(n)) return i + 1;
            }
        }
        return 0;
    }

    private void armSpinnerListener(Spinner sp, AdapterView.OnItemSelectedListener listener) {
        final boolean[] armed = {false};
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                if (!armed[0]) return;
                listener.onItemSelected(p, v, pos, id);
            }

            @Override
            public void onNothingSelected(AdapterView<?> p) {
                if (!armed[0]) return;
                listener.onNothingSelected(p);
            }
        });
        sp.post(() -> armed[0] = true);
    }

    private GradientDrawable panelBg(int alpha, int radiusDp, boolean accentBorder) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(rgb(cfg.bgColor, alpha));
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(accentBorder ? 2 : 1),
                rgb(accentBorder ? accentColor() : cfg.panelBorderColor, accentBorder ? 220 : 155));
        return d;
    }

    // ------------------------------------------------------------------
    // View 1: Mod Main Menu
    // ------------------------------------------------------------------

    private void showMainMenu() {
        viewMode = ViewMode.MENU;
        root.removeAllViews();

        // Fullscreen mod artwork
        if (mainBgBmp != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(mainBgBmp);
            root.addView(bg, matchParent());
        } else {
            root.setBackgroundColor(rgb(cfg.bgColor, 255));
        }

        // Subtle dark scrim only along the right menu column so mod background art stays crisp.
        View scrim = new View(this);
        GradientDrawable grad = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x08000000, 0x10000000, 0x6E000000});
        scrim.setBackground(grad);
        root.addView(scrim, matchParent());

        // Top-left compact badge (does not cover artwork baked into mod's mainmenubg.png).
        LinearLayout topLeft = new LinearLayout(this);
        topLeft.setOrientation(LinearLayout.VERTICAL);
        topLeft.setPadding(dp(18), dp(14), dp(14), dp(10));
        if (mainBgBmp == null) {
            if (logoBmp != null) {
                ImageView logo = new ImageView(this);
                logo.setAdjustViewBounds(true);
                logo.setMaxHeight(dp(88));
                logo.setMaxWidth(dp(320));
                logo.setImageBitmap(logoBmp);
                topLeft.addView(logo);
            } else {
                TextView tv = new TextView(this);
                tv.setText(cfg.title);
                tv.setTextColor(rgb(cfg.labelColor, 255));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
                tv.setShadowLayer(6, 0, 2, 0xCC000000);
                topLeft.addView(tv);
            }
        }
        TextView sub = new TextView(this);
        sub.setText(cfg.title + " \u2022 " + cfg.maps.size() + " maps \u2022 " + cfg.sides.size() + " factions");
        sub.setTextColor(rgb(cfg.labelColor, 225));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        sub.setPadding(dp(8), dp(3), dp(8), dp(3));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0x88080C10);
        pillBg.setCornerRadius(dp(10));
        pillBg.setStroke(dp(1), rgb(cfg.panelBorderColor, 110));
        sub.setBackground(pillBg);
        topLeft.addView(sub);
        FrameLayout.LayoutParams tlLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        root.addView(topLeft, tlLp);

        // Bottom-left adapted mod social/link icon bar + compact Classic Menu button.
        LinearLayout bottomLeft = new LinearLayout(this);
        bottomLeft.setOrientation(LinearLayout.HORIZONTAL);
        bottomLeft.setGravity(Gravity.CENTER_VERTICAL);
        bottomLeft.setPadding(dp(16), dp(8), dp(12), dp(12));
        for (final ModShellConfig.MenuButtonEntry ext : cfg.extraMenuButtons) {
            View ev = buildAdaptedExtraButton(ext);
            if (ev != null) {
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                        ext.iconIsCompact() ? dp(36) : dp(104), dp(36));
                elp.rightMargin = dp(8);
                bottomLeft.addView(ev, elp);
            }
        }
        LinearLayout classicPill = new LinearLayout(this);
        classicPill.setOrientation(LinearLayout.HORIZONTAL);
        classicPill.setGravity(Gravity.CENTER_VERTICAL);
        classicPill.setPadding(dp(8), dp(6), dp(10), dp(6));
        classicPill.setBackground(panelBg(175, 14, false));
        ImageView classicIcon = new ImageView(this);
        classicIcon.setImageBitmap(fallbackMenuIcon("classic", 16));
        LinearLayout.LayoutParams cilp = new LinearLayout.LayoutParams(dp(15), dp(15));
        cilp.rightMargin = dp(5);
        classicPill.addView(classicIcon, cilp);
        TextView classicTxt = new TextView(this);
        classicTxt.setText("CLASSIC MENU");
        classicTxt.setTextColor(rgb(cfg.labelColor, 220));
        classicTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        classicTxt.setTypeface(Typeface.DEFAULT_BOLD);
        classicPill.addView(classicTxt);
        classicPill.setOnClickListener(v -> { playSfxButton(); launchEngine(null, null, null, null); });
        bottomLeft.addView(classicPill);
        root.addView(bottomLeft, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START));

        // Right-hand adapted mod main menu panel (renders the mod's actual button art & order!).
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setGravity(Gravity.CENTER_VERTICAL);
        sidebar.setPadding(dp(14), dp(14), dp(14), dp(14));
        GradientDrawable sideBg = new GradientDrawable();
        sideBg.setColor(rgb(cfg.bgColor, 175));
        sidebar.setBackground(sideBg);

        View accentBar = new View(this);
        accentBar.setBackgroundColor(rgb(accentColor(), 190));

        LinearLayout menuWrap = new LinearLayout(this);
        menuWrap.setOrientation(LinearLayout.HORIZONTAL);
        menuWrap.addView(accentBar, new LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT));
        menuWrap.addView(sidebar, new LinearLayout.LayoutParams(dpUi(218), ViewGroup.LayoutParams.MATCH_PARENT));

        TextView header = new TextView(this);
        header.setText(cfg.title.toUpperCase(Locale.ROOT));
        header.setTextColor(rgb(accentColor(), 240));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setGravity(Gravity.CENTER);
        header.setSingleLine(true);
        header.setEllipsize(TextUtils.TruncateAt.END);
        header.setPadding(0, 0, 0, dp(10));
        sidebar.addView(header);

        ScrollView menuScroll = new ScrollView(this);
        menuScroll.setVerticalScrollBarEnabled(false);
        LinearLayout btnList = new LinearLayout(this);
        btnList.setOrientation(LinearLayout.VERTICAL);
        btnList.setGravity(Gravity.CENTER_HORIZONTAL);

        if (!cfg.menuButtons.isEmpty()) {
            for (final ModShellConfig.MenuButtonEntry mb : cfg.menuButtons) {
                View.OnClickListener click = actionClickFor(mb.actionId);
                if (click == null) continue;
                boolean isPrimary = "skirmish".equals(mb.actionId);
                btnList.addView(buildAdaptedMenuButton(mb, isPrimary, click));
            }
        } else {
            btnList.addView(buildMenuButton("SKIRMISH", "skirmish", cfg.skirmishIdle, cfg.skirmishHover, true,
                    v -> { playSfxButton(); showSkirmishLobby(); }));
            btnList.addView(buildMenuButton("CAMPAIGN", "campaign", cfg.campaignIdle, cfg.campaignHover, false,
                    actionClickFor("campaign")));
            File lanI = cfg.lanIdle != null ? cfg.lanIdle : cfg.multiIdle;
            File lanH = cfg.lanIdle != null ? cfg.lanHover : cfg.multiHover;
            btnList.addView(buildMenuButton("LAN / MULTIPLAYER", "lan", lanI, lanH, false,
                    actionClickFor("lan")));
            btnList.addView(buildMenuButton("LOAD GAME", "load", cfg.loadGameIdle, cfg.loadGameHover, false,
                    actionClickFor("load")));
            btnList.addView(buildMenuButton("OPTIONS", "options", cfg.optionsIdle, cfg.optionsHover, false,
                    actionClickFor("options")));
            btnList.addView(buildMenuButton("EXIT", "exit", cfg.exitIdle, cfg.exitHover, false,
                    actionClickFor("exit")));
        }

        menuScroll.addView(btnList);
        sidebar.addView(menuScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams mwLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END);
        root.addView(menuWrap, mwLp);
    }

    private View.OnClickListener actionClickFor(String actionId) {
        if ("skirmish".equals(actionId)) {
            return v -> { playSfxButton(); showSkirmishLobby(); };
        }
        if ("campaign".equals(actionId)) {
            return v -> {
                playSfxButton();
                if (!cfg.campaigns.isEmpty()) showCampaignView();
                else launchEngine(null, null, null, "campaign");
            };
        }
        if ("lan".equals(actionId)) {
            return v -> { playSfxButton(); showLanLobby(false); };
        }
        if ("cncnet".equals(actionId)) {
            return v -> { playSfxButton(); showLanLobby(true); };
        }
        if ("load".equals(actionId)) {
            return v -> { playSfxButton(); launchEngine(null, null, null, "load"); };
        }
        if ("options".equals(actionId)) {
            return v -> { playSfxButton(); showOptionsView(); };
        }
        if ("extras".equals(actionId) || "credits".equals(actionId)) {
            return v -> { playSfxButton(); showExtrasDialog(); };
        }
        if ("exit".equals(actionId)) {
            return v -> { playSfxReturn(); finish(); };
        }
        return null;
    }

    private View buildAdaptedMenuButton(ModShellConfig.MenuButtonEntry mb, boolean primary,
                                        View.OnClickListener onClick) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpUi(46));
        lp.bottomMargin = dp(7);
        if (mb.idlePng != null) {
            Bitmap bIdle = decodeBounded(mb.idlePng, 512);
            Bitmap bHover = mb.hoverPng != null ? decodeBounded(mb.hoverPng, 512) : bIdle;
            if (bIdle != null) {
                // Use crisp native mod button texture directly without bulky wrapper borders.
                int bw = Math.max(1, bIdle.getWidth());
                int bh = Math.max(1, bIdle.getHeight());
                float aspect = (float) bw / (float) bh;
                if (aspect >= 1.8f) {
                    ImageView iv = new ImageView(this);
                    iv.setLayoutParams(lp);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setAdjustViewBounds(true);
                    iv.setClickable(true);
                    iv.setFocusable(true);
                    StateListDrawable sld = new StateListDrawable();
                    if (bHover != null) {
                        sld.addState(new int[]{android.R.attr.state_pressed}, new BitmapDrawable(getResources(), bHover));
                        sld.addState(new int[]{android.R.attr.state_focused}, new BitmapDrawable(getResources(), bHover));
                    }
                    sld.addState(new int[]{}, new BitmapDrawable(getResources(), bIdle));
                    iv.setImageDrawable(sld);
                    iv.setOnClickListener(onClick);
                    return iv;
                }
                // Compact icon button (e.g. 24x24 extras button): pair icon with label cleanly.
                LinearLayout row = new LinearLayout(this);
                row.setLayoutParams(lp);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                row.setBackground(panelBg(170, 5, false));
                row.setClickable(true);
                row.setFocusable(true);
                ImageView icon = new ImageView(this);
                icon.setImageBitmap(bIdle);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
                ilp.rightMargin = dp(6);
                row.addView(icon, ilp);
                TextView tv = new TextView(this);
                tv.setText(mb.label);
                tv.setTextColor(rgb(cfg.labelColor, 255));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(tv);
                row.setOnClickListener(onClick);
                return row;
            }
        }
        return buildMenuButton(mb.label, mb.actionId, null, null, primary, onClick);
    }

    private View buildAdaptedExtraButton(final ModShellConfig.MenuButtonEntry ext) {
        View.OnClickListener click = v -> {
            playSfxButton();
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ext.url)));
            } catch (Throwable t) {
                Toast.makeText(this, "Cannot open " + ext.url, Toast.LENGTH_SHORT).show();
            }
        };
        if (ext.idlePng != null) {
            Bitmap bIdle = decodeBounded(ext.idlePng, 256);
            if (bIdle != null) {
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageBitmap(bIdle);
                iv.setClickable(true);
                iv.setFocusable(true);
                iv.setOnClickListener(click);
                return iv;
            }
        }
        TextView tv = new TextView(this);
        tv.setText(ext.label);
        tv.setTextColor(rgb(cfg.labelColor, 235));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(panelBg(175, 10, false));
        tv.setPadding(dp(8), dp(4), dp(8), dp(4));
        tv.setOnClickListener(click);
        return tv;
    }

    private View buildMenuButton(String label, String actionId, File idlePng, File hoverPng,
                                 boolean primary, View.OnClickListener onClick) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpUi(48));
        lp.bottomMargin = dp(10);

        if (idlePng != null) {
            Bitmap bIdle = decodeBounded(idlePng, 512);
            Bitmap bHover = hoverPng != null ? decodeBounded(hoverPng, 512) : bIdle;
            if (bIdle != null) {
                FrameLayout holder = new FrameLayout(this);
                holder.setLayoutParams(lp);
                holder.setBackground(panelBg(primary ? 200 : 140, 6, primary));
                holder.setPadding(dp(8), dp(6), dp(8), dp(6));
                holder.setClickable(true);
                holder.setFocusable(true);
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                StateListDrawable sld = new StateListDrawable();
                if (bHover != null) {
                    sld.addState(new int[]{android.R.attr.state_pressed}, new BitmapDrawable(getResources(), bHover));
                    sld.addState(new int[]{android.R.attr.state_focused}, new BitmapDrawable(getResources(), bHover));
                }
                sld.addState(new int[]{}, new BitmapDrawable(getResources(), bIdle));
                iv.setImageDrawable(sld);
                holder.addView(iv, matchParent());
                holder.setOnClickListener(onClick);
                return holder;
            }
        }

        // Blank-frame theme or fallback styled button paired with procedural vector icon.
        LinearLayout row = new LinearLayout(this);
        row.setLayoutParams(lp);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), 0, dp(12), 0);
        row.setClickable(true);
        row.setFocusable(true);

        Bitmap fIdle = decodeBounded(cfg.buttonFrameIdle, 512);
        Bitmap fHover = decodeBounded(cfg.buttonFrameHover, 512);
        if (fIdle != null) {
            StateListDrawable sld = new StateListDrawable();
            if (fHover != null) {
                sld.addState(new int[]{android.R.attr.state_pressed}, new BitmapDrawable(getResources(), fHover));
            }
            sld.addState(new int[]{}, new BitmapDrawable(getResources(), fIdle));
            row.setBackground(sld);
        } else {
            row.setBackground(panelBg(primary ? 235 : 195, 6, primary));
        }

        Bitmap fbIcon = fallbackMenuIcon(actionId, 24);
        if (fbIcon != null) {
            ImageView icon = new ImageView(this);
            icon.setImageBitmap(fbIcon);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
            ilp.rightMargin = dp(10);
            row.addView(icon, ilp);
        }

        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextColor(rgb(cfg.labelColor, 255));
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(13));
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        if (fIdle != null) btn.setShadowLayer(4, 0, 1, 0xDD000000);
        row.addView(btn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(onClick);
        return row;
    }

    // ------------------------------------------------------------------
    // View 2: Full 3-Pane CnCNet-Style Skirmish Lobby
    // ------------------------------------------------------------------

    private void showSkirmishLobby() {
        viewMode = ViewMode.LOBBY;
        root.removeAllViews();

        Bitmap lBg = getLobbyBg();
        if (lBg != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(lBg);
            root.addView(bg, matchParent());
        } else {
            root.setBackgroundColor(rgb(cfg.bgColor, 255));
        }
        View scrim = new View(this);
        scrim.setBackgroundColor(0x9A000000);
        root.addView(scrim, matchParent());

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(outer, matchParent());

        // Header bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, 0, 0, dp(6));
        TextView hTitle = new TextView(this);
        hTitle.setText(cfg.title + " \u2014 Skirmish");
        hTitle.setTextColor(rgb(accentColor(), 255));
        hTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        hTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hTitle.setSingleLine(true);
        hTitle.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(hTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView modeLbl = smallLabel("Mode: ");
        topBar.addView(modeLbl);
        Spinner modeSpinner = styledSpinner(cfg.gameModes);
        int mi = cfg.gameModes.indexOf(selectedMode);
        if (mi >= 0) modeSpinner.setSelection(mi);
        modeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                selectedMode = cfg.gameModes.get(pos);
                refreshMapList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> p) {
            }
        });
        topBar.addView(modeSpinner, new LinearLayout.LayoutParams(dp(150), dp(32)));
        outer.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 3-pane body
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        outer.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // LEFT PANE: Map search + map list (~28%)
        LinearLayout leftPane = new LinearLayout(this);
        leftPane.setOrientation(LinearLayout.VERTICAL);
        leftPane.setBackground(panelBg(210, 6, false));
        leftPane.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.28f);
        lpLeft.rightMargin = dp(8);
        body.addView(leftPane, lpLeft);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText search = new EditText(this);
        search.setHint("Search maps\u2026");
        search.setHintTextColor(rgb(cfg.labelColor, 120));
        search.setTextColor(rgb(cfg.labelColor, 255));
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        search.setSingleLine(true);
        search.setBackground(panelBg(230, 4, false));
        search.setPadding(dp(8), dp(4), dp(8), dp(4));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                mapFilter = s.toString().trim().toLowerCase(Locale.ROOT);
                refreshMapList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        searchRow.addView(search, new LinearLayout.LayoutParams(0, dp(32), 1f));

        TextView randBtn = smallButton("RND", false, v -> {
            if (!filteredMaps.isEmpty()) {
                playSfxDrop();
                selectMap(filteredMaps.get(rng.nextInt(filteredMaps.size())));
            }
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(dp(46), dp(32));
        rLp.leftMargin = dp(4);
        searchRow.addView(randBtn, rLp);
        leftPane.addView(searchRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mapPlayerFilterBar = buildPlayerFilterBar(false);
        LinearLayout.LayoutParams pfbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pfbLp.topMargin = dp(4);
        leftPane.addView(mapPlayerFilterBar, pfbLp);

        mapCountView = smallLabel("");
        mapCountView.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(9));
        mapCountView.setTextColor(rgb(cfg.labelColor, 180));
        mapCountView.setPadding(dp(2), dp(2), dp(2), dp(2));
        leftPane.addView(mapCountView);

        mapListView = new ListView(this);
        mapListView.setDividerHeight(0);
        mapListView.setCacheColorHint(Color.TRANSPARENT);
        mapListView.setFastScrollEnabled(true);
        mapListAdapter = new BaseAdapter() {
            @Override public int getCount() { return filteredMaps.size(); }
            @Override public Object getItem(int pos) { return filteredMaps.get(pos); }
            @Override public long getItemId(int pos) { return pos; }
            @Override public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (convert instanceof TextView) ? (TextView) convert : new TextView(ModShellActivity.this);
                ModShellConfig.MapEntry m = filteredMaps.get(pos);
                tv.setText("[" + m.maxPlayers + "] " + m.name);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(11));
                tv.setPadding(dp(8), dpUi(6), dp(8), dpUi(6));
                boolean isSel = (selectedMap == m);
                tv.setTextColor(rgb(isSel ? accentColor() : cfg.labelColor, 255));
                tv.setBackgroundColor(isSel ? rgb(accentColor(), 48) : Color.TRANSPARENT);
                return tv;
            }
        };
        mapListView.setAdapter(mapListAdapter);
        mapListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < filteredMaps.size()) {
                selectMap(filteredMaps.get(position));
            }
        });
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        msLp.topMargin = dp(2);
        leftPane.addView(mapListView, msLp);

        // CENTER PANE: Players / AI slots (~42%)
        LinearLayout centerPane = new LinearLayout(this);
        centerPane.setOrientation(LinearLayout.VERTICAL);
        centerPane.setBackground(panelBg(210, 6, false));
        centerPane.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams lpCenter = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.42f);
        lpCenter.rightMargin = dp(8);
        body.addView(centerPane, lpCenter);

        centerPane.addView(buildSlotHeader());
        ScrollView slotScroll = new ScrollView(this);
        LinearLayout slotList = new LinearLayout(this);
        slotList.setOrientation(LinearLayout.VERTICAL);
        for (int s = 0; s < 8; ++s) {
            View row = buildSlotRow(s);
            slotRows[s] = row;
            slotList.addView(row);
        }
        slotScroll.addView(slotList);
        centerPane.addView(slotScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // RIGHT PANE: Map preview + Core & Dynamic GameOptions (~30%)
        LinearLayout rightPane = new LinearLayout(this);
        rightPane.setOrientation(LinearLayout.VERTICAL);
        rightPane.setBackground(panelBg(210, 6, false));
        rightPane.setPadding(dp(8), dp(8), dp(8), dp(8));
        body.addView(rightPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.30f));

        FrameLayout previewFrame = new FrameLayout(this);
        previewFrame.setBackgroundColor(0x99000000);
        mapPreviewView = new MapPlacementPreviewView(false);
        previewFrame.addView(mapPreviewView, matchParent());

        TextView expandHint = new TextView(this);
        expandHint.setText("\u2922 PLACE");
        expandHint.setTextColor(rgb(cfg.labelColor, 240));
        expandHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        expandHint.setTypeface(Typeface.DEFAULT_BOLD);
        expandHint.setPadding(dp(5), dp(2), dp(5), dp(2));
        expandHint.setBackground(panelBg(210, 3, true));
        expandHint.setOnClickListener(v -> { playSfxButton(); showFullscreenPlacementDialog(); });
        FrameLayout.LayoutParams ehLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        ehLp.topMargin = dp(3);
        ehLp.rightMargin = dp(3);
        previewFrame.addView(expandHint, ehLp);

        rightPane.addView(previewFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(122)));

        mapTitleView = new TextView(this);
        mapTitleView.setTextColor(rgb(cfg.labelColor, 255));
        mapTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mapTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        mapTitleView.setSingleLine(true);
        mapTitleView.setEllipsize(TextUtils.TruncateAt.END);
        mapTitleView.setPadding(0, dp(4), 0, 0);
        rightPane.addView(mapTitleView);

        mapMetaView = smallLabel("");
        mapMetaView.setPadding(0, 0, 0, dp(4));
        rightPane.addView(mapMetaView);

        ScrollView optScroll = new ScrollView(this);
        LinearLayout optList = new LinearLayout(this);
        optList.setOrientation(LinearLayout.VERTICAL);
        buildOptionsControls(optList);
        optScroll.addView(optList);
        rightPane.addView(optScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // BOTTOM BAR: Back & Launch Game
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(0, dp(8), 0, 0);

        TextView backBtn = smallButton("BACK", false, v -> {
            playSfxReturn();
            saveLobbyPrefs();
            showMainMenu();
        });
        bottomBar.addView(backBtn, new LinearLayout.LayoutParams(dp(120), dp(42)));

        View spacer = new View(this);
        bottomBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView launchBtn = smallButton("LAUNCH GAME", true, v -> onLaunchClicked());
        bottomBar.addView(launchBtn, new LinearLayout.LayoutParams(dp(190), dp(42)));

        outer.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // The player's last lobby setup (CnCNet's SaveSkirmishGameOptions): slots and options
        // first, then the map (selectMap closes the slots the map cannot hold).
        restoreLobbyPrefs();
        if (selectedMap == null) {
            String savedMap = prefs().getString("map", "");
            for (ModShellConfig.MapEntry m : cfg.maps) {
                if (m.key.equals(savedMap)) {
                    selectedMap = m;
                    break;
                }
            }
        }
        refreshMapList();
        if (selectedMap != null) selectMap(selectedMap);
    }

    private SharedPreferences prefs() {
        String key = cfg != null ? cfg.modDir.getAbsolutePath() : "default";
        return getSharedPreferences("modshell_" + Integer.toHexString(key.hashCode()), MODE_PRIVATE);
    }

    private static int pos(Spinner sp) {
        return sp != null ? sp.getSelectedItemPosition() : 0;
    }

    private static void setPos(Spinner sp, int pos) {
        if (sp != null && pos >= 0 && pos < sp.getCount()) sp.setSelection(pos);
    }

    private void saveLobbyPrefs() {
        if (cfg == null || creditsSpinner == null) return;
        SharedPreferences.Editor e = prefs().edit();
        e.putString("mode", selectedMode);
        e.putString("map", selectedMap != null ? selectedMap.key : "");
        if (playerNameEdit != null) e.putString("name", playerNameEdit.getText().toString());
        for (int s = 0; s < 8; ++s) {
            if (s > 0) e.putInt("diff" + s, pos(diffSpinners[s]));
            e.putInt("side" + s, pos(sideSpinners[s]));
            e.putInt("color" + s, pos(colorSpinners[s]));
            e.putInt("start" + s, pos(startSpinners[s]));
            e.putInt("team" + s, pos(teamSpinners[s]));
        }
        e.putInt("credits", pos(creditsSpinner));
        e.putInt("units", pos(unitsSpinner));
        e.putInt("speed", pos(speedSpinner));
        e.putBoolean("short", cbShortGame.isChecked());
        e.putBoolean("sw", cbSuperweapons.isChecked());
        e.putBoolean("mcv", cbMcvRepacks.isChecked());
        e.putBoolean("crates", cbCrates.isChecked());
        e.putBoolean("ally", cbBuildOffAlly.isChecked());
        e.putBoolean("bases", cbBases.isChecked());
        for (Map.Entry<String, CheckBox> c : dynamicChecks.entrySet()) {
            e.putBoolean("chk:" + c.getKey(), c.getValue().isChecked());
        }
        for (Map.Entry<String, Spinner> d : dynamicDropdowns.entrySet()) {
            e.putInt("dd:" + d.getKey(), pos(d.getValue()));
        }
        e.putBoolean("saved", true);
        e.apply();
    }

    private void restoreLobbyPrefs() {
        SharedPreferences p = prefs();
        if (!p.getBoolean("saved", false)) return;
        String name = p.getString("name", "");
        if (playerNameEdit != null && !name.trim().isEmpty()) playerNameEdit.setText(name);
        for (int s = 0; s < 8; ++s) {
            if (s > 0) setPos(diffSpinners[s], p.getInt("diff" + s, pos(diffSpinners[s])));
            setPos(sideSpinners[s], p.getInt("side" + s, 0));
            setPos(colorSpinners[s], p.getInt("color" + s, 0));
            setPos(startSpinners[s], p.getInt("start" + s, 0));
            setPos(teamSpinners[s], p.getInt("team" + s, 0));
        }
        setPos(creditsSpinner, p.getInt("credits", pos(creditsSpinner)));
        setPos(unitsSpinner, p.getInt("units", pos(unitsSpinner)));
        setPos(speedSpinner, p.getInt("speed", pos(speedSpinner)));
        cbShortGame.setChecked(p.getBoolean("short", cbShortGame.isChecked()));
        cbSuperweapons.setChecked(p.getBoolean("sw", cbSuperweapons.isChecked()));
        cbMcvRepacks.setChecked(p.getBoolean("mcv", cbMcvRepacks.isChecked()));
        cbCrates.setChecked(p.getBoolean("crates", cbCrates.isChecked()));
        cbBuildOffAlly.setChecked(p.getBoolean("ally", cbBuildOffAlly.isChecked()));
        cbBases.setChecked(p.getBoolean("bases", cbBases.isChecked()));
        for (Map.Entry<String, CheckBox> c : dynamicChecks.entrySet()) {
            c.getValue().setChecked(p.getBoolean("chk:" + c.getKey(), c.getValue().isChecked()));
        }
        for (Map.Entry<String, Spinner> d : dynamicDropdowns.entrySet()) {
            setPos(d.getValue(), p.getInt("dd:" + d.getKey(), pos(d.getValue())));
        }
    }

    private View buildSlotHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(2), 0, dp(2), dp(4));
        row.addView(headerCell("PLAYER / AI", 0.24f));
        row.addView(headerCell("FACTION", 0.31f));
        row.addView(headerCell("COLOR", 0.21f));
        row.addView(headerCell("POS", 0.12f));
        row.addView(headerCell("TM", 0.12f));
        return row;
    }

    private TextView headerCell(String text, float weight) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(rgb(accentColor(), 225));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(9));
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight));
        return tv;
    }

    private View buildSlotRow(int slot) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpUi(36));
        rlp.bottomMargin = dp(4);
        row.setLayoutParams(rlp);

        View colorBar = new View(this);
        colorBar.setBackgroundColor(0xFF707880);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(dp(4), dpUi(30));
        cbLp.rightMargin = dp(3);
        row.addView(colorBar, cbLp);
        slotColorBars[slot] = colorBar;

        if (slot == 0) {
            playerNameEdit = new EditText(this);
            playerNameEdit.setText("Commander");
            playerNameEdit.setTextColor(rgb(cfg.labelColor, 255));
            playerNameEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            playerNameEdit.setSingleLine(true);
            playerNameEdit.setIncludeFontPadding(false);
            playerNameEdit.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            playerNameEdit.setBackground(panelBg(235, 3, true));
            playerNameEdit.setPadding(dp(5), 0, dp(5), 0);
            row.addView(playerNameEdit, weightLp(0.24f, dp(32)));
        } else {
            List<String> diffs = new ArrayList<>();
            for (String d : AI_DIFF_LABELS) diffs.add(d);
            Spinner sp = styledSpinner(diffs);
            sp.setSelection(slot == 1 ? 2 : 0); // Slot 1 = Medium AI by default
            diffSpinners[slot] = sp;
            row.addView(sp, weightLp(0.24f, dp(32)));
        }

        List<String> sideNames = new ArrayList<>();
        sideNames.add("Random");
        for (ModShellConfig.SideEntry s : cfg.sides) sideNames.add(s.name);
        Spinner sideSp = factionSpinner(sideNames);
        sideSpinners[slot] = sideSp;
        row.addView(sideSp, weightLp(0.31f, dp(32)));

        List<String> colorNames = new ArrayList<>();
        colorNames.add("Rnd");
        for (ModShellConfig.ColorEntry c : cfg.colors) colorNames.add(c.name);
        Spinner colSp = colorSpinner(colorNames);
        colorSpinners[slot] = colSp;
        row.addView(colSp, weightLp(0.21f, dp(32)));

        List<String> starts = new ArrayList<>();
        starts.add("-");
        for (int i = 1; i <= 8; ++i) starts.add(String.valueOf(i));
        Spinner startSp = styledSpinner(starts, true);
        startSpinners[slot] = startSp;
        row.addView(startSp, weightLp(0.12f, dp(32)));

        List<String> teams = new ArrayList<>();
        for (String t : TEAM_LABELS) teams.add(t);
        Spinner teamSp = styledSpinner(teams, true);
        teamSpinners[slot] = teamSp;
        row.addView(teamSp, weightLp(0.12f, dp(32)));

        AdapterView.OnItemSelectedListener refreshPins = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                updateSlotColorBar(slot);
                refreshPlacementPreviews();
            }

            @Override
            public void onNothingSelected(AdapterView<?> p) {
            }
        };
        if (diffSpinners[slot] != null) diffSpinners[slot].setOnItemSelectedListener(refreshPins);
        colSp.setOnItemSelectedListener(refreshPins);
        startSp.setOnItemSelectedListener(refreshPins);

        return row;
    }

    private LinearLayout.LayoutParams weightLp(float weight, int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, weight);
        lp.rightMargin = dp(2);
        return lp;
    }

    private void buildOptionsControls(LinearLayout parent) {
        dynamicChecks.clear();
        dynamicDropdowns.clear();

        List<String> creditLabels = new ArrayList<>();
        for (int c : CREDIT_STEPS) creditLabels.add(String.valueOf(c));
        creditsSpinner = addLabeledSpinner(parent, "Credits", creditLabels, 3); // 10000

        List<String> unitLabels = new ArrayList<>();
        for (int u = 0; u <= 10; ++u) unitLabels.add(String.valueOf(u));
        unitsSpinner = addLabeledSpinner(parent, "Start Units", unitLabels, 0);

        List<String> speeds = new ArrayList<>();
        for (String s : SPEED_LABELS) speeds.add(s);
        speedSpinner = addLabeledSpinner(parent, "Speed", speeds, 1); // Faster

        cbShortGame = addCheck(parent, "Short Game", true);
        cbSuperweapons = addCheck(parent, "Superweapons", true);
        cbMcvRepacks = addCheck(parent, "MCV Repacks", true);
        cbCrates = addCheck(parent, "Crates Appear", false);
        cbBuildOffAlly = addCheck(parent, "Build Off Ally", true);
        cbBases = addCheck(parent, "Start With MCV", true);

        if (!cfg.checkOptions.isEmpty() || !cfg.dropDownOptions.isEmpty()) {
            TextView hdr = new TextView(this);
            hdr.setText("MOD OPTIONS");
            hdr.setTextColor(rgb(accentColor(), 225));
            hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            hdr.setTypeface(Typeface.DEFAULT_BOLD);
            hdr.setPadding(0, dp(6), 0, dp(2));
            parent.addView(hdr);

            for (ModShellConfig.DropDownOption dd : cfg.dropDownOptions) {
                Spinner sp = addLabeledSpinner(parent, dd.label, dd.itemLabels, dd.defaultIndex);
                dynamicDropdowns.put(dd.id, sp);
            }
            for (ModShellConfig.CheckOption co : cfg.checkOptions) {
                CheckBox cb = addCheck(parent, co.text, co.defaultChecked);
                dynamicChecks.put(co.id, cb);
            }
        }
    }

    private Spinner addLabeledSpinner(LinearLayout parent, String label, List<String> items, int defIdx) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
        rlp.bottomMargin = dp(3);
        TextView tv = smallLabel(label);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.46f));
        Spinner sp = styledSpinner(items);
        if (defIdx >= 0 && defIdx < items.size()) sp.setSelection(defIdx);
        row.addView(sp, new LinearLayout.LayoutParams(0, dp(30), 0.54f));
        parent.addView(row, rlp);
        return sp;
    }

    private CheckBox addCheck(LinearLayout parent, String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setChecked(checked);
        cb.setTextColor(rgb(cfg.labelColor, 240));
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(10));
        cb.setSingleLine(true);
        cb.setEllipsize(TextUtils.TruncateAt.END);
        parent.addView(cb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpUi(26)));
        return cb;
    }

    private LinearLayout buildPlayerFilterBar(final boolean forLan) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int[] vals = {0, 2, 3, 4, 6, 8};
        String[] labels = {"ALL", "2P", "3P", "4P", "6P", "8P"};
        for (int i = 0; i < vals.length; ++i) {
            final int val = vals[i];
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTag(val);
            chip.setGravity(Gravity.CENTER);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(9));
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setPadding(dp(2), dpUi(3), dp(2), dpUi(3));
            chip.setOnClickListener(v -> {
                playSfxDrop();
                if (forLan) {
                    lanPlayersFilter = val;
                    updatePlayerFilterBar(bar, lanPlayersFilter);
                    renderLanWaitingMapList(true);
                } else {
                    selectedPlayersFilter = val;
                    updatePlayerFilterBar(bar, selectedPlayersFilter);
                    refreshMapList();
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) clp.leftMargin = dp(2);
            bar.addView(chip, clp);
        }
        updatePlayerFilterBar(bar, forLan ? lanPlayersFilter : selectedPlayersFilter);
        return bar;
    }

    private void updatePlayerFilterBar(LinearLayout bar, int activeVal) {
        if (bar == null) return;
        for (int i = 0; i < bar.getChildCount(); ++i) {
            View child = bar.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tv = (TextView) child;
            int v = (tv.getTag() instanceof Integer) ? (Integer) tv.getTag() : 0;
            boolean active = (v == activeVal);
            tv.setTextColor(rgb(active ? 0xFFFFFF : cfg.labelColor, active ? 255 : 210));
            tv.setBackground(panelBg(active ? 230 : 140, 3, active));
        }
    }

    private void refreshMapList() {
        if (mapListAdapter == null) return;
        filteredMaps.clear();
        for (ModShellConfig.MapEntry m : cfg.maps) {
            if (selectedPlayersFilter > 0 && m.maxPlayers != selectedPlayersFilter) continue;
            if (!mapFilter.isEmpty() && !m.name.toLowerCase(Locale.ROOT).contains(mapFilter)) continue;
            boolean modeOk = m.gameModes.isEmpty() || selectedMode.isEmpty()
                    || "All Maps".equalsIgnoreCase(selectedMode);
            if (!modeOk) {
                for (String gm : m.gameModes) {
                    if (gm.equalsIgnoreCase(selectedMode)) {
                        modeOk = true;
                        break;
                    }
                }
            }
            if (modeOk) filteredMaps.add(m);
        }

        if (mapCountView != null) {
            mapCountView.setText(filteredMaps.size() + " / " + cfg.maps.size() + " maps");
        }

        if (selectedMap != null && !filteredMaps.contains(selectedMap)) {
            selectedMap = null;
        }
        mapListAdapter.notifyDataSetChanged();

        if (selectedMap == null && !filteredMaps.isEmpty()) {
            selectMap(filteredMaps.get(0));
        } else if (filteredMaps.isEmpty()) {
            loadPreviewAsync(null);
            if (mapTitleView != null) mapTitleView.setText("No maps found");
            if (mapMetaView != null) mapMetaView.setText("");
        } else if (mapListView != null) {
            int idx = filteredMaps.indexOf(selectedMap);
            if (idx >= 0) mapListView.setSelection(idx);
        }
    }

    private void selectMap(ModShellConfig.MapEntry m) {
        selectedMap = m;
        if (mapTitleView != null) mapTitleView.setText(m.name);
        if (mapMetaView != null) {
            String meta = m.maxPlayers + " players";
            if (!m.author.isEmpty()) meta += " \u2022 " + m.author;
            mapMetaView.setText(meta);
        }
        for (int s = 0; s < 8; ++s) {
            if (slotRows[s] != null) {
                slotRows[s].setAlpha(s < m.maxPlayers ? 1.0f : 0.42f);
                slotRows[s].setEnabled(s < m.maxPlayers);
                if (s >= m.maxPlayers && diffSpinners[s] != null) {
                    diffSpinners[s].setSelection(0);
                }
            }
            if (startSpinners[s] != null && startSpinners[s].getSelectedItemPosition() > m.maxPlayers) {
                startSpinners[s].setSelection(0);
            }
        }
        loadPreviewAsync(m.previewPng);
        refreshMapListSelectionColors();
    }

    private String extensionHashSalt() {
        Map<String, String> st = readKeyValues(launcherSettingsFile());
        String ph = "off".equals(st.get("ext_phobos")) ? "0" : "1";
        String ar = "off".equals(st.get("ext_ares")) ? "0" : "1";
        return "build=" + BuildConfig.VERSION_CODE + ",engine=" + BuildConfig.RA2_BUILD_MODE
                + ",phobos=" + ph + ",ares=" + ar;
    }

    private void loadPreviewAsync(final File previewFile) {
        final int gen = ++previewLoadGen;
        recyclePreview();
        if (previewFile == null) return;
        new Thread(() -> {
            final Bitmap bmp = decodeBounded(previewFile, 1024);
            mainHandler.post(() -> {
                if (gen != previewLoadGen || isFinishing() || isDestroyed()) {
                    if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                    return;
                }
                previewBmp = bmp;
                refreshPlacementPreviews();
            });
        }, "MapPreviewDecode").start();
    }

    private void refreshMapListSelectionColors() {
        if (mapListAdapter != null) mapListAdapter.notifyDataSetChanged();
    }

    private void onLaunchClicked() {
        if (selectedMap == null) {
            Toast.makeText(this, "Select a map first", Toast.LENGTH_SHORT).show();
            return;
        }
        ModShellConfig.LaunchRequest req = new ModShellConfig.LaunchRequest();
        req.mapPath = selectedMap.filePath;
        String pname = playerNameEdit != null ? playerNameEdit.getText().toString().trim() : "Commander";
        req.playerName = pname.isEmpty() ? "Commander" : pname;

        req.playerSide = pickSideIndex(sideSpinners[0]);
        req.playerColor = pickColorIndex(colorSpinners[0]);
        req.playerColorName = pickColorName(colorSpinners[0]);
        req.mpColorCount = cfg.colors.size();
        req.playerStart = pickStart(startSpinners[0]);
        req.playerTeam = pickTeam(teamSpinners[0]);

        for (int s = 1; s < 8; ++s) {
            int dPos = diffSpinners[s] != null ? diffSpinners[s].getSelectedItemPosition() : 0;
            req.aiDiff[s] = (dPos >= 0 && dPos < AI_DIFF_CODES.length) ? AI_DIFF_CODES[dPos] : -1;
            req.aiSide[s] = pickSideIndex(sideSpinners[s]);
            req.aiColor[s] = pickColorIndex(colorSpinners[s]);
            req.aiColorName[s] = pickColorName(colorSpinners[s]);
            req.aiStart[s] = pickStart(startSpinners[s]);
            req.aiTeam[s] = pickTeam(teamSpinners[s]);
        }

        int cPos = creditsSpinner.getSelectedItemPosition();
        req.credits = (cPos >= 0 && cPos < CREDIT_STEPS.length) ? CREDIT_STEPS[cPos] : 10000;
        req.unitCount = Math.max(0, Math.min(10, unitsSpinner.getSelectedItemPosition()));
        req.gameSpeed = Math.max(0, Math.min(6, speedSpinner.getSelectedItemPosition()));
        req.shortGame = cbShortGame.isChecked();
        req.superweapons = cbSuperweapons.isChecked();
        req.mcvRepacks = cbMcvRepacks.isChecked();
        req.crates = cbCrates.isChecked();
        req.buildOffAlly = cbBuildOffAlly.isChecked();
        req.bases = cbBases.isChecked();

        // Keep the on-device stress harness deterministic and ensure its two
        // houses are opponents even when the user's saved lobby sides match.
        if (BuildConfig.DEBUG && debugBenchEnv != null && !debugBenchEnv.isEmpty()
                && cfg.sides.size() >= 2) {
            req.playerSide = cfg.sides.get(0).internalIndex;
            req.playerStart = 0;
            req.playerTeam = -1;
            req.credits = 10000;
            req.unitCount = 0;
            for (int s = 1; s < 8; ++s) {
                req.aiDiff[s] = -1;
                req.aiSide[s] = -2;
                req.aiStart[s] = -2;
                req.aiTeam[s] = -1;
            }
            req.aiDiff[1] = 1;
            req.aiSide[1] = cfg.sides.get(1).internalIndex;
            req.aiStart[1] = 1;
        }

        for (Map.Entry<String, CheckBox> e : dynamicChecks.entrySet()) {
            req.modOptions.put(e.getKey(), e.getValue().isChecked() ? "true" : "false");
        }
        for (Map.Entry<String, Spinner> e : dynamicDropdowns.entrySet()) {
            req.modOptions.put(e.getKey(), String.valueOf(Math.max(0, e.getValue().getSelectedItemPosition())));
        }

        File outDir = getExternalFilesDir(null);
        if (outDir == null) outDir = getFilesDir();
        if (!outDir.isDirectory()) outDir.mkdirs();
        File launchFile = new File(outDir, "mod_skirmish_launch.ini");
        saveLobbyPrefs();
        try (FileOutputStream fos = new FileOutputStream(launchFile)) {
            fos.write(ModShellConfig.formatLaunchIni(req).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Toast.makeText(this, "Could not write skirmish config: " + e.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        playSfxLaunch();
        ModShellConfig.LoadingPayload lp = buildSkirmishLoadingPayload(req);
        launchEngine(launchFile.getAbsolutePath(), ModShellConfig.launchMode(selectedMap, selectedMode),
                ModShellConfig.formatGameOptionsEnv(req.modOptions), null, -1, null, null, null, lp);
    }

    // ------------------------------------------------------------------
    // View 4: Native Mod-Themed Campaign Browser
    // ------------------------------------------------------------------

    private void showCampaignView() {
        viewMode = ViewMode.CAMPAIGN;
        root.removeAllViews();

        Bitmap bgBmp = getCampaignBg();
        if (bgBmp != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(bgBmp);
            root.addView(bg, matchParent());
        } else {
            root.setBackgroundColor(rgb(cfg.bgColor, 255));
        }
        View scrim = new View(this);
        scrim.setBackgroundColor(0xAD000000);
        root.addView(scrim, matchParent());

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(outer, matchParent());

        TextView header = new TextView(this);
        header.setText(cfg.title + " \u2014 Campaign");
        header.setTextColor(rgb(accentColor(), 255));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, 0, 0, dp(8));
        outer.addView(header);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        outer.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Left pane: grouped mission list with faction badges
        LinearLayout leftPane = makeOptionPane();
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.44f);
        lpLeft.rightMargin = dp(8);
        body.addView(leftPane, lpLeft);
        ScrollView listScroll = new ScrollView(this);
        LinearLayout missionList = new LinearLayout(this);
        missionList.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(missionList);
        leftPane.addView(listScroll, matchParent());

        // Right pane: mission briefing + difficulty/speed controls
        LinearLayout rightPane = makeOptionPane();
        body.addView(rightPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.56f));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mBadge = new ImageView(this);
        mBadge.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(dp(34), dp(22));
        mbLp.rightMargin = dp(8);
        titleRow.addView(mBadge, mbLp);
        TextView mTitle = new TextView(this);
        mTitle.setTextColor(rgb(accentColor(), 255));
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mTitle.setTypeface(Typeface.DEFAULT_BOLD);
        mTitle.setSingleLine(true);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(mTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rightPane.addView(titleRow);

        TextView mMeta = smallLabel("");
        mMeta.setPadding(0, dp(2), 0, dp(6));
        rightPane.addView(mMeta);

        ScrollView briefScroll = new ScrollView(this);
        TextView mBrief = new TextView(this);
        mBrief.setTextColor(rgb(cfg.labelColor, 235));
        mBrief.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mBrief.setLineSpacing(dp(2), 1.0f);
        briefScroll.addView(mBrief);
        rightPane.addView(briefScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View cDiv = new View(this);
        cDiv.setBackgroundColor(rgb(cfg.panelBorderColor, 120));
        LinearLayout.LayoutParams cdvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        cdvLp.topMargin = dp(8);
        cdvLp.bottomMargin = dp(6);
        rightPane.addView(cDiv, cdvLp);

        LinearLayout launchOptsRow = new LinearLayout(this);
        launchOptsRow.setOrientation(LinearLayout.HORIZONTAL);
        launchOptsRow.setGravity(Gravity.CENTER_VERTICAL);
        launchOptsRow.addView(smallLabel("Difficulty: "));
        Spinner diffSp = styledSpinner(Arrays.asList("Easy / Casual", "Normal", "Hard / Mental"));
        setPos(diffSp, clampInt(prefs().getInt("camp_diff", 1), 0, 2));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        dLp.rightMargin = dp(10);
        launchOptsRow.addView(diffSp, dLp);
        launchOptsRow.addView(smallLabel("Speed: "));
        Spinner campSpeedSp = styledSpinner(Arrays.asList(SPEED_LABELS));
        setPos(campSpeedSp, clampInt(prefs().getInt("camp_speed", 1), 0, SPEED_LABELS.length - 1));
        launchOptsRow.addView(campSpeedSp, new LinearLayout.LayoutParams(0, dp(32), 0.9f));
        rightPane.addView(launchOptsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ModShellConfig.CampaignEntry firstMission = null;
        selectedCampaign = null;
        final List<LinearLayout> itemRows = new ArrayList<>();
        final List<TextView> itemViews = new ArrayList<>();
        final List<ModShellConfig.CampaignEntry> itemEntries = new ArrayList<>();
        for (ModShellConfig.CampaignEntry entry : cfg.campaigns) {
            if (entry.isHeader) {
                TextView hdr = new TextView(this);
                hdr.setText(entry.title);
                hdr.setTextColor(rgb(accentColor(), 230));
                hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                hdr.setTypeface(Typeface.DEFAULT_BOLD);
                hdr.setPadding(dp(6), dp(8), dp(6), dp(3));
                missionList.addView(hdr);
                continue;
            }
            if (firstMission == null) firstMission = entry;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(5), dp(8), dp(5));

            Bitmap badgeBmp = sideBadgeBitmap(campaignSidePos(entry));
            if (badgeBmp != null) {
                ImageView biv = new ImageView(this);
                biv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                biv.setImageBitmap(badgeBmp);
                LinearLayout.LayoutParams bilp = new LinearLayout.LayoutParams(dp(24), dp(15));
                bilp.rightMargin = dp(7);
                row.addView(biv, bilp);
            }

            TextView tv = new TextView(this);
            tv.setText(entry.title);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setTextColor(rgb(cfg.labelColor, 245));
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            itemRows.add(row);
            itemViews.add(tv);
            itemEntries.add(entry);
            row.setOnClickListener(v -> {
                playSfxDrop();
                selectedCampaign = entry;
                for (int i = 0; i < itemRows.size(); ++i) {
                    boolean sel = (itemEntries.get(i) == entry);
                    itemViews.get(i).setTextColor(rgb(sel ? accentColor() : cfg.labelColor, 255));
                    itemRows.get(i).setBackgroundColor(sel ? rgb(accentColor(), 48) : Color.TRANSPARENT);
                }
                Bitmap curBadge = sideBadgeBitmap(campaignSidePos(entry));
                if (curBadge != null) {
                    mBadge.setImageBitmap(curBadge);
                    mBadge.setVisibility(View.VISIBLE);
                } else {
                    mBadge.setVisibility(View.GONE);
                }
                mTitle.setText(entry.title);
                String meta = entry.scenario;
                if (!entry.sideName.isEmpty()) meta = entry.sideName + " \u2022 " + meta;
                mMeta.setText(meta);
                mBrief.setText(entry.description.isEmpty() ? "No briefing text provided." : entry.description);
            });
            missionList.addView(row);
        }
        if (firstMission != null && !itemRows.isEmpty()) {
            itemRows.get(0).performClick();
        }

        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(0, dp(8), 0, 0);
        bottomBar.addView(smallButton("BACK", false, v -> {
            playSfxReturn();
            showMainMenu();
        }), new LinearLayout.LayoutParams(dp(110), dp(42)));
        bottomBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView classicCampBtn = smallButton("CLASSIC CAMPAIGN", false, v -> {
            playSfxLaunch();
            launchEngine(null, null, null, "campaign");
        });
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(dp(170), dp(42));
        ccLp.rightMargin = dp(8);
        bottomBar.addView(classicCampBtn, ccLp);

        bottomBar.addView(smallButton("PLAY MISSION", true, v -> {
            if (selectedCampaign == null || selectedCampaign.scenario.isEmpty()) {
                Toast.makeText(this, "Select a mission first", Toast.LENGTH_SHORT).show();
                return;
            }
            int d = clampInt(pos(diffSp), 0, 2);
            int sp = clampInt(pos(campSpeedSp), 0, SPEED_LABELS.length - 1);
            prefs().edit().putInt("camp_diff", d).putInt("camp_speed", sp).apply();
            ModShellConfig.CampaignLaunchRequest req = new ModShellConfig.CampaignLaunchRequest();
            req.scenario = selectedCampaign.scenario;
            req.difficulty = d;
            req.gameSpeed = sp;
            req.buildOffAlly = selectedCampaign.buildOffAlly;
            File outDir = getExternalFilesDir(null);
            if (outDir == null) outDir = getFilesDir();
            if (!outDir.isDirectory()) outDir.mkdirs();
            File launchFile = new File(outDir, "mod_campaign_launch.ini");
            try (FileOutputStream fos = new FileOutputStream(launchFile)) {
                fos.write(ModShellConfig.formatCampaignLaunchIni(req).getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Toast.makeText(this, "Could not write campaign config: " + e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            playSfxLaunch();
            ModShellConfig.LoadingPayload lp = buildCampaignLoadingPayload(selectedCampaign, d, sp);
            launchEngineCampaign(launchFile.getAbsolutePath(), selectedCampaign.title, lp);
        }), new LinearLayout.LayoutParams(dp(175), dp(42)));
        outer.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private ModShellConfig.LoadingPayload createBaseLoadingPayload(String mode) {
        ModShellConfig.LoadingPayload p = new ModShellConfig.LoadingPayload();
        p.mode = mode;
        p.modTitle = cfg.title != null ? cfg.title : "";
        p.bgColor = cfg.bgColor;
        p.accentColor = cfg.windowBorderColor;
        p.labelColor = cfg.labelColor;
        if (cfg.loadingBg != null && cfg.loadingBg.isFile()) {
            p.bgImagePath = cfg.loadingBg.getAbsolutePath();
        }
        if (cfg.logoPng != null && cfg.logoPng.isFile()) {
            p.logoImagePath = cfg.logoPng.getAbsolutePath();
        }
        return p;
    }

    private ModShellConfig.LoadingPayload buildCampaignLoadingPayload(
            ModShellConfig.CampaignEntry c, int diff, int speed) {
        ModShellConfig.LoadingPayload p = createBaseLoadingPayload("campaign");
        if (c != null) {
            p.missionTitle = c.title != null ? c.title : "";
            p.missionBrief = c.description != null ? c.description : "";
            p.missionSideName = c.sideName != null ? c.sideName : "";
            if (c.side >= 0) {
                for (ModShellConfig.SideEntry s : cfg.sides) {
                    if (s.internalIndex == c.side && s.iconPng != null && s.iconPng.isFile()) {
                        p.missionSideIconPath = s.iconPng.getAbsolutePath();
                        break;
                    }
                }
            }
        }
        String[] diffs = {"Easy", "Normal", "Hard"};
        p.difficulty = diffs[clampInt(diff, 0, diffs.length - 1)];
        p.gameSpeed = SPEED_LABELS[clampInt(speed, 0, SPEED_LABELS.length - 1)];
        return p;
    }

    private void populateMapPayload(ModShellConfig.LoadingPayload p, ModShellConfig.MapEntry map, String modeName) {
        if (map == null) return;
        p.mapName = map.name != null ? map.name : "";
        p.mapAuthor = map.author != null ? map.author : "";
        p.gameMode = ModShellConfig.launchMode(map, modeName);
        p.maxPlayers = map.maxPlayers;
        if (map.previewPng != null && map.previewPng.isFile()) {
            p.mapPreviewPath = map.previewPng.getAbsolutePath();
        }
        for (int i = 0; i < 8; ++i) {
            p.waypointU[i] = map.waypointU[i];
            p.waypointV[i] = map.waypointV[i];
        }
    }

    private ModShellConfig.RosterSlot makeRosterSlot(String name, int sidePos, int colorPos,
                                                     int startPos, int teamPos, boolean isAi) {
        ModShellConfig.RosterSlot slot = new ModShellConfig.RosterSlot();
        slot.name = name != null ? name : "";
        slot.isAi = isAi;
        if (sidePos > 0 && sidePos - 1 < cfg.sides.size()) {
            ModShellConfig.SideEntry se = cfg.sides.get(sidePos - 1);
            slot.sideName = se.name;
            if (se.iconPng != null && se.iconPng.isFile()) {
                slot.sideIconPath = se.iconPng.getAbsolutePath();
            }
        } else {
            slot.sideName = "Random";
            if (cfg.randomSideIcon != null && cfg.randomSideIcon.isFile()) {
                slot.sideIconPath = cfg.randomSideIcon.getAbsolutePath();
            }
        }
        if (colorPos > 0 && colorPos - 1 < cfg.colors.size()) {
            slot.colorRgb = cfg.colors.get(colorPos - 1).rgb;
        } else {
            slot.colorRgb = cfg.windowBorderColor;
        }
        slot.startPos = startPos <= 0 ? -1 : (startPos - 1);
        slot.team = teamPos <= 0 ? -1 : (teamPos - 1);
        return slot;
    }

    private ModShellConfig.LoadingPayload buildSkirmishLoadingPayload(ModShellConfig.LaunchRequest req) {
        ModShellConfig.LoadingPayload p = createBaseLoadingPayload("skirmish");
        populateMapPayload(p, selectedMap, selectedMode);
        p.gameSpeed = SPEED_LABELS[clampInt(req.gameSpeed, 0, SPEED_LABELS.length - 1)];
        p.roster.add(makeRosterSlot(req.playerName, pos(sideSpinners[0]), pos(colorSpinners[0]),
                pos(startSpinners[0]), pos(teamSpinners[0]), false));
        for (int s = 1; s < 8; ++s) {
            int dPos = diffSpinners[s] != null ? diffSpinners[s].getSelectedItemPosition() : 0;
            if (dPos <= 0 || dPos >= AI_DIFF_LABELS.length) continue;
            p.roster.add(makeRosterSlot(AI_DIFF_LABELS[dPos] + " AI",
                    pos(sideSpinners[s]), pos(colorSpinners[s]),
                    pos(startSpinners[s]), pos(teamSpinners[s]), true));
        }
        return p;
    }

    private ModShellConfig.LoadingPayload buildLanLoadingPayload() {
        ModShellConfig.LoadingPayload p = createBaseLoadingPayload("lan");
        populateMapPayload(p, selectedMap, lanSettings.mode);
        p.gameSpeed = SPEED_LABELS[clampInt(lanSettings.gameSpeed, 0, SPEED_LABELS.length - 1)];
        for (int s = 0; s < 8; ++s) {
            LanLobbyProtocol.RoomSlot sl = lanSlots[s];
            if (sl == null) continue;
            if (sl.type == LanLobbyProtocol.SLOT_HOST || sl.type == LanLobbyProtocol.SLOT_HUMAN) {
                p.roster.add(makeRosterSlot(sl.name != null && !sl.name.isEmpty() ? sl.name : ("Player " + (s + 1)),
                        sl.sidePos, sl.colorPos, sl.startPos, sl.teamPos, false));
            } else if (sl.type == LanLobbyProtocol.SLOT_AI) {
                p.roster.add(makeRosterSlot(AI_DIFF_LABELS[clampInt(sl.aiDiff, 1, 3)] + " AI",
                        sl.sidePos, sl.colorPos, sl.startPos, sl.teamPos, true));
            }
        }
        return p;
    }

    private void launchEngineCampaign(String campaignLaunchPath, String missionTitle) {
        launchEngineCampaign(campaignLaunchPath, missionTitle, buildCampaignLoadingPayload(selectedCampaign, 1, 1));
    }

    private void launchEngineCampaign(String campaignLaunchPath, String missionTitle,
                                      ModShellConfig.LoadingPayload loadingPayload) {
        pauseMenuMusic();
        showLaunchOverlay("Loading " + (missionTitle != null && !missionTitle.isEmpty() ? missionTitle : "Mission") + "\u2026");

        Intent intent = new Intent(this, RA2Activity.class);
        intent.putExtra(RA2Activity.EXTRA_ANDROID_GAME, gameArg);
        intent.putExtra(RA2Activity.EXTRA_MOD_SHELL, true);
        intent.putExtra(RA2Activity.EXTRA_MAP_CATALOG, mapCatalog);
        intent.putExtra(RA2Activity.EXTRA_CAMPAIGN_LAUNCH, campaignLaunchPath);
        if (loadingPayload != null) {
            intent.putExtra(RA2Activity.EXTRA_LOADING_META, loadingPayload.encode());
        }
        startActivity(intent);
    }

    private void launchEngine(String skirmishLaunchPath, String gameMode,
                              String gameOptionsEnv, String menuAction) {
        launchEngine(skirmishLaunchPath, gameMode, gameOptionsEnv, menuAction, -1, null);
    }

    private void launchEngine(String skirmishLaunchPath, String gameMode,
                              String gameOptionsEnv, String menuAction,
                              int lanSpeed, String lanPlayerName) {
        launchEngine(skirmishLaunchPath, gameMode, gameOptionsEnv, menuAction, lanSpeed, lanPlayerName, null, null, null);
    }

    private void launchEngine(String skirmishLaunchPath, String gameMode,
                              String gameOptionsEnv, String menuAction,
                              int lanSpeed, String lanPlayerName,
                              String lanPeersCsv, String lanOptionsCsv) {
        launchEngine(skirmishLaunchPath, gameMode, gameOptionsEnv, menuAction, lanSpeed, lanPlayerName,
                lanPeersCsv, lanOptionsCsv, null);
    }

    private void launchEngine(String skirmishLaunchPath, String gameMode,
                              String gameOptionsEnv, String menuAction,
                              int lanSpeed, String lanPlayerName,
                              String lanPeersCsv, String lanOptionsCsv,
                              ModShellConfig.LoadingPayload loadingPayload) {
        pauseMenuMusic();
        showLaunchOverlay(skirmishLaunchPath != null && selectedMap != null
                ? ("Launching " + selectedMap.name + "\u2026")
                : (menuAction != null ? ("Opening " + menuAction + "\u2026") : "Launching\u2026"));

        Intent intent = new Intent(this, RA2Activity.class);
        intent.putExtra(RA2Activity.EXTRA_ANDROID_GAME, gameArg);
        intent.putExtra(RA2Activity.EXTRA_MOD_SHELL, true);
        intent.putExtra(RA2Activity.EXTRA_MAP_CATALOG, mapCatalog);
        if (skirmishLaunchPath != null && !skirmishLaunchPath.isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_SKIRMISH_LAUNCH, skirmishLaunchPath);
        }
        if (gameMode != null && !gameMode.isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_GAME_MODE, gameMode);
        }
        if (gameOptionsEnv != null && !gameOptionsEnv.isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_GAME_OPTIONS, gameOptionsEnv);
        }
        if (menuAction != null && !menuAction.isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_MENU_ACTION, menuAction);
        }
        if (lanSpeed >= 0 && lanSpeed <= 6) {
            intent.putExtra(RA2Activity.EXTRA_LAN_GAMESPEED, String.valueOf(lanSpeed));
        }
        if (lanPlayerName != null && !lanPlayerName.trim().isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_LAN_PLAYERNAME, lanPlayerName.trim());
        }
        if (lanPeersCsv != null && !lanPeersCsv.trim().isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_LAN_PEERS, lanPeersCsv.trim());
        }
        if (lanOptionsCsv != null && !lanOptionsCsv.trim().isEmpty()) {
            intent.putExtra(RA2Activity.EXTRA_LAN_OPTIONS, lanOptionsCsv.trim());
        }
        ModShellConfig.LoadingPayload meta = loadingPayload != null
                ? loadingPayload : createBaseLoadingPayload(menuAction != null ? menuAction : "menu");
        intent.putExtra(RA2Activity.EXTRA_LOADING_META, meta.encode());
        if (BuildConfig.DEBUG && debugBenchEnv != null && !debugBenchEnv.isEmpty()) {
            intent.putExtra("ra2_env", debugBenchEnv);
        }
        startActivity(intent);
    }

    // ------------------------------------------------------------------
    // View 5: Full CnCNet-Style LAN / Multiplayer Lobby Browser
    // ------------------------------------------------------------------

    private void ensureLanManager() {
        if (lanManager != null) return;
        for (int i = 0; i < 8; ++i) {
            if (lanSlots[i] == null) lanSlots[i] = new LanLobbyProtocol.RoomSlot(i, LanLobbyProtocol.SLOT_CLOSED);
        }
        lanManager = new LanLobbyManager(this, new LanLobbyManager.Listener() {
            @Override
            public void onLobbyUpdated(List<LanLobbyProtocol.DiscoveredRoom> rooms,
                                       List<LanLobbyProtocol.LanPeerPresence> peers) {
                lanRooms.clear();
                lanRooms.addAll(rooms);
                lanPeers.clear();
                lanPeers.addAll(peers);
                if (selectedLanRoom != null) {
                    boolean still = false;
                    for (LanLobbyProtocol.DiscoveredRoom r : lanRooms) {
                        if (r.roomId.equals(selectedLanRoom.roomId)) {
                            selectedLanRoom = r;
                            still = true;
                            break;
                        }
                    }
                    if (!still) selectedLanRoom = null;
                }
                if (selectedLanRoom == null && !lanRooms.isEmpty()) {
                    selectedLanRoom = lanRooms.get(0);
                }
                if (viewMode == ViewMode.LAN_LOBBY) {
                    renderLanRooms();
                    renderLanPeers();
                }
            }

            @Override
            public void onLobbyChat(String sender, String text) {
                lanLobbyChatLog.add("[" + sender + "] " + text);
                if (lanLobbyChatLog.size() > 60) lanLobbyChatLog.remove(0);
                if (viewMode == ViewMode.LAN_LOBBY) renderChatLog(lanLobbyChatContainer, lanLobbyChatLog);
            }

            @Override
            public void onRoomState(LanLobbyProtocol.RoomSettings settings,
                                    LanLobbyProtocol.RoomSlot[] slots,
                                    int mySlotIndex,
                                    boolean isHost) {
                lanSettings = settings.copy();
                for (int i = 0; i < 8; ++i) {
                    lanSlots[i] = slots[i] != null ? slots[i].copy()
                            : new LanLobbyProtocol.RoomSlot(i, LanLobbyProtocol.SLOT_CLOSED);
                }
                lanMySlot = mySlotIndex;
                lanIsHost = isHost;
                if (mySlotIndex >= 0 && mySlotIndex < 8) {
                    lanMyReady = lanSlots[mySlotIndex].ready;
                }
                syncSelectedMapFromLanSettings();
                if (!isHost && lanManager != null && lanSettings.mapKey != null
                        && !lanSettings.mapKey.equals(lastGuestHashMapKey)) {
                    lastGuestHashMapKey = lanSettings.mapKey;
                    final ModShellConfig.MapEntry hashMap = selectedMap;
                    final String salt = extensionHashSalt();
                    new Thread(() -> {
                        String h = ModShellConfig.computeContentChecksum(cfg.modDir, hashMap, salt);
                        mainHandler.post(() -> {
                            // Map changes can start another hash while this one is still running.
                            // Never let an older worker overwrite the fingerprint for the current map.
                            if (lanManager != null && hashMap != null
                                    && ModShellConfig.isSameMapKey(hashMap.key, lanSettings.mapKey)) {
                                lanManager.sendMyHash(h);
                            }
                        });
                    }, "LanHashGuest").start();
                }
                if (viewMode != ViewMode.LAN_WAITING) {
                    showLanWaitingRoom();
                } else {
                    refreshLanWaitingUi();
                }
            }

            @Override
            public void onRoomChat(String sender, String text) {
                lanRoomChatLog.add("[" + sender + "] " + text);
                if (lanRoomChatLog.size() > 80) lanRoomChatLog.remove(0);
                if (viewMode == ViewMode.LAN_WAITING) renderChatLog(lanRoomChatContainer, lanRoomChatLog);
            }

            @Override
            public void onRoomError(String message) {
                Toast.makeText(ModShellActivity.this, message, Toast.LENGTH_LONG).show();
                if (viewMode == ViewMode.LAN_WAITING) {
                    showLanLobby(lanFromOnlineBtn);
                }
            }

            @Override
            public void onRoomKicked(String reason) {
                Toast.makeText(ModShellActivity.this, reason, Toast.LENGTH_LONG).show();
                if (lanManager != null) lanManager.leaveRoom();
                showLanLobby(lanFromOnlineBtn);
            }

            @Override
            public void onRoomLaunch(LanLobbyProtocol.LaunchPayload payload) {
                playSfxLaunch();
                String pname = currentLanPlayerName();
                launchEngine(null, null, payload.modOptionsEnv, "lan",
                        payload.gameSpeed, pname, payload.peerIpsCsv, payload.optionsCsv);
            }
        });
    }

    private void stopLanManager() {
        if (lanManager != null) {
            lanManager.shutdown();
            lanManager = null;
        }
    }

    private String currentLanPlayerName() {
        if (lanLobbyNameEdit != null) {
            String t = lanLobbyNameEdit.getText().toString().trim();
            if (!t.isEmpty()) return t;
        }
        String saved = prefs().getString("lan_name", prefs().getString("name", "Commander"));
        return saved.trim().isEmpty() ? "Commander" : saved.trim();
    }

    private void showLanLobby(boolean onlineHint) {
        lanFromOnlineBtn = onlineHint;
        viewMode = ViewMode.LAN_LOBBY;
        root.removeAllViews();

        Bitmap bgBmp = getCncnetBg();
        if (bgBmp != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(bgBmp);
            root.addView(bg, matchParent());
        } else {
            root.setBackgroundColor(rgb(cfg.bgColor, 255));
        }
        View scrim = new View(this);
        scrim.setBackgroundColor(0xA8000000);
        root.addView(scrim, matchParent());

        ensureLanManager();
        String initName = prefs().getString("lan_name", prefs().getString("name", "Commander"));
        if (initName.trim().isEmpty()) initName = "Commander";
        lanManager.startDiscovery(initName, cfg.title);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(outer, matchParent());

        // Top Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, 0, 0, dp(6));

        TextView titleTv = new TextView(this);
        titleTv.setText(cfg.title + " \u2014 " + (onlineHint ? "Multiplayer / VPN" : "LAN Lobby"));
        titleTv.setTextColor(rgb(accentColor(), 255));
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        topBar.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView ipBadge = new TextView(this);
        ipBadge.setText("IP: " + lanManager.getLocalIp());
        ipBadge.setTextColor(rgb(cfg.labelColor, 235));
        ipBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        ipBadge.setPadding(dp(8), dp(4), dp(8), dp(4));
        ipBadge.setBackground(panelBg(210, 4, false));
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.rightMargin = dp(6);
        topBar.addView(ipBadge, ipLp);

        topBar.addView(smallLabel("Name: "));
        lanLobbyNameEdit = new EditText(this);
        lanLobbyNameEdit.setText(initName);
        lanLobbyNameEdit.setTextColor(rgb(cfg.labelColor, 255));
        lanLobbyNameEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lanLobbyNameEdit.setSingleLine(true);
        lanLobbyNameEdit.setBackground(panelBg(235, 3, false));
        lanLobbyNameEdit.setPadding(dp(6), dp(2), dp(6), dp(2));
        lanLobbyNameEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String n = s.toString().trim();
                if (!n.isEmpty()) {
                    prefs().edit().putString("lan_name", n).apply();
                    if (lanManager != null) lanManager.updateIdentity(n, cfg.title);
                }
            }
        });
        topBar.addView(lanLobbyNameEdit, new LinearLayout.LayoutParams(dp(116), dp(30)));
        outer.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Direct IP row (works across Android Hotspot, ZeroTier, Tailscale)
        LinearLayout connectRow = new LinearLayout(this);
        connectRow.setOrientation(LinearLayout.HORIZONTAL);
        connectRow.setGravity(Gravity.CENTER_VERTICAL);
        connectRow.setPadding(dp(8), dp(5), dp(8), dp(5));
        connectRow.setBackground(panelBg(200, 5, false));
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.bottomMargin = dp(8);

        TextView hint = smallLabel(onlineHint
                ? "Direct IP (ZeroTier / Tailscale / Wi-Fi): "
                : "Direct IP (Hotspot / VPN): ");
        connectRow.addView(hint);
        final EditText directIpEt = new EditText(this);
        directIpEt.setHint("e.g. 192.168.1.4 or 10.147.x.x");
        directIpEt.setText(prefs().getString("lan_direct_ip", ""));
        directIpEt.setHintTextColor(rgb(cfg.labelColor, 110));
        directIpEt.setTextColor(rgb(cfg.labelColor, 255));
        directIpEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        directIpEt.setSingleLine(true);
        directIpEt.setBackground(panelBg(235, 3, false));
        directIpEt.setPadding(dp(8), dp(2), dp(8), dp(2));
        LinearLayout.LayoutParams dipLp = new LinearLayout.LayoutParams(0, dp(30), 1f);
        dipLp.rightMargin = dp(6);
        connectRow.addView(directIpEt, dipLp);

        connectRow.addView(smallButton("CONNECT", false, v -> {
            String raw = directIpEt.getText().toString().trim();
            if (raw.isEmpty()) {
                Toast.makeText(this, "Enter host IP address", Toast.LENGTH_SHORT).show();
                return;
            }
            prefs().edit().putString("lan_direct_ip", raw).apply();
            String hostIp = raw;
            int port = LanLobbyProtocol.TCP_ROOM_PORT;
            int colon = raw.lastIndexOf(':');
            if (colon > 0) {
                hostIp = raw.substring(0, colon).trim();
                port = parseIntSafe(raw.substring(colon + 1), LanLobbyProtocol.TCP_ROOM_PORT);
            }
            playSfxButton();
            lanRoomChatLog.clear();
            Toast.makeText(this, "Connecting to " + hostIp + ":" + port + "\u2026", Toast.LENGTH_SHORT).show();
            lanManager.joinRoom(hostIp, port, currentLanPlayerName(), cfg.title);
        }), new LinearLayout.LayoutParams(dp(96), dp(30)));
        outer.addView(connectRow, crLp);

        // Main 2-column body: Left (Games + Lobby Chat), Right (Players + Info + Host/Join)
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        outer.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // LEFT COLUMN (~66%)
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.66f);
        lcLp.rightMargin = dp(8);
        body.addView(leftCol, lcLp);

        // Active Games panel
        LinearLayout gamesBox = makeOptionPane();
        LinearLayout.LayoutParams gbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.56f);
        gbLp.bottomMargin = dp(8);
        gamesBox.addView(sectionHeader("ACTIVE LAN GAMES"));
        ScrollView gamesScroll = new ScrollView(this);
        lanRoomsContainer = new LinearLayout(this);
        lanRoomsContainer.setOrientation(LinearLayout.VERTICAL);
        gamesScroll.addView(lanRoomsContainer);
        gamesBox.addView(gamesScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        leftCol.addView(gamesBox, gbLp);

        // Lobby Chat panel
        LinearLayout chatBox = makeOptionPane();
        chatBox.addView(sectionHeader("LOBBY CHAT"));
        ScrollView chatScroll = new ScrollView(this);
        lanLobbyChatContainer = new LinearLayout(this);
        lanLobbyChatContainer.setOrientation(LinearLayout.VERTICAL);
        chatScroll.addView(lanLobbyChatContainer);
        chatBox.addView(chatScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout chatInputRow = new LinearLayout(this);
        chatInputRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText chatEt = new EditText(this);
        chatEt.setHint("Type lobby message\u2026");
        chatEt.setHintTextColor(rgb(cfg.labelColor, 110));
        chatEt.setTextColor(rgb(cfg.labelColor, 255));
        chatEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        chatEt.setSingleLine(true);
        chatEt.setBackground(panelBg(235, 3, false));
        chatEt.setPadding(dp(6), dp(2), dp(6), dp(2));
        LinearLayout.LayoutParams ciLp = new LinearLayout.LayoutParams(0, dp(30), 1f);
        ciLp.rightMargin = dp(6);
        chatInputRow.addView(chatEt, ciLp);
        chatInputRow.addView(smallButton("SEND", false, v -> {
            String msg = chatEt.getText().toString().trim();
            if (!msg.isEmpty() && lanManager != null) {
                lanManager.sendLobbyChat(msg);
                chatEt.setText("");
            }
        }), new LinearLayout.LayoutParams(dp(64), dp(30)));
        chatBox.addView(chatInputRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        leftCol.addView(chatBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.44f));

        // RIGHT COLUMN (~34%): Players on LAN + Selected Game Info + Host/Join
        LinearLayout rightCol = makeOptionPane();
        body.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.34f));
        rightCol.addView(sectionHeader("PLAYERS ON LAN"));
        ScrollView peersScroll = new ScrollView(this);
        lanPeersContainer = new LinearLayout(this);
        lanPeersContainer.setOrientation(LinearLayout.VERTICAL);
        peersScroll.addView(lanPeersContainer);
        rightCol.addView(peersScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.46f));

        View div = new View(this);
        div.setBackgroundColor(rgb(cfg.panelBorderColor, 120));
        LinearLayout.LayoutParams dvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dvLp.topMargin = dp(6);
        dvLp.bottomMargin = dp(6);
        rightCol.addView(div, dvLp);

        rightCol.addView(sectionHeader("ROOM ACTIONS"));
        lanSelectedRoomInfo = smallLabel("Select a room to join, or host your own waiting room.");
        lanSelectedRoomInfo.setPadding(0, 0, 0, dp(8));
        rightCol.addView(lanSelectedRoomInfo);

        TextView hostBtn = smallButton("HOST NEW GAME", true, v -> {
            playSfxButton();
            hostNewLanRoom();
        });
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        hbLp.bottomMargin = dp(6);
        rightCol.addView(hostBtn, hbLp);

        TextView joinBtn = smallButton("JOIN SELECTED", false, v -> {
            if (selectedLanRoom == null) {
                Toast.makeText(this, "Select a room first", Toast.LENGTH_SHORT).show();
                return;
            }
            playSfxButton();
            lanRoomChatLog.clear();
            Toast.makeText(this, "Connecting to " + selectedLanRoom.hostIp + ":" + selectedLanRoom.hostPort + "\u2026",
                    Toast.LENGTH_SHORT).show();
            lanManager.joinRoom(selectedLanRoom.hostIp, selectedLanRoom.hostPort,
                    currentLanPlayerName(), cfg.title);
        });
        rightCol.addView(joinBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));

        // Bottom Bar
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(0, dp(8), 0, 0);

        bottomBar.addView(smallButton("BACK", false, v -> {
            playSfxReturn();
            stopLanManager();
            showMainMenu();
        }), new LinearLayout.LayoutParams(dp(100), dp(40)));

        bottomBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView engineLanBtn = smallButton("CLASSIC ENGINE LAN", false, v -> {
            playSfxLaunch();
            int spd = clampInt(prefs().getInt("lan_speed", 1), 0, 6);
            launchEngine(null, null, null, "lan", spd, currentLanPlayerName());
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(dp(168), dp(40));
        elp.rightMargin = dp(8);
        bottomBar.addView(engineLanBtn, elp);

        bottomBar.addView(smallButton("REFRESH", false, v -> {
            playSfxButton();
            if (lanManager != null) {
                lanManager.refreshLocalIp();
                ipBadge.setText("IP: " + lanManager.getLocalIp());
                lanManager.broadcastNow();
            }
        }), new LinearLayout.LayoutParams(dp(100), dp(40)));
        outer.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        renderLanRooms();
        renderLanPeers();
        renderChatLog(lanLobbyChatContainer, lanLobbyChatLog);
    }

    private void renderLanRooms() {
        if (lanRoomsContainer == null) return;
        lanRoomsContainer.removeAllViews();
        if (lanRooms.isEmpty()) {
            TextView empty = smallLabel("No LAN games found yet. Tap HOST NEW GAME or enter Host IP above.");
            empty.setPadding(dp(4), dp(8), dp(4), dp(8));
            lanRoomsContainer.addView(empty);
            if (lanSelectedRoomInfo != null) {
                lanSelectedRoomInfo.setText("Select a room to join, or host your own waiting room.");
            }
            return;
        }
        for (final LanLobbyProtocol.DiscoveredRoom r : lanRooms) {
            boolean isSel = selectedLanRoom != null && selectedLanRoom.roomId.equals(r.roomId);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackgroundColor(isSel ? rgb(accentColor(), 55) : 0x33161C22);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(4);
            TextView line1 = new TextView(this);
            line1.setText(r.roomName + "  (" + r.players + "/" + r.maxPlayers + ")  •  " + SPEED_LABELS[clampInt(r.gameSpeed, 0, 6)]);
            line1.setTextColor(rgb(isSel ? accentColor() : cfg.labelColor, 255));
            line1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            line1.setTypeface(Typeface.DEFAULT_BOLD);
            TextView line2 = smallLabel("Host: " + r.hostName + " • Map: " + (r.mapName.isEmpty() ? "-" : r.mapName) + " • " + r.hostIp);
            line2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            row.addView(line1);
            row.addView(line2);
            row.setOnClickListener(v -> {
                playSfxDrop();
                selectedLanRoom = r;
                renderLanRooms();
            });
            lanRoomsContainer.addView(row, rlp);
        }
        updateLanSelectedRoomInfo();
    }

    private void updateLanSelectedRoomInfo() {
        if (lanSelectedRoomInfo == null) return;
        if (selectedLanRoom == null) {
            lanSelectedRoomInfo.setText("Select a room to join, or host your own waiting room.");
            return;
        }
        LanLobbyProtocol.DiscoveredRoom r = selectedLanRoom;
        lanSelectedRoomInfo.setText(r.roomName + "\nHost: " + r.hostName + " (" + r.hostIp + ")\n"
                + "Map: " + (r.mapName.isEmpty() ? "-" : r.mapName) + "\n"
                + "Players: " + r.players + "/" + r.maxPlayers + "\n"
                + "Speed: " + SPEED_LABELS[clampInt(r.gameSpeed, 0, 6)]);
    }

    private void renderLanPeers() {
        if (lanPeersContainer == null) return;
        lanPeersContainer.removeAllViews();
        if (lanPeers.isEmpty()) {
            lanPeersContainer.addView(smallLabel("Broadcasting presence\u2026"));
            return;
        }
        for (LanLobbyProtocol.LanPeerPresence p : lanPeers) {
            TextView tv = smallLabel("\u2022 " + p.name + " (" + p.ip + ")");
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tv.setPadding(dp(2), dp(3), dp(2), dp(3));
            lanPeersContainer.addView(tv);
        }
    }

    private void renderChatLog(LinearLayout box, List<String> lines) {
        if (box == null) return;
        box.removeAllViews();
        for (String line : lines) {
            TextView tv = smallLabel(line);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tv.setPadding(dp(2), dp(1), dp(2), dp(1));
            box.addView(tv);
        }
        if (box.getParent() instanceof ScrollView) {
            final ScrollView sv = (ScrollView) box.getParent();
            sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void hostNewLanRoom() {
        String hostName = currentLanPlayerName();
        LanLobbyProtocol.RoomSettings rs = new LanLobbyProtocol.RoomSettings();
        rs.roomName = hostName + "'s Game";
        rs.modName = cfg.title;
        rs.mode = selectedMode;
        rs.gameSpeed = clampInt(prefs().getInt("lan_speed", 1), 0, 6);
        if (selectedMap == null && !cfg.maps.isEmpty()) {
            selectedMap = cfg.maps.get(0);
        }
        if (selectedMap != null) {
            rs.mapKey = selectedMap.key;
            rs.mapName = selectedMap.name;
            rs.maxPlayers = selectedMap.maxPlayers;
        }
        rs.contentHash = "";
        lanRoomChatLog.clear();
        lanManager.hostRoom(rs, hostName);
        computeLanHostHashAsync(selectedMap);
    }

    private void computeLanHostHashAsync(ModShellConfig.MapEntry map) {
        if (map == null) return;
        final String key = map.key;
        final File modDir = cfg.modDir;
        final String salt = extensionHashSalt();
        new Thread(() -> {
            String hash = ModShellConfig.computeContentChecksum(modDir, map, salt);
            mainHandler.post(() -> {
                if (lanManager == null || !key.equalsIgnoreCase(lanSettings.mapKey)) return;
                lanSettings.contentHash = hash;
                lanManager.updateHostState(lanSettings, lanSlots);
            });
        }, "LanHashHost").start();
    }

    private void syncSelectedMapFromLanSettings() {
        if (lanSettings.mapKey == null || lanSettings.mapKey.isEmpty()) return;
        if (selectedMap != null && selectedMap.key.equalsIgnoreCase(lanSettings.mapKey)) return;
        selectedMap = null;
        loadPreviewAsync(null);
        for (ModShellConfig.MapEntry m : cfg.maps) {
            if (m.key.equalsIgnoreCase(lanSettings.mapKey)) {
                selectedMap = m;
                loadPreviewAsync(m.previewPng);
                break;
            }
        }
    }

    // ------------------------------------------------------------------
    // View 6: Full 3-Pane CnCNet-Style LAN Waiting Room
    // ------------------------------------------------------------------

    private void showLanWaitingRoom() {
        viewMode = ViewMode.LAN_WAITING;
        lanRenderedMapFilter = null;
        lanRenderedMapMode = null;
        lastGuestHashMapKey = lanSettings.mapKey != null ? lanSettings.mapKey : "";
        root.removeAllViews();

        Bitmap lBg = getLobbyBg();
        if (lBg != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(lBg);
            root.addView(bg, matchParent());
        } else {
            root.setBackgroundColor(rgb(cfg.bgColor, 255));
        }
        View scrim = new View(this);
        scrim.setBackgroundColor(0x9E000000);
        root.addView(scrim, matchParent());

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.addView(outer, matchParent());

        // Header (with host-editable Room Name)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, 0, 0, dp(6));
        lanRoomHeaderTitle = new TextView(this);
        lanRoomHeaderTitle.setText(lanSettings.roomName + (lanIsHost ? "  [HOST]" : "  [GUEST]"));
        lanRoomHeaderTitle.setTextColor(rgb(accentColor(), 255));
        lanRoomHeaderTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        lanRoomHeaderTitle.setTypeface(Typeface.DEFAULT_BOLD);
        lanRoomHeaderTitle.setSingleLine(true);
        lanRoomHeaderTitle.setEllipsize(TextUtils.TruncateAt.END);
        if (lanIsHost) {
            lanRoomNameEdit = new EditText(this);
            lanRoomNameEdit.setText(lanSettings.roomName);
            lanRoomNameEdit.setHint("Room name");
            lanRoomNameEdit.setHintTextColor(rgb(cfg.labelColor, 110));
            lanRoomNameEdit.setTextColor(rgb(accentColor(), 255));
            lanRoomNameEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            lanRoomNameEdit.setTypeface(Typeface.DEFAULT_BOLD);
            lanRoomNameEdit.setSingleLine(true);
            lanRoomNameEdit.setBackground(panelBg(220, 4, true));
            lanRoomNameEdit.setPadding(dp(8), dp(2), dp(8), dp(2));
            LinearLayout.LayoutParams rnLp = new LinearLayout.LayoutParams(dp(180), dp(30));
            rnLp.rightMargin = dp(4);
            topBar.addView(lanRoomNameEdit, rnLp);
            TextView setRoomBtn = smallButton("SET", false, v -> {
                String rn = lanRoomNameEdit.getText().toString().trim();
                if (!rn.isEmpty() && lanManager != null) {
                    playSfxButton();
                    lanSettings.roomName = rn;
                    lanManager.updateHostState(lanSettings, lanSlots);
                }
            });
            LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(dp(46), dp(30));
            sbLp.rightMargin = dp(8);
            topBar.addView(setRoomBtn, sbLp);
            topBar.addView(lanRoomHeaderTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else {
            lanRoomNameEdit = null;
            topBar.addView(lanRoomHeaderTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        lanRoomStatusView = smallLabel("Host IP: " + (lanManager != null ? lanManager.getLocalIp() : ""));
        topBar.addView(lanRoomStatusView);
        outer.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 3-pane body
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        outer.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // LEFT PANE (28%): Mode + Map search + picker (Host) / Map summary (Guest) + Room Chat
        LinearLayout leftPane = makeOptionPane();
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.28f);
        lpLeft.rightMargin = dp(8);
        body.addView(leftPane, lpLeft);

        if (lanIsHost) {
            leftPane.addView(sectionHeader("MAP SELECTION"));
            lanModeSp = styledSpinner(cfg.gameModes);
            int lmi = cfg.gameModes.indexOf(lanSettings.mode);
            if (lmi >= 0) lanModeSp.setSelection(lmi);
            armSpinnerListener(lanModeSp, new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (lanSuppressSync || lanManager == null) return;
                    String nextMode = cfg.gameModes.get(pos);
                    if (nextMode.equals(lanSettings.mode)) return;
                    lanSettings.mode = nextMode;
                    renderLanWaitingMapList(false);
                    lanManager.updateHostState(lanSettings, lanSlots);
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });
            LinearLayout.LayoutParams lmLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(28));
            lmLp.bottomMargin = dp(4);
            leftPane.addView(lanModeSp, lmLp);

            EditText mapSearch = new EditText(this);
            mapSearch.setHint("Search maps\u2026");
            mapSearch.setText(lanWaitingMapFilter);
            mapSearch.setHintTextColor(rgb(cfg.labelColor, 110));
            mapSearch.setTextColor(rgb(cfg.labelColor, 255));
            mapSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            mapSearch.setSingleLine(true);
            mapSearch.setBackground(panelBg(230, 3, false));
            mapSearch.setPadding(dp(6), dp(2), dp(6), dp(2));
            mapSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    lanWaitingMapFilter = s.toString().trim().toLowerCase(Locale.ROOT);
                    renderLanWaitingMapList(false);
                }
                @Override public void afterTextChanged(Editable s) {}
            });
            LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(28));
            msLp.bottomMargin = dp(4);
            leftPane.addView(mapSearch, msLp);

            lanPlayerFilterBar = buildPlayerFilterBar(true);
            LinearLayout.LayoutParams lpfb = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpfb.bottomMargin = dp(2);
            leftPane.addView(lanPlayerFilterBar, lpfb);

            lanMapCountView = smallLabel("");
            lanMapCountView.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(9));
            lanMapCountView.setTextColor(rgb(cfg.labelColor, 180));
            lanMapCountView.setPadding(dp(2), 0, dp(2), dp(2));
            leftPane.addView(lanMapCountView);

            lanRoomMapListView = new ListView(this);
            lanRoomMapListView.setDividerHeight(0);
            lanRoomMapListView.setCacheColorHint(Color.TRANSPARENT);
            lanRoomMapListView.setFastScrollEnabled(true);
            lanRoomMapAdapter = new BaseAdapter() {
                @Override public int getCount() { return lanWaitingFilteredMaps.size(); }
                @Override public Object getItem(int pos) { return lanWaitingFilteredMaps.get(pos); }
                @Override public long getItemId(int pos) { return pos; }
                @Override public View getView(int pos, View convert, ViewGroup parent) {
                    TextView tv = (convert instanceof TextView) ? (TextView) convert : new TextView(ModShellActivity.this);
                    ModShellConfig.MapEntry m = lanWaitingFilteredMaps.get(pos);
                    tv.setText("[" + m.maxPlayers + "] " + m.name);
                    tv.setSingleLine(true);
                    tv.setEllipsize(TextUtils.TruncateAt.END);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(10));
                    tv.setPadding(dp(6), dpUi(5), dp(6), dpUi(5));
                    boolean isSel = m.key.equals(lanSettings.mapKey);
                    tv.setTextColor(rgb(isSel ? accentColor() : cfg.labelColor, 255));
                    tv.setBackgroundColor(isSel ? rgb(accentColor(), 48) : Color.TRANSPARENT);
                    return tv;
                }
            };
            lanRoomMapListView.setAdapter(lanRoomMapAdapter);
            lanRoomMapListView.setOnItemClickListener((parent, view, position, id) -> {
                if (position < 0 || position >= lanWaitingFilteredMaps.size()) return;
                ModShellConfig.MapEntry m = lanWaitingFilteredMaps.get(position);
                playSfxDrop();
                selectedMap = m;
                lanSettings.mapKey = m.key;
                lanSettings.mapName = m.name;
                lanSettings.maxPlayers = m.maxPlayers;
                lanSettings.contentHash = "";
                loadPreviewAsync(m.previewPng);
                if (lanManager != null) lanManager.updateHostState(lanSettings, lanSlots);
                computeLanHostHashAsync(m);
            });
            leftPane.addView(lanRoomMapListView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.44f));
        } else {
            lanModeSp = null;
            leftPane.addView(sectionHeader("ROOM MAP"));
            lanRoomMapSummaryView = smallLabel(lanSettings.mapName);
            leftPane.addView(lanRoomMapSummaryView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.22f));
        }
        leftPane.addView(sectionHeader("ROOM CHAT"));
        ScrollView rcScroll = new ScrollView(this);
        lanRoomChatContainer = new LinearLayout(this);
        lanRoomChatContainer.setOrientation(LinearLayout.VERTICAL);
        rcScroll.addView(lanRoomChatContainer);
        leftPane.addView(rcScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.42f));
        LinearLayout rcInputRow = new LinearLayout(this);
        rcInputRow.setOrientation(LinearLayout.HORIZONTAL);
        final EditText rcEt = new EditText(this);
        rcEt.setHint("Message\u2026");
        rcEt.setHintTextColor(rgb(cfg.labelColor, 110));
        rcEt.setTextColor(rgb(cfg.labelColor, 255));
        rcEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        rcEt.setSingleLine(true);
        rcEt.setBackground(panelBg(235, 3, false));
        rcEt.setPadding(dp(6), dp(2), dp(6), dp(2));
        LinearLayout.LayoutParams rciLp = new LinearLayout.LayoutParams(0, dp(28), 1f);
        rciLp.rightMargin = dp(4);
        rcInputRow.addView(rcEt, rciLp);
        rcInputRow.addView(smallButton("SEND", false, v -> {
            String msg = rcEt.getText().toString().trim();
            if (!msg.isEmpty() && lanManager != null) {
                lanManager.sendRoomChat(msg);
                rcEt.setText("");
            }
        }), new LinearLayout.LayoutParams(dp(56), dp(28)));
        leftPane.addView(rcInputRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // CENTER PANE (46%): Interactive Map Preview + 8 Player/AI Slots
        LinearLayout centerPane = makeOptionPane();
        LinearLayout.LayoutParams lpCenter = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.46f);
        lpCenter.rightMargin = dp(8);
        body.addView(centerPane, lpCenter);

        FrameLayout pvWrap = new FrameLayout(this);
        mapPreviewView = new MapPlacementPreviewView(false);
        pvWrap.addView(mapPreviewView, matchParent());
        TextView fsBtn = new TextView(this);
        fsBtn.setText("\u2922 PLACE");
        fsBtn.setTextColor(0xFFFFFFFF);
        fsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        fsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        fsBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        fsBtn.setBackground(panelBg(210, 4, true));
        fsBtn.setOnClickListener(v -> { playSfxButton(); showFullscreenPlacementDialog(); });
        FrameLayout.LayoutParams fsLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        fsLp.topMargin = dp(4);
        fsLp.rightMargin = dp(4);
        pvWrap.addView(fsBtn, fsLp);
        centerPane.addView(pvWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(148)));

        centerPane.addView(sectionHeader("PLAYERS & SLOTS"));
        LinearLayout slotHdr = new LinearLayout(this);
        slotHdr.setOrientation(LinearLayout.HORIZONTAL);
        slotHdr.setPadding(dp(2), 0, dp(2), dp(3));
        slotHdr.addView(headerCell("PLAYER / AI", 0.28f));
        slotHdr.addView(headerCell("FACTION", 0.24f));
        slotHdr.addView(headerCell("COLOR", 0.20f));
        slotHdr.addView(headerCell("POS", 0.12f));
        slotHdr.addView(headerCell("TM", 0.10f));
        centerPane.addView(slotHdr);

        ScrollView slotsScroll = new ScrollView(this);
        lanSlotsContainer = new LinearLayout(this);
        lanSlotsContainer.setOrientation(LinearLayout.VERTICAL);
        buildPersistentLanSlots(lanSlotsContainer);
        slotsScroll.addView(lanSlotsContainer);
        centerPane.addView(slotsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // RIGHT PANE (26%): Game Settings (including Game Speed!)
        LinearLayout rightPane = makeOptionPane();
        body.addView(rightPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.26f));
        ScrollView optScroll = new ScrollView(this);
        LinearLayout optList = new LinearLayout(this);
        optList.setOrientation(LinearLayout.VERTICAL);
        optScroll.addView(optList);
        rightPane.addView(optScroll, matchParent());
        optList.addView(sectionHeader("GAME SETTINGS"));

        lanSpeedSp = addLabeledSpinner(optList, "Game Speed", Arrays.asList(SPEED_LABELS), lanSettings.gameSpeed);
        List<String> credLbls = new ArrayList<>();
        for (int c : CREDIT_STEPS) credLbls.add(String.valueOf(c));
        lanCreditsSp = addLabeledSpinner(optList, "Credits", credLbls, lanSettings.creditsIdx);
        List<String> unitLbls = new ArrayList<>();
        for (int u = 0; u <= 10; ++u) unitLbls.add(String.valueOf(u));
        lanUnitsSp = addLabeledSpinner(optList, "Start Units", unitLbls, lanSettings.unitsIdx);
        lanCbShort = addCheck(optList, "Short Game", lanSettings.shortGame);
        lanCbSw = addCheck(optList, "Superweapons", lanSettings.superweapons);
        lanCbMcv = addCheck(optList, "MCV Repacks", lanSettings.mcvRepacks);
        lanCbCrates = addCheck(optList, "Crates Appear", lanSettings.crates);
        lanCbAlly = addCheck(optList, "Build Off Ally", lanSettings.buildOffAlly);
        lanCbBases = addCheck(optList, "Start With MCV", lanSettings.bases);

        lanDynamicChecks.clear();
        lanDynamicDropdowns.clear();
        if (!cfg.checkOptions.isEmpty() || !cfg.dropDownOptions.isEmpty()) {
            optList.addView(sectionHeader("MOD OPTIONS (SOLO/HOST)"));
            for (ModShellConfig.DropDownOption dd : cfg.dropDownOptions) {
                Spinner sp = addLabeledSpinner(optList, dd.label, dd.itemLabels, dd.defaultIndex);
                sp.setEnabled(lanIsHost);
                lanDynamicDropdowns.put(dd.id, sp);
            }
            for (ModShellConfig.CheckOption co : cfg.checkOptions) {
                CheckBox cb = addCheck(optList, co.text, co.defaultChecked);
                cb.setEnabled(lanIsHost);
                lanDynamicChecks.put(co.id, cb);
            }
        }

        if (lanIsHost) {
            AdapterView.OnItemSelectedListener pushOpts = new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (lanSuppressSync || lanManager == null) return;
                    if (clampInt(pos(lanSpeedSp), 0, 6) == lanSettings.gameSpeed
                            && clampInt(pos(lanCreditsSp), 0, CREDIT_STEPS.length - 1) == lanSettings.creditsIdx
                            && clampInt(pos(lanUnitsSp), 0, 10) == lanSettings.unitsIdx) {
                        return;
                    }
                    pushHostOptions();
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            };
            armSpinnerListener(lanSpeedSp, pushOpts);
            armSpinnerListener(lanCreditsSp, pushOpts);
            armSpinnerListener(lanUnitsSp, pushOpts);
            View.OnClickListener pushChk = v -> { playSfxCheck(); pushHostOptions(); };
            lanCbShort.setOnClickListener(pushChk);
            lanCbSw.setOnClickListener(pushChk);
            lanCbMcv.setOnClickListener(pushChk);
            lanCbCrates.setOnClickListener(pushChk);
            lanCbAlly.setOnClickListener(pushChk);
            lanCbBases.setOnClickListener(pushChk);
            for (CheckBox cb : lanDynamicChecks.values()) {
                cb.setOnClickListener(pushChk);
            }
            AdapterView.OnItemSelectedListener pushDyn = new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (lanSuppressSync || lanManager == null) return;
                    String nextEnv = currentLanModOptionsEnv();
                    if (nextEnv.equals(lanSettings.modOptionsEnv)) return;
                    pushHostOptions();
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            };
            for (Spinner sp : lanDynamicDropdowns.values()) {
                armSpinnerListener(sp, pushDyn);
            }
        }

        // Bottom bar
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(0, dp(8), 0, 0);
        bottomBar.addView(smallButton("LEAVE ROOM", false, v -> {
            playSfxReturn();
            if (lanManager != null) lanManager.leaveRoom();
            showLanLobby(lanFromOnlineBtn);
        }), new LinearLayout.LayoutParams(dp(120), dp(40)));
        bottomBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        lanActionBtnView = smallButton(lanIsHost ? "LAUNCH MATCH" : (lanMyReady ? "UNREADY" : "READY"), true, v -> {
            if (lanIsHost) {
                onLanHostLaunchClicked();
            } else {
                lanMyReady = !lanMyReady;
                playSfxCheck();
                if (lanManager != null) lanManager.setReady(lanMyReady);
                lanActionBtnView.setText(lanMyReady ? "UNREADY" : "READY");
            }
        });
        bottomBar.addView(lanActionBtnView, new LinearLayout.LayoutParams(dp(170), dp(40)));
        outer.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        refreshLanWaitingUi();
    }

    private String currentLanModOptionsEnv() {
        Map<String, String> opts = new LinkedHashMap<>();
        for (Map.Entry<String, CheckBox> e : lanDynamicChecks.entrySet()) {
            opts.put(e.getKey(), e.getValue().isChecked() ? "true" : "false");
        }
        for (Map.Entry<String, Spinner> e : lanDynamicDropdowns.entrySet()) {
            opts.put(e.getKey(), String.valueOf(Math.max(0, e.getValue().getSelectedItemPosition())));
        }
        return ModShellConfig.formatGameOptionsEnv(opts);
    }

    private void pushHostOptions() {
        if (!lanIsHost || lanSuppressSync || lanManager == null) return;
        lanSettings.gameSpeed = clampInt(pos(lanSpeedSp), 0, 6);
        lanSettings.creditsIdx = clampInt(pos(lanCreditsSp), 0, CREDIT_STEPS.length - 1);
        lanSettings.unitsIdx = clampInt(pos(lanUnitsSp), 0, 10);
        lanSettings.shortGame = lanCbShort.isChecked();
        lanSettings.superweapons = lanCbSw.isChecked();
        lanSettings.mcvRepacks = lanCbMcv.isChecked();
        lanSettings.crates = lanCbCrates.isChecked();
        lanSettings.buildOffAlly = lanCbAlly.isChecked();
        lanSettings.bases = lanCbBases.isChecked();
        lanSettings.modOptionsEnv = currentLanModOptionsEnv();
        prefs().edit().putInt("lan_speed", lanSettings.gameSpeed).apply();
        lanManager.updateHostState(lanSettings, lanSlots);
    }

    private boolean hasLanHashMismatch() {
        if (lanSettings.contentHash == null || lanSettings.contentHash.isEmpty()) return false;
        for (int i = 1; i < 8; ++i) {
            LanLobbyProtocol.RoomSlot s = lanSlots[i];
            if (s != null && s.type == LanLobbyProtocol.SLOT_HUMAN
                    && s.contentHash != null && !s.contentHash.isEmpty()
                    && !s.contentHash.equalsIgnoreCase(lanSettings.contentHash)) {
                return true;
            }
        }
        return false;
    }

    private void refreshLanWaitingUi() {
        lanSuppressSync = true;
        try {
            if (lanRoomHeaderTitle != null) {
                lanRoomHeaderTitle.setText(lanIsHost ? "[HOST]" : (lanSettings.roomName + "  [GUEST]"));
            }
            if (lanRoomNameEdit != null && !lanRoomNameEdit.hasFocus()
                    && !lanRoomNameEdit.getText().toString().equals(lanSettings.roomName)) {
                lanRoomNameEdit.setText(lanSettings.roomName);
            }
            if (lanModeSp != null) {
                int lmi = cfg.gameModes.indexOf(lanSettings.mode);
                if (lmi >= 0) setPosIfChanged(lanModeSp, lmi);
            }
            if (lanRoomStatusView != null) {
                int humans = 0, readyHumans = 0;
                for (int i = 0; i < 8; ++i) {
                    if (lanSlots[i] != null && (lanSlots[i].type == LanLobbyProtocol.SLOT_HOST
                            || lanSlots[i].type == LanLobbyProtocol.SLOT_HUMAN)) {
                        ++humans;
                        if (lanSlots[i].ready) ++readyHumans;
                    }
                }
                boolean mismatch = hasLanHashMismatch();
                String syncTag = mismatch ? " \u2022 \u26A0 MOD/MAP MISMATCH"
                        : (!lanSettings.contentHash.isEmpty() ? " \u2022 \u2713 SYNC" : "");
                lanRoomStatusView.setTextColor(mismatch ? 0xFFFF7070 : rgb(cfg.labelColor, 225));
                lanRoomStatusView.setText(readyHumans + "/" + humans + " ready \u2022 "
                        + SPEED_LABELS[clampInt(lanSettings.gameSpeed, 0, 6)] + syncTag);
            }
            if (lanRoomMapSummaryView != null) {
                lanRoomMapSummaryView.setText("Map: " + lanSettings.mapName
                        + "\nMode: " + lanSettings.mode
                        + "\nMax Players: " + lanSettings.maxPlayers
                        + "\nSpeed: " + SPEED_LABELS[clampInt(lanSettings.gameSpeed, 0, 6)]);
            }
            if (lanActionBtnView != null) {
                lanActionBtnView.setText(lanIsHost ? "LAUNCH MATCH" : (lanMyReady ? "UNREADY" : "READY"));
            }
            if (lanSpeedSp != null) {
                setPosIfChanged(lanSpeedSp, clampInt(lanSettings.gameSpeed, 0, 6));
                lanSpeedSp.setEnabled(lanIsHost);
            }
            if (lanCreditsSp != null) {
                setPosIfChanged(lanCreditsSp, clampInt(lanSettings.creditsIdx, 0, CREDIT_STEPS.length - 1));
                lanCreditsSp.setEnabled(lanIsHost);
            }
            if (lanUnitsSp != null) {
                setPosIfChanged(lanUnitsSp, clampInt(lanSettings.unitsIdx, 0, 10));
                lanUnitsSp.setEnabled(lanIsHost);
            }
            if (lanCbShort != null) { if (lanCbShort.isChecked() != lanSettings.shortGame) lanCbShort.setChecked(lanSettings.shortGame); lanCbShort.setEnabled(lanIsHost); }
            if (lanCbSw != null) { if (lanCbSw.isChecked() != lanSettings.superweapons) lanCbSw.setChecked(lanSettings.superweapons); lanCbSw.setEnabled(lanIsHost); }
            if (lanCbMcv != null) { if (lanCbMcv.isChecked() != lanSettings.mcvRepacks) lanCbMcv.setChecked(lanSettings.mcvRepacks); lanCbMcv.setEnabled(lanIsHost); }
            if (lanCbCrates != null) { if (lanCbCrates.isChecked() != lanSettings.crates) lanCbCrates.setChecked(lanSettings.crates); lanCbCrates.setEnabled(lanIsHost); }
            if (lanCbAlly != null) { if (lanCbAlly.isChecked() != lanSettings.buildOffAlly) lanCbAlly.setChecked(lanSettings.buildOffAlly); lanCbAlly.setEnabled(lanIsHost); }
            if (lanCbBases != null) { if (lanCbBases.isChecked() != lanSettings.bases) lanCbBases.setChecked(lanSettings.bases); lanCbBases.setEnabled(lanIsHost); }

            renderLanWaitingMapList(false);
            updatePersistentLanSlots();
            renderChatLog(lanRoomChatContainer, lanRoomChatLog);
            refreshPlacementPreviews();
        } finally {
            lanSuppressSync = false;
        }
    }

    private void renderLanWaitingMapList(boolean forceRebuild) {
        if (lanRoomMapAdapter == null || !lanIsHost) return;
        String modeFilter = lanSettings.mode != null ? lanSettings.mode : "";
        boolean sameInputs = !forceRebuild
                && modeFilter.equals(lanRenderedMapMode)
                && lanWaitingMapFilter.equals(lanRenderedMapFilter)
                && lanPlayersFilter == lanRenderedMapPlayers;
        if (sameInputs) {
            lanRoomMapAdapter.notifyDataSetChanged();
            return;
        }
        lanRenderedMapMode = modeFilter;
        lanRenderedMapFilter = lanWaitingMapFilter;
        lanRenderedMapPlayers = lanPlayersFilter;
        lanWaitingFilteredMaps.clear();
        for (ModShellConfig.MapEntry m : cfg.maps) {
            if (lanPlayersFilter > 0 && m.maxPlayers != lanPlayersFilter) continue;
            if (!lanWaitingMapFilter.isEmpty() && !m.name.toLowerCase(Locale.ROOT).contains(lanWaitingMapFilter)) {
                continue;
            }
            boolean modeOk = m.gameModes.isEmpty() || modeFilter.isEmpty()
                    || "All Maps".equalsIgnoreCase(modeFilter);
            if (!modeOk) {
                for (String gm : m.gameModes) {
                    if (gm.equalsIgnoreCase(modeFilter)) {
                        modeOk = true;
                        break;
                    }
                }
            }
            if (modeOk) lanWaitingFilteredMaps.add(m);
        }
        if (lanMapCountView != null) {
            lanMapCountView.setText(lanWaitingFilteredMaps.size() + " / " + cfg.maps.size() + " maps");
        }
        lanRoomMapAdapter.notifyDataSetChanged();
    }

    private void buildPersistentLanSlots(LinearLayout container) {
        container.removeAllViews();
        List<String> sideNames = new ArrayList<>();
        sideNames.add("Rnd");
        for (ModShellConfig.SideEntry s : cfg.sides) sideNames.add(s.name);
        List<String> colorNames = new ArrayList<>();
        colorNames.add("Rnd");
        for (ModShellConfig.ColorEntry c : cfg.colors) colorNames.add(c.name);
        List<String> starts = new ArrayList<>();
        starts.add("-");
        for (int k = 1; k <= 8; ++k) starts.add(String.valueOf(k));

        for (int s = 0; s < 8; ++s) {
            final int slotIdx = s;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dpUi(34));
            rlp.bottomMargin = dp(3);

            View bar = new View(this);
            bar.setBackgroundColor(0xFF607080);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), dpUi(28));
            blp.rightMargin = dp(3);
            row.addView(bar, blp);

            FrameLayout identityWrap = new FrameLayout(this);
            TextView nameTv = new TextView(this);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(10));
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            nameTv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            nameTv.setPadding(dp(4), 0, dp(2), 0);
            identityWrap.addView(nameTv, matchParent());

            Spinner aiSp = styledSpinner(Arrays.asList(AI_DIFF_LABELS));
            identityWrap.addView(aiSp, matchParent());
            row.addView(identityWrap, weightLp(0.28f, dpUi(30)));

            Spinner sideSp = factionSpinner(sideNames);
            Spinner colSp = colorSpinner(colorNames);
            Spinner stSp = styledSpinner(starts, true);
            Spinner tmSp = styledSpinner(Arrays.asList(TEAM_LABELS), true);

            row.addView(sideSp, weightLp(0.24f, dpUi(30)));
            row.addView(colSp, weightLp(0.20f, dpUi(30)));
            row.addView(stSp, weightLp(0.12f, dpUi(30)));
            row.addView(tmSp, weightLp(0.10f, dpUi(30)));

            TextView kick = smallButton("X", false, v -> {
                if (lanManager != null) lanManager.kickSlot(slotIdx);
            });
            kick.setVisibility(View.GONE);
            row.addView(kick, new LinearLayout.LayoutParams(dpUi(24), dpUi(26)));

            armSpinnerListener(aiSp, new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (lanSuppressSync || lanManager == null || !lanIsHost) return;
                    LanLobbyProtocol.RoomSlot sl = lanSlots[slotIdx];
                    if (sl == null || sl.type == LanLobbyProtocol.SLOT_HOST || sl.type == LanLobbyProtocol.SLOT_HUMAN) return;
                    int wantType = pos == 0 ? LanLobbyProtocol.SLOT_CLOSED : LanLobbyProtocol.SLOT_AI;
                    if (sl.type == wantType && (wantType == LanLobbyProtocol.SLOT_CLOSED || sl.aiDiff == pos)) return;
                    sl.type = wantType;
                    if (wantType == LanLobbyProtocol.SLOT_AI) {
                        sl.aiDiff = pos;
                        sl.ready = true;
                    }
                    lanManager.updateHostState(lanSettings, lanSlots);
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            });

            AdapterView.OnItemSelectedListener onEdit = new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                    if (lanSuppressSync || lanManager == null) return;
                    LanLobbyProtocol.RoomSlot sl = lanSlots[slotIdx];
                    if (sl == null) return;
                    int sd = pos(sideSp), cl = pos(colSp), st = pos(stSp), tm = pos(tmSp);
                    if (sd == sl.sidePos && cl == sl.colorPos && st == sl.startPos && tm == sl.teamPos) return;
                    if (lanIsHost) {
                        if (sl.type == LanLobbyProtocol.SLOT_HUMAN) return;
                        if (st > 0 && st != sl.startPos) {
                            for (int k = 0; k < 8; ++k) {
                                if (k != slotIdx && lanSlots[k] != null && lanSlots[k].startPos == st) {
                                    lanSlots[k].startPos = 0;
                                }
                            }
                        }
                        sl.sidePos = sd;
                        sl.colorPos = cl;
                        sl.startPos = st;
                        sl.teamPos = tm;
                        lanManager.updateHostState(lanSettings, lanSlots);
                    } else if (slotIdx == lanMySlot) {
                        sl.sidePos = sd;
                        sl.colorPos = cl;
                        sl.startPos = st;
                        sl.teamPos = tm;
                        lanManager.sendMySlotUpdate(sd, cl, st, tm);
                    }
                }
                @Override public void onNothingSelected(AdapterView<?> p) {}
            };
            armSpinnerListener(sideSp, onEdit);
            armSpinnerListener(colSp, onEdit);
            armSpinnerListener(stSp, onEdit);
            armSpinnerListener(tmSp, onEdit);

            lanSlotRows[s] = row;
            lanSlotBars[s] = bar;
            lanSlotNameViews[s] = nameTv;
            lanAiSpinners[s] = aiSp;
            lanSideSpinners[s] = sideSp;
            lanColorSpinners[s] = colSp;
            lanStartSpinners[s] = stSp;
            lanTeamSpinners[s] = tmSp;
            lanKickBtns[s] = kick;
            container.addView(row, rlp);
        }
    }

    private void updatePersistentLanSlots() {
        int maxP = Math.min(8, Math.max(2, lanSettings.maxPlayers));
        for (int s = 0; s < 8; ++s) {
            LinearLayout row = lanSlotRows[s];
            if (row == null) continue;
            if (s >= maxP) {
                row.setVisibility(View.GONE);
                continue;
            }
            row.setVisibility(View.VISIBLE);
            LanLobbyProtocol.RoomSlot sl = lanSlots[s] != null
                    ? lanSlots[s] : new LanLobbyProtocol.RoomSlot(s, LanLobbyProtocol.SLOT_CLOSED);

            int barColor = (sl.colorPos > 0 && sl.colorPos - 1 < cfg.colors.size())
                    ? rgb(cfg.colors.get(sl.colorPos - 1).rgb, 255) : 0xFF607080;
            lanSlotBars[s].setBackgroundColor(barColor);

            boolean isHuman = (sl.type == LanLobbyProtocol.SLOT_HOST || sl.type == LanLobbyProtocol.SLOT_HUMAN);
            boolean canEdit = (lanIsHost && sl.type != LanLobbyProtocol.SLOT_HUMAN) || (!lanIsHost && s == lanMySlot);

            if (isHuman) {
                lanAiSpinners[s].setVisibility(View.GONE);
                lanSlotNameViews[s].setVisibility(View.VISIBLE);
                String tag = sl.type == LanLobbyProtocol.SLOT_HOST ? "[H] " : (sl.ready ? "\u2713 " : "\u2026 ");
                lanSlotNameViews[s].setText(tag + sl.name);
                lanSlotNameViews[s].setTextColor(sl.ready ? 0xFF90EE90 : rgb(cfg.labelColor, 255));
            } else if (lanIsHost) {
                lanSlotNameViews[s].setVisibility(View.GONE);
                lanAiSpinners[s].setVisibility(View.VISIBLE);
                lanAiSpinners[s].setEnabled(true);
                setPosIfChanged(lanAiSpinners[s], sl.type == LanLobbyProtocol.SLOT_AI ? clampInt(sl.aiDiff, 1, 3) : 0);
            } else {
                lanAiSpinners[s].setVisibility(View.GONE);
                lanSlotNameViews[s].setVisibility(View.VISIBLE);
                lanSlotNameViews[s].setText(sl.type == LanLobbyProtocol.SLOT_AI
                        ? ("AI (" + AI_DIFF_LABELS[clampInt(sl.aiDiff, 0, 3)] + ")") : "Open");
                lanSlotNameViews[s].setTextColor(rgb(cfg.labelColor, 220));
            }

            setPosIfChanged(lanSideSpinners[s], clampInt(sl.sidePos, 0, Math.max(0, lanSideSpinners[s].getCount() - 1)));
            setPosIfChanged(lanColorSpinners[s], clampInt(sl.colorPos, 0, Math.max(0, lanColorSpinners[s].getCount() - 1)));
            setPosIfChanged(lanStartSpinners[s], clampInt(sl.startPos, 0, 8));
            setPosIfChanged(lanTeamSpinners[s], clampInt(sl.teamPos, 0, TEAM_LABELS.length - 1));
            lanSideSpinners[s].setEnabled(canEdit);
            lanColorSpinners[s].setEnabled(canEdit);
            lanStartSpinners[s].setEnabled(canEdit);
            lanTeamSpinners[s].setEnabled(canEdit);

            lanKickBtns[s].setVisibility((lanIsHost && sl.type == LanLobbyProtocol.SLOT_HUMAN) ? View.VISIBLE : View.GONE);
        }
    }

    private void onLanHostLaunchClicked() {
        if (selectedMap == null) {
            Toast.makeText(this, "Select a map first", Toast.LENGTH_SHORT).show();
            return;
        }
        int credits = CREDIT_STEPS[clampInt(lanSettings.creditsIdx, 0, CREDIT_STEPS.length - 1)];
        int humans = lanManager != null ? lanManager.countActiveHumans() : 1;
        String optsCsv = LanLobbyProtocol.formatLanOptionsCsv(
                credits, lanSettings.unitsIdx, lanSettings.shortGame, lanSettings.superweapons,
                lanSettings.mcvRepacks, lanSettings.crates, lanSettings.buildOffAlly, lanSettings.bases);
        String pname = currentLanPlayerName();
        prefs().edit().putString("lan_name", pname).putInt("lan_speed", lanSettings.gameSpeed).apply();

        if (humans <= 1) {
            // Solo waiting room launch (Host + AI): direct-launch into the match with all chosen settings!
            ModShellConfig.LaunchRequest req = new ModShellConfig.LaunchRequest();
            req.mapPath = selectedMap.filePath;
            req.playerName = pname;
            LanLobbyProtocol.RoomSlot hs = lanSlots[0];
            if (hs != null) {
                req.playerSide = (hs.sidePos <= 0 || hs.sidePos - 1 >= cfg.sides.size()) ? -2 : cfg.sides.get(hs.sidePos - 1).internalIndex;
                req.playerColor = (hs.colorPos <= 0 || hs.colorPos - 1 >= cfg.colors.size()) ? -2 : cfg.colors.get(hs.colorPos - 1).gameIndex;
                req.playerColorName = (hs.colorPos <= 0 || hs.colorPos - 1 >= cfg.colors.size()) ? "" : cfg.colors.get(hs.colorPos - 1).name;
                req.playerStart = hs.startPos <= 0 ? -2 : (hs.startPos - 1);
                req.playerTeam = hs.teamPos <= 0 ? -1 : (hs.teamPos - 1);
            }
            req.mpColorCount = cfg.colors.size();
            req.credits = credits;
            req.unitCount = lanSettings.unitsIdx;
            req.gameSpeed = lanSettings.gameSpeed;
            req.shortGame = lanSettings.shortGame;
            req.superweapons = lanSettings.superweapons;
            req.mcvRepacks = lanSettings.mcvRepacks;
            req.crates = lanSettings.crates;
            req.buildOffAlly = lanSettings.buildOffAlly;
            req.bases = lanSettings.bases;
            for (int s = 1; s < 8; ++s) {
                LanLobbyProtocol.RoomSlot ai = lanSlots[s];
                if (ai != null && ai.type == LanLobbyProtocol.SLOT_AI) {
                    req.aiDiff[s] = AI_DIFF_CODES[clampInt(ai.aiDiff, 0, AI_DIFF_CODES.length - 1)];
                    req.aiSide[s] = (ai.sidePos <= 0 || ai.sidePos - 1 >= cfg.sides.size()) ? -2 : cfg.sides.get(ai.sidePos - 1).internalIndex;
                    req.aiColor[s] = (ai.colorPos <= 0 || ai.colorPos - 1 >= cfg.colors.size()) ? -2 : cfg.colors.get(ai.colorPos - 1).gameIndex;
                    req.aiColorName[s] = (ai.colorPos <= 0 || ai.colorPos - 1 >= cfg.colors.size()) ? "" : cfg.colors.get(ai.colorPos - 1).name;
                    req.aiStart[s] = ai.startPos <= 0 ? -2 : (ai.startPos - 1);
                    req.aiTeam[s] = ai.teamPos <= 0 ? -1 : (ai.teamPos - 1);
                } else {
                    req.aiDiff[s] = -1;
                }
            }
            for (Map.Entry<String, CheckBox> e : lanDynamicChecks.entrySet()) {
                req.modOptions.put(e.getKey(), e.getValue().isChecked() ? "true" : "false");
            }
            for (Map.Entry<String, Spinner> e : lanDynamicDropdowns.entrySet()) {
                req.modOptions.put(e.getKey(), String.valueOf(Math.max(0, e.getValue().getSelectedItemPosition())));
            }
            File outDir = getExternalFilesDir(null);
            if (outDir == null) outDir = getFilesDir();
            if (!outDir.isDirectory()) outDir.mkdirs();
            File launchFile = new File(outDir, "mod_skirmish_launch.ini");
            try (FileOutputStream fos = new FileOutputStream(launchFile)) {
                fos.write(ModShellConfig.formatLaunchIni(req).getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Toast.makeText(this, "Could not launch: " + e.getMessage(), Toast.LENGTH_LONG).show();
                return;
            }
            playSfxLaunch();
            launchEngine(launchFile.getAbsolutePath(), ModShellConfig.launchMode(selectedMap, lanSettings.mode),
                    ModShellConfig.formatGameOptionsEnv(req.modOptions), null, -1, null, null, null,
                    buildLanLoadingPayload());
            return;
        }

        if (lanSettings.contentHash == null || lanSettings.contentHash.isEmpty()) {
            Toast.makeText(this, "Game files have not finished checking yet", Toast.LENGTH_SHORT).show();
            return;
        }

        // Check remote guest readiness
        for (int i = 1; i < 8; ++i) {
            if (lanSlots[i] != null && lanSlots[i].type == LanLobbyProtocol.SLOT_HUMAN && !lanSlots[i].ready) {
                Toast.makeText(this, "Waiting for " + lanSlots[i].name + " to mark READY", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        if (hasLanHashMismatch()) {
            Toast.makeText(this, "A player has different mod, map, or game files. Match the same build and files before launching.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        for (int i = 1; i < 8; ++i) {
            LanLobbyProtocol.RoomSlot slot = lanSlots[i];
            if (slot != null && slot.type == LanLobbyProtocol.SLOT_HUMAN
                    && (slot.contentHash == null || slot.contentHash.isEmpty())) {
                Toast.makeText(this, "Waiting for " + slot.name + " to finish checking game files", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        String peersCsv = lanManager != null ? LanLobbyProtocol.joinPeerIps(lanManager.getConnectedHumanIps()) : "";
        String modEnv = currentLanModOptionsEnv();
        LanLobbyProtocol.LaunchPayload payload = new LanLobbyProtocol.LaunchPayload(
                lanSettings.gameSpeed, peersCsv, optsCsv, modEnv);
        if (lanManager != null) lanManager.broadcastLaunch(payload);
        playSfxLaunch();
        launchEngine(null, null, payload.modOptionsEnv, "lan",
                payload.gameSpeed, pname, payload.peerIpsCsv, payload.optionsCsv,
                buildLanLoadingPayload());
    }

    // ------------------------------------------------------------------
    // View 6: Extras & Mod Links Dialog
    // ------------------------------------------------------------------

    private void showExtrasDialog() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(12), dp(16), dp(10));
        panel.setBackground(panelBg(245, 8, true));

        TextView info = smallLabel(cfg.title + "\n"
                + cfg.maps.size() + " maps \u2022 " + cfg.sides.size() + " factions \u2022 "
                + cfg.colors.size() + " MP colors \u2022 " + cfg.campaigns.size() + " campaign entries");
        info.setPadding(0, 0, 0, dp(10));
        panel.addView(info);

        if (cfg.modLinks.isEmpty()) {
            panel.addView(smallLabel("No external links declared in this mod's ClientDefinitions.ini / MainMenu.ini."));
        } else {
            for (ModShellConfig.ModLinkEntry link : cfg.modLinks) {
                TextView btn = smallButton(link.label.toUpperCase(Locale.ROOT), false, v -> {
                    playSfxButton();
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link.url)));
                    } catch (Throwable t) {
                        Toast.makeText(this, "Cannot open " + link.url, Toast.LENGTH_SHORT).show();
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
                blp.bottomMargin = dp(6);
                panel.addView(btn, blp);
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Extras & Mod Info")
                .setView(panel)
                .setPositiveButton("Close", (d, w) -> playSfxReturn())
                .show();
    }

    // ------------------------------------------------------------------
    // Interactive CnCNet-Style Map Placement Preview & Fullscreen Picker
    // ------------------------------------------------------------------

    private void updateSlotColorBar(int slot) {
        if (slot < 0 || slot >= 8 || slotColorBars[slot] == null) return;
        int cpos = colorSpinners[slot] != null ? colorSpinners[slot].getSelectedItemPosition() : 0;
        int sw = (cpos <= 0 || cpos - 1 >= cfg.colors.size())
                ? 0xFF607080 : rgb(cfg.colors.get(cpos - 1).rgb, 255);
        slotColorBars[slot].setBackgroundColor(sw);
    }

    private void refreshPlacementPreviews() {
        if (mapPreviewView != null) mapPreviewView.invalidate();
        if (fullscreenPreviewView != null) fullscreenPreviewView.invalidate();
    }

    private int slotColorRgb(int slot) {
        if (viewMode == ViewMode.LAN_WAITING) {
            LanLobbyProtocol.RoomSlot sl = (slot >= 0 && slot < 8) ? lanSlots[slot] : null;
            if (sl == null || sl.colorPos <= 0 || sl.colorPos - 1 >= cfg.colors.size()) return 0xFF3A4A5A;
            return rgb(cfg.colors.get(sl.colorPos - 1).rgb, 255);
        }
        int cpos = colorSpinners[slot] != null ? colorSpinners[slot].getSelectedItemPosition() : 0;
        if (cpos <= 0 || cpos - 1 >= cfg.colors.size()) return 0xFF3A4A5A;
        return rgb(cfg.colors.get(cpos - 1).rgb, 255);
    }

    private boolean isSlotActive(int slot) {
        if (viewMode == ViewMode.LAN_WAITING) {
            LanLobbyProtocol.RoomSlot sl = (slot >= 0 && slot < 8) ? lanSlots[slot] : null;
            return sl != null && sl.type != LanLobbyProtocol.SLOT_CLOSED;
        }
        if (slot == 0) return true;
        if (selectedMap != null && slot >= selectedMap.maxPlayers) return false;
        return diffSpinners[slot] != null && diffSpinners[slot].getSelectedItemPosition() > 0;
    }

    private int findSlotAtStart(int startIdx) {
        if (viewMode == ViewMode.LAN_WAITING) {
            for (int s = 0; s < 8; ++s) {
                if (!isSlotActive(s) || lanSlots[s] == null) continue;
                if (lanSlots[s].startPos == startIdx + 1) return s;
            }
            return -1;
        }
        for (int s = 0; s < 8; ++s) {
            if (!isSlotActive(s) || startSpinners[s] == null) continue;
            if (startSpinners[s].getSelectedItemPosition() == startIdx + 1) return s;
        }
        return -1;
    }

    private void assignStartToSlot(int startIdx, int targetSlot) {
        if (viewMode == ViewMode.LAN_WAITING) {
            if (lanManager == null) return;
            if (lanIsHost) {
                for (int s = 0; s < 8; ++s) {
                    if (lanSlots[s] != null && lanSlots[s].startPos == startIdx + 1) {
                        lanSlots[s].startPos = 0;
                    }
                }
                if (targetSlot >= 0 && targetSlot < 8 && lanSlots[targetSlot] != null) {
                    lanSlots[targetSlot].startPos = startIdx + 1;
                    if (targetSlot > 0 && lanSlots[targetSlot].type == LanLobbyProtocol.SLOT_CLOSED) {
                        lanSlots[targetSlot].type = LanLobbyProtocol.SLOT_AI;
                        lanSlots[targetSlot].aiDiff = 2;
                        lanSlots[targetSlot].ready = true;
                    }
                }
                lanManager.updateHostState(lanSettings, lanSlots);
            } else if (targetSlot == lanMySlot && lanMySlot >= 0 && lanSlots[lanMySlot] != null) {
                LanLobbyProtocol.RoomSlot me = lanSlots[lanMySlot];
                lanManager.sendMySlotUpdate(me.sidePos, me.colorPos, startIdx + 1, me.teamPos);
            }
            playSfxDrop();
            refreshPlacementPreviews();
            return;
        }
        // Clear any other slot using this starting spot so pins stay 1:1.
        for (int s = 0; s < 8; ++s) {
            if (startSpinners[s] != null && startSpinners[s].getSelectedItemPosition() == startIdx + 1) {
                startSpinners[s].setSelection(0);
            }
        }
        if (targetSlot >= 0 && targetSlot < 8 && startSpinners[targetSlot] != null) {
            startSpinners[targetSlot].setSelection(startIdx + 1);
            if (targetSlot > 0 && diffSpinners[targetSlot] != null &&
                    diffSpinners[targetSlot].getSelectedItemPosition() == 0) {
                diffSpinners[targetSlot].setSelection(2); // Activate as Medium AI
            }
        }
        playSfxDrop();
        refreshPlacementPreviews();
    }

    private void showPinMenu(View anchor, int startIdx) {
        PopupMenu pm = new PopupMenu(this, anchor);
        if (viewMode == ViewMode.LAN_WAITING && !lanIsHost) {
            if (lanMySlot >= 0) {
                pm.getMenu().add(0, lanMySlot, 0, "Spot " + (startIdx + 1) + " \u2192 MY SLOT");
            }
            pm.setOnMenuItemClickListener(item -> {
                assignStartToSlot(startIdx, item.getItemId());
                return true;
            });
            pm.show();
            return;
        }
        pm.getMenu().add(0, -1, 0, "Spot " + (startIdx + 1) + ": Unassign");
        int maxP = selectedMap != null ? Math.min(8, selectedMap.maxPlayers) : 8;
        pm.getMenu().add(0, 0, 1, "Spot " + (startIdx + 1) + " \u2192 YOU");
        for (int s = 1; s < maxP; ++s) {
            String tag;
            if (viewMode == ViewMode.LAN_WAITING) {
                LanLobbyProtocol.RoomSlot sl = lanSlots[s];
                tag = (sl != null && sl.type == LanLobbyProtocol.SLOT_HUMAN)
                        ? sl.name : ("Slot " + (s + 1) + " (AI)");
            } else {
                tag = isSlotActive(s)
                        ? ("AI " + s + " (" + AI_DIFF_LABELS[diffSpinners[s].getSelectedItemPosition()] + ")")
                        : ("AI " + s + " (activate)");
            }
            pm.getMenu().add(0, s, s + 1, "Spot " + (startIdx + 1) + " \u2192 " + tag);
        }
        pm.setOnMenuItemClickListener(item -> {
            assignStartToSlot(startIdx, item.getItemId());
            return true;
        });
        pm.show();
    }

    private void showFullscreenPlacementDialog() {
        if (selectedMap == null) return;
        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackgroundColor(0xFF0A0D12);
        wrap.setPadding(dp(8), dp(8), dp(8), dp(8));
        fullscreenPreviewView = new MapPlacementPreviewView(true);
        wrap.addView(fullscreenPreviewView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Starting Positions — " + selectedMap.name + " (tap any pin)")
                .setView(wrap)
                .setPositiveButton("Done", (d, w) -> playSfxButton())
                .create();
        dlg.setOnDismissListener(d -> fullscreenPreviewView = null);
        dlg.show();
    }

    private final class MapPlacementPreviewView extends View {
        private final boolean fullscreen;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dstRect = new RectF();
        private final float[] pinX = new float[8];
        private final float[] pinY = new float[8];
        private final boolean[] pinValid = new boolean[8];

        MapPlacementPreviewView(boolean fullscreen) {
            super(ModShellActivity.this);
            this.fullscreen = fullscreen;
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0) return;

            if (previewBmp != null && !previewBmp.isRecycled()) {
                float bw = previewBmp.getWidth(), bh = previewBmp.getHeight();
                float scale = Math.min(vw / Math.max(1f, bw), vh / Math.max(1f, bh));
                float dw = bw * scale, dh = bh * scale;
                dstRect.set((vw - dw) * 0.5f, (vh - dh) * 0.5f, (vw + dw) * 0.5f, (vh + dh) * 0.5f);
                canvas.drawBitmap(previewBmp, null, dstRect, paint);
            } else {
                dstRect.set(dp(6), dp(6), vw - dp(6), vh - dp(6));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x66161C24);
                canvas.drawRect(dstRect, paint);
                textPaint.setColor(rgb(cfg.labelColor, 180));
                textPaint.setTextSize(dp(11));
                canvas.drawText(selectedMap != null ? "No preview image" : "Select a map",
                        vw * 0.5f, vh * 0.5f, textPaint);
            }

            Arrays.fill(pinValid, false);
            if (selectedMap == null || selectedMap.waypointCount == 0) return;

            float radius = dp(fullscreen ? 16 : 11);
            int maxPins = Math.min(8, selectedMap.maxPlayers > 0 ? selectedMap.maxPlayers : 8);
            for (int i = 0; i < maxPins; ++i) {
                float u = selectedMap.waypointU[i];
                float v = selectedMap.waypointV[i];
                if (Float.isNaN(u) || Float.isNaN(v)) continue;
                float cx = dstRect.left + u * dstRect.width();
                float cy = dstRect.top + v * dstRect.height();
                pinX[i] = cx;
                pinY[i] = cy;
                pinValid[i] = true;

                int assigned = findSlotAtStart(i);
                int fillColor = assigned >= 0 ? slotColorRgb(assigned) : 0xDD10161D;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(fillColor);
                canvas.drawCircle(cx, cy, radius, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(assigned >= 0 ? 2 : 1));
                paint.setColor(assigned >= 0 ? 0xFFFFFFFF : rgb(accentColor(), 240));
                canvas.drawCircle(cx, cy, radius, paint);

                double lum = (Color.red(fillColor) * 0.299 + Color.green(fillColor) * 0.587 + Color.blue(fillColor) * 0.114);
                textPaint.setColor(lum > 150 ? 0xFF101418 : 0xFFFFFFFF);
                textPaint.setTextSize(dp(fullscreen ? 12 : 9));
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                String lbl = assigned == 0 ? "P" : (assigned > 0 ? ("A" + assigned) : String.valueOf(i + 1));
                canvas.drawText(lbl, cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() != MotionEvent.ACTION_UP) return true;
            float x = event.getX(), y = event.getY();
            float hitR = dp(fullscreen ? 26 : 18);
            int best = -1;
            float bestD2 = hitR * hitR;
            for (int i = 0; i < 8; ++i) {
                if (!pinValid[i]) continue;
                float dx = x - pinX[i], dy = y - pinY[i];
                float d2 = dx * dx + dy * dy;
                if (d2 <= bestD2) {
                    bestD2 = d2;
                    best = i;
                }
            }
            if (best >= 0) {
                showPinMenu(this, best);
            } else if (!fullscreen) {
                playSfxButton();
                showFullscreenPlacementDialog();
            }
            return true;
        }
    }

    // ------------------------------------------------------------------
    // View 3: Full Mod-Themed Adaptive Options Screen
    // ------------------------------------------------------------------

    private File modRa2IniFile() {
        File ext = getExternalFilesDir(null);
        if (ext == null) ext = getFilesDir();
        return new File(ext, "Game/YR/Mods/" + cfg.modDir.getName() + "/RA2MD.INI");
    }

    private File launcherSettingsFile() {
        File internal = new File(getFilesDir(), "RA2Native/settings");
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            File dir = new File(Environment.getExternalStorageDirectory(), "Documents/Ra2Native");
            if (dir.isDirectory() || dir.mkdirs()) return new File(dir, "settings");
        }
        File dir = internal.getParentFile();
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        return internal;
    }

    private Map<String, String> readKeyValues(File file) {
        Map<String, String> out = new LinkedHashMap<>();
        if (file == null || !file.isFile()) return out;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[(int) Math.min(file.length(), 1 << 20)];
            int n = in.read(buf);
            for (String line : new String(buf, 0, Math.max(n, 0), StandardCharsets.UTF_8).split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) out.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void writeKeyValues(File file, Map<String, String> map) {
        try {
            File dir = file.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : map.entrySet()) {
                sb.append(e.getKey()).append('=').append(e.getValue()).append('\n');
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private void showOptionsView() {
        viewMode = ViewMode.OPTIONS;
        root.removeAllViews();

        Bitmap bgBmp = getOptionsBg();
        if (bgBmp != null) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(bgBmp);
            root.addView(bg, matchParent());
        } else {
            root.setBackgroundColor(rgb(cfg.bgColor, 255));
        }
        View scrim = new View(this);
        scrim.setBackgroundColor(0xA8000000);
        root.addView(scrim, matchParent());

        File ra2IniFile = modRa2IniFile();
        ModShellConfig.IniDoc ra2Ini = ra2IniFile.isFile() ? ModShellConfig.readIni(ra2IniFile) : new ModShellConfig.IniDoc();
        File settingsFile = launcherSettingsFile();
        Map<String, String> settings = readKeyValues(settingsFile);

        int initScore = parsePercent(ra2Ini.get("Sound", "ScoreVolume", "0.70"), 70);
        int initSfx = parsePercent(ra2Ini.get("Sound", "SoundVolume", "0.80"), 80);
        int initVoice = parsePercent(ra2Ini.get("Sound", "VoiceVolume", "0.90"), 90);
        int initScroll = clampInt(parseIntSafe(ra2Ini.get("Options", "ScrollRate", "3"), 3), 0, 6);
        int initDetail = clampInt(parseIntSafe(ra2Ini.get("Options", "DetailLevel", "2"), 2), 0, 2);
        boolean initTooltips = !"no".equalsIgnoreCase(ra2Ini.get("Options", "ToolTips", "yes"))
                && !"0".equals(ra2Ini.get("Options", "ToolTips", "1"));

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(outer, matchParent());

        TextView header = new TextView(this);
        header.setText(cfg.title + " \u2014 Options");
        header.setTextColor(rgb(accentColor(), 255));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, 0, 0, dp(8));
        outer.addView(header);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        outer.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // LEFT PANE: Theme, Audio, Display & Extension Layers
        LinearLayout leftPane = makeOptionPane();
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f);
        lpLeft.rightMargin = dp(8);
        body.addView(leftPane, lpLeft);
        ScrollView leftScroll = new ScrollView(this);
        LinearLayout leftList = new LinearLayout(this);
        leftList.setOrientation(LinearLayout.VERTICAL);
        leftScroll.addView(leftList);
        leftPane.addView(leftScroll, matchParent());

        leftList.addView(sectionHeader("THEME & AUDIO"));
        List<String> accentNames = new ArrayList<>();
        accentNames.add("Mod Default");
        for (ModShellConfig.ColorEntry c : cfg.colors) accentNames.add(c.name);
        int curAccentIdx = clampInt(prefs().getInt("shell_accent_idx", 0), 0, Math.max(0, accentNames.size() - 1));
        Spinner spAccent = colorSpinner(accentNames);
        setPos(spAccent, curAccentIdx);
        LinearLayout accentRow = new LinearLayout(this);
        accentRow.setOrientation(LinearLayout.HORIZONTAL);
        accentRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams aRlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
        aRlp.bottomMargin = dp(3);
        accentRow.addView(smallLabel("Accent Theme"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.46f));
        accentRow.addView(spAccent, new LinearLayout.LayoutParams(0, dpUi(30), 0.54f));
        leftList.addView(accentRow, aRlp);

        List<Integer> scaleVals = Arrays.asList(85, 100, 115, 130);
        int curScalePct = prefs().getInt("shell_ui_scale", 100);
        int scaleIdx = Math.max(0, scaleVals.indexOf(curScalePct));
        Spinner spUiScale = addLabeledSpinner(leftList, "Menu / HUD Scale",
                Arrays.asList("Compact (85%)", "Normal (100%)", "Large (115%)", "Extra Large (130%)"), scaleIdx);

        CheckBox cbMenuMusic = addOptionCheck(leftList, "Mod Menu Music", musicEnabled);
        cbMenuMusic.setOnCheckedChangeListener((b, chk) -> {
            musicEnabled = chk;
            playSfxCheck();
            if (chk) startMenuMusic();
            else pauseMenuMusic();
        });
        CheckBox cbMenuSfx = addOptionCheck(leftList, "UI Click Sounds", sfxEnabled);
        cbMenuSfx.setOnCheckedChangeListener((b, chk) -> {
            sfxEnabled = chk;
            if (chk) playSfxCheck();
        });

        SeekBar sbMusic = addLabeledSeekBar(leftList, "In-Game Music Volume", 100, initScore, "%");
        SeekBar sbSfx = addLabeledSeekBar(leftList, "In-Game SFX Volume", 100, initSfx, "%");
        SeekBar sbVoice = addLabeledSeekBar(leftList, "In-Game Voice Volume", 100, initVoice, "%");

        leftList.addView(sectionHeader("DISPLAY & ENGINE"));
        SeekBar sbScroll = addLabeledSeekBar(leftList, "Scroll Speed", 6, initScroll, "");
        Spinner spDetail = addLabeledSpinner(leftList, "Detail Level", Arrays.asList("Low", "Medium", "High"), initDetail);
        CheckBox cbTooltips = addOptionCheck(leftList, "In-Game Tooltips", initTooltips);
        Spinner spScaling = addLabeledSpinner(leftList, "Display Scaling", Arrays.asList("Sharp", "Smooth"),
                "smooth".equals(settings.get("enh_scaling")) ? 1 : 0);
        Spinner spDisplayView = addLabeledSpinner(leftList, "Display View", Arrays.asList("Widescreen", "Normalscreen"),
                "normalscreen".equals(settings.get("enh_displayview")) ? 1 : 0);
        CheckBox cbVsync = addOptionCheck(leftList, "VSync", "on".equals(settings.get("enh_vsync")));
        CheckBox cbHdVeh = addOptionCheck(leftList, "HD Vehicles", "on".equals(settings.get("enh_hdvehicles")));

        leftList.addView(sectionHeader("EXTENSION LAYERS"));
        CheckBox cbPhobos = addOptionCheck(leftList, "Phobos Extension Layer", !"off".equals(settings.get("ext_phobos")));
        CheckBox cbAres = addOptionCheck(leftList, "Ares Extension Layer", !"off".equals(settings.get("ext_ares")));

        // RIGHT PANE: All Launcher Controls, Gestures & Quick Tools
        LinearLayout rightPane = makeOptionPane();
        body.addView(rightPane, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.5f));
        ScrollView rightScroll = new ScrollView(this);
        LinearLayout rightList = new LinearLayout(this);
        rightList.setOrientation(LinearLayout.VERTICAL);
        rightScroll.addView(rightList);
        rightPane.addView(rightScroll, matchParent());

        rightList.addView(sectionHeader("CONTROLS & SHELL"));
        String curCtrl = settings.getOrDefault("enh_controls", "mobile");
        boolean isPc = "classic".equals(curCtrl) || "modern".equals(curCtrl);
        Spinner spProfile = addLabeledSpinner(rightList, "Control Profile",
                Arrays.asList("Mobile (Touch)", "PC (Mouse)"), isPc ? 1 : 0);
        Spinner spModMenu = addLabeledSpinner(rightList, "Mod Menu Mode",
                Arrays.asList("CnCNet Shell", "Classic Menu"),
                "classic".equals(settings.get("enh_modmenu")) ? 1 : 0);
        List<String> camVals = Arrays.asList("50", "100", "150", "200");
        int camIdx = Math.max(0, camVals.indexOf(settings.getOrDefault("enh_camspeed", "100")));
        Spinner spCam = addLabeledSpinner(rightList, "Camera Speed",
                Arrays.asList("50%", "100%", "150%", "200%"), camIdx);
        Spinner spTwo = addLabeledSpinner(rightList, "Two-Finger Tap",
                Arrays.asList("Right Click", "Nothing (Faster Taps)"),
                "none".equals(settings.get("enh_twofinger")) ? 1 : 0);
        List<String> holdVals = Arrays.asList("450", "350", "600");
        int holdIdx = Math.max(0, holdVals.indexOf(settings.getOrDefault("enh_holdms", "450")));
        Spinner spHold = addLabeledSpinner(rightList, "Long-Press Time",
                Arrays.asList("450 ms", "350 ms", "600 ms"), holdIdx);
        List<String> dblVals = Arrays.asList("500", "300", "700");
        int dblIdx = Math.max(0, dblVals.indexOf(settings.getOrDefault("enh_doubletapms", "500")));
        Spinner spDbl = addLabeledSpinner(rightList, "Double-Tap Time",
                Arrays.asList("500 ms", "300 ms", "700 ms"), dblIdx);
        List<String> slopVals = Arrays.asList("10", "6", "16");
        int slopIdx = Math.max(0, slopVals.indexOf(settings.getOrDefault("enh_touchslop", "10")));
        Spinner spSlop = addLabeledSpinner(rightList, "Gesture Sensitivity",
                Arrays.asList("Normal", "High", "Low"), slopIdx);
        CheckBox cbZoom = addOptionCheck(rightList, "Pinch Zoom", !"off".equals(settings.get("enh_zoomgestures")));
        CheckBox cbEdge = addOptionCheck(rightList, "Edge Scrolling", !"off".equals(settings.get("enh_edgescroll")));
        CheckBox cbTapAgain = addOptionCheck(rightList, "Tap Again to Deploy", !"off".equals(settings.get("enh_tapagain")));
        CheckBox cbDoubleTap = addOptionCheck(rightList, "Double-Tap Type Select", !"off".equals(settings.get("enh_doubletap")));
        CheckBox cbHaptics = addOptionCheck(rightList, "Haptics", "on".equals(settings.get("enh_haptics")));
        CheckBox cbPerf = addOptionCheck(rightList, "Performance Stats", "on".equals(settings.get("enh_perflog")));

        rightList.addView(sectionHeader("QUICK TOOLS"));
        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView railBtn = smallButton("EDIT COMMAND RAIL", false, v -> {
            playSfxButton();
            try {
                startActivity(new Intent(this, RailEditorActivity.class));
            } catch (Throwable t) {
                Toast.makeText(this, "Could not open rail editor: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams t1Lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        t1Lp.rightMargin = dp(6);
        toolsRow.addView(railBtn, t1Lp);
        TextView diagBtn = smallButton("EXPORT DIAGNOSTICS", false, v -> {
            playSfxButton();
            File shared = Diagnostics.share(this, "ModShell export (" + cfg.title + ")", settingsFile);
            if (shared == null) {
                Toast.makeText(this, "Diagnostics could not be packaged.", Toast.LENGTH_SHORT).show();
            }
        });
        toolsRow.addView(diagBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.bottomMargin = dp(6);
        rightList.addView(toolsRow, trLp);

        TextView resetBtn = smallButton("RESET DEFAULTS", false, v -> {
            playSfxButton();
            new AlertDialog.Builder(this)
                    .setTitle("Reset Options")
                    .setMessage("Reset shell theme, controls, and engine options to defaults? Your selected game and mod will be kept.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Reset", (d, w) -> {
                        prefs().edit()
                                .putInt("shell_accent_idx", 0)
                                .putInt("shell_ui_scale", 100)
                                .putBoolean("shell_music", true)
                                .putBoolean("shell_sfx", true)
                                .apply();
                        invalidateFallbackIcons();
                        musicEnabled = true;
                        sfxEnabled = true;
                        Map<String, String> cur = readKeyValues(settingsFile);
                        cur.put("enh_controls", "mobile");
                        cur.put("enh_modmenu", "shell");
                        cur.put("enh_camspeed", "100");
                        cur.put("enh_twofinger", "rightclick");
                        cur.put("enh_holdms", "450");
                        cur.put("enh_doubletapms", "500");
                        cur.put("enh_touchslop", "10");
                        cur.put("enh_zoomgestures", "on");
                        cur.put("enh_edgescroll", "on");
                        cur.put("enh_tapagain", "on");
                        cur.put("enh_doubletap", "on");
                        cur.put("enh_haptics", "off");
                        cur.put("enh_perflog", "off");
                        cur.put("enh_scaling", "sharp");
                        cur.put("enh_displayview", "widescreen");
                        cur.put("enh_vsync", "off");
                        cur.put("enh_hdvehicles", "off");
                        cur.put("ext_phobos", "on");
                        cur.put("ext_ares", "on");
                        writeKeyValues(settingsFile, cur);
                        Toast.makeText(this, "Options reset to defaults", Toast.LENGTH_SHORT).show();
                        showOptionsView();
                    })
                    .show();
        });
        rightList.addView(resetBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));

        // Bottom Bar
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(0, dp(8), 0, 0);

        bottomBar.addView(smallButton("BACK", false, v -> {
            playSfxReturn();
            showMainMenu();
        }), new LinearLayout.LayoutParams(dp(110), dp(42)));

        View spacer1 = new View(this);
        bottomBar.addView(spacer1, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView classicBtn = smallButton("CLASSIC OPTIONS", false, v -> {
            playSfxButton();
            launchEngine(null, null, null, "options");
        });
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(160), dp(42));
        cLp.rightMargin = dp(8);
        bottomBar.addView(classicBtn, cLp);

        bottomBar.addView(smallButton("SAVE & APPLY", true, v -> {
            playSfxButton();
            int newAccent = Math.max(0, Math.min(cfg.colors.size(), spAccent.getSelectedItemPosition()));
            int newScale = scaleVals.get(clampInt(spUiScale.getSelectedItemPosition(), 0, scaleVals.size() - 1));
            prefs().edit()
                    .putInt("shell_accent_idx", newAccent)
                    .putInt("shell_ui_scale", newScale)
                    .putBoolean("shell_music", cbMenuMusic.isChecked())
                    .putBoolean("shell_sfx", cbMenuSfx.isChecked())
                    .apply();
            invalidateFallbackIcons();

            Map<String, Map<String, String>> iniPatch = new LinkedHashMap<>();
            Map<String, String> snd = new LinkedHashMap<>();
            snd.put("ScoreVolume", String.format(Locale.US, "%.2f", sbMusic.getProgress() / 100.0f));
            snd.put("SoundVolume", String.format(Locale.US, "%.2f", sbSfx.getProgress() / 100.0f));
            snd.put("VoiceVolume", String.format(Locale.US, "%.2f", sbVoice.getProgress() / 100.0f));
            iniPatch.put("Sound", snd);
            Map<String, String> opts = new LinkedHashMap<>();
            opts.put("ScrollRate", String.valueOf(sbScroll.getProgress()));
            opts.put("DetailLevel", String.valueOf(spDetail.getSelectedItemPosition()));
            opts.put("ToolTips", cbTooltips.isChecked() ? "yes" : "no");
            iniPatch.put("Options", opts);
            ModShellConfig.patchIniSection(ra2IniFile, iniPatch);

            Map<String, String> updated = readKeyValues(settingsFile);
            updated.put("enh_scaling", spScaling.getSelectedItemPosition() == 1 ? "smooth" : "sharp");
            updated.put("enh_displayview", spDisplayView.getSelectedItemPosition() == 1 ? "normalscreen" : "widescreen");
            updated.put("enh_vsync", cbVsync.isChecked() ? "on" : "off");
            updated.put("enh_hdvehicles", cbHdVeh.isChecked() ? "on" : "off");
            updated.put("enh_controls", spProfile.getSelectedItemPosition() == 1 ? "classic" : "mobile");
            updated.put("enh_modmenu", spModMenu.getSelectedItemPosition() == 1 ? "classic" : "shell");
            updated.put("enh_camspeed", camVals.get(clampInt(spCam.getSelectedItemPosition(), 0, camVals.size() - 1)));
            updated.put("enh_twofinger", spTwo.getSelectedItemPosition() == 1 ? "none" : "rightclick");
            updated.put("enh_holdms", holdVals.get(clampInt(spHold.getSelectedItemPosition(), 0, holdVals.size() - 1)));
            updated.put("enh_doubletapms", dblVals.get(clampInt(spDbl.getSelectedItemPosition(), 0, dblVals.size() - 1)));
            updated.put("enh_touchslop", slopVals.get(clampInt(spSlop.getSelectedItemPosition(), 0, slopVals.size() - 1)));
            updated.put("enh_zoomgestures", cbZoom.isChecked() ? "on" : "off");
            updated.put("enh_edgescroll", cbEdge.isChecked() ? "on" : "off");
            updated.put("enh_tapagain", cbTapAgain.isChecked() ? "on" : "off");
            updated.put("enh_doubletap", cbDoubleTap.isChecked() ? "on" : "off");
            updated.put("enh_haptics", cbHaptics.isChecked() ? "on" : "off");
            updated.put("enh_perflog", cbPerf.isChecked() ? "on" : "off");
            updated.put("ext_phobos", cbPhobos.isChecked() ? "on" : "off");
            updated.put("ext_ares", cbAres.isChecked() ? "on" : "off");
            writeKeyValues(settingsFile, updated);

            Toast.makeText(this, "Options saved", Toast.LENGTH_SHORT).show();
            showMainMenu();
        }), new LinearLayout.LayoutParams(dp(160), dp(42)));

        outer.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout makeOptionPane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setBackground(panelBg(215, 6, false));
        pane.setPadding(dp(12), dp(10), dp(12), dp(10));
        return pane;
    }

    private TextView sectionHeader(String text) {
        TextView hdr = new TextView(this);
        hdr.setText(text);
        hdr.setTextColor(rgb(accentColor(), 235));
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(10));
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.setPadding(0, dp(2), 0, dp(6));
        return hdr;
    }

    private CheckBox addOptionCheck(LinearLayout parent, String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setChecked(checked);
        cb.setTextColor(rgb(cfg.labelColor, 245));
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(11));
        cb.setSingleLine(true);
        cb.setEllipsize(TextUtils.TruncateAt.END);
        cb.setOnClickListener(v -> playSfxCheck());
        parent.addView(cb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpUi(32)));
        return cb;
    }

    private SeekBar addLabeledSeekBar(LinearLayout parent, String label, int max, int value, final String suffix) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = dp(4);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        TextView lbl = smallLabel(label);
        top.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView valTv = smallLabel(value + suffix);
        valTv.setTextColor(rgb(accentColor(), 245));
        top.addView(valTv);
        wrap.addView(top);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(clampInt(value, 0, max));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                valTv.setText(progress + suffix);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        wrap.addView(sb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(wrap, wlp);
        return sb;
    }

    private void showLaunchOverlay(String message) {
        if (launchOverlay != null && root != null) {
            root.removeView(launchOverlay);
        }
        FrameLayout overlay = new FrameLayout(this);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setBackgroundColor(0xFF06080C);

        Bitmap bgBmp = (viewMode == ViewMode.LOBBY || viewMode == ViewMode.LAN_WAITING) && previewBmp != null && !previewBmp.isRecycled()
                ? previewBmp
                : (viewMode == ViewMode.CAMPAIGN ? getCampaignBg() : getLobbyBg());
        if (bgBmp != null && !bgBmp.isRecycled()) {
            ImageView bg = new ImageView(this);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            bg.setImageBitmap(bgBmp);
            overlay.addView(bg, matchParent());
        }

        View scrim = new View(this);
        scrim.setBackgroundColor(0xB805070B);
        overlay.addView(scrim, matchParent());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(28), dp(22), dp(28), dp(22));
        card.setBackground(panelBg(232, 10, true));

        if (logoBmp != null && !logoBmp.isRecycled()) {
            ImageView lg = new ImageView(this);
            lg.setAdjustViewBounds(true);
            lg.setMaxHeight(dp(56));
            lg.setMaxWidth(dp(220));
            lg.setImageBitmap(logoBmp);
            LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lglp.bottomMargin = dp(10);
            card.addView(lg, lglp);
        } else {
            Bitmap ic = fallbackMenuIcon(viewMode == ViewMode.CAMPAIGN ? "campaign"
                    : (viewMode == ViewMode.LAN_WAITING || viewMode == ViewMode.LAN_LOBBY ? "lan" : "skirmish"), 40);
            if (ic != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(ic);
                LinearLayout.LayoutParams ivlp = new LinearLayout.LayoutParams(dp(40), dp(40));
                ivlp.bottomMargin = dp(8);
                card.addView(iv, ivlp);
            }
        }

        if (cfg != null) {
            TextView modTv = new TextView(this);
            modTv.setText(cfg.title.toUpperCase(Locale.ROOT));
            modTv.setTextColor(rgb(accentColor(), 245));
            modTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            modTv.setTypeface(Typeface.DEFAULT_BOLD);
            modTv.setPadding(0, 0, 0, dp(4));
            card.addView(modTv);
        }

        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextColor(rgb(cfg != null ? cfg.labelColor : 0xF5F5EB, 255));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        card.addView(tv);

        ProgressBar pb = new ProgressBar(this);
        pb.setIndeterminate(true);
        if (Build.VERSION.SDK_INT >= 21) {
            pb.setIndeterminateTintList(ColorStateList.valueOf(rgb(accentColor(), 255)));
        }
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(dp(28), dp(28));
        pblp.topMargin = dp(12);
        card.addView(pb, pblp);

        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        overlay.addView(card, cLp);

        launchOverlay = overlay;
        root.addView(overlay, matchParent());
    }

    // ------------------------------------------------------------------
    // Mod Theme Music & UI SFX (best-effort, zero crash on unsupported codecs)
    // ------------------------------------------------------------------

    private void initSoundEffects() {
        try {
            if (soundPool != null) {
                soundPool.release();
                soundPool = null;
            }
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            soundPool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build();
            if (cfg.sfxButton != null) sfxBtnId = soundPool.load(cfg.sfxButton.getAbsolutePath(), 1);
            if (cfg.sfxCheckbox != null) sfxChkId = soundPool.load(cfg.sfxCheckbox.getAbsolutePath(), 1);
            if (cfg.sfxReturn != null) sfxRetId = soundPool.load(cfg.sfxReturn.getAbsolutePath(), 1);
            if (cfg.sfxDropdown != null) sfxDropId = soundPool.load(cfg.sfxDropdown.getAbsolutePath(), 1);
            if (cfg.sfxGameCreated != null) sfxLaunchId = soundPool.load(cfg.sfxGameCreated.getAbsolutePath(), 1);
            else if (cfg.sfxJoinGame != null) sfxLaunchId = soundPool.load(cfg.sfxJoinGame.getAbsolutePath(), 1);
        } catch (Throwable ignored) {
            soundPool = null;
        }
    }

    private void playSfx(int id) {
        if (!sfxEnabled || soundPool == null || id == 0) return;
        try {
            soundPool.play(id, 0.7f, 0.7f, 1, 0, 1.0f);
        } catch (Throwable ignored) {
        }
    }

    private void playSfxButton() { playSfx(sfxBtnId); }
    private void playSfxCheck() { playSfx(sfxChkId != 0 ? sfxChkId : sfxBtnId); }
    private void playSfxReturn() { playSfx(sfxRetId != 0 ? sfxRetId : sfxBtnId); }
    private void playSfxDrop() { playSfx(sfxDropId != 0 ? sfxDropId : sfxBtnId); }
    private void playSfxLaunch() { playSfx(sfxLaunchId != 0 ? sfxLaunchId : sfxBtnId); }

    private void startMenuMusic() {
        if (!musicEnabled || cfg == null) return;
        boolean hasFile = cfg.menuMusic != null && cfg.menuMusic.isFile();
        if (!hasFile) {
            startMixMenuMusic();
            return;
        }
        try {
            if (musicPlayer != null) {
                if (!musicPlayer.isPlaying()) musicPlayer.start();
                return;
            }
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(cfg.menuMusic.getAbsolutePath());
            mp.setLooping(true);
            mp.setVolume(0.55f, 0.55f);
            mp.setOnPreparedListener(player -> {
                if (musicEnabled && !isFinishing() && !isDestroyed()) {
                    try {
                        player.start();
                    } catch (Throwable ignored) {
                    }
                }
            });
            mp.setOnErrorListener((player, what, extra) -> {
                try {
                    player.release();
                } catch (Throwable ignored) {
                }
                if (musicPlayer == player) musicPlayer = null;
                startMixMenuMusic();
                return true;
            });
            musicPlayer = mp;
            mp.prepareAsync();
        } catch (Throwable ignored) {
            if (musicPlayer != null) {
                try {
                    musicPlayer.release();
                } catch (Throwable ignored2) {
                }
                musicPlayer = null;
            }
            startMixMenuMusic();
        }
    }

    private void startMixMenuMusic() {
        if (!musicEnabled || cfg == null || cfg.mixMenuMusic == null) return;
        if (mixMusicPlayer == null) {
            mixMusicPlayer = new MixWaveMusicPlayer(cfg.mixMenuMusic);
            mixMusicPlayer.setVolume(0.55f);
        }
        mixMusicPlayer.start();
    }

    private void pauseMenuMusic() {
        if (musicPlayer != null) {
            try {
                if (musicPlayer.isPlaying()) musicPlayer.pause();
            } catch (Throwable ignored) {
            }
        }
        if (mixMusicPlayer != null) {
            mixMusicPlayer.pause();
        }
    }

    private void releaseAudio() {
        if (musicPlayer != null) {
            try {
                musicPlayer.stop();
            } catch (Throwable ignored) {
            }
            try {
                musicPlayer.release();
            } catch (Throwable ignored) {
            }
            musicPlayer = null;
        }
        if (mixMusicPlayer != null) {
            mixMusicPlayer.release();
            mixMusicPlayer = null;
        }
        if (soundPool != null) {
            try {
                soundPool.release();
            } catch (Throwable ignored) {
            }
            soundPool = null;
        }
        sfxBtnId = sfxChkId = sfxRetId = sfxDropId = sfxLaunchId = 0;
    }

    private static int parsePercent(String raw, int fallback) {
        try {
            float v = Float.parseFloat(raw.trim());
            return clampInt(Math.round(v <= 1.0f ? v * 100.0f : v), 0, 100);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int parseIntSafe(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private int pickSideIndex(Spinner sp) {
        if (sp == null) return -2;
        int pos = sp.getSelectedItemPosition();
        return (pos <= 0 || pos - 1 >= cfg.sides.size()) ? -2 : cfg.sides.get(pos - 1).internalIndex;
    }

    private int pickColorIndex(Spinner sp) {
        if (sp == null) return -2;
        int pos = sp.getSelectedItemPosition();
        return (pos <= 0 || pos - 1 >= cfg.colors.size()) ? -2 : cfg.colors.get(pos - 1).gameIndex;
    }

    private String pickColorName(Spinner sp) {
        if (sp == null) return "";
        int pos = sp.getSelectedItemPosition();
        return (pos <= 0 || pos - 1 >= cfg.colors.size()) ? "" : cfg.colors.get(pos - 1).name;
    }

    private int pickStart(Spinner sp) {
        if (sp == null) return -2;
        int pos = sp.getSelectedItemPosition();
        return pos <= 0 ? -2 : (pos - 1);
    }

    private int pickTeam(Spinner sp) {
        if (sp == null) return -1;
        int pos = sp.getSelectedItemPosition();
        return pos <= 0 ? -1 : (pos - 1);
    }

    private TextView smallLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(rgb(cfg.labelColor, 225));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(11));
        return tv;
    }

    private TextView smallButton(String text, boolean primary, View.OnClickListener onClick) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(rgb(primary ? 0xFFFFFF : cfg.labelColor, 255));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(primary ? 13 : 11));
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(panelBg(primary ? 240 : 195, 6, primary));
        tv.setClickable(true);
        tv.setFocusable(true);
        tv.setOnClickListener(onClick);
        return tv;
    }

    private Spinner factionSpinner(final List<String> sideNames) {
        Spinner sp = new Spinner(this);
        sp.setPadding(0, 0, 0, 0);
        sp.setMinimumHeight(0);
        sp.setMinimumWidth(0);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, 0, sideNames) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                return buildFactionItemView(sideNames, pos, convert, false);
            }

            @Override
            public View getDropDownView(int pos, View convert, ViewGroup parent) {
                return buildFactionItemView(sideNames, pos, convert, true);
            }
        };
        sp.setAdapter(adapter);
        sp.setBackground(panelBg(230, 3, false));
        return sp;
    }

    private View buildFactionItemView(List<String> sideNames, int pos, View convert, boolean dropdown) {
        LinearLayout row;
        ImageView iv;
        TextView tv;
        if (convert instanceof LinearLayout && ((LinearLayout) convert).getChildCount() == 2
                && ((LinearLayout) convert).getChildAt(0) instanceof ImageView) {
            row = (LinearLayout) convert;
            iv = (ImageView) row.getChildAt(0);
            tv = (TextView) row.getChildAt(1);
        } else {
            row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            row.addView(iv);
            tv = new TextView(this);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dropdown ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT));

        if (dropdown) {
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackgroundColor(rgb(cfg.bgColor, 250));
        } else {
            row.setPadding(dp(4), 0, dp(3), 0);
            row.setBackgroundColor(Color.TRANSPARENT);
        }

        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(
                dp(dropdown ? 30 : 22), dp(dropdown ? 18 : 14));
        ivLp.rightMargin = dp(dropdown ? 8 : 4);
        iv.setLayoutParams(ivLp);

        Bitmap bmp = sideBadgeBitmap(pos);
        if (bmp != null) {
            iv.setImageBitmap(bmp);
            iv.setVisibility(View.VISIBLE);
        } else {
            iv.setImageDrawable(null);
            iv.setVisibility(View.GONE);
        }

        tv.setText(pos >= 0 && pos < sideNames.size() ? sideNames.get(pos) : "");
        tv.setTextColor(rgb(cfg.labelColor, 255));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(dropdown ? 12 : 11));
        return row;
    }

    private Spinner colorSpinner(final List<String> colorNames) {
        Spinner sp = new Spinner(this);
        sp.setPadding(0, 0, 0, 0);
        sp.setMinimumHeight(0);
        sp.setMinimumWidth(0);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, 0, colorNames) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                return buildColorItemView(colorNames, pos, convert, false);
            }

            @Override
            public View getDropDownView(int pos, View convert, ViewGroup parent) {
                return buildColorItemView(colorNames, pos, convert, true);
            }
        };
        sp.setAdapter(adapter);
        sp.setBackground(panelBg(230, 3, false));
        return sp;
    }

    private View buildColorItemView(List<String> colorNames, int pos, View convert, boolean dropdown) {
        LinearLayout row;
        View swatch;
        TextView tv;
        if (convert instanceof LinearLayout && ((LinearLayout) convert).getChildCount() == 2
                && !( ((LinearLayout) convert).getChildAt(0) instanceof ImageView)) {
            row = (LinearLayout) convert;
            swatch = row.getChildAt(0);
            tv = (TextView) row.getChildAt(1);
        } else {
            row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            swatch = new View(this);
            row.addView(swatch);
            tv = new TextView(this);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        row.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dropdown ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT));

        if (dropdown) {
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackgroundColor(rgb(cfg.bgColor, 250));
        } else {
            row.setPadding(dp(4), 0, dp(2), 0);
            row.setBackgroundColor(Color.TRANSPARENT);
        }

        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                dp(dropdown ? 14 : 10), dp(dropdown ? 16 : 14));
        swLp.rightMargin = dp(dropdown ? 8 : 4);
        swatch.setLayoutParams(swLp);
        int swColor = (pos <= 0 || pos - 1 >= cfg.colors.size())
                ? 0xFF707880 : rgb(cfg.colors.get(pos - 1).rgb, 255);
        swatch.setBackgroundColor(swColor);

        tv.setText(pos >= 0 && pos < colorNames.size() ? colorNames.get(pos) : "");
        tv.setTextColor(rgb(cfg.labelColor, 255));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(dropdown ? 12 : 11));
        return row;
    }

    private Spinner styledSpinner(List<String> items) {
        return styledSpinner(items, false);
    }

    private Spinner styledSpinner(final List<String> items, final boolean centered) {
        Spinner sp = new Spinner(this);
        sp.setPadding(0, 0, 0, 0);
        sp.setMinimumHeight(0);
        sp.setMinimumWidth(0);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, 0, items) {
            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                TextView tv = (convert instanceof TextView) ? (TextView) convert : new TextView(ModShellActivity.this);
                tv.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                tv.setText(pos >= 0 && pos < items.size() ? items.get(pos) : "");
                tv.setTextColor(rgb(cfg.labelColor, 255));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(11));
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setIncludeFontPadding(false);
                tv.setMinHeight(0);
                tv.setMinimumHeight(0);
                tv.setGravity(centered ? Gravity.CENTER : (Gravity.CENTER_VERTICAL | Gravity.START));
                tv.setPadding(dp(centered ? 2 : 5), 0, dp(centered ? 2 : 4), 0);
                tv.setBackgroundColor(Color.TRANSPARENT);
                return tv;
            }

            @Override
            public View getDropDownView(int pos, View convert, ViewGroup parent) {
                TextView tv = (convert instanceof TextView) ? (TextView) convert : new TextView(ModShellActivity.this);
                tv.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                tv.setText(pos >= 0 && pos < items.size() ? items.get(pos) : "");
                tv.setTextColor(rgb(cfg.labelColor, 255));
                tv.setBackgroundColor(rgb(cfg.bgColor, 250));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, spUi(12));
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setPadding(dp(12), dp(9), dp(12), dp(9));
                tv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                return tv;
            }
        };
        sp.setAdapter(adapter);
        sp.setBackground(panelBg(230, 3, false));
        return sp;
    }

    private void recyclePreview() {
        if (previewBmp != null) {
            previewBmp.recycle();
            previewBmp = null;
        }
        refreshPlacementPreviews();
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static Bitmap decodeBounded(File f, int maxDim) {
        if (f == null || !f.isFile()) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            int sample = 1;
            int biggest = Math.max(bounds.outWidth, bounds.outHeight);
            while (biggest / sample > maxDim) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
