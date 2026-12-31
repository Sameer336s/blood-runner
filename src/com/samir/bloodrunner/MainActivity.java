package com.samir.bloodrunner;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Blood Runner — an Acode-style code editor for the Blood language.
 * Header + tabs + quick tools, a side drawer for files and search, and a settings page.
 * The toolchain and execution engine live in {@link Toolchain}.
 */
public class MainActivity extends Activity implements Toolchain.Listener {

    private static final int PICK_FILE = 1;
    private static final int CREATE_FILE = 2;
    private static final int PICK_FOLDER = 4;
    private static final int REQ_CAMERA = 3;
    private static final int MAX_HISTORY = 30;
    private static final int MAX_OPEN_BYTES = 2 * 1024 * 1024;

    private static final String WELCOME = "@welcome";
    private static final String TERMINAL = "@terminal";

    // {bg, header, surface, line, text, muted, accent}
    private static final int[][] THEMES = {
            {0xFF160A0C, 0xFF6A0A14, 0xFF220F13, 0xFF3D181E, 0xFFF8ECEE, 0xFFB08A90, 0xFFFF2D46},
            {0xFF000000, 0xFF3A0309, 0xFF110507, 0xFF2A0C11, 0xFFF2E6E8, 0xFF93737A, 0xFFE3182F},
            {0xFFFFF6F7, 0xFF9B0F1E, 0xFFFBE4E7, 0xFFEFC4CA, 0xFF25090D, 0xFF7C5056, 0xFFB80F24},
    };
    private static final String[] THEME_NAMES = {"Blood Red", "Blood Black", "Blood Light"};

    private static final String[] BLOOD_WORDS = {
            "namespace", "pub", "priv", "struct", "enum", "fn", "let", "mut", "const", "if", "else",
            "match", "loop", "while", "for", "in", "fail", "fails", "test", "assert", "derive",
            "return", "impl", "type", "provide", "needs", "true", "false", "str", "u64", "i64",
            "f64", "f32", "u8", "bool", "Option", "Vec", "Map", "Set", "Some", "None", "Ok", "Err"
    };

    private static final class Doc {
        String name;
        String text;
        String saved;
        Uri uri;
        boolean readOnly;
        int cursor;
        CodeEditor.History history;
        boolean dirty() { return !TextUtils.equals(text, saved); }
    }

    private static final class Command {
        final String label, hint;
        final Runnable action;
        Command(String label, String hint, Runnable action) {
            this.label = label;
            this.hint = hint;
            this.action = action;
        }
    }

    // state
    private final LinkedHashMap<String, Doc> docs = new LinkedHashMap<>();
    private final List<String> tabs = new ArrayList<>();
    private String active = WELCOME;
    private String lastDoc = null;
    private SharedPreferences prefs;
    private Toolchain toolchain;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int themeIndex, indentSpaces;
    private boolean wordWrap, autoSave, keyRowOn;
    private float fontSp;
    private int bg, header, surface, line, text, muted, accent;

    private boolean ctrlOn, shiftOn, keyboardOpen, settingsOpen, startupFailed;
    private boolean editorBypass;   // true while the app itself changes the editor text
    private int shiftAnchor = -1;
    private long lastBack;
    private String drawerSection = "files";
    private String searchQuery = "";
    private final Set<String> expanded = new HashSet<>();

    // run / terminal
    private final StringBuilder out = new StringBuilder();
    private Toolchain.Session session;
    private boolean running, stopRequested, cameraAsked;
    private String termStatusText = "Ready";
    private final List<String> sessions = new ArrayList<>();
    private final List<String> sessionOutputs = new ArrayList<>();
    private final List<String> cmdHistory = new ArrayList<>();

    // toolchain setup
    private boolean settingUp;
    private int setupPercent;
    private String setupStageText = "";
    private String versionText = null;
    private final StringBuilder setupLog = new StringBuilder();

    // views
    private LinearLayout main, tabRow, quickTools, findBar, suggestRow, drawerContent;
    private FrameLayout root, content, drawer;
    private HorizontalScrollView tabScroll, suggestScroll;
    private ScrollView termScroll, settingsScroll;
    private TextView title, subtitle, termOutput, termStatus, setupInfo, setupLogView, setupButton;
    private ImageView navButton, runButton, moreButton;
    private EditText findInput, replaceInput, termInput;
    private ProgressBar progress;
    private CodeEditor editor;

