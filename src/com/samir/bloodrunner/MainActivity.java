package com.samir.bloodrunner;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

public class MainActivity extends Activity implements Toolchain.Listener {

    private static final int PICK_FILE = 1;
    private static final String PREFS = "state";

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

    private Toolchain toolchain;
    private CodeEditor editor;
    private LinearLayout tabStrip;
    private LinearLayout fileList;
    private LinearLayout sidebar;
    private LinearLayout panelExplorer, panelRun, panelSetup;
    private TextView sidebarTitle;
    private TextView status, statusPos, statusFile;
    private TextView output, setupLogView, setupStage;
    private ScrollView outputScroll, logScroll;
    private TextView panelTabOutput, panelTabLog, panelToggle, runHint;
    private TextView setupButton;
    private ProgressBar progress;
    private ImageView navExplorer, navRun, navSetup;

    private boolean busy = false;
    private boolean panelOpen = true;
    private String sidebarMode = "explorer";
    private String panelTab = "output";

    private final LinkedHashMap<String, String> docs = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> saved = new LinkedHashMap<>();
    private String activeDoc = null;
    private boolean updatingEditor = false;
    private String lastRunLabel = "";

    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_main);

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
        setupButton = findViewById(R.id.setupButton);
        progress = findViewById(R.id.progress);
        runHint = findViewById(R.id.runHint);
        navExplorer = findViewById(R.id.navExplorer);
        navRun = findViewById(R.id.navRun);
        navSetup = findViewById(R.id.navSetup);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        toolchain = new Toolchain(this);

        editor.setSelectionListener((line, col) ->
                statusPos.setText("Ln " + line + ", Col " + col));
        editor.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                if (updatingEditor || activeDoc == null) return;
                docs.put(activeDoc, s.toString());
                renderTabs();
                renderFileList();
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

        // setup
        setupButton.setOnClickListener(v -> startSetup());

        // bottom panel tabs + toggle
        panelTabOutput.setOnClickListener(v -> { panelTab = "output"; renderPanelTabs(); });
        panelTabLog.setOnClickListener(v -> { panelTab = "log"; renderPanelTabs(); });
        panelToggle.setOnClickListener(v -> {
            panelOpen = !panelOpen;
            outputScroll.setVisibility(panelOpen ? View.VISIBLE : View.GONE);
            logScroll.setVisibility(panelOpen && panelTab.equals("log") ? View.VISIBLE : View.GONE);
            panelToggle.setText(panelOpen ? "▼" : "▲");
        });

        loadState();
        renderTabs();
        renderFileList();
        renderPanelTabs();
        renderSidebar();
        refreshState();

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
        refreshState();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveState();
    }

    // ───────────────────────── documents / tabs ─────────────────────────

    private void openDoc(String name, String content) {
        if (!docs.containsKey(name)) saved.put(name, content);
        docs.remove(name);
        docs.put(name, content); // move to end (most recent)
        activeDoc = name;
        updatingEditor = true;
        editor.setText(content);
        updatingEditor = false;
        editor.highlightNow();
        renderTabs();
        renderFileList();
        updateStatusFile();
    }

    private void closeDoc(String name) {
        docs.remove(name);
        saved.remove(name);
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
                    ? "Runs with the compiler inside the app's private Ubuntu rootfs."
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
        // colored underline for the active panel tab
        panelTabOutput.setBackgroundColor(logTab ? Color.TRANSPARENT : 0x30FFFFFF);
        panelTabLog.setBackgroundColor(logTab ? 0x30FFFFFF : Color.TRANSPARENT);
        outputScroll.setVisibility(panelOpen && !logTab ? View.VISIBLE : View.GONE);
        logScroll.setVisibility(panelOpen && logTab ? View.VISIBLE : View.GONE);
    }

    private void showOutput(String text, boolean isError) {
        panelTab = "output";
        panelOpen = true;
        renderPanelTabs();
        panelToggle.setText("▼");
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
        renderPanelTabs();
        panelToggle.setText("▼");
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
                runOnUiThread(() -> status.setText(v == null
                        ? "●  ready (version check failed)" : "●  " + v + " · ready"));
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
        appendLog("── setup started " + new java.util.Date() + " ──");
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

    // ───────────────────────── running ─────────────────────────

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
        busy = true;
        lastRunLabel = activeDoc;
        setRunButtons(false);
        status.setText("running " + activeDoc + "…");
        showOutput("Running " + activeDoc + "…", false);
        final String source = docs.get(activeDoc);
        new Thread(() -> {
            try {
                final Toolchain.Run r = toolchain.runProgram(source);
                runOnUiThread(() -> {
                    busy = false;
                    setRunButtons(true);
                    String trimmed = r.out.trim();
                    String text = trimmed.isEmpty() ? "(no output)" : trimmed;
                    if (r.code != 0) text += "\n\n[process exited " + r.code + "]";
                    showOutput(text, r.code != 0);
                    status.setText(r.code == 0 ? "finished · exit 0" : "finished · exit " + r.code);
                });
            } catch (Exception e) {
                final String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                runOnUiThread(() -> {
                    busy = false;
                    setRunButtons(true);
                    showOutput("Could not run: " + msg, true);
                    status.setText("run failed");
                });
            }
        }).start();
    }

    private void setRunButtons(boolean enabled) {
        findViewById(R.id.btnRunTop).setEnabled(enabled);
        findViewById(R.id.btnRunTop).setAlpha(enabled ? 1f : 0.55f);
        findViewById(R.id.btnRunSide).setEnabled(enabled);
        findViewById(R.id.btnRunSide).setAlpha(enabled ? 1f : 0.55f);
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
            openDoc(displayName(uri), new String(buf.toByteArray(), StandardCharsets.UTF_8));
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
            openDoc(docName, new String(buf.toByteArray(), StandardCharsets.UTF_8));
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

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
