package com.winlator;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.preference.PreferenceManager;

import com.google.android.material.navigation.NavigationView;
import com.winlator.alsaserver.ALSAClient;
import com.winlator.bridge.ControlsReturn;
import com.winlator.bridge.GameLaunchActivity;
import com.winlator.bridge.GameTools;
import com.winlator.bridge.SaveSync;
import com.winlator.bridge.ToolLibraryDialog;
import com.winlator.cheat.CheatSearchDialog;
import com.winlator.cheat.CheatSession;
import com.winlator.cheat.CheatStore;
import com.winlator.container.AudioDrivers;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.Shortcut;
import com.winlator.contentdialog.ActiveWindowsDialog;
import com.winlator.contentdialog.AudioDriverConfigDialog;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.contentdialog.DXVKConfigDialog;
import com.winlator.contentdialog.DebugDialog;
import com.winlator.contentdialog.GameSpeedDialog;
import com.winlator.contentdialog.ScreenEffectDialog;
import com.winlator.contentdialog.TurnipConfigDialog;
import com.winlator.contentdialog.VKD3DConfigDialog;
import com.winlator.contentdialog.VirGLConfigDialog;
import com.winlator.contentdialog.WineD3DConfigDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.DefaultVersion;
import com.winlator.core.EnvVars;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.KeyValueSet;
import com.winlator.core.LocaleHelper;
import com.winlator.core.PreloaderDialog;
import com.winlator.core.ProcessHelper;
import com.winlator.core.ScreenshotSaver;
import com.winlator.core.StringUtils;
import com.winlator.core.UpdateChecker;
import com.winlator.core.TarCompressorUtils;
import com.winlator.core.UnitUtils;
import com.winlator.core.Win32AppWorkarounds;
import com.winlator.core.WineInfo;
import com.winlator.core.WineInstaller;
import com.winlator.core.WineRegistryEditor;
import com.winlator.core.WineStartMenuCreator;
import com.winlator.core.WineThemeManager;
import com.winlator.core.WineUtils;
import com.winlator.inputcontrols.Binding;
import com.winlator.inputcontrols.ControlsProfile;
import com.winlator.inputcontrols.ExternalController;
import com.winlator.inputcontrols.InputControlsManager;
import com.winlator.inputcontrols.TouchHaptics;
import com.winlator.renderer.GLRenderer;
import com.winlator.renderer.ViewTransformation;
import com.winlator.services.ForegroundService;
import com.winlator.speed.GameSpeed;
import com.winlator.speed.SpeedController;
import com.winlator.speed.Timescale;
import com.winlator.widget.FrameRating;
import com.winlator.widget.ImeInputView;
import com.winlator.widget.InputControlsView;
import com.winlator.widget.MagnifierMath;
import com.winlator.widget.MagnifierView;
import com.winlator.widget.SeekBar;
import com.winlator.widget.TouchpadView;
import com.winlator.widget.XServerView;
import com.winlator.winhandler.TaskManagerDialog;
import com.winlator.winhandler.WinHandler;
import com.winlator.xconnector.UnixSocketConfig;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.XEnvironment;
import com.winlator.xenvironment.components.ALSAServerComponent;
import com.winlator.xenvironment.components.GuestProgramLauncherComponent;
import com.winlator.xenvironment.components.NetworkInfoUpdateComponent;
import com.winlator.xenvironment.components.PulseAudioComponent;
import com.winlator.xenvironment.components.SysVSharedMemoryComponent;
import com.winlator.xenvironment.components.VirGLRendererComponent;
import com.winlator.xenvironment.components.VortekRendererComponent;
import com.winlator.xenvironment.components.XServerComponent;
import com.winlator.xserver.Atom;
import com.winlator.xserver.Property;
import com.winlator.xserver.ScreenInfo;
import com.winlator.xserver.Window;
import com.winlator.xserver.WindowManager;
import com.winlator.xserver.XServer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class XServerDisplayActivity extends AppCompatActivity implements NavigationView.OnNavigationItemSelectedListener {
    /**
     * The bridge game id of the session on screen, or null. One process, one session (singleTask), so
     * a static is enough for the storage screen to refuse deleting the folder a game is running from.
     */
    public static volatile String activeBridgeGameId;
    private XServerView xServerView;
    private InputControlsView inputControlsView;
    private TouchpadView touchpadView;
    private XEnvironment environment;
    private DrawerLayout drawerLayout;
    private Container container;
    /**
     * Guards exit(): the drawer path stops the guest, whose waitFor thread then calls exit()
     * again through the termination callback. Harmless while exit() only finished the activity,
     * but the save export below must not run twice.
     */
    private final AtomicBoolean exiting = new AtomicBoolean(false);
    /** Set by {@link #onNewIntent}; the launch to restart into once this session has torn down. */
    private Intent relaunchIntent;
    /** Null unless DGPlayer asked for in-game layout edits back. */
    private ControlsReturn controlsReturn;
    private XServer xServer;
    private InputControlsManager inputControlsManager;
    private RootFS rootFS;
    private FrameRating frameRating;
    private Runnable editInputControlsCallback;
    private static final int EDIT_CONTROLS_PROFILE_REQUEST_CODE = 100;
    private Shortcut shortcut;
    private String[] graphicsDriver = {GraphicsDrivers.DEFAULT_VULKAN_DRIVER, GraphicsDrivers.DEFAULT_OPENGL_DRIVER};
    private String audioDriver = Container.DEFAULT_AUDIO_DRIVER;
    private String dxwrapper = Container.DEFAULT_DXWRAPPER;
    private ScreenInfo screenInfo = new ScreenInfo(Container.DEFAULT_SCREEN_SIZE);
    private KeyValueSet[] dxwrapperConfig;
    private KeyValueSet[] graphicsDriverConfig = {new KeyValueSet(), new KeyValueSet()};
    private KeyValueSet audioDriverConfig;
    private String wincomponents;
    private WineInfo wineInfo;
    private final EnvVars envVars = new EnvVars();
    private EnvVars overrideEnvVars;
    private ClipboardManager clipboardManager;
    private SharedPreferences preferences;
    private final WinHandler winHandler = new WinHandler(this);
    private float globalCursorSpeed = 1.0f;
    private boolean capturePointerOnExternalMouse = true;
    private MagnifierView magnifierView;
    private DebugDialog debugDialog;
    public int frameRatingWindowId = -1;
    private Win32AppWorkarounds win32AppWorkarounds;
    private String screenEffectProfile;
    // Multi-disc games from the DGPlayer bridge: the container's single CD-ROM drive (X:) holds
    // one of these disc folders at a time, swapped via the drawer menu like a physical drive.
    private String[] cdPaths;
    private String[] cdLabels;
    private int currentCdIndex = 0;
    // Helper programs from the manifest's tool= lines (GameTools); unix paths and drawer names.
    private String[] toolPaths;
    private String[] toolNames;
    /** Between starting a tool and the game coming back; one tool at a time. */
    private final AtomicBoolean toolActive = new AtomicBoolean(false);
    private SpeedController speedController;
    /** Created on first use; only when the bridge caller allowed it (CheatSession.EXTRA_CHEAT_SEARCH). */
    private CheatSession cheatSession;
    private TextView speedIndicator;
    private TextView mouseModeIndicator;
    /** The soft keyboard's editor; see ImeInputView for why text cannot go as key events alone. */
    private ImeInputView imeInputView;
    /** Hangul (or other) text the keyboard is still composing, which the game cannot be given yet. */
    private TextView composingIndicator;
    private android.content.BroadcastReceiver debugImeReceiver;
    private final Runnable hideMouseModeIndicator = () -> mouseModeIndicator.setVisibility(View.GONE);

    @Override
    public void onCreate(Bundle savedInstanceState) {
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        AppUtils.hideSystemUI(this);
        AppUtils.keepScreenOn(this);
        setContentView(R.layout.xserver_display_activity);
        ForegroundService.startSession(this);
        activeBridgeGameId = getIntent().getStringExtra(SaveSync.EXTRA_GAME_ID);

        final PreloaderDialog preloaderDialog = new PreloaderDialog(this);
        preferences = PreferenceManager.getDefaultSharedPreferences(this);
        boolean useAndroidClipboardOnWine = preferences.getBoolean("use_android_clipboard_on_wine", false);
        clipboardManager = useAndroidClipboardOnWine ? (ClipboardManager)getSystemService(CLIPBOARD_SERVICE) : null;

        drawerLayout = findViewById(R.id.DrawerLayout);
        drawerLayout.setOnApplyWindowInsetsListener((view, windowInsets) -> windowInsets.replaceSystemWindowInsets(0, 0, 0, 0));
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);

        NavigationView navigationView = findViewById(R.id.NavigationView);
        ProcessHelper.removeAllDebugCallbacks();
        boolean enableLogs = preferences.getBoolean("enable_wine_debug", false) || preferences.getInt("box64_logs", 0) >= 1;
        if (enableLogs) ProcessHelper.addDebugCallback(debugDialog = new DebugDialog(this));
        // Debug builds: guest stdout/stderr to logcat (tag WineLog), so a WINEDEBUG set through the
        // game's envVars can be read over adb without the in-app log window.
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            ProcessHelper.addDebugCallback(line -> Log.d("WineLog", line));
        }
        Menu menu = navigationView.getMenu();
        menu.findItem(R.id.menu_item_logs).setVisible(enableLogs);
        cdPaths = getIntent().getStringArrayExtra("cd_paths");
        cdLabels = getIntent().getStringArrayExtra("cd_labels");
        // Swapping only means anything with two or more discs; single-CD games stay menu-free.
        menu.findItem(R.id.menu_item_change_disc).setVisible(cdPaths != null && cdPaths.length > 1);
        toolPaths = getIntent().getStringArrayExtra(GameTools.EXTRA_TOOL_PATHS);
        toolNames = getIntent().getStringArrayExtra(GameTools.EXTRA_TOOL_NAMES);
        menu.findItem(R.id.menu_item_game_tools).setVisible(toolPaths != null && toolNames != null
                && toolPaths.length > 0 && toolPaths.length == toolNames.length);
        // Game files (its D: drive): only for bridge launches, which are the ones with a game folder.
        menu.findItem(R.id.menu_item_game_files).setVisible(getIntent().getBooleanExtra("from_bridge", false)
                && getIntent().getStringExtra(SaveSync.EXTRA_GAME_ID) != null);
        // The caller decides (DGPlayer: premium). Launches from our own UI never show it.
        menu.findItem(R.id.menu_item_cheat_search).setVisible(getIntent().getBooleanExtra(CheatSession.EXTRA_CHEAT_SEARCH, false));
        // Saved cheats apply from the start of the game, without the dialog ever being opened.
        if (getIntent().getBooleanExtra(CheatSession.EXTRA_CHEAT_SEARCH, false) && getIntent().hasExtra(CheatStore.EXTRA_CHEATS_URI)) {
            getCheatSession();
        }
        // Games are launched straight from dsam3/retrople, so this is where most users ever see an
        // update: a quiet daily check marks the menu item instead of interrupting the game.
        UpdateChecker.checkInBackground(this, () -> {
            menu.findItem(R.id.menu_item_app_update).setTitle(R.string.app_update_new);
            if (UpdateChecker.shouldNotifyKnownUpdate(this)) AppUtils.showToast(this, R.string.update_available_in_menu);
        });
        navigationView.setNavigationItemSelectedListener(this);

        rootFS = RootFS.find(this);

        if (!isGenerateWineprefix()) {
            ContainerManager containerManager = new ContainerManager(this);
            container = containerManager.getContainerById(getIntent().getIntExtra("container_id", 0));
            // A shortcut or caller can still point at a container that has since been removed.
            if (container == null) {
                AppUtils.showToast(this, R.string.container_not_found);
                finish();
                return;
            }
            containerManager.activateContainer(container);

            boolean wineprefixNeedsUpdate = container.getExtra("wineprefixNeedsUpdate").equals("t");
            if (wineprefixNeedsUpdate) {
                preloaderDialog.show(R.string.updating_system_files);
                WineUtils.updateWineprefix(this, (status) -> {
                    if (status == 0) {
                        container.putExtra("wineprefixNeedsUpdate", null);
                        container.putExtra("wincomponents", null);
                        container.saveData();
                        AppUtils.restartActivity(this);
                    }
                    else finish();
                });
                return;
            }

            win32AppWorkarounds = new Win32AppWorkarounds(this);

            String wineVersion = container.getWineVersion();
            wineInfo = WineInfo.fromIdentifier(this, wineVersion);

            if (wineInfo != WineInfo.MAIN_WINE_INFO) rootFS.setWinePath(wineInfo.path);

            String shortcutPath = getIntent().getStringExtra("shortcut_path");
            if (shortcutPath != null && !shortcutPath.isEmpty()) shortcut = new Shortcut(container, new File(shortcutPath));

            String graphicsDriver = container.getGraphicsDriver();
            audioDriver = container.getAudioDriver();
            String dxwrapper = container.getDXWrapper();
            wincomponents = container.getWinComponents();
            String dxwrapperConfig = container.getDXWrapperConfig();
            String graphicsDriverConfig = container.getGraphicsDriverConfig();
            audioDriverConfig = new KeyValueSet(container.getAudioDriverConfig());
            screenInfo = resolveScreenInfo(container.getScreenSize());

            if (shortcut != null) {
                graphicsDriver = shortcut.getExtra("graphicsDriver", container.getGraphicsDriver());
                audioDriver = shortcut.getExtra("audioDriver", container.getAudioDriver());
                dxwrapper = shortcut.getExtra("dxwrapper", container.getDXWrapper());
                wincomponents = shortcut.getExtra("wincomponents", container.getWinComponents());
                dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig());
                graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig());
                audioDriverConfig = new KeyValueSet(shortcut.getExtra("audioDriverConfig", container.getAudioDriverConfig()));
                screenInfo = resolveScreenInfo(shortcut.getExtra("screenSize", container.getScreenSize()));

                String dinputMapperType = shortcut.getExtra("dinputMapperType");
                if (!dinputMapperType.isEmpty()) winHandler.gamepadHandler.setDInputMapperType(Byte.parseByte(dinputMapperType));

                win32AppWorkarounds.applyStartupWorkarounds(!shortcut.wmClass.isEmpty() ? shortcut.wmClass : shortcut.path);
            }
            else {
                Intent intent = getIntent();
                if (intent.hasExtra("exec_path")) win32AppWorkarounds.applyStartupWorkarounds(FileUtils.getName(intent.getStringExtra("exec_path")));
            }

            this.graphicsDriver = GraphicsDrivers.parseIdentifiers(graphicsDriver);
            this.graphicsDriverConfig = GraphicsDrivers.parseConfigs(graphicsDriver, graphicsDriverConfig);
            this.dxwrapper = DXWrappers.parseIdentifier(dxwrapper);
            this.dxwrapperConfig = DXWrappers.parseConfigs(dxwrapper, dxwrapperConfig);
        }

        preloaderDialog.show(R.string.starting_up);

        inputControlsManager = new InputControlsManager(this);
        xServer = new XServer(this, screenInfo);
        xServer.setWinHandler(winHandler);
        final boolean[] flags = {false, shortcut != null || getIntent().hasExtra("exec_path")};
        xServer.windowManager.addOnWindowModificationListener(new WindowManager.OnWindowModificationListener() {
            @Override
            public void onUpdateWindowContent(Window window) {
                if (window.id == frameRatingWindowId) frameRating.update();
            }

            @Override
            public void onMapWindow(Window window) {
                if (!flags[0] && window.isRenderable() && !window.getClassName().isEmpty()) {
                    xServerView.getRenderer().setCursorVisible(true);
                    preloaderDialog.closeOnUiThread();
                    flags[0] = true;
                }

                if (flags[1] && window.attributes.isViewable() && window.isDesktopWindow()) {
                    window.attributes.setViewable(false);
                    if (window.attributes.isEnabled()) window.disableAllDescendants();
                }

                if (win32AppWorkarounds != null) win32AppWorkarounds.applyWindowWorkarounds(window);
                changeFrameRatingVisibility(window, true);
            }

            @Override
            public void onUnmapWindow(Window window) {
                changeFrameRatingVisibility(window, false);
            }
        });

        setupUI();

        Executors.newSingleThreadExecutor().execute(() -> {
            if (!isGenerateWineprefix()) {
                setupWineSystemFiles();
                extractGraphicsDriverFiles();
                changeWineAudioDriver();
            }
            setupXEnvironment();
        });
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.setSystemLocale(newBase));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == MainActivity.EDIT_INPUT_CONTROLS_REQUEST_CODE) {
            // The Overlay Opacity slider saves on every move, so pick it up however the screen was left.
            applyOverlayOpacityPreference();
            if (resultCode == Activity.RESULT_OK) {
                if (editInputControlsCallback != null) editInputControlsCallback.run();
                returnControlsProfile();
            }
            editInputControlsCallback = null;
        }
        else if (requestCode == EDIT_CONTROLS_PROFILE_REQUEST_CODE) {
            // resultCode ignored: ControlsEditorActivity never sets one, it writes every change
            // straight to the profile file. That file is what has to be picked up again.
            applyOverlayOpacityPreference();
            reloadInputControls();
            returnControlsProfile();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);

        Log.i("DGPointer", "onWindowFocusChanged: hasFocus=" + hasFocus + ", captureSetting=" + capturePointerOnExternalMouse);
        if (hasFocus) {
            // Returning from the notification shade or a dialog can leave the bars shown.
            AppUtils.hideSystemUI(this);
            if (capturePointerOnExternalMouse && touchpadView != null) touchpadView.ensurePointerCapture();

            if (winHandler != null && clipboardManager != null && clipboardManager.hasPrimaryClip()) {
                ClipData primaryClip = clipboardManager.getPrimaryClip();
                if (primaryClip != null && primaryClip.getItemCount() > 0) {
                    winHandler.setClipboardData(primaryClip.getItemAt(0).getText().toString());
                }
            }
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (environment != null) {
            xServerView.onResume();
            environment.onResume();
        }
        ForegroundService.onResumeSession(this);
        UpdateChecker.onResume(this);
        if (inputControlsView != null) inputControlsView.resumeAutoHide();
    }

    @Override
    public void onPause() {
        ForegroundService.onPauseSession(this);
        super.onPause();
        if (inputControlsView != null) {
            inputControlsView.pauseAutoHide();
            inputControlsView.cancelMacro();
        }
        if (imeInputView != null) imeInputView.clearComposing();
        if (environment != null && !isInPictureInPictureMode()) {
            environment.onPause();
            xServerView.onPause();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        ForegroundService.setPipMode(isInPictureInPictureMode);
    }

    /**
     * This activity is {@code singleTask}, so a second launch from the bridge arrives here instead
     * of {@code onCreate}. Without this the new intent would be dropped on the floor and the
     * running session would simply come back to the foreground: the player edits a setting in
     * DGPlayer, presses Play, and nothing changes - or presses Play on a different game and gets
     * the old one.
     *
     * <p>A session cannot be replaced in place; everywhere else in this app switching sessions is a
     * process restart ({@code AppUtils.restartApplication}). So end this session through the normal
     * exit path, which exports its saves first, and let it restart into the bridge with the new
     * intent.
     *
     * <p>Identical launches are left alone. Pressing Play on the game already running must resume
     * it, not restart it and throw away everything since the last in-game save, so the decision
     * rests on the session key the bridge computes over the whole launch configuration.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!intent.getBooleanExtra("from_bridge", false)) return;

        String incoming = intent.getStringExtra(GameLaunchActivity.EXTRA_SESSION_KEY);
        String current = getIntent().getStringExtra(GameLaunchActivity.EXTRA_SESSION_KEY);
        if (incoming == null || incoming.equals(current)) {
            // Same session, so the game resumes - but GameLaunchActivity has already written the
            // layout DGPlayer sent into the profile file, and an edited layout keeps its id (and so
            // the session key). Without this the resumed game keeps drawing the old one.
            reloadInputControls();
            if (controlsReturn != null) controlsReturn.rebase();
            return;
        }

        relaunchIntent = intent;
        exit();
    }

    @Override
    protected void onDestroy() {
        if (debugImeReceiver != null) unregisterReceiver(debugImeReceiver);
        if (cheatSession != null) cheatSession.close();
        winHandler.stop();
        if (environment != null) environment.stopEnvironmentComponents();
        terminateGuestProcesses("destroy", 0);
        // Back to 1x first: the audio and Present scales are static, and a relaunched session that
        // reuses this process must not inherit them. Then invalidate the mapping, so any guest
        // process still holding it falls back to real time.
        if (speedController != null) speedController.reset();
        Timescale.close();
        ForegroundService.stopSession(this);
        String gameId = getIntent().getStringExtra(SaveSync.EXTRA_GAME_ID);
        if (gameId != null && gameId.equals(activeBridgeGameId)) activeBridgeGameId = null;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (environment != null) {
            if (!drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.openDrawer(GravityCompat.START);
            }
            else drawerLayout.closeDrawers();
        }
    }

    @Override
    public boolean onNavigationItemSelected(@NonNull MenuItem item) {
        final GLRenderer renderer = xServerView.getRenderer();
        switch (item.getItemId()) {
            case R.id.menu_item_keyboard:
                toggleSoftKeyboard();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_input_controls:
                showInputControlsDialog();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_toggle_fullscreen:
                renderer.toggleFullscreen();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_task_manager:
                (new TaskManagerDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_active_windows:
                (new ActiveWindowsDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_game_speed:
                (new GameSpeedDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_cheat_search:
                showCheatSearchDialog();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_game_tools:
                showGameToolsDialog();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_game_files: {
                // ForResult: GameFilesActivity checks its caller (our own package passes).
                Intent filesIntent = new Intent(this, com.winlator.bridge.GameFilesActivity.class);
                filesIntent.putExtra(com.winlator.bridge.GameFilesActivity.EXTRA_GAME_ID,
                        getIntent().getStringExtra(SaveSync.EXTRA_GAME_ID));
                startActivityForResult(filesIntent, 0);
                drawerLayout.closeDrawers();
                break;
            }
            case R.id.menu_item_magnifier:
                if (magnifierView == null) {
                    final FrameLayout container = findViewById(R.id.FLXServerDisplay);
                    magnifierView = new MagnifierView(this);
                    magnifierView.setZoomButtonCallback(this::adjustMagnifierZoom);
                    magnifierView.setZoomValue(renderer.getMagnifierZoom());
                    magnifierView.setHideButtonCallback(() -> {
                        container.removeView(magnifierView);
                        magnifierView = null;
                    });
                    container.addView(magnifierView);
                }
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_screen_effect:
                (new ScreenEffectDialog(this)).show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_pip_mode:
                PictureInPictureParams pipParams = (new PictureInPictureParams.Builder())
                    .setAspectRatio(screenInfo.aspectRatio())
                    .build();
                enterPictureInPictureMode(pipParams);
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_logs:
                debugDialog.show();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_touchpad_help:
                showTouchpadHelpDialog();
                break;
            case R.id.menu_item_app_update:
                UpdateChecker.check(this, true, true);
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_change_disc:
                showChangeDiscDialog();
                drawerLayout.closeDrawers();
                break;
            case R.id.menu_item_exit:
                exit();
                break;
        }
        return true;
    }

    public SharedPreferences getPreferences() {
        return preferences;
    }

    public SpeedController getSpeedController() {
        return speedController;
    }

    private void handleControlsCommand(Binding binding) {
        if (binding == Binding.KEY_DGP_FAST_FORWARD) {
            speedController.toggleFastForward();
        }
        else if (binding == Binding.KEY_DGP_SLOW_MOTION) {
            speedController.toggleSlowMotion();
        }
        else if (binding == Binding.KEY_DGP_RELATIVE_MOUSE) {
            // Touch <-> Swipe, which is what DGPlayer's MOUSE_TOUCH_SWIPE (mapped to this binding)
            // means. It used to flip xServer's relative mouse movement instead; that stays on the
            // Input Controls dialog checkbox. Session-only - the startup mode lives in Settings > Mouse.
            boolean touchMode = !touchpadView.isMoveCursorToTouchpoint();
            touchpadView.setMoveCursorToTouchpoint(touchMode);
            showMouseModeIndicator(touchMode);
        }
        else if (binding == Binding.KEY_DGP_KEYBOARD) {
            // Already a toggle (InputMethodManager.toggleSoftInput).
            toggleSoftKeyboard();
        }
        else if (binding == Binding.KEY_DGP_MENU) {
            // Opens the drawer, or closes it when it is already open.
            onBackPressed();
        }
        else if (binding == Binding.KEY_DGP_SCREENSHOT) {
            takeGalleryScreenshot();
        }
        else if (binding == Binding.KEY_DGP_CHEAT) {
            showCheatSearchDialog();
        }
        else if (binding == Binding.KEY_DGP_ZOOM_IN || binding == Binding.KEY_DGP_ZOOM_OUT) {
            // Same 0.25 step and 1.0..3.0 range as the Magnifier panel's +/- buttons. The panel need
            // not be open; if it is, adjustMagnifierZoom keeps its "125%" text in sync. The indicator
            // shows the value even at the bounds so a tap that changes nothing is still explained.
            adjustMagnifierZoom(binding == Binding.KEY_DGP_ZOOM_IN ? 0.25f : -0.25f);
            showTransientIndicator("🔍 " + (int) (xServerView.getRenderer().getMagnifierZoom() * 100) + "%");
        }
        else if (binding == Binding.KEY_DGP_EDIT_CONTROLS) {
            ControlsProfile profile = inputControlsView.getProfile();
            if (profile != null) {
                Intent intent = new Intent(this, ControlsEditorActivity.class);
                intent.putExtra("profile_id", profile.id);
                startActivityForResult(intent, EDIT_CONTROLS_PROFILE_REQUEST_CODE);
            }
        }
    }

    /**
     * Drawer entry and DGPlayer VPAD "Cheat" button. The same gate for both: a layout can carry the
     * button for a player who may not use it (layouts are shared between games, and premium can lapse).
     */
    private void showCheatSearchDialog() {
        if (!getIntent().getBooleanExtra(CheatSession.EXTRA_CHEAT_SEARCH, false)) {
            AppUtils.showToast(this, R.string.cheat_not_available);
            return;
        }
        (new CheatSearchDialog(this, getCheatSession())).show();
    }

    private CheatSession getCheatSession() {
        if (cheatSession == null) {
            cheatSession = new CheatSession(getIntent().getStringExtra("exec_path"),
                    CheatStore.from(this, getIntent().getParcelableExtra(CheatStore.EXTRA_CHEATS_URI)));
        }
        return cheatSession;
    }

    /** DGPlayer VPAD camera button: the game image (letterbox cropped) goes to the phone's gallery. */
    private void takeGalleryScreenshot() {
        GLRenderer renderer = xServerView.getRenderer();
        Rect crop = null;
        if (!renderer.isFullscreen()) {
            ViewTransformation vt = renderer.viewTransformation;
            crop = new Rect(vt.viewOffsetX, vt.viewOffsetY, vt.viewOffsetX + vt.viewWidth, vt.viewOffsetY + vt.viewHeight);
        }
        ScreenshotSaver.capture(this, xServerView, crop, screenshotBaseName(),
                getIntent().getStringExtra(GameLaunchActivity.EXTRA_SCREENSHOT_FOLDER));
    }

    /**
     * Named after the game the caller launched (its game_id, i.e. the zip's file name without
     * extension - what DGPlayer names screenshots of every other console after), falling back to the
     * executable only for launches from Winlator's own UI. The extension is stripped here rather than
     * in ScreenshotSaver: game_id already has none, and a name such as "foo-1.03" has a dot that is
     * not an extension.
     */
    private String screenshotBaseName() {
        String name = getIntent().getStringExtra(GameLaunchActivity.EXTRA_SCREENSHOT_NAME);
        // Both callers send it extension-less today; drop an archive extension should one ever arrive,
        // but nothing else ("foo-1.03" keeps its dot).
        if (name != null) name = name.trim().replaceFirst("(?i)\\.(zip|7z)$", "");
        if (name != null && !name.isEmpty()) return name;
        String execPath = getIntent().getStringExtra("exec_path");
        return execPath != null ? FileUtils.getBasename(execPath) : "winrunner";
    }

    /**
     * Kills every guest process that is still alive once the environment is down. Stopping the
     * components only kills the launcher's direct child (box64 running start.exe) and takes the X
     * server away; wineserver, winhandler and the game itself were reparented to init long ago and
     * survived that whenever the session was replaced through {@link #onNewIntent} - the relaunch
     * keeps this process alive, so nothing closed their pipes, and the old game kept spinning at a
     * full core next to the new one (Corum3: the new session showed 1.5 fps until the old
     * Corum3.exe was killed by hand). Guests are found by executable path under the rootfs, which
     * holds across the process restart that a relaunch does.
     */
    private void terminateGuestProcesses(String when, long graceMillis) {
        if (rootFS == null) return;
        List<String> killed = ProcessHelper.killGuestProcesses(rootFS.getRootDir(), graceMillis);
        if (!killed.isEmpty()) Log.w("DGPlayerBridge", "guest processes still alive at "+when+", terminated: "+killed);
    }

    private void exit() {
        // Set before stopping the guest, because stopping it re-enters exit() from the waitFor thread.
        if (!exiting.compareAndSet(false, true)) return;

        winHandler.stop();
        if (environment != null) environment.stopEnvironmentComponents();
        // Before the save export below: a game that is still running could write after the
        // archive was taken, and a leftover one would keep burning a core under the next session.
        terminateGuestProcesses("exit", 1000);

        final Intent intent = getIntent();
        // Launched by DGPlayer: just end this task so the caller's app comes back to the foreground.
        // Restarting into MainActivity would strand the user in Winlator's container list instead of
        // returning them to the game library they pressed Play from.
        if (intent.getBooleanExtra("from_bridge", false)) {
            Runnable work = () -> {
                // A game tool still open on Exit: its picks sit in a tracked folder (UdieToo: the
                // save folder) and must not end up in the save archive.
                GameTools.unstage(stagedMarker());
                // Ahead of finish(), so Android cannot reclaim the process mid-export once the task
                // is gone. exportOnExit never throws and no-ops when the caller sent no save_uri.
                SaveSync.exportOnExit(this, container, intent.getStringExtra(SaveSync.EXTRA_GAME_ID),
                        intent.getParcelableExtra(SaveSync.EXTRA_SAVE_URI));
                // Normally already sent when the editor closed; this catches an edit that did not
                // come back through onActivityResult (process death while the editor was open).
                if (controlsReturn != null) controlsReturn.exportIfChanged();
                runOnUiThread(() -> {
                    setResult(RESULT_OK);
                    if (relaunchIntent != null) {
                        // Same shape as AppUtils.restartApplication: hand the launch to a fresh
                        // task, then take the process down so the next session starts clean.
                        // Straight into a new session, not back through GameLaunchActivity: the
                        // bridge already prepared this launch before handing it here (container,
                        // copies, save restore, session baseline), and relaunchIntent is its
                        // XServerDisplayActivity intent. Routing it through GameLaunchActivity
                        // again was refused by BridgeSecurity in release builds (a same-app
                        // startActivity has no calling package), lacked DGPlayer's extras
                        // (content_uri, manifest_ini) and re-ran the save restore.
                        Intent restart = Intent.makeRestartActivityTask(
                                new ComponentName(this, XServerDisplayActivity.class));
                        restart.putExtras(relaunchIntent);
                        startActivity(restart);
                        finish();
                        Runtime.getRuntime().exit(0);
                    }
                    else finish();
                });
            };
            // File I/O, so never on the UI thread. The guest termination path already runs on the
            // waitFor executor and can do the work inline.
            if (Looper.myLooper() == Looper.getMainLooper()) Executors.newSingleThreadExecutor().execute(work);
            else work.run();
            return;
        }

        if (intent.hasExtra("exec_path")) {
            AppUtils.RestartApplicationOptions options = new AppUtils.RestartApplicationOptions();
            options.containerId = container.id;
            options.startPath = FileUtils.getDirname(intent.getStringExtra("exec_path"));
            AppUtils.restartApplication(this, options);
        }
        else AppUtils.restartApplication(this);
        ForegroundService.stopSession(this);
    }

    private void setupWineSystemFiles() {
        String appVersion = String.valueOf(AppUtils.getVersionCode(this));
        String rfsVersion = String.valueOf(rootFS.getVersion());
        boolean containerDataChanged = false;

        boolean wineprefixWasUpdated = WineUtils.isWineprefixWasUpdated(container);
        if (!container.getExtra("appVersion").equals(appVersion) || !container.getExtra("rfsVersion").equals(rfsVersion) || wineprefixWasUpdated) {
            applyGeneralPatches(container);
            container.putExtra("appVersion", appVersion);
            container.putExtra("rfsVersion", rfsVersion);
            containerDataChanged = true;
        }

        if (verifyUserRegistry()) containerDataChanged = true;
        if (extractDXWrapperFiles()) containerDataChanged = true;

        if (!wincomponents.equals(container.getExtra("wincomponents"))) {
            extractWinComponentFiles();
            container.putExtra("wincomponents", wincomponents);
            containerDataChanged = true;
        }

        String desktopTheme = container.getDesktopTheme();
        if (!(desktopTheme+","+xServer.screenInfo).equals(container.getExtra("desktopTheme"))) {
            WineThemeManager.apply(this, new WineThemeManager.ThemeInfo(desktopTheme), xServer.screenInfo);
            container.putExtra("desktopTheme", desktopTheme+","+xServer.screenInfo);
            containerDataChanged = true;
        }

        WineStartMenuCreator.create(this, container);
        WineUtils.createDosdevicesSymlinks(container, true);
        // createDosdevicesSymlinks just pointed X: at the empty stock drive_x; insert disc 1
        // before Wine starts so a CD check passes from the very first frame.
        if (cdPaths != null && cdPaths.length > 0) insertCd(currentCdIndex);

        String startupSelection = String.valueOf(container.getStartupSelection());
        if (!startupSelection.equals(container.getExtra("startupSelection")) || wineprefixWasUpdated) {
            WineUtils.changeServicesStatus(container, container.getStartupSelection());
            container.putExtra("startupSelection", startupSelection);
            containerDataChanged = true;
        }

        boolean openAndroidBrowserFromWine = preferences.getBoolean("open_android_browser_from_wine", true);
        String openAndroidBrowserFromWineStr = openAndroidBrowserFromWine ? "t" : "f";
        if (!openAndroidBrowserFromWineStr.equals(container.getExtra("openAndroidBrowserFromWine")) || wineprefixWasUpdated) {
            WineUtils.changeBrowsersRegistryKey(container, openAndroidBrowserFromWine);
            container.putExtra("openAndroidBrowserFromWine", openAndroidBrowserFromWineStr);
            containerDataChanged = true;
        }

        if (containerDataChanged) container.saveData();
    }

    private void setupXEnvironment() {
        // Guests of a previous process life (crash, force-stop while the relaunch was in flight)
        // would otherwise share wineserver sockets and CPU with the session about to start.
        terminateGuestProcesses("session start", 0);
        String rootPath = rootFS.getRootDir().getPath();
        envVars.put("MESA_DEBUG", "silent");
        envVars.put("MESA_NO_ERROR", "1");
        envVars.put("WINEPREFIX", rootPath+RootFS.WINEPREFIX);
        envVars.put("WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", "1");

        boolean enableWineDebug = preferences.getBoolean("enable_wine_debug", false);
        String wineDebugChannels = preferences.getString("wine_debug_channels", SettingsFragment.DEFAULT_WINE_DEBUG_CHANNELS);
        envVars.put("WINEDEBUG", enableWineDebug && !wineDebugChannels.isEmpty() ? "+"+wineDebugChannels.replace(",", ",+") : "-all");

        FileUtils.clear(rootFS.getTmpDir());

        // Game speed: the patched ntdll in the rootfs maps this file and derives its monotonic clock
        // from it. Created after the wipe above, and named by an env var rather than a fixed guest
        // path because the container has no chroot - the guest sees these host paths verbatim.
        File timescaleFile = new File(rootFS.getRootDir(), Timescale.FILE_NAME);
        Timescale.open(timescaleFile);
        envVars.put(Timescale.ENV_VAR, timescaleFile.getPath());

        GuestProgramLauncherComponent guestProgramLauncherComponent = new GuestProgramLauncherComponent();

        if (container != null) {
            if (container.getHUDMode() == FrameRating.Mode.FULL.ordinal()) envVars.put("X11_WND_GPU_INFO", "1");

            String desktopName = shortcut != null || getIntent().hasExtra("exec_path") ? "nogui" : "shell";
            String guestExecutable = "wine explorer /desktop="+desktopName+","+xServer.screenInfo+" "+getWineStartCommand();
            guestProgramLauncherComponent.setGuestExecutable(guestExecutable);

            envVars.putAll(container.getEnvVars());
            if (shortcut != null) envVars.putAll(shortcut.getExtra("envVars"));
            if (!envVars.has("WINEESYNC")) envVars.put("WINEESYNC", "1");

            guestProgramLauncherComponent.setBox64Preset(shortcut != null ? shortcut.getExtra("box64Preset", container.getBox64Preset()) : container.getBox64Preset());
        }

        environment = new XEnvironment(this, rootFS);
        environment.addComponent(new SysVSharedMemoryComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)));
        environment.addComponent(new XServerComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.XSERVER_PATH)));
        environment.addComponent(new NetworkInfoUpdateComponent());

        if (audioDriver.equals(AudioDrivers.ALSA)) {
            envVars.put("ANDROID_ALSA_SERVER", rootPath+UnixSocketConfig.ALSA_SERVER_PATH);
            envVars.put("ANDROID_ASERVER_USE_SHM", ALSAClient.USE_SHARED_MEMORY ? "true" : "false");

            ALSAClient.Options options = ALSAClient.Options.fromKeyValueSet(audioDriverConfig);
            environment.addComponent(new ALSAServerComponent(UnixSocketConfig.create(rootPath, UnixSocketConfig.ALSA_SERVER_PATH), options));
        }
        else if (audioDriver.equals(AudioDrivers.PULSEAUDIO)) {
            PulseAudioComponent pulseAudioComponent = new PulseAudioComponent(UnixSocketConfig.create(rootPath, UnixSocketConfig.PULSE_SERVER_PATH));
            envVars.put("PULSE_SERVER", rootPath+UnixSocketConfig.PULSE_SERVER_PATH);

            if (!audioDriverConfig.isEmpty()) {
                envVars.put("PULSE_LATENCY_MSEC", audioDriverConfig.getInt("latencyMillis", AudioDriverConfigDialog.DEFAULT_LATENCY_MILLIS));
                pulseAudioComponent.setVolume(audioDriverConfig.getFloat("volume", AudioDriverConfigDialog.DEFAULT_VOLUME));
                pulseAudioComponent.setPerformanceMode(audioDriverConfig.getInt("performanceMode", AudioDriverConfigDialog.DEFAULT_PERFORMANCE_MODE));
            }
            else envVars.put("PULSE_LATENCY_MSEC", AudioDriverConfigDialog.DEFAULT_LATENCY_MILLIS);
            environment.addComponent(pulseAudioComponent);
        }

        if (graphicsDriver[0].equals(GraphicsDrivers.VORTEK)) {
            VortekRendererComponent.Options options = VortekRendererComponent.Options.fromKeyValueSet(this, graphicsDriverConfig[0]);
            VortekRendererComponent vortekRendererComponent = new VortekRendererComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.VORTEK_SERVER_PATH), options);
            environment.addComponent(vortekRendererComponent);
        }
        if (graphicsDriver[1].equals(GraphicsDrivers.VIRGL)) {
            environment.addComponent(new VirGLRendererComponent(xServer, UnixSocketConfig.create(rootPath, UnixSocketConfig.VIRGL_SERVER_PATH)));
        }

        guestProgramLauncherComponent.setEnvVars(envVars);
        guestProgramLauncherComponent.setTerminationCallback((status) -> exit());
        environment.addComponent(guestProgramLauncherComponent);

        if (isGenerateWineprefix()) {
            wineInfo = getIntent().getParcelableExtra("wine_info");
            if (wineInfo != null) WineInstaller.generateWineprefix(wineInfo, environment);
        }
        if (overrideEnvVars != null) {
            envVars.putAll(overrideEnvVars);
            overrideEnvVars = null;
        }
        environment.startEnvironmentComponents();
        // Timescale.open() above reset the mapping to 1x; push whatever the session is actually on.
        speedController.reapply();

        winHandler.start();
        envVars.clear();
        graphicsDriver = null;
        dxwrapperConfig = null;
        graphicsDriverConfig = null;
        audioDriver = null;
        audioDriverConfig = null;
        wincomponents = null;
    }

    private void setupUI() {
        FrameLayout rootView = findViewById(R.id.FLXServerDisplay);
        // Ahead of the views below: the controls overlay installs its command handler here, and that
        // handler toggles the speed.
        speedController = new SpeedController(this, preferences);
        xServerView = new XServerView(this, xServer);
        final GLRenderer renderer = xServerView.getRenderer();
        renderer.setCursorVisible(false);
        renderer.setCursorColor(preferences.getInt("cursor_color", 0xffffff));
        renderer.setCursorScale(preferences.getFloat("cursor_scale", 1.0f));
        // The DGPlayer bridge launches by exec_path with no shortcut, so it passes the flag directly.
        renderer.setForceWindowsFullscreen(shortcut != null
                ? shortcut.getExtra("forceFullscreen", "0").equals("1")
                : getIntent().getBooleanExtra("force_fullscreen", false));

        xServer.setRenderer(renderer);
        rootView.addView(xServerView);

        globalCursorSpeed = preferences.getFloat("cursor_speed", 1.0f);
        capturePointerOnExternalMouse = preferences.getBoolean("capture_pointer_on_external_mouse", true);
        touchpadView = new TouchpadView(this, xServer, capturePointerOnExternalMouse);
        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setMoveCursorToTouchpoint(preferences.getBoolean("move_cursor_to_touchpoint", false));
        touchpadView.setTapToClickEnabled(preferences.getBoolean(TouchpadView.PREF_TAP_TO_CLICK, TouchpadView.DEFAULT_TAP_TO_CLICK));
        touchpadView.setFourFingersTapCallback(() -> {
            if (!drawerLayout.isDrawerOpen(GravityCompat.START)) drawerLayout.openDrawer(GravityCompat.START);
        });
        touchpadView.setPinchToZoomEnabled(preferences.getBoolean(TouchpadView.PREF_PINCH_TO_ZOOM, TouchpadView.DEFAULT_PINCH_TO_ZOOM));
        touchpadView.setMagnifierZoomCallback(new TouchpadView.MagnifierZoomCallback() {
            @Override
            public float getZoom() {
                return xServerView.getRenderer().getMagnifierZoom();
            }

            @Override
            public void setZoom(float zoom) {
                int before = (int)(xServerView.getRenderer().getMagnifierZoom() * 100);
                setMagnifierZoom(zoom);
                int after = (int)(xServerView.getRenderer().getMagnifierZoom() * 100);
                // A pinch sends dozens of updates a second; only a new percentage is worth a redraw of the text.
                if (after != before) showTransientIndicator("🔍 " + after + "%");
            }
        });
        rootView.addView(touchpadView);
        // The side menu needs a free Android cursor; capture comes back once it closes.
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(View drawerView) {
                touchpadView.setPointerCaptureSuspended(true);
            }

            @Override
            public void onDrawerClosed(View drawerView) {
                touchpadView.setPointerCaptureSuspended(false);
            }
        });

        inputControlsView = new InputControlsView(this);
        inputControlsView.setOverlayOpacity(preferences.getFloat(InputControlsView.PREF_OVERLAY_OPACITY, InputControlsView.DEFAULT_OVERLAY_OPACITY));
        inputControlsView.setTouchpadView(touchpadView);
        inputControlsView.setXServer(xServer);
        // DGPlayer layouts can carry buttons for app-side actions. The widget stays activity-agnostic
        // (ControlsEditorActivity builds one too), so the wiring lives here.
        inputControlsView.setCommandHandler(this::handleControlsCommand);
        inputControlsView.setAutoHideSeconds(preferences.getInt(InputControlsView.PREF_AUTO_HIDE_SECONDS, InputControlsView.DEFAULT_AUTO_HIDE_SECONDS));
        inputControlsView.setVisibility(View.GONE);
        rootView.addView(inputControlsView);

        if (container != null && container.getHUDMode() != FrameRating.Mode.DISABLED.ordinal()) {
            frameRating = new FrameRating(this);
            frameRating.setMode(FrameRating.Mode.values()[container.getHUDMode()]);
            frameRating.setVisibility(View.GONE);
            rootView.addView(frameRating);
        }

        speedIndicator = createOverlayIndicator(0);
        rootView.addView(speedIndicator);
        // One line below the speed indicator, so toggling the mouse mode during fast forward covers neither.
        mouseModeIndicator = createOverlayIndicator((int)UnitUtils.dpToPx(28));
        rootView.addView(mouseModeIndicator);
        speedController.setListener((mode, factor) -> runOnUiThread(() -> updateSpeedIndicator(mode, factor)));

        // Third line under the indicators: the keyboard covers the bottom of the screen.
        composingIndicator = createOverlayIndicator((int)UnitUtils.dpToPx(56));
        rootView.addView(composingIndicator);
        imeInputView = new ImeInputView(this, new ImeInputView.Callback() {
            @Override
            public void onKeyEvent(KeyEvent event) {
                // The same way the keyboard's own key events used to arrive.
                dispatchKeyEvent(event);
            }

            @Override
            public void onUnicodeChar(int codePoint) {
                xServer.keyboard.typeUnicode(codePoint);
            }

            @Override
            public void onComposingText(CharSequence text) {
                composingIndicator.setText(text);
                composingIndicator.setVisibility(text.length() > 0 ? View.VISIBLE : View.GONE);
            }

            @Override
            public boolean onCapturedPointer(MotionEvent event) {
                return touchpadView.onCapturedPointer(touchpadView, event);
            }

            @Override
            public boolean onGenericMotion(MotionEvent event) {
                return inputControlsView.getVisibility() == View.VISIBLE && inputControlsView.onGenericMotionEvent(event);
            }
        });
        rootView.addView(imeInputView, new FrameLayout.LayoutParams(1, 1));
        // The editor is focused from the start (see ImeInputView), so a Bluetooth keyboard's IME
        // composition works before the soft keyboard was ever opened. Keep that focus from showing
        // the soft keyboard on its own: it stays a toggle (drawer / KEY_DGP_KEYBOARD).
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        touchpadView.setCaptureFocusView(imeInputView);
        imeInputView.requestFocus();
        // Debug builds only: `am broadcast -a com.retrople.debug.IME_COMMIT --es text <text>` types
        // through the same path a keyboard commit takes, so Hangul can be tested without a hand on
        // the device (adb `input text` cannot send it).
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            debugImeReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, Intent intent) {
                    String text = intent.getStringExtra("text");
                    if (text != null) imeInputView.debugCommit(text);
                }
            };
            registerReceiver(debugImeReceiver, new android.content.IntentFilter("com.retrople.debug.IME_COMMIT"));
        }

        if (shortcut != null) {
            String controlsProfile = shortcut.getExtra("controlsProfile");
            if (!controlsProfile.isEmpty()) {
                ControlsProfile profile = inputControlsManager.getProfile(Integer.parseInt(controlsProfile));
                if (profile != null) showInputControls(profile);
            }
        }
        else {
            // DGPlayer bridge launches have no shortcut; the profile id arrives as an intent extra
            // (imported from the game package's .icp by GameLaunchActivity).
            int controlsProfileId = getIntent().getIntExtra("controls_profile", 0);
            controlsReturn = ControlsReturn.from(this, controlsProfileId,
                    getIntent().getParcelableExtra(ControlsReturn.EXTRA_CONTROLS_RETURN_URI));
            if (controlsProfileId > 0) {
                ControlsProfile profile = inputControlsManager.getProfile(controlsProfileId);
                if (profile != null) showInputControls(profile);
            }
        }

        if (MainActivity.DEBUG_MODE) rootView.addView(AppUtils.createDebugMsgTextView(this));
        AppUtils.observeSoftKeyboardVisibility(drawerLayout, renderer::setScreenOffsetYRelativeToCursor);
    }

    /**
     * Shows or hides the soft keyboard against {@link #imeInputView}. The keyboard binds to the
     * focused view, and only that one is a text editor; another view (the controls overlay asks for
     * focus) would leave the keyboard sending bare key events, which carry no Hangul.
     */
    private void toggleSoftKeyboard() {
        imeInputView.requestFocus();
        AppUtils.showKeyboard(this);
    }

    /** Top centre, so it stays clear of the FPS HUD in the corner. */
    private TextView createOverlayIndicator(int topMargin) {
        TextView textView = new TextView(this);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        textView.setTextColor(Color.WHITE);
        textView.setBackgroundColor(0x80000000);
        textView.setPadding(16, 4, 16, 4);
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        layoutParams.topMargin = topMargin;
        textView.setLayoutParams(layoutParams);
        textView.setVisibility(View.GONE);
        return textView;
    }

    private void showMouseModeIndicator(boolean touchMode) {
        showTransientIndicator(touchMode ? "TOUCH" : "SWIPE");
    }

    /** One-second overlay text (mouse mode, magnifier zoom). A new call replaces the previous text and restarts the timer. */
    private void showTransientIndicator(String text) {
        mouseModeIndicator.setText(text);
        mouseModeIndicator.setVisibility(View.VISIBLE);
        mouseModeIndicator.removeCallbacks(hideMouseModeIndicator);
        mouseModeIndicator.postDelayed(hideMouseModeIndicator, 1000);
    }

    /** Magnifier zoom by one step, shared by the Magnifier panel's +/- buttons and the KEY_DGP_ZOOM_* command bindings. */
    private void adjustMagnifierZoom(float delta) {
        setMagnifierZoom(xServerView.getRenderer().getMagnifierZoom() + delta);
    }

    /** Magnifier zoom set outright (pinch to zoom), clamped like the steps and mirrored on the panel. */
    private void setMagnifierZoom(float zoom) {
        final GLRenderer renderer = xServerView.getRenderer();
        renderer.setMagnifierZoom(MagnifierMath.clamp(zoom));
        if (magnifierView != null) magnifierView.setZoomValue(renderer.getMagnifierZoom());
    }

    private void updateSpeedIndicator(SpeedController.Mode mode, float factor) {
        if (inputControlsView != null) inputControlsView.setGameSpeedFactor(mode == SpeedController.Mode.NORMAL ? 1.0f : factor);
        if (speedIndicator == null) return;
        if (mode == SpeedController.Mode.NORMAL) {
            speedIndicator.setVisibility(View.GONE);
            return;
        }
        speedIndicator.setText((mode == SpeedController.Mode.FAST_FORWARD ? ">> " : "<< ")+GameSpeed.formatFactor(factor));
        speedIndicator.setVisibility(View.VISIBLE);
    }

    private void showInputControlsDialog() {
        final ContentDialog dialog = new ContentDialog(this, R.layout.input_controls_dialog);
        dialog.setTitle(R.string.input_controls);
        dialog.setIcon(R.drawable.icon_input_controls);

        final Spinner sProfile = dialog.findViewById(R.id.SProfile);
        // Matched by id, not instance: loadProfiles(true) after the settings screen builds new objects.
        final int[] spinnerProfileId = {inputControlsView.getProfile() != null ? inputControlsView.getProfile().id : 0};
        Runnable loadProfileSpinner = () -> {
            ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
            ArrayList<String> profileItems = new ArrayList<>();
            int selectedPosition = 0;
            profileItems.add("-- "+getString(R.string.disabled)+" --");
            for (int i = 0; i < profiles.size(); i++) {
                ControlsProfile profile = profiles.get(i);
                if (spinnerProfileId[0] > 0 && profile.id == spinnerProfileId[0]) selectedPosition = i + 1;
                profileItems.add(profile.getName());
            }

            sProfile.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, profileItems));
            sProfile.setSelection(selectedPosition);
        };
        loadProfileSpinner.run();

        final CheckBox cbRelativeMouseMovement = dialog.findViewById(R.id.CBRelativeMouseMovement);
        cbRelativeMouseMovement.setChecked(xServer.isRelativeMouseMovement());

        // From the widget, not the preferences: a DGP REL MOUSE button may have changed it this session.
        final CheckBox cbMoveCursorToTouchpoint = dialog.findViewById(R.id.CBMoveCursorToTouchpoint);
        cbMoveCursorToTouchpoint.setChecked(touchpadView.isMoveCursorToTouchpoint());

        final CheckBox cbTapToClick = dialog.findViewById(R.id.CBTapToClick);
        cbTapToClick.setChecked(touchpadView.isTapToClickEnabled());

        final CheckBox cbPinchToZoom = dialog.findViewById(R.id.CBPinchToZoom);
        cbPinchToZoom.setChecked(touchpadView.isPinchToZoomEnabled());

        final CheckBox cbShowTouchscreenControls = dialog.findViewById(R.id.CBShowTouchscreenControls);
        cbShowTouchscreenControls.setChecked(inputControlsView.isShowTouchscreenControls());

        // Global and persisted like tap to click: a player who wants it wants it in every game.
        final Spinner sAutoHide = dialog.findViewById(R.id.SAutoHide);
        int autoHideSeconds = preferences.getInt(InputControlsView.PREF_AUTO_HIDE_SECONDS, InputControlsView.DEFAULT_AUTO_HIDE_SECONDS);
        int autoHidePosition = 0;
        for (int i = 0; i < InputControlsView.AUTO_HIDE_SECONDS_OPTIONS.length; i++) {
            if (InputControlsView.AUTO_HIDE_SECONDS_OPTIONS[i] == autoHideSeconds) autoHidePosition = i;
        }
        sAutoHide.setSelection(autoHidePosition);

        final View llVibrationStrength = dialog.findViewById(R.id.LLVibrationStrength);
        final SeekBar sbVibrationStrength = dialog.findViewById(R.id.SBVibrationStrength);
        sbVibrationStrength.setValue(preferences.getFloat(TouchHaptics.PREF_STRENGTH, TouchHaptics.DEFAULT_STRENGTH) * 100);

        final Spinner sVibrationMode = dialog.findViewById(R.id.SVibrationMode);
        int currentVibrationMode = preferences.getInt(TouchHaptics.PREF_MODE, TouchHaptics.DEFAULT_MODE);
        llVibrationStrength.setVisibility(currentVibrationMode != TouchHaptics.MODE_OFF ? View.VISIBLE : View.GONE);
        sVibrationMode.setSelection(currentVibrationMode);
        sVibrationMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                llVibrationStrength.setVisibility(position != TouchHaptics.MODE_OFF ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        dialog.findViewById(R.id.BTSettings).setOnClickListener((v) -> {
            int position = sProfile.getSelectedItemPosition();
            int selectedProfileId = position > 0 ? inputControlsManager.getProfiles().get(position - 1).id : 0;
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra("edit_input_controls", true);
            intent.putExtra("selected_profile_id", selectedProfileId);
            editInputControlsCallback = () -> {
                // Keep both the running layout and the dialog's pending choice: the settings screen only
                // edits profiles, it must not switch the controls off (it used to land on "-- Disabled --").
                if (inputControlsView.getProfile() != null) reloadInputControls();
                else inputControlsManager.loadProfiles(true);
                spinnerProfileId[0] = selectedProfileId;
                loadProfileSpinner.run();
            };
            startActivityForResult(intent, MainActivity.EDIT_INPUT_CONTROLS_REQUEST_CODE);
        });

        dialog.setOnConfirmCallback(() -> {
            xServer.setRelativeMouseMovement(cbRelativeMouseMovement.isChecked());
            touchpadView.setMoveCursorToTouchpoint(cbMoveCursorToTouchpoint.isChecked());
            inputControlsView.setShowTouchscreenControls(cbShowTouchscreenControls.isChecked());

            // Unlike the rest of this dialog, tap to click and the vibration settings are global and
            // persisted here, so the same values show up in Settings and survive the session.
            boolean tapToClick = cbTapToClick.isChecked();
            boolean pinchToZoom = cbPinchToZoom.isChecked();
            int vibrationMode = sVibrationMode.getSelectedItemPosition();
            float vibrationStrength = sbVibrationStrength.getValue() / 100.0f;
            preferences.edit().putBoolean(TouchpadView.PREF_TAP_TO_CLICK, tapToClick)
                              .putBoolean(TouchpadView.PREF_PINCH_TO_ZOOM, pinchToZoom)
                              .putInt(TouchHaptics.PREF_MODE, vibrationMode)
                              .putFloat(TouchHaptics.PREF_STRENGTH, vibrationStrength).apply();
            touchpadView.setTapToClickEnabled(tapToClick);
            touchpadView.setPinchToZoomEnabled(pinchToZoom);
            int autoHidePos = Math.max(0, Math.min(sAutoHide.getSelectedItemPosition(), InputControlsView.AUTO_HIDE_SECONDS_OPTIONS.length - 1));
            int autoHide = InputControlsView.AUTO_HIDE_SECONDS_OPTIONS[autoHidePos];
            preferences.edit().putInt(InputControlsView.PREF_AUTO_HIDE_SECONDS, autoHide).apply();
            inputControlsView.setAutoHideSeconds(autoHide);
            inputControlsView.setVibrationMode(vibrationMode);
            inputControlsView.setVibrationStrength(vibrationStrength);

            int position = sProfile.getSelectedItemPosition();
            if (position > 0) {
                showInputControls(inputControlsManager.getProfiles().get(position - 1));
            }
            else hideInputControls();
        });

        dialog.show();
    }

    private void showInputControls(ControlsProfile profile) {
        inputControlsView.setVisibility(View.VISIBLE);
        // Joystick motion reaches the overlay through the focused editor's forwarding.
        if (imeInputView != null) imeInputView.requestFocus(); else inputControlsView.requestFocus();
        inputControlsView.setProfile(profile);

        touchpadView.setSensitivity(profile.getCursorSpeed() * globalCursorSpeed);
        touchpadView.setPointerButtonRightEnabled(false);

        GLRenderer renderer = xServerView.getRenderer();
        if (profile.isDisableMouseInput()) {
            renderer.setCursorVisible(false);
            touchpadView.setEnabled(false);
        }
        else {
            renderer.setCursorVisible(true);
            touchpadView.setEnabled(true);
        }

        inputControlsView.invalidate();
    }

    /**
     * Sends an in-game layout edit back to DGPlayer right away rather than only on exit: the player
     * may go back and press Play again without ever ending the game, and that launch pushes
     * DGPlayer's copy over the edit before this session sees it.
     */
    private void returnControlsProfile() {
        final ControlsReturn target = controlsReturn;
        if (target != null) Executors.newSingleThreadExecutor().execute(target::exportIfChanged);
    }

    /**
     * Re-reads the shown profile from disk. The one on screen is a snapshot: its elements are
     * parsed once, on first draw, and nothing tells it when the editor or the bridge rewrites the
     * file underneath.
     */
    /** The settings screen and the controls editor both write the global Overlay Opacity; re-read it on return. */
    private void applyOverlayOpacityPreference() {
        inputControlsView.setOverlayOpacity(preferences.getFloat(InputControlsView.PREF_OVERLAY_OPACITY, InputControlsView.DEFAULT_OVERLAY_OPACITY));
        inputControlsView.invalidate();
    }

    private void reloadInputControls() {
        ControlsProfile current = inputControlsView.getProfile();
        if (current == null) return;

        inputControlsManager.loadProfiles(true);
        ControlsProfile profile = inputControlsManager.getProfile(current.id);
        if (profile != null) showInputControls(profile);
        else hideInputControls();
    }

    private void hideInputControls() {
        inputControlsView.setShowTouchscreenControls(true);
        inputControlsView.setVisibility(View.GONE);
        inputControlsView.setProfile(null);

        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setPointerButtonLeftEnabled(true);
        touchpadView.setPointerButtonRightEnabled(true);

        if (!touchpadView.isEnabled()) {
            touchpadView.setEnabled(true);
            xServerView.getRenderer().setCursorVisible(true);
        }

        inputControlsView.invalidate();
    }

    private void extractGraphicsDriverFiles() {
        envVars.put("vblank_mode", "0");

        String cacheId = "";
        if (graphicsDriver[0].equals(GraphicsDrivers.TURNIP)) {
            cacheId += graphicsDriver[0]+"-"+graphicsDriverConfig[0].get("version", DefaultVersion.TURNIP);
        }
        else cacheId += graphicsDriver[0]+"-"+DefaultVersion.valueOf(graphicsDriver[0]);
        cacheId += "-"+graphicsDriver[1]+"-"+DefaultVersion.valueOf(graphicsDriver[1]);

        String currentGraphicsDriver = preferences.getString("current_graphics_driver", "");
        boolean changed = !cacheId.equals(currentGraphicsDriver);
        File rootDir = rootFS.getRootDir();
        File libDir = rootFS.getLibDir();

        if (changed) {
            FileUtils.delete(new File(libDir, "libvulkan_freedreno.so"));
            FileUtils.delete(new File(libDir, "libvulkan_vortek.so"));
            FileUtils.delete(new File(libDir, "libGL.so.1.7.0"));

            File vulkanICDDir = new File(rootDir, "/usr/share/vulkan/icd.d");
            FileUtils.delete(vulkanICDDir);
            vulkanICDDir.mkdirs();

            preferences.edit().putString("current_graphics_driver", cacheId).apply();
        }

        if (graphicsDriver[0].equals(GraphicsDrivers.TURNIP)) {
            TurnipConfigDialog.setEnvVars(this, graphicsDriverConfig[0], envVars);

            if (changed) {
                String version = graphicsDriverConfig[0].get("version", DefaultVersion.TURNIP);
                GeneralComponents.extractFile(GeneralComponents.Type.TURNIP, this, version, DefaultVersion.TURNIP);
            }
        }
        else if (graphicsDriver[0].equals(GraphicsDrivers.VORTEK) && (changed || MainActivity.DEBUG_MODE)) {
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "graphics_driver/vortek-" + DefaultVersion.VORTEK + ".tzst", rootDir);
        }

        switch (graphicsDriver[1]) {
            case GraphicsDrivers.ZINK:
                envVars.put("GALLIUM_DRIVER", "zink");
                envVars.put("ZINK_CONTEXT_THREADED", "1");
                if (graphicsDriver[0].equals(GraphicsDrivers.VORTEK)) envVars.put("MESA_GL_VERSION_OVERRIDE", "3.3");

                if (changed) TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "graphics_driver/zink-"+DefaultVersion.ZINK+".tzst", rootDir);
                break;
            case GraphicsDrivers.VIRGL:
                envVars.put("GALLIUM_DRIVER", "virpipe");
                envVars.put("VIRGL_NO_READBACK", "true");
                envVars.put("VIRGL_SERVER_PATH", rootDir+UnixSocketConfig.VIRGL_SERVER_PATH);
                VirGLConfigDialog.setEnvVars(graphicsDriverConfig[1], envVars);

                if (changed) TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "graphics_driver/virgl-"+DefaultVersion.VIRGL+".tzst", rootDir);
                break;
            case GraphicsDrivers.GLADIO:
                envVars.put("GLADIO_NO_ERROR", "1");

                if (changed || MainActivity.DEBUG_MODE) TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "graphics_driver/gladio-"+DefaultVersion.GLADIO+".tzst", rootDir);
                break;
        }
    }

    private void showTouchpadHelpDialog() {
        ContentDialog dialog = new ContentDialog(this, R.layout.touchpad_help_dialog);
        dialog.setTitle(R.string.touchpad_help);
        dialog.setIcon(R.drawable.icon_help);
        dialog.findViewById(R.id.BTCancel).setVisibility(View.GONE);
        dialog.show();
    }

    /**
     * Points the container's CD-ROM drive (X:) at the given disc folder — the software equivalent
     * of swapping the disc in a one-drive PC. Wine's mountmgr re-reads the dosdevices symlink and
     * the disc's {@code .windows-label}/{@code .windows-serial} on its next drive query, so no
     * restart is needed.
     */
    private void insertCd(int index) {
        currentCdIndex = index;
        FileUtils.symlink(cdPaths[index], new File(container.getRootDir(), ".wine/dosdevices/x:").getPath());
    }

    private void showChangeDiscDialog() {
        new android.app.AlertDialog.Builder(this)
            .setTitle(R.string.change_disc)
            .setSingleChoiceItems(cdLabels, currentCdIndex, (dialog, which) -> {
                if (which != currentCdIndex) insertCd(which);
                dialog.dismiss();
            })
            .show();
    }

    /** Drawer "Game Tools": pick one when the package ships several, then confirm. */
    private void showGameToolsDialog() {
        if (toolPaths == null || toolNames == null) return;
        if (toolActive.get()) {
            AppUtils.showToast(this, R.string.game_tool_already_open);
            return;
        }
        if (toolPaths.length == 1) {
            confirmGameTool(0);
            return;
        }
        ToolLibraryDialog.builder(this)
            .setTitle(R.string.game_tools)
            .setItems(toolNames, (dialog, which) -> confirmGameTool(which))
            .show();
    }

    private void confirmGameTool(int index) {
        ToolLibraryDialog.builder(this)
            .setTitle(toolNames[index])
            .setMessage(getString(R.string.game_tool_confirm, toolNames[index]))
            .setPositiveButton(R.string.game_tool_open, (dialog, which) -> pickFromLibrary(index))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** With a toolLibrary= in the manifest the player first picks what the tool should find. */
    private void pickFromLibrary(int index) {
        String libraryDir = getIntent().getStringExtra(GameTools.EXTRA_LIBRARY_DIR);
        if (libraryDir == null) {
            startGameTool(index, Collections.emptyList());
            return;
        }
        new ToolLibraryDialog(this, new File(libraryDir), picked -> startGameTool(index, picked))
            .show(getString(R.string.game_tool_library_title));
    }

    private File stagedMarker() {
        String marker = getIntent().getStringExtra(GameTools.EXTRA_LIBRARY_MARKER);
        return marker != null ? new File(marker) : null;
    }

    /**
     * Runs a tool in place of the game (see GameTools for why the game has to stop): the guest
     * command starts the tool and, once it closes, the game again; here the game is stopped as soon
     * as the tool is running - not before, or a tool that fails to start would leave no game - and
     * the drawer is kept from starting a second tool until the game is back.
     */
    private void startGameTool(int index, List<File> picked) {
        if (!toolActive.compareAndSet(false, true)) return;
        String gamePath = getIntent().getStringExtra("exec_path");
        String target = getIntent().getStringExtra(GameTools.EXTRA_LIBRARY_TARGET);
        String toolDos = WineUtils.unixToDOSPath(toolPaths[index], container);
        String gameDos = WineUtils.unixToDOSPath(gamePath, container);
        String params = GameTools.chainParameters(toolDos, gameDos,
                getIntent().getStringExtra(GameLaunchActivity.EXTRA_EXEC_ARGS));
        Log.i("DGPlayerBridge", "tool: start "+toolDos+" -> start.exe "+params);

        final String toolPath = toolPaths[index];
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                // Before the tool starts, so its file dialog lists them the first time it opens.
                if (!picked.isEmpty() && target != null) {
                    GameTools.unstage(stagedMarker());
                    GameTools.stage(picked, new File(target), stagedMarker());
                }
                winHandler.exec("start.exe", params);
                if (!waitForProcess(toolPath, true, 20_000)) {
                    Log.w("DGPlayerBridge", "tool: did not start "+toolDos);
                    runOnUiThread(() -> AppUtils.showToast(this, R.string.game_tool_failed));
                    return;
                }
                GameTools.stopProcesses(gamePath);
                // Tools may ask for an invisible pointer (UdieToo does over its whole window), which
                // leaves a touch user clicking blind; the game, which draws its own, gets it back.
                xServerView.getRenderer().setForceCursorVisible(true);
                // The guest restarts the game when the tool closes; wait for that, then a moment
                // for the game to appear, before allowing another tool.
                while (!exiting.get() && !GameTools.findProcesses(toolPath).isEmpty()) Thread.sleep(1000);
                xServerView.getRenderer().setForceCursorVisible(false);
                GameTools.unstage(stagedMarker());
                waitForProcess(gamePath, true, 20_000);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            finally {
                xServerView.getRenderer().setForceCursorVisible(false);
                // Also when the tool never started; the files must not outlive the tool session.
                if (!exiting.get()) GameTools.unstage(stagedMarker());
                toolActive.set(false);
            }
        });
    }

    /** Polls until an executable is (or is no longer) running; false on timeout or session exit. */
    private boolean waitForProcess(String exePath, boolean running, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!exiting.get() && System.currentTimeMillis() < deadline) {
            if (GameTools.findProcesses(exePath).isEmpty() != running) return true;
            Thread.sleep(250);
        }
        return false;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return !winHandler.onGenericMotionEvent(event) && !touchpadView.onExternalMouseEvent(event) && super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return (!inputControlsView.onKeyEvent(event) && !winHandler.onKeyEvent(event) && xServer.keyboard.onKeyEvent(event)) ||
               (!ExternalController.isGameController(event.getDevice()) && super.dispatchKeyEvent(event));
    }

    public InputControlsView getInputControlsView() {
        return inputControlsView;
    }

    private boolean extractDXWrapperFiles() {
        String cacheId = "";
        if (dxwrapper.equals(DXWrappers.DXVK)) {
            DXVKConfigDialog.setEnvVars(this, dxwrapperConfig[0], envVars);
            cacheId += dxwrapper+"-"+dxwrapperConfig[0].get("version", DefaultVersion.DXVK(graphicsDriver[0]));
        }
        else if (dxwrapper.equals(DXWrappers.WINED3D)) {
            WineD3DConfigDialog.setEnvVars(dxwrapperConfig[0], envVars);
            cacheId += dxwrapper+"-"+dxwrapperConfig[0].get("version", DefaultVersion.WINED3D);
        }

        String ddrawWrapper = dxwrapperConfig[0].get("ddrawWrapper", DXWrappers.WINED3D);
        cacheId += "-"+DXWrappers.VKD3D+"-"+dxwrapperConfig[1].get("version", DefaultVersion.VKD3D)+"-"+ddrawWrapper;
        boolean changed = !cacheId.equals(container.getExtra("dxwrapper"));
        VKD3DConfigDialog.setEnvVars(dxwrapperConfig[1], envVars);

        if (ddrawWrapper.equals(DXWrappers.CNC_DDRAW)) envVars.put("CNC_DDRAW_CONFIG_FILE", "C:\\ProgramData\\cnc-ddraw\\ddraw.ini");

        if (!changed) return false;
        container.putExtra("dxwrapper", cacheId);

        File rootDir = rootFS.getRootDir();
        File windowsDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows");

        if (dxwrapper.equals(DXWrappers.WINED3D)) {
            String version = dxwrapperConfig[0].get("version", DefaultVersion.WINED3D);
            if (version.equals(WineInfo.MAIN_WINE_VERSION)) {
                final String[] dlls = {"d3d8.dll", "d3d9.dll", "d3d10.dll", "d3d10_1.dll", "d3d10core.dll", "d3d11.dll", "d3d12.dll", "d3d12core.dll", "dxgi.dll", "ddraw.dll", "wined3d.dll"};
                restoreBuiltinDllFiles(dlls);
            }
            else GeneralComponents.extractFile(GeneralComponents.Type.WINED3D, this, version, DefaultVersion.WINED3D);
        }
        else if (dxwrapper.equals(DXWrappers.DXVK)) {
            final boolean[] hasD3D8DllFile = {false};
            final boolean[] hasD3D10DllFile = {false};

            GeneralComponents.extractFile(GeneralComponents.Type.DXVK, this, dxwrapperConfig[0].get("version"), DefaultVersion.DXVK(graphicsDriver[0]), (destination, size) -> {
                String name = destination.getName();
                if (name.equals("d3d10.dll")) {
                    hasD3D10DllFile[0] = true;
                }
                else if (name.equals("d3d8.dll")) {
                    hasD3D8DllFile[0] = true;
                }
                return destination;
            });

            if (!hasD3D8DllFile[0]) {
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/d8vk-"+DefaultVersion.D8VK+".tzst", windowsDir);
            }
            if (!hasD3D10DllFile[0]) restoreBuiltinDllFiles("d3d10.dll", "d3d10_1.dll");
        }

        GeneralComponents.extractFile(GeneralComponents.Type.VKD3D, this, dxwrapperConfig[1].get("version"), DefaultVersion.VKD3D);

        File containerSysWoW64Dir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows/syswow64");
        FileUtils.delete(new File(containerSysWoW64Dir, "ddraw_.dll"));

        switch (ddrawWrapper) {
            case DXWrappers.CNC_DDRAW:
                final String assetDir = "dxwrapper/cnc-ddraw-"+DefaultVersion.CNC_DDRAW;
                File configFile = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/ProgramData/cnc-ddraw/ddraw.ini");
                if (!configFile.isFile()) FileUtils.copy(this, assetDir+"/ddraw.ini", configFile);
                File shadersDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/ProgramData/cnc-ddraw/Shaders");
                FileUtils.delete(shadersDir);
                FileUtils.copy(this, assetDir+"/Shaders", shadersDir);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, assetDir+"/ddraw.tzst", windowsDir);
                break;
            case DXWrappers.D7VK:
                restoreBuiltinDllFiles("ddraw.dll");
                (new File(containerSysWoW64Dir, "ddraw.dll")).renameTo(new File(containerSysWoW64Dir, "ddraw_.dll"));
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/d7vk-"+DefaultVersion.D7VK+".tzst", windowsDir);
                break;
            default:
                restoreBuiltinDllFiles("ddraw.dll");
                break;
        }
        return true;
    }

    private void extractWinComponentFiles() {
        File rootDir = rootFS.getRootDir();
        File windowsDir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows");
        File systemRegFile = new File(rootDir, RootFS.WINEPREFIX+"/system.reg");

        try {
            JSONObject wincomponentsJSONObject = new JSONObject(FileUtils.readString(this, "wincomponents/wincomponents.json"));
            Iterator<String[]> oldWinComponentsIter = new KeyValueSet(container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS)).iterator();
            ArrayList<String> builtinDlls = new ArrayList<>();

            for (String[] wincomponent : new KeyValueSet(wincomponents)) {
                if (wincomponent[1].equals(oldWinComponentsIter.next()[1])) continue;
                String identifier = wincomponent[0];
                boolean useNative = wincomponent[1].equals("1");

                if (useNative) {
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "wincomponents/"+identifier+".tzst", windowsDir);
                }
                else {
                    JSONObject wincomponentJSONObject = wincomponentsJSONObject.getJSONObject(identifier);
                    if (wincomponentJSONObject.getBoolean("restoreBuiltinDlls")) {
                        JSONArray dlnames = wincomponentJSONObject.getJSONArray("dlnames");
                        for (int i = 0; i < dlnames.length(); i++) {
                            String dlname = dlnames.getString(i);
                            builtinDlls.add(!dlname.endsWith(".exe") ? dlname+".dll" : dlname);
                        }
                    }
                    else {
                        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "wincomponents/"+identifier+".tzst", windowsDir, (destination, size) -> {
                            String name = destination.getName();
                            if (name.endsWith(".dll") || name.endsWith(".manifest") || name.endsWith("_deadbeef")) FileUtils.delete(destination);
                            return null;
                        });
                    }
                }

                WineUtils.setWinComponentRegistryKeys(systemRegFile, identifier, useNative);
            }

            if (!builtinDlls.isEmpty()) restoreBuiltinDllFiles(builtinDlls.toArray(new String[0]));
            WineUtils.overrideWinComponentDlls(this, container, wincomponents);
        }
        catch (JSONException e) {}
    }

    private void restoreBuiltinDllFiles(final String... dlls) {
        File rootDir = rootFS.getRootDir();
        File wineDir = new File(rootDir, rootFS.getWinePath());
        File wineSystem32Dir = new File(wineDir, "/lib/wine/x86_64-windows");
        File wineSysWoW64Dir = new File(wineDir, "/lib/wine/i386-windows");
        File containerSystem32Dir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows/system32");
        File containerSysWoW64Dir = new File(rootDir, RootFS.WINEPREFIX+"/drive_c/windows/syswow64");;

        for (String dll : dlls) {
            FileUtils.copy(new File(wineSysWoW64Dir, dll), new File(containerSysWoW64Dir, dll));
            FileUtils.copy(new File(wineSystem32Dir, dll), new File(containerSystem32Dir, dll));
        }
    }

    private boolean isGenerateWineprefix() {
        return getIntent().getBooleanExtra("generate_wineprefix", false);
    }

    private String getWineStartCommand() {
        String cmdArgs = "";
        String execPath = null;
        String execArgs = "";

        if (shortcut != null) {
            execArgs = shortcut.getExtra("execArgs");
            execArgs = !execArgs.isEmpty() ? " "+execArgs : "";

            if (shortcut.isLinkPath()) {
                cmdArgs = "\""+shortcut.path+"\""+execArgs;
            }
            else execPath = shortcut.path;
        }
        else {
            Intent intent = getIntent();
            if (intent.hasExtra("exec_path")) {
                execPath = WineUtils.unixToDOSPath(intent.getStringExtra("exec_path"), container);
                // The DGPlayer bridge sends arguments separately so they skip the path conversion
                // above - a "/M" switch would otherwise become "\M" and split the path apart.
                String bridgeArgs = intent.getStringExtra(GameLaunchActivity.EXTRA_EXEC_ARGS);
                if (bridgeArgs != null && !bridgeArgs.trim().isEmpty()) execArgs = " "+bridgeArgs.trim();

                if (execPath.endsWith(".lnk")) {
                    cmdArgs = "\""+execPath+"\""+execArgs;
                    execPath = null;
                }
            }
        }

        if (execPath != null) {
            String execDir = FileUtils.getDirname(execPath);
            String filename = FileUtils.getName(execPath);
            int dotIndex, spaceIndex;
            // Legacy form "Game.exe args" in a single path (the file manager still sends that).
            if ((dotIndex = filename.lastIndexOf(".")) != -1 && (spaceIndex = filename.indexOf(" ", dotIndex)) != -1) {
                execArgs = " "+filename.substring(spaceIndex+1).trim()+execArgs;
                filename = filename.substring(0, spaceIndex);
            }
            cmdArgs = "/dir "+StringUtils.escapeDOSPath(execDir)+" \""+filename+"\""+execArgs;
        }

        if (cmdArgs.isEmpty()) cmdArgs = "/dir C:\\windows \"wfm.exe\"";

        if (overrideEnvVars != null && overrideEnvVars.has("EXTRA_EXEC_ARGS")) {
            cmdArgs += " "+overrideEnvVars.get("EXTRA_EXEC_ARGS");
            overrideEnvVars.remove("EXTRA_EXEC_ARGS");
        }
        return "C:\\windows\\winhandler.exe "+cmdArgs;
    }

    public XServer getXServer() {
        return xServer;
    }

    public WinHandler getWinHandler() {
        return winHandler;
    }

    public XServerView getXServerView() {
        return xServerView;
    }

    public Container getContainer() {
        return container;
    }

    public RootFS getRootFs() {
        return rootFS;
    }

    public EnvVars getOverrideEnvVars() {
        if (overrideEnvVars == null) overrideEnvVars = new EnvVars();
        return overrideEnvVars;
    }

    public String getDXWrapper() {
        return dxwrapper;
    }

    public void setDXWrapper(String dxwrapper) {
        this.dxwrapper = dxwrapper;
    }

    public ScreenInfo getScreenInfo() {
        return screenInfo;
    }

    public void setScreenInfo(ScreenInfo screenInfo) {
        this.screenInfo = screenInfo;
    }

    private ScreenInfo resolveScreenInfo(String value) {
        if (!value.equals("native")) return new ScreenInfo(value);

        int width = AppUtils.getScreenWidth();
        int height = AppUtils.getScreenHeight();
        return new ScreenInfo(width - (width % 2), height - (height % 2));
    }

    public String getWinComponents() {
        return wincomponents;
    }

    public void setWinComponents(String wincomponents) {
        this.wincomponents = wincomponents;
    }

    public DebugDialog getDebugDialog() {
        return debugDialog;
    }

    public String getScreenEffectProfile() {
        return screenEffectProfile;
    }

    public void setScreenEffectProfile(String screenEffectProfile) {
        this.screenEffectProfile = screenEffectProfile;
    }

    private void changeWineAudioDriver() {
        if (!audioDriver.equals(container.getExtra("audioDriver"))) {
            File rootDir = rootFS.getRootDir();
            File userRegFile = new File(rootDir, RootFS.WINEPREFIX+"/user.reg");
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
                if (audioDriver.equals(AudioDrivers.ALSA)) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "alsa");
                }
                else if (audioDriver.equals(AudioDrivers.PULSEAUDIO)) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "pulse");
                }
            }
            container.putExtra("audioDriver", audioDriver);
            container.saveData();
        }
    }

    private void applyGeneralPatches(Container container) {
        File rootDir = rootFS.getRootDir();
        FileUtils.delete(new File(rootDir, "/opt/apps"));
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "rootfs_patches.tzst", rootDir);
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "pulseaudio.tzst", new File(getFilesDir(), "pulseaudio"));
        WineUtils.applySystemTweaks(this, wineInfo);
        container.putExtra("dxwrapper", null);
        container.putExtra("desktopTheme", null);
        SettingsFragment.resetPreferenceVersions(this);
    }

    public void changeFrameRatingVisibility(Window window, boolean visible) {
        if (frameRating == null) return;
        if (visible) {
            if (window.id == frameRatingWindowId) return;
            Window child = window.getChildAt(0);
            boolean viewable = window.attributes.isMapped() && window.getWidth() >= ScreenInfo.MIN_WIDTH && window.getHeight() >= ScreenInfo.MIN_HEIGHT;
            Window frameRatingWindow = null;
            if (viewable && (window.isSurface() || (child != null && child.isSurface()))) {
                frameRatingWindow = window.isSurface() ? window : child;
            }
            else if (window.isSurface() && !window.isApplicationWindow()) {
                Window parent = window.getParent();
                if (parent != null && parent.isApplicationWindow() && !parent.isSurface()) frameRatingWindow = window;
            }

            if (frameRatingWindow != null) {
                if (frameRating.getMode() == FrameRating.Mode.FULL) {
                    Property gpuInfo = frameRatingWindow.getProperty(Atom._NET_WM_GPU_INFO);
                    frameRating.setGPUInfo(gpuInfo != null ? new String(gpuInfo.data.array()) : "N/A");
                }
                frameRatingWindowId = frameRatingWindow.id;
                frameRating.reset();
            }
        }
        else if (window.id == frameRatingWindowId) {
            frameRatingWindowId = -1;
            runOnUiThread(() -> frameRating.setVisibility(View.GONE));
        }
    }

    public boolean verifyUserRegistry() {
        File userRegFile = new File(rootFS.getRootDir(), RootFS.WINEPREFIX+"/user.reg");
        String lastModified = String.valueOf(userRegFile.lastModified());

        if (!lastModified.equals(container.getExtra("userRegLastModified"))) {
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
                registryEditor.removeKey("Software\\Wow6432Node\\Wine", true);
            }

            container.putExtra("userRegLastModified", lastModified);
            return true;
        }
        else return false;
    }
}