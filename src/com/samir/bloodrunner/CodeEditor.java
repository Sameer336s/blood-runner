package com.samir.bloodrunner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.Spannable;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.inputmethod.BaseInputConnection;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minimal VS Code "Dark+" style code editor:
 *  - line-number gutter with a highlighted current line
 *  - syntax highlighting for the Blood language (debounced)
 */
public class CodeEditor extends android.widget.EditText {

    public interface SelectionListener { void onSelection(int line, int col); }

    private static final int GUTTER_FG      = 0xFF858585;
    private static final int GUTTER_FG_CUR  = 0xFFC6C6C6;
    private static final int GUTTER_BG      = 0xFF1E1E1E;
    private static final int CUR_LINE_BG    = 0x14FFFFFF;

    private static final int C_KEYWORD = 0xFFC586C0;
    private static final int C_TYPE    = 0xFF4EC9B0;
    private static final int C_STRING  = 0xFFCE9178;
    private static final int C_NUMBER  = 0xFFB5CEA8;
    private static final int C_COMMENT = 0xFF6A9955;
    private static final int C_ANNOT   = 0xFFDCDCAA;

    private static final Pattern P_COMMENT = Pattern.compile("//[^\\n]*");
    private static final Pattern P_STRING  = Pattern.compile("\"([^\"\\\\\\n]|\\\\.)*\"?");
    private static final Pattern P_NUMBER  = Pattern.compile("(?<![\\w.])[0-9][0-9_]*(?![\\w])");
    private static final Pattern P_ANNOT   = Pattern.compile("@[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern P_KEYWORD = Pattern.compile(
            "\\b(namespace|pub|priv|struct|enum|fn|let|mut|const|if|else|match|loop|while|for|in|"
          + "fail|fails|test|assert|derive|return|use|as|impl|type|service|extern|provide|needs|true|false)\\b");
    private static final Pattern P_TYPE    = Pattern.compile("(?<![\\w@])[A-Z][A-Za-z0-9_]*");

    private final Paint gutterBg = new Paint();
    private final Paint curLineBg = new Paint();
    private final Paint gutterText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float gutterWidth;
    private int curLine = 0;
    private SelectionListener selectionListener;
    private final Handler handler = new Handler();
    private boolean highlightPending;
    private final Runnable highlightRunnable = this::highlightNow;

    // Undo / redo snapshots (text + selection), coalescing rapid typing bursts.
    private static final int MAX_UNDO = 100;
    private static final long COALESCE_MS = 700L;
    private static final class Snap {
        final String text;
        final int start, end;
        Snap(String text, int start, int end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }
    private final List<Snap> undoStack = new ArrayList<>();
    private final List<Snap> redoStack = new ArrayList<>();
    private String lastText = "";
    private int beforeSelStart = 0, beforeSelEnd = 0;
    private long lastPushTime = 0;
    private boolean suppressHistory = false;

    public CodeEditor(Context context) {
        super(context);
        init();
    }

    public CodeEditor(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public CodeEditor(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init();
    }

    private void init() {
        gutterBg.setColor(GUTTER_BG);
        curLineBg.setColor(CUR_LINE_BG);
        gutterText.setTypeface(Typeface.MONOSPACE);
        gutterText.setTextSize(sp(11));
        setHorizontallyScrolling(true);
        updateGutterWidth();
        addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {
                beforeSelStart = getSelectionStart();
                beforeSelEnd = getSelectionEnd();
                scheduleHighlight();
            }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                recordEdit(s.toString());
            }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    private void recordEdit(String now) {
        if (suppressHistory) {
            lastText = now;
            return;
        }
        long t = SystemClock.uptimeMillis();
        if (undoStack.isEmpty() || t - lastPushTime > COALESCE_MS
                || Math.abs(now.length() - lastText.length()) > 1) {
            undoStack.add(new Snap(lastText, beforeSelStart, beforeSelEnd));
            if (undoStack.size() > MAX_UNDO) undoStack.remove(0);
            lastPushTime = t;
        }
        redoStack.clear();
        lastText = now;
    }

    /** Programmatic document load: replaces text and starts a fresh undo history. */
    public void setDocumentText(String text) {
        suppressHistory = true;
        setText(text);
        suppressHistory = false;
        lastText = text == null ? "" : text;
        undoStack.clear();
        redoStack.clear();
        lastPushTime = 0;
        setSelection(lastText.length());
        highlightNow();
    }

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        redoStack.add(new Snap(getText().toString(), getSelectionStart(), getSelectionEnd()));
        Snap prev = undoStack.remove(undoStack.size() - 1);
        applySnap(prev);
        return true;
    }

