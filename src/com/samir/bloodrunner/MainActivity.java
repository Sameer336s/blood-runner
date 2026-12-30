package com.samir.bloodrunner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements Toolchain.Listener {

    private static final int PICK_FILE = 1;
    private static final int CREATE_FILE = 2;
    private static final int REQ_CAMERA = 3;
    private static final String PREFS = "state";
    private static final int MAX_HISTORY = 30;

    // VS Code palette
    private static final int C_TAB_INACTIVE = 0xFF2D2D2D;
    private static final int C_TAB_ACTIVE   = 0xFF1E1E1E;
    private static final int C_SIDEBAR      = 0xFF252526;
    private static final int C_TEXT_MUTED   = 0xFF858585;
    private static final int C_TEXT         = 0xFFCCCCCC;
    private static final int C_WHITE        = 0xFFFFFFFF;
    private static final int C_STATUS       = 0xFF007ACC;
    private static final int C_ERROR        = 0xFFF14C4C;
    private static final int C_OK           = 0xFF89D185;
    private static final int C_WARN         = 0xFFCCA700;

    private static final Pattern P_MOUSE_MODE =
            Pattern.compile("\\x1b\\[\\?(?:1000|1002|1003|1006|1015)([hl])");

    private Toolchain toolchain;
    private CodeEditor editor;
    private View toolbarBar;
    private LinearLayout titleBar, contentArea, editorToolbar, outputPanel;
    private LinearLayout tabStrip, fileList, sidebar, panelExplorer, panelRun, panelSetup, inputBar;
    private TextView sidebarTitle, status, statusPos, statusFile;
    private TextView output, setupLogView, setupStage;
    private ScrollView outputScroll, logScroll;
    private TextView panelTabOutput, panelTabLog, panelToggle, runHint, btnOutputFull, btnStop, btnSendInput;
    private TextView setupButton, btnCameraPermission, cameraStatus;
    private EditText terminalInput;
    private ProgressBar progress;
    private ImageView navExplorer, navRun, navSetup;

    private boolean busy = false;
    private boolean running = false;
    private boolean panelOpen = true;
    private boolean outputFullscreen = false;
    private String sidebarMode = "explorer";
    private String panelTab = "output";

    private final LinkedHashMap<String, String> docs = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> saved = new LinkedHashMap<>();
    private final LinkedHashMap<String, Uri> docUris = new LinkedHashMap<>();
    private String activeDoc = null;
    private boolean updatingEditor = false;
    private String lastRunLabel = "";

    private SharedPreferences prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable historyRunnable = this::saveAutoHistory;
    private final StringBuilder runOutput = new StringBuilder();
    private volatile Toolchain.Session session;
    private volatile boolean stopRequested = false;
    private boolean terminalMouseMode = false;
    private String mouseScanTail = "";
    private boolean pendingRunAfterCamera = false;
    private boolean cameraPromptedForRun = false;
    private boolean startupFailed = false;

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        try {
            initUi(bundle);
        } catch (Throwable t) {
            showStartupError(t);
        }
    }

    private void initUi(Bundle bundle) {
        setContentView(R.layout.activity_main);

        titleBar = findViewById(R.id.titleBar);
        toolbarBar = findViewById(R.id.toolbarBar);
        contentArea = findViewById(R.id.contentArea);
        editorToolbar = findViewById(R.id.editorToolbar);
        outputPanel = findViewById(R.id.outputPanel);
        inputBar = findViewById(R.id.inputBar);
        editor = findViewById(R.id.editor);
        tabStrip = findViewById(R.id.tabStrip);
        fileList = findViewById(R.id.fileList);
        sidebar = findViewById(R.id.sidebar);
        sidebarTitle = findViewById(R.id.sidebarTitle);
        panelExplorer = findViewById(R.id.panelExplorer);
        panelRun = findViewById(R.id.panelRun);
        panelSetup = findViewById(R.id.panelSetup);
        status = findViewById(R.id.status);
        statusPos = findViewById(R.id.statusPos);
        statusFile = findViewById(R.id.statusFile);
        output = findViewById(R.id.output);
        setupLogView = findViewById(R.id.setupLogView);
        setupStage = findViewById(R.id.setupStage);
        outputScroll = findViewById(R.id.outputScroll);
        logScroll = findViewById(R.id.logScroll);
        panelTabOutput = findViewById(R.id.panelTabOutput);
        panelTabLog = findViewById(R.id.panelTabLog);
        panelToggle = findViewById(R.id.panelToggle);
        btnOutputFull = findViewById(R.id.btnOutputFull);
        btnStop = findViewById(R.id.btnStop);
        btnSendInput = findViewById(R.id.btnSendInput);
        terminalInput = findViewById(R.id.terminalInput);
        setupButton = findViewById(R.id.setupButton);
        progress = findViewById(R.id.progress);
        runHint = findViewById(R.id.runHint);
        btnCameraPermission = findViewById(R.id.btnCameraPermission);
        cameraStatus = findViewById(R.id.cameraStatus);
        navExplorer = findViewById(R.id.navExplorer);
        navRun = findViewById(R.id.navRun);
        navSetup = findViewById(R.id.navSetup);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        toolchain = new Toolchain(this);

        buildToolbar();
        updateLayoutForOrientation();
        applyPanelLayout();
        setupOutputTouch();

        editor.setSelectionListener((line, col) ->
                statusPos.setText("Ln " + line + ", Col " + col));
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (updatingEditor || activeDoc == null) return;
                docs.put(activeDoc, s.toString());
                renderTabs();
                renderFileList();
                scheduleAutoHistory();
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        // activity bar
        navExplorer.setOnClickListener(v -> toggleSidebar("explorer"));
        navRun.setOnClickListener(v -> toggleSidebar("run"));
        navSetup.setOnClickListener(v -> toggleSidebar("setup"));

        // run buttons
        findViewById(R.id.btnRunTop).setOnClickListener(v -> runBlood());
        findViewById(R.id.btnRunSide).setOnClickListener(v -> runBlood());
        btnStop.setOnClickListener(v -> stopProgram());
        btnSendInput.setOnClickListener(v -> sendTerminalInput());
        btnOutputFull.setOnClickListener(v -> toggleOutputFullscreen());
        btnCameraPermission.setOnClickListener(v -> askCamera(false));
        terminalInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendTerminalInput();
                return true;
            }
            return false;
        });

        // setup
        setupButton.setOnClickListener(v -> startSetup());

        // bottom panel tabs + toggle
        panelTabOutput.setOnClickListener(v -> { panelTab = "output"; renderPanelTabs(); });
        panelTabLog.setOnClickListener(v -> { panelTab = "log"; renderPanelTabs(); });
        panelToggle.setOnClickListener(v -> {
            if (outputFullscreen) {
                toggleOutputFullscreen();
            } else {
                panelOpen = !panelOpen;
                applyPanelLayout();
            }
        });

        loadState();
        renderTabs();
        renderFileList();
        renderPanelTabs();
        renderSidebar();
        refreshState();
        updateCameraUi();

        Intent intent = getIntent();
        if (intent != null && "android.intent.action.VIEW".equals(intent.getAction()) && intent.getData() != null) {
            openUri(intent.getData());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getData() != null) openUri(intent.getData());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startupFailed) return;
        try {
            refreshState();
            updateCameraUi();
        } catch (Throwable t) {
            showStartupError(t);
        }
    }

    private void showStartupError(Throwable t) {
        if (startupFailed) return;
        startupFailed = true;
        try {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            String msg = "Blood Runner startup error\n\n" + sw;
            ScrollView sv = new ScrollView(this);
            sv.setBackgroundColor(0xFF1E1E1E);
            TextView tv = new TextView(this);
            tv.setText(msg);
            tv.setTextColor(0xFFFF8080);
            tv.setTextSize(12f);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setPadding(dp(16), dp(24), dp(16), dp(24));
            tv.setTextIsSelectable(true);
            sv.addView(tv, new ScrollView.LayoutParams(
                    ScrollView.LayoutParams.MATCH_PARENT,
                    ScrollView.LayoutParams.WRAP_CONTENT));
            setContentView(sv);
            toast("Startup error — screenshot this screen and send it");
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(historyRunnable);
        if (activeDoc != null) recordHistory(activeDoc, editor.getText().toString());
        saveState();
    }

    @Override
    protected void onDestroy() {
        if (session != null) session.stop();
        uiHandler.removeCallbacks(historyRunnable);
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateLayoutForOrientation();
        if (!outputFullscreen) applyPanelLayout();
        renderSidebar();
    }

    // ───────────────────────── toolbar / layout ─────────────────────────

    private void buildToolbar() {
        editorToolbar.removeAllViews();
        addToolButton("Undo", v -> {
            if (!editor.undo()) toast("Nothing to undo");
        });
        addToolButton("Redo", v -> {
            if (!editor.redo()) toast("Nothing to redo");
        });
        addToolButton("Save", v -> saveActiveDoc());
        addToolButton("Save as", v -> saveAsActiveDoc());
        addToolButton("Rename", v -> showRenameDialog());
        addToolButton("Share", v -> shareActiveDoc());
        addToolButton("History", v -> showHistoryDialog());
    }

    private void addToolButton(String label, View.OnClickListener click) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(C_WHITE);
        b.setTextSize(12f);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setBackgroundResource(R.drawable.bg_button_secondary);
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(28));
        lp.setMarginEnd(dp(6));
        editorToolbar.addView(b, lp);
    }

    private void updateLayoutForOrientation() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int sw = Math.min(dp(230), Math.max(dp(150), (int) (dm.widthPixels * 0.46f)));
        LinearLayout.LayoutParams sp = (LinearLayout.LayoutParams) sidebar.getLayoutParams();
        sp.width = sw;
        sidebar.setLayoutParams(sp);
    }

    private int defaultOutputHeight() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int h = (int) (dm.heightPixels * 0.40f);
        return Math.max(dp(160), Math.min(dp(360), h));
    }

    private void applyPanelLayout() {
        if (outputFullscreen) {
            renderPanelTabs();
            return;
        }
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) outputPanel.getLayoutParams();
        lp.weight = 0f;
        lp.height = panelOpen ? defaultOutputHeight() : dp(30);
        outputPanel.setLayoutParams(lp);
        panelToggle.setText(panelOpen ? "▼" : "▲");
        renderPanelTabs();
    }

    private void applyOutputFullscreen(boolean full) {
        outputFullscreen = full;
        titleBar.setVisibility(full ? View.GONE : View.VISIBLE);
        toolbarBar.setVisibility(full ? View.GONE : View.VISIBLE);
        contentArea.setVisibility(full ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) outputPanel.getLayoutParams();
        if (full) {
            panelOpen = true;
            lp.weight = 1f;
            lp.height = 0;
        } else {
            lp.weight = 0f;
            lp.height = panelOpen ? defaultOutputHeight() : dp(30);
        }
        outputPanel.setLayoutParams(lp);
        btnOutputFull.setText(full ? "⤡ Exit" : "⛶ Full");
        panelToggle.setText(full ? "⤡" : (panelOpen ? "▼" : "▲"));
        renderPanelTabs();
    }

    private void toggleOutputFullscreen() {
        if (outputFullscreen) {
            applyOutputFullscreen(false);
            renderPanelTabs();
        } else {
            if (!panelOpen) panelOpen = true;
            applyOutputFullscreen(true);
        }
    }

    // ───────────────────────── documents / tabs ─────────────────────────

    private void openDoc(String name, String content) {
        boolean isNew = !docs.containsKey(name);
        if (isNew) saved.put(name, content);
        docs.remove(name);
        docs.put(name, content); // move to end (most recent)
        activeDoc = name;
        updatingEditor = true;
        editor.setDocumentText(content);
        updatingEditor = false;
        renderTabs();
        renderFileList();
        updateStatusFile();
        if (isNew) recordHistory(name, content);
    }

    private void closeDoc(String name) {
        docs.remove(name);
        saved.remove(name);
        docUris.remove(name);
        prefs.edit().remove("doc:" + name).remove("uri:" + name).apply();
        if (docs.isEmpty()) {
            openDoc("untitled.blood", "");
            return;
        }
        if (name.equals(activeDoc)) {
            String next = null;
            for (String k : docs.keySet()) { next = k; break; }
            openDoc(next, docs.get(next));
        }
        renderTabs();
        renderFileList();
    }

    private void renderTabs() {
        tabStrip.removeAllViews();
        for (final String name : docs.keySet()) {
            final boolean active = name.equals(activeDoc);
            boolean modified = !TextUtils.equals(docs.get(name), saved.get(name));

            // tab = vertical container [ content row , 2dp accent strip ]
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.NO_GRAVITY);
            tab.setBackgroundColor(active ? C_TAB_ACTIVE : C_TAB_INACTIVE);
            tab.setOnClickListener(v -> openDoc(name, docs.get(name)));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), 0, dp(8), 0);

            TextView label = new TextView(this);
            label.setText(name + (modified ? " ●" : ""));
            label.setTextColor(active ? C_WHITE : C_TEXT_MUTED);
            label.setTextSize(12.5f);
            label.setTypeface(Typeface.MONOSPACE);
            label.setSingleLine(true);
            label.setPadding(0, dp(2), dp(8), 0);
            row.addView(label, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView close = new TextView(this);
            close.setText("×");
            close.setTextColor(active ? C_TEXT : C_TEXT_MUTED);
            close.setTextSize(15f);
            close.setPadding(dp(6), 0, dp(6), 0);
            close.setOnClickListener(v -> closeDoc(name));
            row.addView(close, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            tab.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

            View strip = new View(this);
            strip.setBackgroundColor(active ? C_STATUS : C_TAB_INACTIVE);
            tab.addView(strip, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(2)));

            tabStrip.addView(tab, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        }
    }

    private void renderFileList() {
        fileList.removeAllViews();
        addFileSection("OPEN EDITORS");
        for (String name : docs.keySet()) addFileRow(name, name.equals(activeDoc));
        addFileSection("");
        addFileRow("Open .blood file…", false);
        addFileRow("Load sample", false);
        addFileRow("Load budget app", false);
    }

    private void addFileSection(String title) {
        if (title.isEmpty()) return;
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(C_TEXT_MUTED);
        t.setTextSize(11f);
        t.setPadding(dp(12), dp(12), dp(8), dp(4));
        fileList.addView(t);
    }

    private void addFileRow(final String name, boolean active) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(active ? 0xFF37373D : Color.TRANSPARENT);
        row.setPadding(dp(22), dp(7), dp(8), dp(7));
        row.setOnClickListener(v -> {
            if (name.equals("Open .blood file…")) {
                pickFile();
            } else if (name.equals("Load sample")) {
                loadAsset("sample.blood", "sample.blood", "the sample");
            } else if (name.equals("Load budget app")) {
                loadAsset("budget.blood", "budget.blood", "the budget app");
            } else {
                openDoc(name, docs.get(name));
            }
        });

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextColor(active ? C_WHITE : C_TEXT);
        label.setTextSize(13f);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(label);
        fileList.addView(row);
    }

    // ───────────────────────── sidebar ─────────────────────────

    private void toggleSidebar(String mode) {
        sidebarMode = sidebarMode.equals(mode) && sidebar.getVisibility() == View.VISIBLE ? null : mode;
        renderSidebar();
    }

    private void renderSidebar() {
        boolean visible = sidebarMode != null;
        sidebar.setVisibility(visible ? View.VISIBLE : View.GONE);
        panelExplorer.setVisibility("explorer".equals(sidebarMode) ? View.VISIBLE : View.GONE);
        panelRun.setVisibility("run".equals(sidebarMode) ? View.VISIBLE : View.GONE);
        panelSetup.setVisibility("setup".equals(sidebarMode) ? View.VISIBLE : View.GONE);
        sidebarTitle.setText("explorer".equals(sidebarMode) ? "EXPLORER"
                : "run".equals(sidebarMode) ? "RUN" : "SETUP");
        navExplorer.setAlpha("explorer".equals(sidebarMode) ? 1f : 0.5f);
        navRun.setAlpha("run".equals(sidebarMode) ? 1f : 0.5f);
        navSetup.setAlpha("setup".equals(sidebarMode) ? 1f : 0.5f);
        if ("run".equals(sidebarMode)) {
            boolean ready = toolchain.isReady();
            runHint.setText(ready
                    ? "Runs with the compiler inside the app's private Ubuntu rootfs. Output supports keyboard input and mouse-mode taps."
                    : "Not set up yet — open SETUP to download the toolchain.");
            runHint.setTextColor(ready ? C_TEXT_MUTED : C_WARN);
        }
    }

    // ───────────────────────── bottom panel ─────────────────────────

    private void renderPanelTabs() {
        boolean logTab = panelTab.equals("log");
        panelTabOutput.setTextColor(logTab ? C_TEXT_MUTED : C_WHITE);
        panelTabOutput.setTypeface(null, logTab ? Typeface.NORMAL : Typeface.BOLD);
        panelTabLog.setTextColor(logTab ? C_WHITE : C_TEXT_MUTED);
        panelTabLog.setTypeface(null, logTab ? Typeface.BOLD : Typeface.NORMAL);
        panelTabOutput.setBackgroundColor(logTab ? Color.TRANSPARENT : 0x30FFFFFF);
        panelTabLog.setBackgroundColor(logTab ? 0x30FFFFFF : Color.TRANSPARENT);
        outputScroll.setVisibility(panelOpen && !logTab ? View.VISIBLE : View.GONE);
        logScroll.setVisibility(panelOpen && logTab ? View.VISIBLE : View.GONE);
        inputBar.setVisibility(panelOpen && !logTab ? View.VISIBLE : View.GONE);
        panelToggle.setText(outputFullscreen ? "⤡" : (panelOpen ? "▼" : "▲"));
    }

    private void beginOutputPanel() {
        panelTab = "output";
        panelOpen = true;
        if (!outputFullscreen) applyPanelLayout();
        else renderPanelTabs();
    }

    private void showOutput(String text, boolean isError) {
        beginOutputPanel();
        output.setTextColor(isError ? C_ERROR : C_TEXT);
        output.setText(text);
    }

    private void appendLog(final String line) {
        runOnUiThread(() -> {
            CharSequence cur = setupLogView.getText();
            String next = cur.length() > 60000
                    ? cur.subSequence(cur.length() - 60000, cur.length()).toString() + line + "\n"
                    : cur + line + "\n";
            setupLogView.setText(next);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void showLogPanel() {
        panelTab = "log";
        panelOpen = true;
        if (!outputFullscreen) applyPanelLayout();
        else renderPanelTabs();
    }

    // ───────────────────────── state ─────────────────────────

    private void refreshState() {
        boolean ready = toolchain.isReady();
        setupButton.setEnabled(!busy);
        setupButton.setAlpha(busy ? 0.6f : 1f);
        if (!ready) {
            status.setText("●  not set up — open the SETUP sidebar to download the toolchain");
            if (sidebarMode == null || sidebarMode.equals("explorer")) {
                sidebarMode = "setup";
                renderSidebar();
            }
        } else {
            status.setText("checking compiler…");
            new Thread(() -> {
                final String v = toolchain.version();
                runOnUiThread(() -> {
                    if (!busy && !running) {
                        status.setText(v == null
                                ? "●  ready (version check failed)" : "●  " + v + " · ready");
                    }
                });
            }).start();
        }
        renderSidebar();
        updateStatusFile();
    }

    private void updateStatusFile() {
        statusFile.setText(activeDoc == null ? "" : activeDoc);
    }

    // ───────────────────────── setup ─────────────────────────

    private void startSetup() {
        if (busy) return;
        busy = true;
        setupButton.setEnabled(false);
        setupButton.setText("Setting up…");
        setupButton.setAlpha(0.6f);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        setupStage.setText("Starting…");
        showLogPanel();
        appendLog("── setup started " + new Date() + " ──");
        toolchain.setUp(this);
    }

    @Override
    public void onProgress(String stage, int percent) {
        runOnUiThread(() -> {
            progress.setProgress(percent);
            setupStage.setText(stage + "  ·  " + percent + "%");
            status.setText("setup: " + stage);
        });
    }

    @Override
    public void onFinished(boolean ok, String message) {
        runOnUiThread(() -> {
            busy = false;
            setupButton.setEnabled(true);
            setupButton.setText("Download and set up");
            setupButton.setAlpha(1f);
            progress.setVisibility(View.GONE);
            if (ok) {
                setupStage.setText("");
                appendLog("── setup finished ──");
                refreshState();
            } else {
                setupStage.setTextColor(C_ERROR);
                setupStage.setText("Setup stopped: " + firstLine(message));
                appendLog("── setup failed: " + message + " ──");
                showOutput("Setup failed:\n" + message
                        + "\n\nFull details are in the SETUP LOG panel below.", true);
            }
        });
    }

    @Override
    public void onLog(String line) {
        appendLog(line);
    }

    // ───────────────────────── running / interactive output ─────────────────────────

    private void runBlood() {
        if (busy) return;
        if (!toolchain.isReady()) {
            showOutput("Not set up yet — open the SETUP sidebar and download the toolchain first.", true);
            sidebarMode = "setup";
            renderSidebar();
            return;
        }
        if (activeDoc == null || docs.get(activeDoc).trim().isEmpty()) {
            showOutput("Nothing to run — the active file is empty.", true);
            return;
        }
        final String name = activeDoc;
        final String source = docs.get(name);
        if (mentionsCamera(source)
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (!cameraPromptedForRun) {
                cameraPromptedForRun = true;
                askCamera(true);
            } else {
                showOutput("Camera permission is needed by this program. Allow camera for output from the RUN sidebar, then press Run again.", true);
            }
            return;
        }
        cameraPromptedForRun = false;
        startRun(name, source);
    }

    private boolean mentionsCamera(String source) {
        String s = source.toLowerCase(Locale.ROOT);
        return s.contains("camera") || s.contains("webcam");
    }

    private void startRun(final String name, final String source) {
        busy = true;
        running = true;
        stopRequested = false;
        session = null;
        lastRunLabel = name;
        runOutput.setLength(0);
        terminalMouseMode = false;
        mouseScanTail = "";
        setRunButtons(false);
        btnStop.setVisibility(View.VISIBLE);
        btnStop.setAlpha(1f);
        terminalInput.setHint("Type input for the program…");
        terminalInput.setText("");
        recordHistory(name, source);
        status.setText("running " + name + "…");
        beginOutputPanel();
        output.setTextColor(C_TEXT);
        appendRunOutput("Running " + name + "…\n\n");
        new Thread(() -> {
            try {
                Toolchain.Session s = toolchain.startProgram(source, new Toolchain.RunListener() {
                    @Override public void onOutput(final String text) {
                        runOnUiThread(() -> appendRunOutput(text));
                    }
                    @Override public void onExit(final int code, final String error) {
                        runOnUiThread(() -> finishRun(code, error));
                    }
                });
                runOnUiThread(() -> {
                    if (!running) {
                        s.stop();
                        return;
                    }
                    session = s;
                    if (stopRequested) s.stop();
                });
            } catch (final Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                runOnUiThread(() -> {
                    if (!running) return;
                    running = false;
                    busy = false;
                    session = null;
                    setRunButtons(true);
                    btnStop.setVisibility(View.GONE);
                    appendRunOutput("\nCould not run: " + msg);
                    status.setText("run failed");
                });
            }
        }, "blood-launcher").start();
    }

    private void appendRunOutput(String chunk) {
        if (chunk == null || chunk.isEmpty()) return;
        runOutput.append(chunk);
        if (runOutput.length() > 250000) {
            runOutput.delete(0, runOutput.length() - 250000);
        }
        updateTerminalMouseMode(chunk);
        output.setText(runOutput.toString());
        outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void updateTerminalMouseMode(String chunk) {
        String scan = mouseScanTail + chunk;
        Matcher m = P_MOUSE_MODE.matcher(scan);
        while (m.find()) {
            terminalMouseMode = "h".equals(m.group(1));
        }
        mouseScanTail = scan.length() > 64 ? scan.substring(scan.length() - 64) : scan;
    }

    private void finishRun(final int code, final String error) {
        if (!running && session == null) return;
        running = false;
        busy = false;
        stopRequested = false;
        session = null;
        setRunButtons(true);
        btnStop.setVisibility(View.GONE);
        StringBuilder tail = new StringBuilder();
        if (error != null && !error.trim().isEmpty()) {
            tail.append("\n[").append(error.trim()).append("]");
        }
        if (code != 0) {
            tail.append("\n\n[process exited ").append(code).append("]");
        }
        if (runOutput.length() == 0 && tail.length() == 0) {
            tail.append("(no output)");
        }
        if (tail.length() > 0) appendRunOutput(tail.toString());
        terminalInput.setHint("Program finished — press Run to execute again");
        status.setText(code == 0 ? "finished · exit 0" : "finished · exit " + code);
    }

    private void stopProgram() {
        stopRequested = true;
        Toolchain.Session s = session;
        if (s != null) {
            btnStop.setAlpha(0.5f);
            status.setText("stopping…");
            s.stop();
        }
    }

    private void sendTerminalInput() {
        String text = terminalInput.getText().toString();
        Toolchain.Session s = session;
        if (!running || s == null || !s.isRunning()) {
            toast("No program is running");
            return;
        }
        s.send(text + "\n");
        appendRunOutput("> " + text + "\n");
        terminalInput.setText("");
    }

    private void focusTerminalInput() {
        terminalInput.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(terminalInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void setupOutputTouch() {
        output.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            long downTime;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getX();
                        downY = e.getY();
                        downTime = SystemClock.uptimeMillis();
                        return false;
                    case MotionEvent.ACTION_UP:
                        float dx = Math.abs(e.getX() - downX);
                        float dy = Math.abs(e.getY() - downY);
                        if (dx < dp(12) && dy < dp(12)
                                && SystemClock.uptimeMillis() - downTime < 600) {
                            if (terminalMouseMode && running && session != null) {
                                sendMouseClick(e.getX(), e.getY());
                            } else {
                                focusTerminalInput();
                            }
                        }
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    private void sendMouseClick(float x, float y) {
        Toolchain.Session s = session;
        if (s == null || !s.isRunning()) return;
        float charW = output.getPaint().measureText("M");
        if (charW <= 0) charW = dp(8);
        int lineH = output.getLineHeight();
        if (lineH <= 0) lineH = dp(16);
        int col = 1 + (int) ((x - output.getPaddingLeft()) / charW);
        int row = 1 + (int) ((y - output.getPaddingTop()) / lineH);
        if (col < 1) col = 1;
        if (row < 1) row = 1;
        s.send("\u001b[<0;" + col + ";" + row + "M\u001b[<0;" + col + ";" + row + "m");
    }

    // ───────────────────────── camera permission ─────────────────────────

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void askCamera(boolean runAfter) {
        if (hasCameraPermission()) {
            updateCameraUi();
            if (runAfter && activeDoc != null) runBlood();
            return;
        }
        pendingRunAfterCamera = runAfter;
        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
    }

    private void updateCameraUi() {
        boolean granted = hasCameraPermission();
        cameraStatus.setText(granted ? "Camera: granted — output programs can use the camera." : "Camera: not granted");
        cameraStatus.setTextColor(granted ? C_OK : C_WARN);
        btnCameraPermission.setText(granted ? "Camera access granted" : "Allow camera for output");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) return;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        updateCameraUi();
        boolean runAfter = pendingRunAfterCamera;
        pendingRunAfterCamera = false;
        if (runAfter) {
            if (granted) {
                cameraPromptedForRun = false;
                runBlood();
            } else {
                cameraPromptedForRun = false;
                showOutput("Camera permission denied. Use RUN → Allow camera for output, then run again.", true);
            }
        } else if (!granted) {
            toast("Camera permission denied");
        }
    }

    private void setRunButtons(boolean enabled) {
        findViewById(R.id.btnRunTop).setEnabled(enabled);
        findViewById(R.id.btnRunTop).setAlpha(enabled ? 1f : 0.55f);
        findViewById(R.id.btnRunSide).setEnabled(enabled);
        findViewById(R.id.btnRunSide).setAlpha(enabled ? 1f : 0.55f);
    }

    // ───────────────────────── save / save as / rename / share ─────────────────────────

    private File internalDocsDir() {
        File d = new File(getFilesDir(), "docs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private String safeName(String name) {
        String s = name == null ? "untitled.blood" : name;
        s = s.replace('/', '_').replace('\\', '_').replace(':', '_')
                .replace('*', '_').replace('?', '_').replace('"', '_')
                .replace('<', '_').replace('>', '_').replace('|', '_');
        s = s.replaceAll("[\\p{Cntrl}]", "_").trim();
        return s.isEmpty() ? "untitled.blood" : s;
    }

    private File internalFile(String name) {
        return new File(internalDocsDir(), safeName(name));
    }

    private boolean writeInternalDoc(String name, String content) {
        File f = internalFile(name);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(content.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (Exception ignored) {}
        }
    }

    private void writeUri(Uri uri, String content) throws Exception {
        OutputStream out = null;
        try {
            try {
                out = getContentResolver().openOutputStream(uri, "wt");
            } catch (Exception e) {
                out = getContentResolver().openOutputStream(uri, "w");
            }
            if (out == null) throw new Exception("could not open file for writing");
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } finally {
            if (out != null) try { out.close(); } catch (Exception ignored) {}
        }
    }

    private void takePersistable(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
        }
    }

    private void saveActiveDoc() {
        if (activeDoc == null) return;
        String name = activeDoc;
        String content = editor.getText().toString();
        docs.put(name, content);
        boolean internal = writeInternalDoc(name, content);
        Uri uri = docUris.get(name);
        String message;
        if (uri != null) {
            try {
                writeUri(uri, content);
                message = "Saved " + name + " to file and app storage";
            } catch (Exception e) {
                message = internal
                        ? "Saved " + name + " in app storage (file write failed: " + e.getMessage() + ")"
                        : "Could not save " + name + ": " + e.getMessage();
            }
        } else {
            message = internal ? "Saved " + name + " in app storage" : "Could not save " + name;
        }
        saved.put(name, content);
        renderTabs();
        renderFileList();
        updateStatusFile();
        recordHistory(name, content);
        saveState();
        toast(message);
    }

    private void saveAsActiveDoc() {
        if (activeDoc == null) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE, activeDoc);
        startActivityForResult(i, CREATE_FILE);
    }

    private void showRenameDialog() {
        if (activeDoc == null) return;
        final EditText input = new EditText(this);
        input.setText(activeDoc);
        input.setSingleLine(true);
        input.setSelection(input.getText().length());
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("Rename file")
                .setView(box)
                .setPositiveButton("Rename", (d, w) -> renameActiveDoc(input.getText().toString().trim()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void renameActiveDoc(String newName) {
        if (activeDoc == null) return;
        String old = activeDoc;
        if (newName.isEmpty()) {
            toast("Name cannot be empty");
            return;
        }
        if (newName.equals(old)) return;
        if (docs.containsKey(newName)) {
            toast("A file named " + newName + " is already open");
            return;
        }
        uiHandler.removeCallbacks(historyRunnable);
        String content = docs.get(old);

        LinkedHashMap<String, String> reordered = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : docs.entrySet()) {
            if (e.getKey().equals(old)) reordered.put(newName, content);
            else reordered.put(e.getKey(), e.getValue());
        }
        docs.clear();
        docs.putAll(reordered);

        if (saved.containsKey(old)) saved.put(newName, saved.remove(old));
        else saved.put(newName, content);

        File oldFile = internalFile(old);
        File newFile = internalFile(newName);
        if (oldFile.exists()) {
            if (newFile.exists()) newFile.delete();
            oldFile.renameTo(newFile);
        }

        Uri oldUri = docUris.remove(old);
        if (oldUri != null) {
            Uri renamed = null;
            try {
                renamed = DocumentsContract.renameDocument(getContentResolver(), oldUri, newName);
            } catch (Exception ignored) {}
            docUris.put(newName, renamed != null ? renamed : oldUri);
        }

        String hist = prefs.getString("hist:" + old, null);
        SharedPreferences.Editor ed = prefs.edit();
        if (hist != null) ed.putString("hist:" + newName, hist);
        ed.remove("hist:" + old).remove("doc:" + old).remove("uri:" + old).apply();

        activeDoc = newName;
        updateStatusFile();
        renderTabs();
        renderFileList();
        saveState();
        toast("Renamed to " + newName);
    }

    private void shareActiveDoc() {
        if (activeDoc == null) return;
        String content = editor.getText().toString();
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, activeDoc);
        send.putExtra(Intent.EXTRA_TEXT, content);
        startActivity(Intent.createChooser(send, "Share " + activeDoc));
    }

    // ───────────────────────── history ─────────────────────────

    private JSONArray loadHistory(String name) {
        String raw = prefs.getString("hist:" + name, null);
        if (raw == null) return new JSONArray();
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void recordHistory(String name, String content) {
        if (name == null || content == null) return;
        try {
            JSONArray old = loadHistory(name);
            JSONObject last = old.optJSONObject(0);
            if (last != null && content.equals(last.optString("text"))) return;
            JSONArray next = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("time", System.currentTimeMillis());
            o.put("text", content);
            next.put(o);
            for (int i = 0; i < old.length() && next.length() < MAX_HISTORY; i++) {
                JSONObject item = old.optJSONObject(i);
                if (item != null) next.put(item);
            }
            prefs.edit().putString("hist:" + name, next.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void scheduleAutoHistory() {
        uiHandler.removeCallbacks(historyRunnable);
        uiHandler.postDelayed(historyRunnable, 4000);
    }

    private void saveAutoHistory() {
        if (activeDoc == null) return;
        String content = editor.getText().toString();
        docs.put(activeDoc, content);
        recordHistory(activeDoc, content);
    }

    private void showHistoryDialog() {
        if (activeDoc == null) return;
        final String name = activeDoc;
        uiHandler.removeCallbacks(historyRunnable);
        recordHistory(name, editor.getText().toString());
        final JSONArray arr = loadHistory(name);
        if (arr.length() == 0) {
            toast("No history yet for " + name);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("dd MMM, HH:mm:ss", Locale.getDefault());
        final List<String> contents = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        String[] items = new String[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String text = o.optString("text", "");
            long t = o.optLong("time", 0);
            contents.add(text);
            String time = t > 0 ? fmt.format(new Date(t)) : "unknown time";
            int lines = text.isEmpty() ? 0 : text.split("\n", -1).length;
            String preview = firstNonEmptyLine(text);
            if (preview.length() > 38) preview = preview.substring(0, 38) + "…";
            String label = time + "  ·  " + lines + " lines\n    " + preview;
            labels.add(label);
            items[i] = label;
        }
        final String[] finalItems = labels.toArray(new String[0]);
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("History — " + name);
        b.setItems(finalItems, (d, which) -> {
            if (which < 0 || which >= contents.size()) return;
            final String restored = contents.get(which);
            new AlertDialog.Builder(this)
                    .setTitle("Restore this version?")
                    .setMessage(finalItems[which])
                    .setPositiveButton("Restore", (dd, ww) -> {
                        recordHistory(name, editor.getText().toString());
                        openDoc(name, restored);
                        toast("Restored version from " + finalItems[which].split("\n")[0]);
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        });
        b.setNeutralButton("Clear", (d, w) -> {
            prefs.edit().remove("hist:" + name).apply();
            recordHistory(name, editor.getText().toString());
            toast("History cleared");
        });
        b.setNegativeButton("Close", null);
        b.show();
    }

    // ───────────────────────── files ─────────────────────────

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_FILE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_FILE && res == RESULT_OK && data != null && data.getData() != null) {
            openUri(data.getData());
        } else if (req == CREATE_FILE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            if (activeDoc == null) return;
            String name = activeDoc;
            String content = editor.getText().toString();
            try {
                takePersistable(uri);
                writeUri(uri, content);
                docUris.put(name, uri);
                docs.put(name, content);
                writeInternalDoc(name, content);
                saved.put(name, content);
                recordHistory(name, content);
                renderTabs();
                renderFileList();
                updateStatusFile();
                saveState();
                toast("Saved to " + displayName(uri));
            } catch (Exception e) {
                showOutput("Could not save file: " + e.getMessage(), true);
            }
        }
    }

    private void openUri(Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) {
                showOutput("Could not open that file.", true);
                return;
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            in.close();
            takePersistable(uri);
            String name = displayName(uri);
            String content = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            docUris.put(name, uri);
            openDoc(name, content);
            saved.put(name, content);
            renderTabs();
            recordHistory(name, content);
        } catch (Exception e) {
            showOutput("Could not read file: " + e.getMessage(), true);
        }
    }

    private String displayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex("_display_name");
                if (idx >= 0 && c.getString(idx) != null) return c.getString(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return "file.blood";
    }

    private void loadSample() {
        loadAsset("sample.blood", "sample.blood", "the sample");
    }

    private void loadAsset(String asset, String docName, String label) {
        try {
            InputStream in = getAssets().open(asset);
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            in.close();
            String content = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            openDoc(docName, content);
            saved.put(docName, content);
            renderTabs();
            recordHistory(docName, content);
        } catch (Exception e) {
            showOutput("Could not load " + label + ": " + e.getMessage(), true);
        }
    }

    // ───────────────────────── persistence ─────────────────────────

    private void saveState() {
        SharedPreferences.Editor ed = prefs.edit();
        StringBuilder names = new StringBuilder();
        for (Map.Entry<String, String> e : docs.entrySet()) {
            names.append(e.getKey()).append('\u0001');
            ed.putString("doc:" + e.getKey(), e.getValue());
            Uri u = docUris.get(e.getKey());
            if (u != null) ed.putString("uri:" + e.getKey(), u.toString());
            else ed.remove("uri:" + e.getKey());
        }
        ed.putString("names", names.toString());
        ed.putString("active", activeDoc);
        ed.apply();
    }

    private void loadState() {
        String names = prefs.getString("names", null);
        boolean restored = false;
        if (names != null && !names.isEmpty()) {
            for (String name : names.split("\u0001")) {
                if (name.isEmpty()) continue;
                String content = prefs.getString("doc:" + name, null);
                if (content != null) {
                    docs.put(name, content);
                    saved.put(name, content);
                    String uriStr = prefs.getString("uri:" + name, null);
                    if (uriStr != null) {
                        try { docUris.put(name, Uri.parse(uriStr)); } catch (Exception ignored) {}
                    }
                    if (loadHistory(name).length() == 0) recordHistory(name, content);
                    restored = true;
                }
            }
        }
        String active = prefs.getString("active", null);
        if (restored && docs.containsKey(active)) {
            openDoc(active, docs.get(active));
        } else {
            loadSample();
        }
    }

    // ───────────────────────── helpers ─────────────────────────

    private String firstLine(String s) {
        int i = s.indexOf('\n');
        return i > 0 ? s.substring(0, i) : s;
    }

    private String firstNonEmptyLine(String s) {
        if (s == null) return "";
        for (String line : s.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty()) return t;
        }
        return "(empty)";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