    // ─────────────── lifecycle

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        try {
            prefs = getSharedPreferences("state", MODE_PRIVATE);
            toolchain = new Toolchain(this);
            loadPrefs();
            loadState();
            buildUi();
            showTab(active);
            handleIntent(getIntent());
        } catch (Throwable t) {
            showStartupError(t);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!startupFailed) handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) openUri(i.getData());
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (startupFailed) return;
        ui.removeCallbacks(historyTask);
        ui.removeCallbacks(autoSaveTask);
        if (autoSave) saveDirtyQuietly();
        recordActiveHistory();
        saveState();
    }

    @Override
    protected void onDestroy() {
        if (session != null) session.stop();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void showStartupError(Throwable t) {
        startupFailed = true;
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText("Blood Runner startup error\n\n" + sw);
        tv.setTextColor(0xFFFF8080);
        tv.setTextIsSelectable(true);
        tv.setPadding(32, 48, 32, 48);
        sv.addView(tv);
        setContentView(sv);
    }

    @Override
    public void onBackPressed() {
        if (startupFailed) { super.onBackPressed(); return; }
        if (drawer.getVisibility() == View.VISIBLE) { closeDrawer(); return; }
        if (settingsOpen) { closeSettings(); return; }
        if (findBar.getVisibility() == View.VISIBLE) { findBar.setVisibility(View.GONE); return; }
        long now = SystemClock.uptimeMillis();
        if (lastBack != 0 && now - lastBack <= 2000) { exitApp(); return; }
        lastBack = now;
        toast("Press back again to exit");
    }

    private void exitApp() {
        List<String> dirty = new ArrayList<>();
        for (Doc d : docs.values()) if (d.dirty()) dirty.add(d.name);
        if (dirty.isEmpty()) { finish(); return; }
        new AlertDialog.Builder(this)
                .setTitle("Unsaved changes")
                .setMessage(TextUtils.join("\n", dirty))
                .setPositiveButton("Save all & exit", (d, w) -> {
                    boolean ok = true;
                    for (Doc doc : docs.values()) if (doc.dirty()) ok &= save(doc, false);
                    if (ok) finish();
                })
                .setNeutralButton("Exit, keep drafts", (d, w) -> finish())
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (!startupFailed && e.getAction() == KeyEvent.ACTION_DOWN && e.isCtrlPressed()) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_P && e.isShiftPressed()) { commandPalette(); return true; }
            if (k == KeyEvent.KEYCODE_N) { newFileDialog(); return true; }
            if (k == KeyEvent.KEYCODE_O) { pickFile(); return true; }
            if (k == KeyEvent.KEYCODE_S) { saveActive(); return true; }
            if (k == KeyEvent.KEYCODE_F) { toggleFind(); return true; }
        }
        return super.dispatchKeyEvent(e);
    }

    // ─────────────── preferences / persistence

    private void loadPrefs() {
        themeIndex = Math.max(0, Math.min(prefs.getInt("theme", 0), THEMES.length - 1));
        indentSpaces = prefs.getInt("indent", 4);
        wordWrap = prefs.getBoolean("wrap", false);
        autoSave = prefs.getBoolean("autosave", false);
        keyRowOn = prefs.getBoolean("keyrow", true);
        fontSp = prefs.getFloat("fontsize", 13f);
        for (String c : prefs.getString("cmdhist", "").split("\n")) if (!c.isEmpty()) cmdHistory.add(c);
        applyColors();
    }

    private void applyColors() {
        int[] t = THEMES[themeIndex];
        bg = t[0]; header = t[1]; surface = t[2]; line = t[3]; text = t[4]; muted = t[5]; accent = t[6];
    }

    private File dir(String name) {
        File d = new File(getFilesDir(), name);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String safeName(String name) {
        String s = name == null ? "" : name.replaceAll("[/\\\\:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (s.startsWith("@") || s.startsWith(".")) s = s.substring(1);
        return s.isEmpty() ? "untitled.blood" : s;
    }

    private File workFile(String name) { return new File(dir("docs"), safeName(name)); }
    private File draftFile(String name) { return new File(dir("drafts"), safeName(name)); }
    private File historyFile(String name) { return new File(dir("history"), safeName(name) + ".json"); }

    private static String readText(File f) {
        if (f == null || !f.isFile()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return new String(readAll(in, Integer.MAX_VALUE), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) {
            if (buf.size() + n > max) throw new IOException("file is larger than " + (max / 1024 / 1024) + " MB");
            buf.write(b, 0, n);
        }
        return buf.toByteArray();
    }

    private static boolean writeText(File f, String s) {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(s.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private Doc loadDoc(String name) {
        String savedText = readText(workFile(name));
        String draft = readText(draftFile(name));
        if (savedText == null && draft == null) return null;
        Doc d = new Doc();
        d.name = name;
        d.saved = savedText == null ? "" : savedText;
        d.text = draft != null ? draft : d.saved;
        String u = prefs.getString("uri:" + name, null);
        if (u != null) d.uri = Uri.parse(u);
        d.cursor = d.text.length();
        return d;
    }

    private void loadState() {
        for (String n : prefs.getString("names", "").split("\u0001")) {
            if (n.isEmpty()) continue;
            Doc d = loadDoc(n);
            if (d != null) { docs.put(n, d); tabs.add(n); }
        }
        String a = prefs.getString("active", null);
        if (a != null && docs.containsKey(a)) active = a;
        else if (!tabs.isEmpty()) active = tabs.get(0);
        else { tabs.add(WELCOME); active = WELCOME; }
    }

    private void saveState() {
        StringBuilder names = new StringBuilder();
        for (Doc d : docs.values()) {
            names.append(d.name).append('\u0001');
            if (d.dirty()) writeText(draftFile(d.name), d.text);
            else draftFile(d.name).delete();
        }
        prefs.edit().putString("names", names.toString()).putString("active", active).apply();
    }

    // ─────────────── view helpers

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String m) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
    }

    private Drawable ripple(int color) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FF5A6E), new ColorDrawable(color), new ColorDrawable(-1));
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private ImageView icon(int res, int color, int pad) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setColorFilter(color);
        v.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        return v;
    }

    private ImageView iconButton(int res, int color, String description, Runnable action) {
        ImageView v = icon(res, color, 10);
        v.setContentDescription(description);
        v.setBackground(ripple(0));
        v.setOnClickListener(x -> action.run());
        return v;
    }

    private TextView button(String s, boolean filled, Runnable action) {
        TextView b = label(s, 13.5f, filled ? 0xFFFFFFFF : text);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setBackground(ripple(filled ? header : line));
        b.setOnClickListener(x -> action.run());
        return b;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(13.5f);
        e.setTextColor(text);
        e.setHintTextColor(muted);
        e.setSingleLine(true);
        e.setBackground(new ColorDrawable(bg));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        return e;
    }

    private static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private static LinearLayout.LayoutParams weighted(int h) {
        return new LinearLayout.LayoutParams(0, h, 1f);
    }

    private static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    // ─────────────── UI

    private void buildUi() {
        applyColors();
        getWindow().setStatusBarColor(header);
        getWindow().setNavigationBarColor(bg);
        getWindow().getDecorView().setSystemUiVisibility(
                themeIndex == 2 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);

        root = new FrameLayout(this);
        root.setBackgroundColor(bg);
        main = column();
        root.addView(main, new FrameLayout.LayoutParams(FILL, FILL));

        // header
        LinearLayout bar = row();
        bar.setBackgroundColor(header);
        navButton = iconButton(R.drawable.ic_menu, 0xFFFFFFFF, "Menu", () -> {
            if (settingsOpen) closeSettings(); else openDrawer(drawerSection);
        });
        bar.addView(navButton, lp(dp(48), dp(48)));
        LinearLayout titles = column();
        title = label("", 17f, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        subtitle = label("", 11f, 0xCCFFFFFF);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titles.addView(title);
        titles.addView(subtitle);
        titles.setPadding(dp(6), 0, dp(6), 0);
        bar.addView(titles, weighted(WRAP));
        runButton = iconButton(R.drawable.ic_play, 0xFFFFFFFF, "Run", () -> {
            if (running) stopProgram(); else runBlood();
        });
        bar.addView(runButton, lp(dp(48), dp(48)));
        moreButton = iconButton(R.drawable.ic_more, 0xFFFFFFFF, "More options", this::showMenu);
        bar.addView(moreButton, lp(dp(48), dp(48)));
        main.addView(bar, lp(FILL, dp(56)));

        // tabs
        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setBackgroundColor(surface);
        tabRow = row();
        tabScroll.addView(tabRow, new FrameLayout.LayoutParams(WRAP, FILL));
        main.addView(tabScroll, lp(FILL, dp(38)));

        content = new FrameLayout(this);
        main.addView(content, new LinearLayout.LayoutParams(FILL, 0, 1f));

        buildEditor();
        buildFindBar();
        suggestScroll = new HorizontalScrollView(this);
        suggestScroll.setHorizontalScrollBarEnabled(false);
        suggestScroll.setBackgroundColor(surface);
        suggestScroll.setVisibility(View.GONE);
        suggestRow = row();
        suggestScroll.addView(suggestRow);
        main.addView(suggestScroll, lp(FILL, dp(36)));
        quickTools = column();
        quickTools.setBackgroundColor(surface);
        main.addView(quickTools, lp(FILL, WRAP));
        buildQuickTools();

        buildDrawer();
        setContentView(root);

        final View r = root;
        r.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            Rect rect = new Rect();
            r.getWindowVisibleDisplayFrame(rect);
            keyboardOpen = r.getRootView().getHeight() - rect.bottom > dp(140);
        });
    }

    private void buildEditor() {
        editor = new CodeEditor(this);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setGravity(Gravity.TOP | Gravity.START);
        boolean light = themeIndex == 2;
        editor.setPalette(bg, text, bg, muted, text, (accent & 0x00FFFFFF) | 0x1C000000,
                accent, light ? 0xFF8A2D5C : 0xFFFF9AA8, light ? 0xFF9A4D00 : 0xFFF2A65A,
                light ? 0xFF7A5B00 : 0xFFFFC857, light ? 0xFF8C7074 : 0xFF7E5C64, light ? 0xFF6B3FA0 : 0xFFC792EA);
        editor.setEditorTextSize(fontSp);
        editor.setWordWrap(wordWrap);
        editor.setFilters(new InputFilter[]{this::filterInput});
        editor.setSelectionListener((ln, col) -> {
            Doc d = current();
            if (d != null) subtitle.setText("Ln " + ln + ", Col " + col + (d.readOnly ? "  ·  read only" : ""));
        });
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                Doc d = current();
                if (d != null && !s.toString().equals(d.text)) textChanged(d, s.toString());
            }
        });
    }

    /** Blocks edits to read-only files and turns "CTRL then key" into a shortcut. */
    private CharSequence filterInput(CharSequence src, int start, int end, Spanned dest, int dStart, int dEnd) {
        if (editorBypass) return null;
        Doc d = current();
        if (d != null && d.readOnly) return dest.subSequence(dStart, dEnd);
        if (ctrlOn && (end - start) - (dEnd - dStart) == 1) {
            final char c = Character.toLowerCase(src.charAt(end - 1));
            ctrlOn = false;
            ui.post(() -> { buildQuickTools(); ctrlShortcut(c); });
            return dest.subSequence(dStart, dEnd);
        }
        return null;
    }

    private void textChanged(Doc d, String s) {
        boolean was = d.dirty();
        d.text = s;
        if (was != d.dirty()) renderTabs();
        ui.removeCallbacks(historyTask);
        ui.postDelayed(historyTask, 4000);
        if (autoSave) {
            ui.removeCallbacks(autoSaveTask);
            ui.postDelayed(autoSaveTask, 1500);
        }
        updateSuggestions();
    }

    private final Runnable historyTask = this::recordActiveHistory;
    private final Runnable autoSaveTask = this::saveDirtyQuietly;

    private void saveDirtyQuietly() {
        boolean changed = false;
        for (Doc d : docs.values()) if (d.dirty() && !d.readOnly) changed |= save(d, false);
        if (changed) renderTabs();
    }

    private void buildFindBar() {
        findBar = column();
        findBar.setBackgroundColor(surface);
        findBar.setVisibility(View.GONE);
        findBar.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout a = row();
        findInput = field("Find");
        a.addView(findInput, weighted(dp(38)));
        a.addView(button("Next", false, () -> {
            if (current() == null) return;
            if (editor.findNext(findInput.getText().toString())) editor.requestFocus();
            else toast("Not found");
        }), lp(WRAP, dp(38)));
        a.addView(iconButton(R.drawable.ic_close, text, "Close find", () -> findBar.setVisibility(View.GONE)),
                lp(dp(38), dp(38)));
        findBar.addView(a);
        LinearLayout b = row();
        b.setPadding(0, dp(6), 0, 0);
        replaceInput = field("Replace with");
        b.addView(replaceInput, weighted(dp(38)));
        b.addView(button("Replace all", false, () -> {
            Doc d = current();
            if (d == null || d.readOnly) { toast("File is read only"); return; }
            editorBypass = true;
            int n = editor.replaceAll(findInput.getText().toString(), replaceInput.getText().toString());
            editorBypass = false;
            toast(n == 0 ? "Nothing to replace" : "Replaced " + n);
        }), lp(WRAP, dp(38)));
        findBar.addView(b);
        main.addView(findBar, lp(FILL, WRAP));
    }

    // ─────────────── tabs

    private Doc current() {
        return docs.get(active);
    }

    private void showTab(String id) {
        leaveEditor();
        if (!tabs.contains(id)) tabs.add(id);
        active = id;
        settingsOpen = false;
        settingsScroll = null;
        content.removeAllViews();
        termOutput = null;
        termStatus = null;
        termInput = null;
        ctrlOn = shiftOn = false;
        shiftAnchor = -1;
        findBar.setVisibility(View.GONE);
        suggestScroll.setVisibility(View.GONE);
        navButton.setImageResource(R.drawable.ic_menu);
        tabScroll.setVisibility(View.VISIBLE);
        moreButton.setVisibility(View.VISIBLE);

        Doc d = docs.get(id);
        quickTools.setVisibility(d != null && keyRowOn ? View.VISIBLE : View.GONE);
        if (d != null) {
            lastDoc = id;
            title.setText(d.name);
            subtitle.setText(d.readOnly ? "read only" : d.uri != null ? "device file" : "app storage");
            content.addView(editor, new FrameLayout.LayoutParams(FILL, FILL));
            editorBypass = true;
            editor.setDocumentText(d.text);
            editor.restoreHistory(d.history);
            editor.setSelection(Math.min(d.cursor, editor.length()));
            editorBypass = false;
            editor.requestFocus();
        } else if (TERMINAL.equals(id)) {
            title.setText("Terminal");
            subtitle.setText(running ? "running" : "Blood toolchain");
            content.addView(terminalView(), new FrameLayout.LayoutParams(FILL, FILL));
        } else {
            title.setText("Welcome");
            subtitle.setText("Get started");
            content.addView(welcomeView(), new FrameLayout.LayoutParams(FILL, FILL));
        }
        buildQuickTools();
        updateRunButton();
        renderTabs();
    }

    /** Remember cursor and undo history before the editor shows something else. */
    private void leaveEditor() {
        Doc d = current();
        if (d != null && editor.getParent() != null) {
            d.cursor = Math.max(0, editor.getSelectionStart());
            d.history = editor.exportHistory();
        }
    }

    private void renderTabs() {
        tabRow.removeAllViews();
        for (final String id : tabs) {
            Doc d = docs.get(id);
            boolean on = id.equals(active);
            LinearLayout tab = column();
            tab.setBackground(ripple(on ? bg : surface));
            tab.setOnClickListener(v -> { if (!id.equals(active) || settingsOpen) showTab(id); });
            View strip = new View(this);
            strip.setBackgroundColor(on ? accent : 0);
            tab.addView(strip, lp(FILL, dp(2)));
            LinearLayout r = row();
            r.setPadding(dp(10), 0, 0, 0);
            int ic = d != null ? R.drawable.ic_code : TERMINAL.equals(id) ? R.drawable.ic_terminal : R.drawable.ic_code;
            r.addView(icon(ic, accent, 0), lp(dp(14), dp(14)));
            String name = d != null ? d.name + (d.dirty() ? " ●" : "") : TERMINAL.equals(id) ? "Terminal" : "Welcome";
            TextView t = label(name, 12.5f, on ? text : muted);
            t.setPadding(dp(8), 0, dp(4), 0);
            t.setSingleLine(true);
            r.addView(t);
            r.addView(iconButton(R.drawable.ic_close, muted, "Close " + name, () -> closeTab(id)), lp(dp(34), dp(34)));
            tab.addView(r, lp(WRAP, dp(36)));
            tabRow.addView(tab, lp(WRAP, FILL));
            if (on) tab.post(() -> tabScroll.requestChildRectangleOnScreen(
                    tabRow, new Rect(tab.getLeft(), 0, tab.getRight(), 1), true));
        }
    }

    private void closeTab(String id) {
        Doc d = docs.get(id);
        if (d != null && d.dirty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Save " + d.name + "?")
                    .setMessage("It has unsaved changes.")
                    .setPositiveButton("Save", (x, w) -> { if (save(d, true)) removeTab(id); })
                    .setNegativeButton("Discard", (x, w) -> { d.text = d.saved; removeTab(id); })
                    .setNeutralButton("Cancel", null)
                    .show();
            return;
        }
        removeTab(id);
    }

    /** Close a tab. The file stays in app storage. */
    private void removeTab(String id) {
        int i = tabs.indexOf(id);
        if (i < 0) return;
        boolean wasActive = id.equals(active);
        if (wasActive) leaveEditor();
        tabs.remove(i);
        if (docs.remove(id) != null) draftFile(id).delete();
        if (wasActive) {
            active = "";
            if (tabs.isEmpty()) tabs.add(WELCOME);
            showTab(tabs.get(Math.max(0, Math.min(i, tabs.size() - 1))));
        } else {
            renderTabs();
        }
        saveState();
    }

    private void closeOtherTabs() {
        for (String id : new ArrayList<>(tabs)) {
            Doc d = docs.get(id);
            if (!id.equals(active) && (d == null || !d.dirty())) removeTab(id);
        }
    }

    // ─────────────── welcome

    private View welcomeView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout c = column();
        c.setPadding(dp(18), dp(26), dp(18), dp(26));
        LinearLayout head = row();
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        head.addView(logo, lp(dp(56), dp(56)));
        LinearLayout names = column();
        names.setPadding(dp(16), 0, 0, 0);
        TextView h = label("Welcome to Blood Runner", 19f, text);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        names.addView(h);
        names.addView(label("Code editor for the Blood language", 13f, muted));
        head.addView(names, weighted(WRAP));
        c.addView(head);

        section(c, "GET STARTED");
        action(c, R.drawable.ic_add, "New file", "Ctrl+N", this::newFileDialog);
        action(c, R.drawable.ic_file, "Open file", "Ctrl+O", this::pickFile);
        action(c, R.drawable.ic_folder, "Open folder", "", this::pickFolder);
        action(c, R.drawable.ic_history, "Recent files", "", this::recentFiles);
        action(c, R.drawable.ic_tune, "Open command palette", "Ctrl+Shift+P", this::commandPalette);
        section(c, "CONFIGURE");
        action(c, R.drawable.ic_settings, "Settings", "", this::openSettings);
        action(c, R.drawable.ic_palette, "Change theme", "", this::themeDialog);
        if (!toolchain.isReady()) action(c, R.drawable.ic_download, "Set up Blood toolchain", "", this::openSettings);
        section(c, "EXAMPLES");
        action(c, R.drawable.ic_code, "Bill splitter", "sample.blood", () -> openExample("sample.blood"));
        action(c, R.drawable.ic_code, "Budget tracker", "budget.blood", () -> openExample("budget.blood"));
        sv.addView(c);
        return sv;
    }

    private void section(LinearLayout parent, String name) {
        TextView t = label(name, 11.5f, accent);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(4), dp(24), 0, dp(6));
        parent.addView(t);
    }

    private void action(LinearLayout parent, int ic, String name, String hint, Runnable run) {
        LinearLayout r = row();
        r.setBackground(ripple(0));
        r.setPadding(dp(4), 0, dp(4), 0);
        r.addView(icon(ic, muted, 0), lp(dp(20), dp(20)));
        TextView t = label(name, 14.5f, text);
        t.setPadding(dp(16), 0, dp(8), 0);
        r.addView(t, weighted(WRAP));
        TextView k = label(hint, 11.5f, muted);
        k.setTypeface(Typeface.MONOSPACE);
        r.addView(k);
        r.setOnClickListener(v -> run.run());
        parent.addView(r, lp(FILL, dp(46)));
    }

    // ─────────────── quick tools

    private void buildQuickTools() {
        if (quickTools == null) return;
        quickTools.removeAllViews();
        View divider = new View(this);
        divider.setBackgroundColor(line);
        quickTools.addView(divider, lp(FILL, dp(1)));

        LinearLayout first = toolRow();
        keyText(first, "ctrl", ctrlOn, () -> { ctrlOn = !ctrlOn; buildQuickTools(); });
        keyIcon(first, R.drawable.ic_tab, "Tab", () -> { if (shiftOn) outdent(); else insert(spaces(indentSpaces), 0); });
        keyText(first, "shift", shiftOn, () -> { shiftOn = !shiftOn; shiftAnchor = -1; buildQuickTools(); });
        keyIcon(first, R.drawable.ic_undo, "Undo", this::undo);
        keyIcon(first, R.drawable.ic_redo, "Redo", this::redo);
        keyIcon(first, R.drawable.ic_search, "Find", this::toggleFind);
        keyIcon(first, R.drawable.ic_save, "Save", this::saveActive);
        keyIcon(first, R.drawable.ic_left, "Left", () -> moveHorizontal(-1));
        keyIcon(first, R.drawable.ic_up, "Up", () -> moveVertical(-1));
        keyIcon(first, R.drawable.ic_down, "Down", () -> moveVertical(1));
        keyIcon(first, R.drawable.ic_right, "Right", () -> moveHorizontal(1));

        LinearLayout second = toolRow();
        String[] pairs = {"{", "}", "(", ")", "[", "]", "<", ">", ";", ":", "=", "\"", "'", "/", "\\", "!", "&", "|", "-", "+", "*", "_", "#", "@", "."};
        for (String s : pairs) keyText(second, s, false, () -> typeSymbol(s));
        keyText(second, "home", false, () -> moveTo(lineStart()));
        keyText(second, "end", false, () -> moveTo(lineEnd()));
    }

    private LinearLayout toolRow() {
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout r = row();
        h.addView(r);
        quickTools.addView(h, lp(FILL, dp(40)));
        return r;
    }

    private void keyText(LinearLayout parent, String s, boolean on, Runnable run) {
        TextView k = label(s, s.length() > 1 ? 12.5f : 16f, on ? 0xFFFFFFFF : text);
        k.setTypeface(Typeface.MONOSPACE);
        k.setGravity(Gravity.CENTER);
        k.setMinWidth(dp(42));
        k.setPadding(dp(6), 0, dp(6), 0);
        k.setBackground(ripple(on ? header : 0));
        k.setOnClickListener(v -> run.run());
        parent.addView(k, lp(WRAP, dp(40)));
    }

    private void keyIcon(LinearLayout parent, int res, String description, Runnable run) {
        parent.addView(iconButton(res, text, description, run), lp(dp(42), dp(40)));
    }

    private void typeSymbol(String s) {
        if (ctrlOn) {
            ctrlOn = false;
            buildQuickTools();
            ctrlShortcut(s.charAt(0));
            return;
        }
        String close = s.equals("{") ? "}" : s.equals("(") ? ")" : s.equals("[") ? "]" : null;
        if (close != null) insert(s + close, -1);
        else insert(s, 0);
    }

    private void insert(String s, int moveBack) {
        Doc d = current();
        if (d == null) return;
        if (d.readOnly) { toast("File is read only"); return; }
        editorBypass = true;
        editor.insertAtCursor(s);
        if (moveBack != 0) editor.moveCursor(moveBack);
        editorBypass = false;
    }

    private void ctrlShortcut(char c) {
        if (c == 'a') editor.selectAll();
        else if (c == 'c') editor.onTextContextMenuItem(android.R.id.copy);
        else if (c == 'x') editor.onTextContextMenuItem(android.R.id.cut);
        else if (c == 'v') editor.onTextContextMenuItem(android.R.id.paste);
        else if (c == 'z') undo();
        else if (c == 'y') redo();
        else if (c == 's') saveActive();
        else if (c == 'f') toggleFind();
        else if (c == 'n') newFileDialog();
        else if (c == 'o') pickFile();
        else if (c == 'p') commandPalette();
        else if (c == 'g') gotoLineDialog();
        else if (c == 'd') duplicateLine();
        else if (c == '/') toggleComment();
    }

    private void undo() {
        Doc d = current();
        if (d == null || d.readOnly) return;
        editorBypass = true;
        boolean ok = editor.undo();
        editorBypass = false;
        if (!ok) toast("Nothing to undo");
    }

    private void redo() {
        Doc d = current();
        if (d == null || d.readOnly) return;
        editorBypass = true;
        boolean ok = editor.redo();
        editorBypass = false;
        if (!ok) toast("Nothing to redo");
    }

    private void moveTo(int pos) {
        if (current() == null) return;
        pos = Math.max(0, Math.min(pos, editor.length()));
        if (shiftOn) {
            if (shiftAnchor < 0) shiftAnchor = editor.getSelectionStart();
            editor.setSelection(Math.min(shiftAnchor, editor.length()), pos);
        } else {
            editor.setSelection(pos);
        }
        editor.bringPointIntoView(pos);
    }

    private void moveHorizontal(int delta) {
        moveTo(editor.getSelectionEnd() + delta);
    }

    private void moveVertical(int delta) {
        Layout l = editor.getLayout();
        if (l == null) return;
        int pos = Math.max(0, editor.getSelectionEnd());
        int ln = l.getLineForOffset(pos);
        int target = Math.max(0, Math.min(ln + delta, l.getLineCount() - 1));
        moveTo(l.getOffsetForHorizontal(target, l.getPrimaryHorizontal(pos)));
    }

    private int lineStart() {
        String t = editor.getText().toString();
        int p = Math.max(0, Math.min(editor.getSelectionStart(), editor.getSelectionEnd()));
        return t.lastIndexOf('\n', p - 1) + 1;
    }

    private int lineEnd() {
        String t = editor.getText().toString();
        int p = Math.max(0, Math.max(editor.getSelectionStart(), editor.getSelectionEnd()));
        int e = t.indexOf('\n', p);
        return e < 0 ? t.length() : e;
    }

    private static String spaces(int n) {
        char[] c = new char[n];
        Arrays.fill(c, ' ');
        return new String(c);
    }

    private interface LineEdit { void apply(int start, int end, String text); }

    private void editLines(LineEdit edit) {
        Doc d = current();
        if (d == null) return;
        if (d.readOnly) { toast("File is read only"); return; }
        int s = lineStart(), e = lineEnd();
        editorBypass = true;
        edit.apply(s, e, editor.getText().toString().substring(s, e));
        editorBypass = false;
    }

    private void outdent() {
        editLines((s, e, t) -> {
            int n = 0;
            while (n < indentSpaces && n < t.length() && t.charAt(n) == ' ') n++;
            if (n > 0) editor.getText().delete(s, s + n);
        });
    }

    private void duplicateLine() {
        editLines((s, e, t) -> editor.getText().insert(e, "\n" + t));
    }

    private void deleteLine() {
        editLines((s, e, t) -> editor.getText().delete(s, Math.min(e + 1, editor.length())));
    }

    private void toggleComment() {
        editLines((s, e, t) -> {
            boolean commented = t.trim().startsWith("//");
            String[] lines = t.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (commented) lines[i] = lines[i].replaceFirst("// ?", "");
                else lines[i] = "// " + lines[i];
            }
            editor.getText().replace(s, e, TextUtils.join("\n", lines));
        });
    }

    private void trimTrailing() {
        Doc d = current();
        if (d == null || d.readOnly) return;
        String t = editor.getText().toString();
        String cleaned = t.replaceAll("(?m)[ \\t]+$", "");
        if (cleaned.equals(t)) return;
        int c = editor.getSelectionStart();
        editorBypass = true;
        editor.setText(cleaned);
        editor.setSelection(Math.min(Math.max(c, 0), cleaned.length()));
        editor.highlightNow();
        editorBypass = false;
    }

    private void updateSuggestions() {
        suggestRow.removeAllViews();
        final String prefix = editor.wordBeforeCursor();
        List<String> found = new ArrayList<>();
        if (prefix.length() >= 2) {
            for (String w : BLOOD_WORDS) if (w.startsWith(prefix) && !w.equals(prefix)) found.add(w);
            if (editor.length() < 100000) {
                for (String w : editor.getText().toString().split("[^A-Za-z0-9_]+")) {
                    if (found.size() >= 6) break;
                    if (w.length() > prefix.length() && w.startsWith(prefix) && !found.contains(w)) found.add(w);
                }
            }
        }
        suggestScroll.setVisibility(found.isEmpty() ? View.GONE : View.VISIBLE);
        for (int i = 0; i < found.size() && i < 6; i++) {
            final String w = found.get(i);
            TextView chip = button(w, false, () -> {
                editorBypass = true;
                editor.completeWord(prefix, w);
                editorBypass = false;
                suggestScroll.setVisibility(View.GONE);
            });
            chip.setTypeface(Typeface.MONOSPACE);
            LinearLayout.LayoutParams p = lp(WRAP, dp(28));
            p.setMargins(dp(4), 0, dp(2), 0);
            suggestRow.addView(chip, p);
        }
    }

    private void toggleFind() {
        if (current() == null || settingsOpen) { toast("Open a file first"); return; }
        boolean show = findBar.getVisibility() != View.VISIBLE;
        findBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) findInput.requestFocus();
    }

    private void gotoLineDialog() {
        if (current() == null) { toast("Open a file first"); return; }
        ask("Go to line", "", InputType.TYPE_CLASS_NUMBER, s -> {
            int n;
            try { n = Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return; }
            String t = editor.getText().toString();
            int pos = 0;
            for (int i = 1; i < n; i++) {
                int next = t.indexOf('\n', pos);
                if (next < 0) break;
                pos = next + 1;
            }
            editor.requestFocus();
            editor.setSelection(pos);
            editor.bringPointIntoView(pos);
        });
    }

    private interface TextResult { void accept(String value); }

    private void ask(String heading, String initial, int inputType, TextResult result) {
        EditText input = new EditText(this);
        input.setInputType(inputType);
        input.setText(initial);
        input.setSelectAllOnFocus(true);
        LinearLayout box = column();
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input, lp(FILL, WRAP));
        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle(heading)
                .setView(box)
                .setPositiveButton("OK", (x, w) -> result.accept(input.getText().toString()))
                .setNegativeButton("Cancel", null)
                .create();
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        input.requestFocus();
    }

    // ─────────────── menu + command palette

    private List<Command> commands() {
        List<Command> c = new ArrayList<>();
        Doc d = settingsOpen ? null : current();
        if (d != null) {
            c.add(new Command("File properties", "", this::showProperties));
            c.add(new Command("Rename", "", this::renameDialog));
            c.add(new Command(d.readOnly ? "Turn off read only" : "Read only", "", () -> {
                d.readOnly = !d.readOnly;
                showTab(d.name);
            }));
            c.add(new Command("Run", "", this::runBlood));
            c.add(new Command("Save", "Ctrl+S", this::saveActive));
            c.add(new Command("Save as…", "", this::saveAs));
            c.add(new Command("Share", "", this::share));
            c.add(new Command("File history", "", this::showHistory));
            c.add(new Command("Find and replace", "Ctrl+F", this::toggleFind));
            c.add(new Command("Go to line", "", this::gotoLineDialog));
            c.add(new Command("Select all", "", editor::selectAll));
            c.add(new Command("Paste", "", () -> editor.onTextContextMenuItem(android.R.id.paste)));
            c.add(new Command("Toggle comment", "", this::toggleComment));
            c.add(new Command("Duplicate line", "", this::duplicateLine));
            c.add(new Command("Delete line", "", this::deleteLine));
            c.add(new Command("Trim trailing spaces", "", this::trimTrailing));
            c.add(new Command("Ask AI", "", this::aiMenu));
            c.add(new Command("Close file", "", () -> closeTab(d.name)));
        }
        c.add(new Command("New file", "Ctrl+N", this::newFileDialog));
        c.add(new Command("Open file", "Ctrl+O", this::pickFile));
        c.add(new Command("Open folder", "", this::pickFolder));
        c.add(new Command("Files", "", () -> openDrawer("files")));
        c.add(new Command("Recent files", "", this::recentFiles));
        c.add(new Command("Find file", "", this::findFile));
        c.add(new Command("Search in files", "", () -> openDrawer("search")));
        c.add(new Command("Terminal", "", () -> showTab(TERMINAL)));
        if (tabs.size() > 1) c.add(new Command("Close other tabs", "", this::closeOtherTabs));
        c.add(new Command("Change theme", "", this::themeDialog));
        c.add(new Command("Settings", "", this::openSettings));
        c.add(new Command("Help", "", this::showHelp));
        c.add(new Command("Exit", "", this::exitApp));
        return c;
    }

    private void showMenu() {
        PopupMenu m = new PopupMenu(this, moreButton, Gravity.END);
        final List<Command> list = commands();
        m.getMenu().add(Menu.NONE, -1, Menu.NONE, "Command palette");
        for (int i = 0; i < list.size(); i++) m.getMenu().add(Menu.NONE, i, Menu.NONE, list.get(i).label);
        m.setOnMenuItemClickListener(item -> {
            if (item.getItemId() < 0) commandPalette();
            else list.get(item.getItemId()).action.run();
            return true;
        });
        m.show();
    }

    private void commandPalette() {
        palette("Command palette", commands());
    }

    /** A filterable list, used for commands and for finding files. */
    private void palette(String heading, final List<Command> all) {
        final List<Command> shown = new ArrayList<>(all);
        final List<String> names = new ArrayList<>();
        for (Command c : all) names.add(c.hint.isEmpty() ? c.label : c.label + "   " + c.hint);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1,
                new ArrayList<>(names));
        LinearLayout box = column();
        box.setPadding(dp(12), dp(4), dp(12), 0);
        EditText filter = new EditText(this);
        filter.setHint("Type to filter…");
        filter.setSingleLine(true);
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        box.addView(filter, lp(FILL, WRAP));
        box.addView(list, lp(FILL, dp(320)));
        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle(heading).setView(box).create();
        list.setOnItemClickListener((p, v, pos, id) -> {
            dialog.dismiss();
            shown.get(pos).action.run();
        });
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                String q = s.toString().toLowerCase(Locale.ROOT);
                shown.clear();
                adapter.clear();
                for (int i = 0; i < all.size(); i++) {
                    if (!all.get(i).label.toLowerCase(Locale.ROOT).contains(q)) continue;
                    shown.add(all.get(i));
                    adapter.add(names.get(i));
                }
            }
        });
        dialog.show();
    }

    private void showHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Help")
                .setMessage("1. Settings → Download and set up (about 500 MB, Wi-Fi).\n\n"
                        + "2. Open or create a .blood file and press ▶.\n\n"
                        + "3. Program output appears in the Terminal tab. While a program runs, the input box "
                        + "sends lines to it. When nothing is running, it runs shell commands, for example: blood --version\n\n"
                        + "ctrl then a letter: a select all, c copy, x cut, v paste, z undo, y redo, s save, "
                        + "f find, g go to line, d duplicate line, / comment.\n\n"
                        + "shift then an arrow selects text.")
                .setPositiveButton("OK", null)
                .show();
    }

    // ─────────────── files

    private List<String> workspaceFiles() {
        List<String> names = new ArrayList<>();
        File[] files = dir("docs").listFiles();
        if (files != null) for (File f : files) if (f.isFile()) names.add(f.getName());
        java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private String unusedName(String wanted, Uri uri) {
        String base = safeName(wanted);
        int dot = base.lastIndexOf('.');
        String stem = dot > 0 ? base.substring(0, dot) : base;
        String ext = dot > 0 ? base.substring(dot) : "";
        String name = base;
        for (int n = 2; ; n++) {
            boolean taken = docs.containsKey(name) || workFile(name).exists();
            if (!taken) return name;
            if (uri != null && uri.toString().equals(prefs.getString("uri:" + name, null))) return name;
            name = stem + " (" + n + ")" + ext;
        }
    }

    private void newFileDialog() {
        ask("New file", unusedName("untitled.blood", null), InputType.TYPE_CLASS_TEXT, s -> {
            String n = s.trim();
            if (n.isEmpty()) return;
            if (!n.contains(".")) n = n + ".blood";
            n = unusedName(n, null);
            createWorkspaceFile(n, "");
        });
    }

    private void createWorkspaceFile(String name, String initial) {
        if (!writeText(workFile(name), initial)) { toast("Could not create " + name); return; }
        openWorkspace(name);
    }

    private void openWorkspace(String name) {
        closeDrawer();
        if (!docs.containsKey(name)) {
            Doc d = loadDoc(name);
            if (d == null) { toast("File no longer exists"); return; }
            refreshFromDevice(d);
            docs.put(name, d);
        }
        showTab(name);
        addRecent(name);
        saveState();
    }

    /** A device file may have changed since the app last saw it. */
    private void refreshFromDevice(Doc d) {
        if (d.uri == null || d.dirty()) return;
        try (InputStream in = getContentResolver().openInputStream(d.uri)) {
            if (in == null) return;
            String now = new String(readAll(in, MAX_OPEN_BYTES), StandardCharsets.UTF_8);
            if (now.equals(d.saved)) return;
            recordHistory(d.name, d.saved);
            d.saved = d.text = now;
            d.cursor = now.length();
            writeText(workFile(d.name), now);
        } catch (Exception e) {
            toast("Device file not reachable, showing the app copy");
        }
    }

    private void openExample(String asset) {
        if (!workFile(asset).exists()) {
            try (InputStream in = getAssets().open(asset)) {
                writeText(workFile(asset), new String(readAll(in, MAX_OPEN_BYTES), StandardCharsets.UTF_8));
            } catch (IOException e) {
                toast("Could not load example: " + e.getMessage());
                return;
            }
        }
        openWorkspace(asset);
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_FILE);
    }

    private void pickFolder() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER);
    }

    private void takePersistable(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex("_display_name");
                if (i >= 0 && c.getString(i) != null) return c.getString(i);
            }
        } catch (Exception ignored) {
        }
        return "file.blood";
    }

    private void openUri(Uri uri) {
        closeDrawer();
        for (Doc d : docs.values()) if (uri.equals(d.uri)) { showTab(d.name); return; }
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) { toast("Could not open that file"); return; }
            byte[] bytes = readAll(in, MAX_OPEN_BYTES);
            for (int i = 0; i < bytes.length && i < 4096; i++) {
                if (bytes[i] == 0) { toast("That is not a text file"); return; }
            }
            takePersistable(uri);
            String name = unusedName(displayName(uri), uri);
            writeText(workFile(name), new String(bytes, StandardCharsets.UTF_8));
            prefs.edit().putString("uri:" + name, uri.toString()).apply();
            // an unsaved draft of the same file wins over the copy on the device
            Doc d = loadDoc(name);
            if (d == null) return;
            d.uri = uri;
            docs.put(name, d);
            showTab(name);
            addRecent(name);
            saveState();
        } catch (Exception e) {
            toast("Could not read file: " + e.getMessage());
        }
    }

    private void addRecent(String name) {
        List<String> r = recentNames();
        r.remove(name);
        r.add(0, name);
        while (r.size() > 20) r.remove(r.size() - 1);
        prefs.edit().putString("recent", TextUtils.join("\u0001", r)).apply();
    }

    private List<String> recentNames() {
        List<String> r = new ArrayList<>();
        for (String n : prefs.getString("recent", "").split("\u0001")) {
            if (!n.isEmpty() && workFile(n).exists()) r.add(n);
        }
        return r;
    }

    private void recentFiles() {
        List<Command> c = new ArrayList<>();
        for (String n : recentNames()) c.add(new Command(n, "", () -> openWorkspace(n)));
        if (c.isEmpty()) toast("No recent files");
        else palette("Recent files", c);
    }

    private void findFile() {
        List<Command> c = new ArrayList<>();
        for (String n : workspaceFiles()) c.add(new Command(n, "", () -> openWorkspace(n)));
        Uri tree = folderUri();
        if (tree != null) collectFolder(tree, DocumentsContract.getTreeDocumentId(tree), "", 0, c);
        if (c.isEmpty()) toast("No files yet");
        else palette("Find file", c);
    }

    private void collectFolder(Uri tree, String parent, String path, int depth, List<Command> into) {
        for (String[] e : listFolder(tree, parent)) {
            if (into.size() >= 500) return;
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(e[2])) {
                if (depth < 3 && !e[1].startsWith(".")) collectFolder(tree, e[0], path + e[1] + "/", depth + 1, into);
            } else {
                Uri u = DocumentsContract.buildDocumentUriUsingTree(tree, e[0]);
                into.add(new Command(path + e[1], "folder", () -> openUri(u)));
            }
        }
    }

    private Uri folderUri() {
        String s = prefs.getString("folder", null);
        return s == null ? null : Uri.parse(s);
    }

    /** Entries of one directory as {documentId, name, mimeType}, folders first. */
    private List<String[]> listFolder(Uri tree, String parentId) {
        List<String[]> rows = new ArrayList<>();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        try (Cursor c = getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                rows.add(new String[]{c.getString(0), String.valueOf(c.getString(1)), c.getString(2)});
            }
        } catch (Exception e) {
            toast("Cannot read the folder: open it again");
        }
        java.util.Collections.sort(rows, (a, b) -> {
            boolean da = DocumentsContract.Document.MIME_TYPE_DIR.equals(a[2]);
            boolean db = DocumentsContract.Document.MIME_TYPE_DIR.equals(b[2]);
            return da != db ? (da ? -1 : 1) : a[1].compareToIgnoreCase(b[1]);
        });
        return rows;
    }

    private void newFileInFolder(Uri tree) {
        ask("New file in folder", "untitled.blood", InputType.TYPE_CLASS_TEXT, s -> {
            if (s.trim().isEmpty()) return;
            try {
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                Uri made = DocumentsContract.createDocument(getContentResolver(), parent,
                        "application/octet-stream", s.trim());
                if (made == null) toast("Could not create the file");
                else openUri(made);
            } catch (Exception e) {
                toast("Could not create the file: " + e.getMessage());
            }
        });
    }

    private void confirmDelete(String name) {
        new AlertDialog.Builder(this)
                .setTitle("Delete " + name + "?")
                .setMessage("Removes the app's copy and its history. A file opened from the device is not deleted.")
                .setPositiveButton("Delete", (d, w) -> {
                    Doc doc = docs.get(name);
                    if (doc != null) { doc.text = doc.saved; removeTab(name); }
                    workFile(name).delete();
                    draftFile(name).delete();
                    historyFile(name).delete();
                    prefs.edit().remove("uri:" + name).apply();
                    renderDrawer();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private boolean writeUri(Uri uri, String s) {
        OutputStream o = null;
        try {
            try {
                o = getContentResolver().openOutputStream(uri, "wt");
            } catch (Exception e) {
                o = getContentResolver().openOutputStream(uri, "w");
            }
            if (o == null) return false;
            o.write(s.getBytes(StandardCharsets.UTF_8));
            o.close();
            o = null;
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (o != null) try { o.close(); } catch (IOException ignored) {}
        }
    }

    private boolean save(Doc d, boolean tell) {
        String s = d.text;
        if (!writeText(workFile(d.name), s)) {
            if (tell) toast("Could not save " + d.name);
            return false;
        }
        if (d.uri != null && !writeUri(d.uri, s)) {
            if (tell) toast("Could not write the device file. Use Save as.");
            writeText(draftFile(d.name), s);
            return false;
        }
        d.saved = s;
        draftFile(d.name).delete();
        recordHistory(d.name, s);
        if (tell) toast("Saved " + d.name);
        return true;
    }

    private void saveActive() {
        Doc d = current();
        if (d == null) { toast("Open a file first"); return; }
        if (save(d, true)) renderTabs();
    }

    private void saveAs() {
        Doc d = current();
        if (d == null) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, d.name);
        startActivityForResult(i, CREATE_FILE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (startupFailed || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == PICK_FILE) {
            openUri(uri);
        } else if (req == PICK_FOLDER) {
            takePersistable(uri);
            prefs.edit().putString("folder", uri.toString()).apply();
            expanded.clear();
            openDrawer("files");
        } else if (req == CREATE_FILE) {
            Doc d = current() != null ? current() : docs.get(lastDoc);
            if (d == null) return;
            takePersistable(uri);
            d.uri = uri;
            prefs.edit().putString("uri:" + d.name, uri.toString()).apply();
            if (save(d, false)) toast("Saved to " + displayName(uri));
            else toast("Could not save the file");
            renderTabs();
        }
    }

    private void renameDialog() {
        Doc d = current();
        if (d == null) return;
        ask("Rename file", d.name, InputType.TYPE_CLASS_TEXT, s -> rename(d, safeName(s.trim())));
    }

    private void rename(Doc d, String to) {
        String old = d.name;
        if (to.equals(old)) return;
        if (docs.containsKey(to) || workFile(to).exists()) { toast(to + " already exists"); return; }
        if (d.uri != null) {
            try {
                Uri renamed = DocumentsContract.renameDocument(getContentResolver(), d.uri, to);
                if (renamed != null) d.uri = renamed;
            } catch (Exception e) {
                toast("This location does not allow renaming");
                return;
            }
        }
        workFile(old).renameTo(workFile(to));
        draftFile(old).renameTo(draftFile(to));
        historyFile(old).renameTo(historyFile(to));
        SharedPreferences.Editor ed = prefs.edit().remove("uri:" + old);
        if (d.uri != null) ed.putString("uri:" + to, d.uri.toString());
        ed.apply();
        leaveEditor();
        d.name = to;
        docs.remove(old);
        docs.put(to, d);
        tabs.set(tabs.indexOf(old), to);
        active = "";
        showTab(to);
        addRecent(to);
        saveState();
    }

    private void share() {
        Doc d = current();
        if (d == null) return;
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, d.name);
        send.putExtra(Intent.EXTRA_TEXT, d.text);
        startActivity(Intent.createChooser(send, "Share " + d.name));
    }

    private void showProperties() {
        Doc d = current();
        if (d == null) return;
        String where = d.uri != null ? Uri.decode(d.uri.toString()) : "App storage";
        long changed = workFile(d.name).lastModified();
        new AlertDialog.Builder(this)
                .setTitle(d.name)
                .setMessage("Lines: " + d.text.split("\n", -1).length
                        + "\nCharacters: " + d.text.length()
                        + "\nSize: " + d.text.getBytes(StandardCharsets.UTF_8).length + " bytes"
                        + "\nSaved: " + new SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(changed))
                        + "\nLocation: " + where)
                .setPositiveButton("OK", null)
                .show();
    }

    // ─────────────── history

    private JSONArray loadHistory(String name) {
        String raw = readText(historyFile(name));
        if (raw != null) try { return new JSONArray(raw); } catch (Exception ignored) {}
        return new JSONArray();
    }

    private void recordActiveHistory() {
        Doc d = current();
        if (d != null) recordHistory(d.name, d.text);
    }

    private void recordHistory(String name, String s) {
        try {
            JSONArray old = loadHistory(name);
            JSONObject last = old.optJSONObject(0);
            if (last != null && s.equals(last.optString("text"))) return;
            JSONArray next = new JSONArray();
            next.put(new JSONObject().put("time", System.currentTimeMillis()).put("text", s));
            for (int i = 0; i < old.length() && next.length() < MAX_HISTORY; i++) next.put(old.opt(i));
            writeText(historyFile(name), next.toString());
        } catch (Exception ignored) {
        }
    }

    private void showHistory() {
        Doc d = current();
        if (d == null) return;
        recordHistory(d.name, d.text);
        JSONArray a = loadHistory(d.name);
        List<Command> c = new ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("dd MMM, HH:mm:ss", Locale.getDefault());
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String old = o.optString("text");
            String label = f.format(new Date(o.optLong("time"))) + " · " + old.split("\n", -1).length + " lines";
            c.add(new Command(label, "", () -> {
                if (d.readOnly) { toast("File is read only"); return; }
                recordHistory(d.name, d.text);
                editorBypass = true;
                editor.setText(old);
                editor.highlightNow();
                editorBypass = false;
                toast("Restored. Undo brings the newer text back.");
            }));
        }
        palette("History — " + d.name, c);
    }

    // ─────────────── drawer

    private void buildDrawer() {
        drawer = new FrameLayout(this);
        drawer.setBackgroundColor(0x99000000);
        drawer.setVisibility(View.GONE);
        drawer.setOnClickListener(v -> closeDrawer());
        LinearLayout panel = new LinearLayout(this);
        panel.setClickable(true);
        panel.setBackgroundColor(surface);
        LinearLayout rail = column();
        rail.setBackgroundColor(header);
        rail.addView(iconButton(R.drawable.ic_file, 0xFFFFFFFF, "Files", () -> openDrawer("files")), lp(dp(50), dp(52)));
        rail.addView(iconButton(R.drawable.ic_search, 0xFFFFFFFF, "Search in files", () -> openDrawer("search")), lp(dp(50), dp(52)));
        rail.addView(iconButton(R.drawable.ic_terminal, 0xFFFFFFFF, "Terminal", () -> { closeDrawer(); showTab(TERMINAL); }), lp(dp(50), dp(52)));
        rail.addView(new View(this), new LinearLayout.LayoutParams(dp(1), 0, 1f));
        rail.addView(iconButton(R.drawable.ic_settings, 0xFFFFFFFF, "Settings", () -> { closeDrawer(); openSettings(); }), lp(dp(50), dp(52)));
        panel.addView(rail, lp(dp(50), FILL));
        ScrollView sv = new ScrollView(this);
        drawerContent = column();
        drawerContent.setPadding(dp(8), dp(8), dp(4), dp(24));
        sv.addView(drawerContent);
        panel.addView(sv, weighted(FILL));
        int width = Math.min(dp(320), (int) (getResources().getDisplayMetrics().widthPixels * 0.85f));
        drawer.addView(panel, new FrameLayout.LayoutParams(width, FILL, Gravity.START));
        root.addView(drawer, new FrameLayout.LayoutParams(FILL, FILL));
    }

    private void openDrawer(String section) {
        drawerSection = section;
        View f = getCurrentFocus();
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (f != null && im != null && keyboardOpen) im.hideSoftInputFromWindow(f.getWindowToken(), 0);
        renderDrawer();
        drawer.setVisibility(View.VISIBLE);
    }

    private void closeDrawer() {
        if (drawer != null) drawer.setVisibility(View.GONE);
    }

    private void renderDrawer() {
        drawerContent.removeAllViews();
        if ("search".equals(drawerSection)) { renderSearch(); return; }

        Uri tree = folderUri();
        if (tree == null) {
            drawerContent.addView(button("Open folder", true, this::pickFolder), lp(FILL, dp(42)));
        } else {
            LinearLayout head = drawerHead(displayName(DocumentsContract.buildDocumentUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree))).toUpperCase(Locale.ROOT));
            head.addView(iconButton(R.drawable.ic_add, text, "New file in folder", () -> newFileInFolder(tree)), lp(dp(36), dp(36)));
            head.addView(iconButton(R.drawable.ic_folder, text, "Open another folder", this::pickFolder), lp(dp(36), dp(36)));
            head.addView(iconButton(R.drawable.ic_close, text, "Close folder", () -> {
                prefs.edit().remove("folder").apply();
                renderDrawer();
            }), lp(dp(36), dp(36)));
            drawerContent.addView(head);
            addFolderRows(tree, DocumentsContract.getTreeDocumentId(tree), 0);
        }

        LinearLayout head = drawerHead("APP FILES");
        head.addView(iconButton(R.drawable.ic_add, text, "New file", this::newFileDialog), lp(dp(36), dp(36)));
        head.addView(iconButton(R.drawable.ic_file, text, "Open device file", this::pickFile), lp(dp(36), dp(36)));
        drawerContent.addView(head);
        List<String> files = workspaceFiles();
        if (files.isEmpty()) drawerContent.addView(label("No files yet", 12.5f, muted));
        for (String n : files) {
            LinearLayout r = fileRow(R.drawable.ic_code, n, 0, n.equals(active), () -> openWorkspace(n));
            r.addView(iconButton(R.drawable.ic_close, muted, "Delete " + n, () -> confirmDelete(n)), lp(dp(36), dp(36)));
        }
    }

    private LinearLayout drawerHead(String s) {
        LinearLayout h = row();
        h.setPadding(dp(4), dp(10), 0, dp(2));
        TextView t = label(s, 11.5f, accent);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        h.addView(t, weighted(WRAP));
        return h;
    }

    private LinearLayout fileRow(int ic, String name, int depth, boolean selected, Runnable run) {
        LinearLayout r = row();
        r.setPadding(dp(6 + 14 * depth), 0, 0, 0);
        r.setBackground(ripple(selected ? line : 0));
        r.addView(icon(ic, ic == R.drawable.ic_folder ? accent : muted, 0), lp(dp(18), dp(18)));
        TextView t = label(name, 13.5f, text);
        t.setPadding(dp(10), 0, dp(4), 0);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        r.addView(t, weighted(WRAP));
        r.setOnClickListener(v -> run.run());
        drawerContent.addView(r, lp(FILL, dp(40)));
        return r;
    }

    private void addFolderRows(Uri tree, String parent, int depth) {
        for (String[] e : listFolder(tree, parent)) {
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(e[2])) {
                boolean open = expanded.contains(e[0]);
                fileRow(R.drawable.ic_folder, e[1] + (open ? "  ▾" : "  ▸"), depth, false, () -> {
                    if (!expanded.remove(e[0])) expanded.add(e[0]);
                    renderDrawer();
                });
                if (open) addFolderRows(tree, e[0], depth + 1);
            } else {
                Uri u = DocumentsContract.buildDocumentUriUsingTree(tree, e[0]);
                fileRow(R.drawable.ic_file, e[1], depth, false, () -> openUri(u));
            }
        }
    }

    private void renderSearch() {
        drawerContent.addView(drawerHead("SEARCH IN APP FILES"));
        EditText q = field("Search text");
        q.setText(searchQuery);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        LinearLayout results = column();
        Runnable go = () -> {
            searchQuery = q.getText().toString();
            results.removeAllViews();
            if (searchQuery.isEmpty()) return;
            String needle = searchQuery.toLowerCase(Locale.ROOT);
            int hits = 0;
            for (String n : workspaceFiles()) {
                Doc d = docs.get(n);
                String body = d != null ? d.text : readText(workFile(n));
                if (body == null) continue;
                String[] lines = body.split("\n", -1);
                for (int i = 0; i < lines.length && hits < 100; i++) {
                    if (!lines[i].toLowerCase(Locale.ROOT).contains(needle)) continue;
                    hits++;
                    final int lineNo = i;
                    TextView t = label(n + ":" + (i + 1) + "\n" + lines[i].trim(), 12.5f, text);
                    t.setTypeface(Typeface.MONOSPACE);
                    t.setMaxLines(2);
                    t.setPadding(dp(6), dp(6), dp(6), dp(6));
                    t.setBackground(ripple(0));
                    t.setOnClickListener(v -> {
                        openWorkspace(n);
                        String body2 = editor.getText().toString();
                        int pos = 0;
                        for (int k = 0; k < lineNo; k++) pos = body2.indexOf('\n', pos) + 1;
                        final int target = Math.min(pos, editor.length());
                        editor.post(() -> { editor.setSelection(target); editor.bringPointIntoView(target); });
                    });
                    results.addView(t);
                }
            }
            if (hits == 0) results.addView(label("No matches", 12.5f, muted));
        };
        q.setOnEditorActionListener((v, id, e) -> { go.run(); return true; });
        drawerContent.addView(q, lp(FILL, dp(42)));
        TextView b = button("Search", true, go);
        LinearLayout.LayoutParams p = lp(FILL, dp(40));
        p.setMargins(0, dp(6), 0, dp(6));
        drawerContent.addView(b, p);
        drawerContent.addView(results);
        go.run();
    }

    // ─────────────── terminal

    private View terminalView() {
        LinearLayout c = column();
        LinearLayout bar = row();
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
        termStatus = label(termStatusText, 12f, muted);
        termStatus.setSingleLine(true);
        termStatus.setEllipsize(TextUtils.TruncateAt.END);
        termStatus.setPadding(dp(12), dp(6), dp(12), 0);
        c.addView(termStatus);
        TextView[] actions = {
                button("Sessions", false, this::showSessions),
                button("History", false, this::showCommandHistory),
                button("Copy", false, () -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("output", termOutput.getText()));
                    toast("Output copied");
                }),
                button("Clear", false, () -> { out.setLength(0); renderOutput(); })};
        for (TextView a : actions) {
            a.setTextSize(12f);
            a.setPadding(dp(9), 0, dp(9), 0);
            LinearLayout.LayoutParams p = lp(WRAP, dp(32));
            p.setMarginEnd(dp(6));
            bar.addView(a, p);
        }
        c.addView(bar);
        termScroll = new ScrollView(this);
        termOutput = label("", 12f, text);
        termOutput.setTypeface(Typeface.MONOSPACE);
        termOutput.setTextIsSelectable(true);
        termOutput.setPadding(dp(12), dp(6), dp(12), dp(12));
        termScroll.addView(termOutput);
        c.addView(termScroll, new LinearLayout.LayoutParams(FILL, 0, 1f));
        LinearLayout in = row();
        in.setBackgroundColor(surface);
        in.setPadding(dp(8), dp(6), dp(8), dp(6));
        in.addView(label("$ ", 15f, accent));
        termInput = field("Command, or input for the program");
        termInput.setTypeface(Typeface.MONOSPACE);
        termInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        termInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        termInput.setOnEditorActionListener((v, id, e) -> { sendTerminal(); return true; });
        in.addView(termInput, weighted(dp(40)));
        TextView send = button("Send", true, this::sendTerminal);
        LinearLayout.LayoutParams p = lp(WRAP, dp(40));
        p.setMarginStart(dp(6));
        in.addView(send, p);
        c.addView(in);
        renderOutput();
        return c;
    }

    private void renderOutput() {
        if (termOutput == null) return;
        termOutput.setText(out.toString().replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", ""));
        termStatus.setText(termStatusText);
        termScroll.post(() -> { if (termScroll != null) termScroll.fullScroll(View.FOCUS_DOWN); });
    }

    private void appendOutput(String s) {
        out.append(s);
        if (out.length() > 250000) out.delete(0, out.length() - 250000);
        if (!sessionOutputs.isEmpty()) sessionOutputs.set(sessionOutputs.size() - 1, out.toString());
        renderOutput();
    }

    private void sendTerminal() {
        if (termInput == null) return;
        String s = termInput.getText().toString();
        if (running) {
            if (session == null || !session.isRunning()) return;
            session.send(s + "\n");
            termInput.setText("");
            appendOutput("> " + s + "\n");
        } else {
            if (s.trim().isEmpty()) return;
            if (!toolchain.isReady()) { toast("Set up the toolchain first"); openSettings(); return; }
            termInput.setText("");
            launch("$ " + s.trim(), "$ " + s + "\n", listener -> toolchain.startShell(s, listener));
        }
        cmdHistory.remove(s);
        cmdHistory.add(s);
        while (cmdHistory.size() > 30) cmdHistory.remove(0);
        prefs.edit().putString("cmdhist", TextUtils.join("\n", cmdHistory)).apply();
    }

    private void showSessions() {
        if (sessions.isEmpty()) { toast("No sessions yet"); return; }
        List<Command> c = new ArrayList<>();
        for (int i = 0; i < sessions.size(); i++) {
            final int n = i;
            c.add(new Command((i + 1) + ". " + sessions.get(i), "", () -> {
                if (termOutput != null) termOutput.setText(sessionOutputs.get(n)
                        .replaceAll("\u001B\\[[0-9;?]*[A-Za-z]", ""));
                if (termStatus != null) termStatus.setText("session " + (n + 1) + " of " + sessions.size());
            }));
        }
        palette("Terminal sessions", c);
    }

    private void showCommandHistory() {
        if (cmdHistory.isEmpty()) { toast("No commands yet"); return; }
        List<Command> c = new ArrayList<>();
        for (int i = cmdHistory.size() - 1; i >= 0; i--) {
            final String s = cmdHistory.get(i);
            c.add(new Command(s, "", () -> { if (termInput != null) termInput.setText(s); }));
        }
        palette("Command history", c);
    }

    // ─────────────── running

    private interface Starter { Toolchain.Session start(Toolchain.RunListener l) throws IOException; }

    private void updateRunButton() {
        boolean show = !settingsOpen && (running || docs.containsKey(active));
        runButton.setVisibility(show ? View.VISIBLE : View.GONE);
        runButton.setImageResource(running ? R.drawable.ic_stop : R.drawable.ic_play);
        runButton.setContentDescription(running ? "Stop" : "Run");
    }

    private void runBlood() {
        if (running) { showTab(TERMINAL); return; }
        Doc d = current();
        if (d == null) { toast("Open a file first"); return; }
        if (!toolchain.isReady()) { openSettings(); toast("Set up the toolchain first"); return; }
        if (d.text.trim().isEmpty()) { toast("The file is empty"); return; }
        String code = d.text.replaceAll("//[^\\n]*", " ").replaceAll("\"(\\\\[\\s\\S]|[^\"\\\\])*\"", "\"\"")
                .toLowerCase(Locale.ROOT);
        if ((code.contains("camera") || code.contains("webcam"))
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (cameraAsked) toast("Camera permission needed");
            cameraAsked = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        final String source = d.text;
        recordHistory(d.name, source);
        launch(d.name, "Running " + d.name + "…\n\n", listener -> toolchain.startProgram(source, listener));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQ_CAMERA) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (docs.containsKey(lastDoc)) { showTab(lastDoc); runBlood(); }
        } else {
            toast("Camera permission denied");
        }
    }

    private void launch(String name, String banner, Starter starter) {
        running = true;
        stopRequested = false;
        session = null;
        out.setLength(0);
        sessions.add(name + " · " + new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date()));
        sessionOutputs.add("");
        if (sessions.size() > 20) { sessions.remove(0); sessionOutputs.remove(0); }
        termStatusText = "▶ running " + name;
        if (!TERMINAL.equals(active) || settingsOpen) showTab(TERMINAL);
        updateRunButton();
        appendOutput(banner);
        new Thread(() -> {
            try {
                Toolchain.Session s = starter.start(new Toolchain.RunListener() {
                    @Override public void onOutput(String chunk) {
                        ui.post(() -> appendOutput(chunk));
                    }
                    @Override public void onExit(int code, String error) {
                        ui.post(() -> finishRun(code, error));
                    }
                });
                ui.post(() -> {
                    if (!running) return;
                    session = s;
                    if (stopRequested) s.stop();
                });
            } catch (Exception e) {
                ui.post(() -> finishRun(-1, "Could not run: " + e.getMessage()));
            }
        }, "blood-launcher").start();
    }

    private void finishRun(int code, String error) {
        if (!running) return;
        running = false;
        session = null;
        termStatusText = code == 0 ? "✓ finished · exit 0" : "✗ finished · exit " + code;
        if (error != null && !error.trim().isEmpty()) appendOutput("\n[" + error.trim() + "]");
        appendOutput(code == 0 ? "" : "\n\n[process exited " + code + "]");
        updateRunButton();
    }

    private void stopProgram() {
        stopRequested = true;
        if (session != null) session.stop();
        termStatusText = "stopping…";
        renderOutput();
    }

    // ─────────────── AI assistant (your own endpoint)

    private void aiMenu() {
        Doc d = current();
        if (d == null) { toast("Open a file first"); return; }
        if (prefs.getString("ai_endpoint", "").isEmpty() || prefs.getString("ai_key", "").isEmpty()) {
            toast("Add your AI endpoint and key in Settings");
            openSettings();
            return;
        }
        final String code = d.text;
        List<Command> c = new ArrayList<>();
        for (String a : new String[]{"Explain this code", "Fix errors", "Optimize this code"}) {
            c.add(new Command(a, "", () -> askAi(a, code)));
        }
        c.add(new Command("Generate code from a prompt", "", () -> ask("What should I generate?", "",
                InputType.TYPE_CLASS_TEXT, s -> askAi("Generate Blood code for: " + s, code))));
        palette("Ask AI", c);
    }

    private void askAi(String request, String code) {
        final String endpoint = prefs.getString("ai_endpoint", "");
        final String key = prefs.getString("ai_key", "");
        final String model = prefs.getString("ai_model", "");
        toast("Asking AI…");
        new Thread(() -> {
            String reply = null, error = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(endpoint).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("Authorization", "Bearer " + key);
                c.setDoOutput(true);
                JSONObject body = new JSONObject();
                if (!model.isEmpty()) body.put("model", model);
                body.put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user")
                        .put("content", request + "\n\n```blood\n" + code + "\n```")));
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int status = c.getResponseCode();
                InputStream in = status / 100 == 2 ? c.getInputStream() : c.getErrorStream();
                String raw = in == null ? "" : new String(readAll(in, MAX_OPEN_BYTES), StandardCharsets.UTF_8);
                if (status / 100 != 2) error = "HTTP " + status + ": " + raw;
                else reply = new JSONObject(raw).getJSONArray("choices").getJSONObject(0)
                        .getJSONObject("message").getString("content");
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
            }
            final String r = reply, err = error;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                        .setTitle(err == null ? "AI reply" : "AI request failed")
                        .setMessage(err == null ? r : err)
                        .setNegativeButton("Close", null);
                if (err == null) {
                    b.setPositiveButton("Insert at cursor", (x, w) -> insert("\n" + r + "\n", 0));
                    b.setNeutralButton("Copy", (x, w) -> {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ai", r));
                    });
                }
                b.show();
            });
        }, "blood-ai").start();
    }

    // ─────────────── settings

    private void openSettings() {
        closeDrawer();
        leaveEditor();
        settingsOpen = true;
        content.removeAllViews();
        termOutput = null;
        termStatus = null;
        termInput = null;
        findBar.setVisibility(View.GONE);
        suggestScroll.setVisibility(View.GONE);
        quickTools.setVisibility(View.GONE);
        tabScroll.setVisibility(View.GONE);
        moreButton.setVisibility(View.GONE);
        navButton.setImageResource(R.drawable.ic_back);
        title.setText("Settings");
        subtitle.setText("Blood Runner");
        updateRunButton();
        renderSettings();
        refreshVersion();
    }

    private void closeSettings() {
        String back = active;
        settingsOpen = false;
        active = "";
        if (!tabs.contains(back)) back = tabs.get(0);
        showTab(back);
    }

    private void renderSettings() {
        int scroll = settingsScroll == null ? 0 : settingsScroll.getScrollY();
        content.removeAllViews();
        ScrollView sv = new ScrollView(this);
        settingsScroll = sv;
        LinearLayout c = column();
        c.setPadding(dp(16), 0, dp(16), dp(32));
        sv.addView(c);

        section(c, "BLOOD TOOLCHAIN");
        setupInfo = label("", 13.5f, text);
        c.addView(setupInfo);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        c.addView(progress, lp(FILL, dp(12)));
        setupButton = button("Download and set up", true, this::startSetup);
        c.addView(setupButton, lp(FILL, dp(44)));
        ScrollView logScroll = new ScrollView(this);
        setupLogView = label(setupLog.toString(), 11f, muted);
        setupLogView.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(setupLogView);
        logScroll.setOnTouchListener((v, e) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        if (setupLog.length() > 0) c.addView(logScroll, lp(FILL, dp(140)));
        updateSetupViews();

        section(c, "EDITOR");
        setting(c, "Font size", (int) fontSp + " sp", () -> choose("Font size",
                new String[]{"11 sp", "12 sp", "13 sp", "14 sp", "16 sp", "18 sp", "20 sp", "24 sp"}, i -> {
                    fontSp = new int[]{11, 12, 13, 14, 16, 18, 20, 24}[i];
                    prefs.edit().putFloat("fontsize", fontSp).apply();
                    editor.setEditorTextSize(fontSp);
                    renderSettings();
                }));
        setting(c, "Word wrap", wordWrap ? "On" : "Off", () -> {
            wordWrap = !wordWrap;
            prefs.edit().putBoolean("wrap", wordWrap).apply();
            editor.setWordWrap(wordWrap);
            renderSettings();
        });
        setting(c, "Auto-save", autoSave ? "On" : "Off", () -> {
            autoSave = !autoSave;
            prefs.edit().putBoolean("autosave", autoSave).apply();
            if (autoSave) saveDirtyQuietly();
            renderSettings();
        });
        setting(c, "Indentation", indentSpaces + " spaces", () -> {
            indentSpaces = indentSpaces == 4 ? 2 : 4;
            prefs.edit().putInt("indent", indentSpaces).apply();
            renderSettings();
        });
        setting(c, "Quick tools row", keyRowOn ? "On" : "Off", () -> {
            keyRowOn = !keyRowOn;
            prefs.edit().putBoolean("keyrow", keyRowOn).apply();
            renderSettings();
        });

        section(c, "CUSTOMIZATION");
        setting(c, "Theme", THEME_NAMES[themeIndex], this::themeDialog);

        section(c, "AI ASSISTANT (optional)");
        c.addView(label("Your own OpenAI-compatible chat endpoint.", 12f, muted));
        String[] keys = {"ai_endpoint", "ai_model", "ai_key"};
        String[] hints = {"https://api.example.com/v1/chat/completions", "Model name", "API key"};
        EditText[] fields = new EditText[3];
        for (int i = 0; i < 3; i++) {
            fields[i] = field(hints[i]);
            fields[i].setText(prefs.getString(keys[i], ""));
            fields[i].setInputType(InputType.TYPE_CLASS_TEXT | (i == 2 ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_URI));
            LinearLayout.LayoutParams p = lp(FILL, dp(44));
            p.topMargin = dp(8);
            c.addView(fields[i], p);
        }
        TextView saveAi = button("Save AI settings", false, () -> {
            SharedPreferences.Editor ed = prefs.edit();
            for (int i = 0; i < 3; i++) ed.putString(keys[i], fields[i].getText().toString().trim());
            ed.apply();
            toast("AI settings saved");
        });
        LinearLayout.LayoutParams p = lp(FILL, dp(42));
        p.topMargin = dp(8);
        c.addView(saveAi, p);

        section(c, "MAINTENANCE");
        setting(c, "Restore default settings", "", () -> new AlertDialog.Builder(this)
                .setTitle("Restore default settings?")
                .setMessage("Editor and theme settings are reset. Your files are kept.")
                .setPositiveButton("Restore", (d, w) -> {
                    prefs.edit().remove("fontsize").remove("wrap").remove("autosave")
                            .remove("indent").remove("keyrow").remove("theme").apply();
                    cmdHistory.clear();
                    loadPrefs();
                    rebuild();
                })
                .setNegativeButton("Cancel", null)
                .show());

        c.addView(label("\nBlood Runner 8.0 · Blood 0.0.27", 12f, muted));
        content.addView(sv, new FrameLayout.LayoutParams(FILL, FILL));
        sv.post(() -> sv.scrollTo(0, scroll));
    }

    private void setting(LinearLayout parent, String name, String value, Runnable run) {
        LinearLayout r = row();
        r.setBackground(ripple(0));
        r.addView(label(name, 14.5f, text), weighted(WRAP));
        r.addView(label(value, 13f, accent));
        r.setOnClickListener(v -> run.run());
        parent.addView(r, lp(FILL, dp(46)));
    }

    private interface Choice { void pick(int index); }

    private void choose(String heading, String[] items, Choice choice) {
        new AlertDialog.Builder(this).setTitle(heading)
                .setItems(items, (d, w) -> choice.pick(w))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void themeDialog() {
        choose("Theme", THEME_NAMES, i -> {
            themeIndex = i;
            prefs.edit().putInt("theme", i).apply();
            rebuild();
        });
    }

    /** Recreate the views in new colours without interrupting a run or setup. */
    private void rebuild() {
        boolean wasSettings = settingsOpen;
        leaveEditor();
        String tab = active;
        settingsOpen = false;
        settingsScroll = null;
        active = "";
        buildUi();
        showTab(tab);
        if (wasSettings) openSettings();
    }

    private void refreshVersion() {
        if (!toolchain.isReady() || settingUp) return;
        new Thread(() -> {
            String v = toolchain.version();
            ui.post(() -> { versionText = v; updateSetupViews(); });
        }).start();
    }

    private void updateSetupViews() {
        if (setupInfo == null) return;
        boolean ready = toolchain.isReady();
        if (settingUp) setupInfo.setText(setupStageText + "  ·  " + setupPercent + "%");
        else if (ready) setupInfo.setText((versionText == null ? "Toolchain" : versionText) + " · ready");
        else setupInfo.setText(setupStageText.isEmpty()
                    ? "Not set up. Needs about 500 MB (use Wi-Fi)." : setupStageText);
        progress.setVisibility(settingUp ? View.VISIBLE : View.GONE);
        progress.setProgress(setupPercent);
        setupButton.setVisibility(ready && !settingUp ? View.GONE : View.VISIBLE);
        setupButton.setEnabled(!settingUp);
        setupButton.setAlpha(settingUp ? 0.6f : 1f);
        setupButton.setText(settingUp ? "Setting up…" : "Download and set up");
    }

    private void startSetup() {
        if (settingUp) return;
        settingUp = true;
        setupPercent = 0;
        setupStageText = "Starting…";
        setupLog.append("── setup started ").append(new Date()).append(" ──\n");
        if (settingsOpen) renderSettings();
        toolchain.setUp(this);
    }

    @Override
    public void onProgress(String stage, int percent) {
        ui.post(() -> {
            setupStageText = stage;
            setupPercent = percent;
            updateSetupViews();
        });
    }

    @Override
    public void onFinished(boolean ok, String message) {
        ui.post(() -> {
            settingUp = false;
            setupStageText = ok ? "" : "Setup stopped: " + String.valueOf(message).split("\n")[0];
            onLog(ok ? "── setup finished ──" : "── setup failed: " + message + " ──");
            ui.post(() -> {
                if (settingsOpen) { renderSettings(); refreshVersion(); }
            });
        });
    }

    @Override
    public void onLog(String s) {
        ui.post(() -> {
            setupLog.append(s).append('\n');
            if (setupLog.length() > 60000) setupLog.delete(0, setupLog.length() - 60000);
            if (setupLogView != null) setupLogView.setText(setupLog);
        });
    }
}