    public boolean redo() {
        if (redoStack.isEmpty()) return false;
        undoStack.add(new Snap(getText().toString(), getSelectionStart(), getSelectionEnd()));
        Snap next = redoStack.remove(redoStack.size() - 1);
        applySnap(next);
        return true;
    }

    private void applySnap(Snap snap) {
        suppressHistory = true;
        setText(snap.text);
        suppressHistory = false;
        lastText = snap.text;
        lastPushTime = 0;
        int len = snap.text.length();
        int s = Math.max(0, Math.min(snap.start, len));
        int e = Math.max(0, Math.min(snap.end, len));
        setSelection(s, e);
        highlightNow();
    }

    public void setSelectionListener(SelectionListener l) { this.selectionListener = l; }

    private void updateGutterWidth() {
        Rect r = new Rect();
        gutterText.getTextBounds("00000", 0, 5, r);
        gutterWidth = r.width() + dp(20);
        setPadding((int) gutterWidth, dp(10), dp(24), dp(60));
    }

    @Override
    protected void onTextChanged(CharSequence text, int start, int lengthBefore, int lengthAfter) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter);
        // widen the gutter if line numbers grow past 5 digits
        int lines = Math.max(1, getLineCount());
        if (lines > 99999 && gutterText.measureText(String.valueOf(lines)) + dp(20) > gutterWidth) {
            updateGutterWidth();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Layout l = getLayout();
        if (l != null) {
            int scrollX = getScrollX();
            int scrollY = getScrollY();

            // current line highlight
            if (curLine < l.getLineCount()) {
                float top = l.getLineTop(curLine) - scrollY;
                float bottom = l.getLineBottom(curLine) - scrollY;
                canvas.drawRect(scrollX + gutterWidth, top,
                        scrollX + getWidth(), bottom, curLineBg);
            }

            // gutter background
            canvas.drawRect(scrollX, 0, scrollX + gutterWidth, getHeight(), gutterBg);

            // visible line numbers
            int first = l.getLineForVertical(scrollY);
            int last = l.getLineForVertical(scrollY + getHeight() - 1);
            if (last >= l.getLineCount()) last = l.getLineCount() - 1;
            for (int i = first; i <= last; i++) {
                String num = String.valueOf(i + 1);
                gutterText.setColor(i == curLine ? GUTTER_FG_CUR : GUTTER_FG);
                float x = scrollX + gutterWidth - dp(10) - gutterText.measureText(num);
                float y = l.getLineBaseline(i);
                canvas.drawText(num, x, y, gutterText);
            }
        }
        super.onDraw(canvas);
    }

    @Override
    protected void onSelectionChanged(int selStart, int selEnd) {
        super.onSelectionChanged(selStart, selEnd);
        Layout l = getLayout();
        if (l != null && selStart == selEnd) {
            int line = l.getLineForOffset(selStart);
            if (line != curLine) {
                curLine = line;
                invalidate();
            }
            if (selectionListener != null) {
                int col = selStart - l.getLineStart(line);
                selectionListener.onSelection(line + 1, col + 1);
            }
        }
    }

    // ───────────────────── syntax highlighting ─────────────────────

    private void scheduleHighlight() {
        if (highlightPending) return;
        highlightPending = true;
        handler.postDelayed(highlightRunnable, 300);
    }

    /** Call once right after setting document text for instant coloring. */
    public void highlightNow() {
        handler.removeCallbacks(highlightRunnable);
        highlightPending = false;
        Editable e = getText();
        if (e == null || e.length() == 0 || e.length() > 400000) return;

        for (ForegroundColorSpan s : e.getSpans(0, e.length(), ForegroundColorSpan.class)) {
            e.removeSpan(s);
        }

        List<int[]> masked = new ArrayList<>();
        apply(e, P_COMMENT, C_COMMENT, masked, true);
        apply(e, P_STRING, C_STRING, masked, true);
        apply(e, P_KEYWORD, C_KEYWORD, masked, false);
        apply(e, P_TYPE, C_TYPE, masked, false);
        apply(e, P_ANNOT, C_ANNOT, masked, false);
        apply(e, P_NUMBER, C_NUMBER, masked, false);
    }

    private void apply(Editable e, Pattern p, int color, List<int[]> masked, boolean addMask) {
        Matcher m = p.matcher(e);
        while (m.find()) {
            int s = m.start(), en = m.end();
            if (isMasked(masked, s, en)) continue;
            e.setSpan(new ForegroundColorSpan(color), s, en, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (addMask) masked.add(new int[]{s, en});
        }
    }

    private static boolean isMasked(List<int[]> masked, int start, int end) {
        for (int[] r : masked) {
            if (start < r[1] && end > r[0]) return true;
        }
        return false;
    }

    // ───────────────────── helpers ─────────────────────

    private int dp(float v) {
        return (int) (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()) + 0.5f);
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                getResources().getDisplayMetrics());
    }
}
