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

    private int GUTTER_FG      = 0xFF9C8F94;
    private int GUTTER_FG_CUR  = 0xFFF5F1F2;
    private int GUTTER_BG      = 0xFF101014;
    private int CUR_LINE_BG    = 0x1AB51226;

    private int C_KEYWORD = 0xFFE31B3D;
    private int C_TYPE    = 0xFFFF9AA8;
    private int C_STRING  = 0xFFF2A65A;
    private int C_NUMBER  = 0xFFFFC857;
    private int C_COMMENT = 0xFF6E5A63;
    private int C_ANNOT   = 0xFFC792EA;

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
    private final Paint matchPaint = new Paint();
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
    private int bgColor = 0xFF101014;
    private int fgColor = 0xFFF5F1F2;
    private int matchPos = -1;
    private boolean wordWrap = false;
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

    /** Undo/redo history of one document, so it survives tab switches. */
    public static final class History {
        private final List<Snap> undo = new ArrayList<>();
        private final List<Snap> redo = new ArrayList<>();
    }

    public History exportHistory() {
        History h = new History();
        h.undo.addAll(undoStack);
        h.redo.addAll(redoStack);
        return h;
    }

    public void restoreHistory(History h) {
        if (h == null) return;
        undoStack.addAll(h.undo);
        redoStack.addAll(h.redo);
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

            int pad = getTotalPaddingTop();

            // current line highlight
            if (curLine < l.getLineCount()) {
                canvas.drawRect(scrollX + gutterWidth, l.getLineTop(curLine) + pad,
                        scrollX + getWidth(), l.getLineBottom(curLine) + pad, curLineBg);
            }

            // bracket match highlight
            if (matchPos >= 0 && matchPos < l.getText().length()) {
                int line = l.getLineForOffset(matchPos);
                float left = l.getPrimaryHorizontal(matchPos) + getCompoundPaddingLeft();
                float right = left + Math.max(dp(6), getTextSize() * 0.6f);
                matchPaint.setColor(0x55E31B3D);
                canvas.drawRect(left, l.getLineTop(line) + pad, right, l.getLineBottom(line) + pad, matchPaint);
            }

            // gutter background
            canvas.drawRect(scrollX, scrollY, scrollX + gutterWidth, scrollY + getHeight(), gutterBg);

            // visible line numbers
            int first = l.getLineForVertical(Math.max(0, scrollY - pad));
            int last = l.getLineForVertical(scrollY + getHeight());
            for (int i = first; i <= last; i++) {
                String num = String.valueOf(i + 1);
                gutterText.setColor(i == curLine ? GUTTER_FG_CUR : GUTTER_FG);
                float x = scrollX + gutterWidth - dp(10) - gutterText.measureText(num);
                canvas.drawText(num, x, l.getLineBaseline(i) + pad, gutterText);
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
            updateBracketMatch(selStart);
        }
    }

    private static final String OPEN_BRACKETS = "([{";
    private static final String CLOSE_BRACKETS = ")]}";

    private void updateBracketMatch(int pos) {
        int found = -1;
        String t = getText().toString();
        int at = -1;
        if (pos < t.length() && (OPEN_BRACKETS.indexOf(t.charAt(pos)) >= 0 || CLOSE_BRACKETS.indexOf(t.charAt(pos)) >= 0)) at = pos;
        else if (pos > 0 && (OPEN_BRACKETS.indexOf(t.charAt(pos - 1)) >= 0 || CLOSE_BRACKETS.indexOf(t.charAt(pos - 1)) >= 0)) at = pos - 1;
        if (at >= 0) {
            char c = t.charAt(at);
            int depth = 0;
            int oi = OPEN_BRACKETS.indexOf(c);
            int ci = CLOSE_BRACKETS.indexOf(c);
            if (oi >= 0) {
                char close = CLOSE_BRACKETS.charAt(oi);
                for (int i = at; i < t.length(); i++) {
                    char x = t.charAt(i);
                    if (x == c) depth++;
                    else if (x == close) { depth--; if (depth == 0) { found = i; break; } }
                }
            } else if (ci >= 0) {
                char open = OPEN_BRACKETS.charAt(ci);
                for (int i = at; i >= 0; i--) {
                    char x = t.charAt(i);
                    if (x == c) depth++;
                    else if (x == open) { depth--; if (depth == 0) { found = i; break; } }
                }
            }
        }
        if (found != matchPos) {
            matchPos = found;
            invalidate();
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

    /** Recolour the editor for the current theme. */
    public void setPalette(int bg, int fg, int gutterBgColor, int gutterFg, int gutterFgCur,
                           int curLineColor, int keyword, int type, int string, int number, int comment, int annot) {
        this.bgColor = bg;
        this.fgColor = fg;
        this.GUTTER_BG = gutterBgColor;
        this.GUTTER_FG = gutterFg;
        this.GUTTER_FG_CUR = gutterFgCur;
        this.CUR_LINE_BG = curLineColor;
        this.C_KEYWORD = keyword;
        this.C_TYPE = type;
        this.C_STRING = string;
        this.C_NUMBER = number;
        this.C_COMMENT = comment;
        this.C_ANNOT = annot;
        gutterBg.setColor(GUTTER_BG);
        curLineBg.setColor(CUR_LINE_BG);
        setBackgroundColor(bgColor);
        setTextColor(fgColor);
        highlightNow();
        invalidate();
    }

    /** Toggle soft word wrap. */
    public void setWordWrap(boolean wrap) {
        wordWrap = wrap;
        setHorizontallyScrolling(!wrap);
        invalidate();
    }

    public boolean isWordWrap() { return wordWrap; }

    // ───────────────────── editor actions ─────────────────────

    /** Change the code font size (sp) and widen the gutter to match. */
    public void setEditorTextSize(float sp) {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        gutterText.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, Math.max(8f, sp - 2f), getResources().getDisplayMetrics()));
        updateGutterWidth();
    }

    /** Insert text at the cursor, replacing any selection. */
    public void insertAtCursor(String text) {
        int a = Math.max(0, getSelectionStart());
        int b = Math.max(0, getSelectionEnd());
        if (a > b) { int t = a; a = b; b = t; }
        getText().replace(a, b, text);
    }

    /** Move the cursor left or right by n characters (extra keyboard arrows). */
    public void moveCursor(int delta) {
        int pos = Math.max(0, getSelectionStart()) + delta;
        int len = getText().length();
        if (pos < 0) pos = 0;
        if (pos > len) pos = len;
        setSelection(pos);
    }

    /** Find the next occurrence of q from the cursor, wrapping around. Returns false if not found. */
    public boolean findNext(String q) {
        if (q == null || q.isEmpty()) return false;
        String t = getText().toString();
        int from = Math.max(0, getSelectionEnd());
        int i = t.indexOf(q, from);
        if (i < 0) i = t.indexOf(q);
        if (i < 0) return false;
        setSelection(i, i + q.length());
        return true;
    }

    /** Replace every occurrence of q with r. Returns how many were replaced. */
    public int replaceAll(String q, String r) {
        if (q == null || q.isEmpty()) return 0;
        String t = getText().toString();
        if (!t.contains(q)) return 0;
        int n = 0, from = 0;
        while (true) {
            int i = t.indexOf(q, from);
            if (i < 0) break;
            n++;
            from = i + q.length();
        }
        setText(t.replace(q, r == null ? "" : r));
        return n;
    }

    /** The word being typed just before the cursor (letters, digits, _). */
    public String wordBeforeCursor() {
        String t = getText().toString();
        int end = Math.max(0, Math.min(getSelectionStart(), t.length()));
        int start = end;
        while (start > 0) {
            char c = t.charAt(start - 1);
            if (Character.isLetterOrDigit(c) || c == '_') start--;
            else break;
        }
        return t.substring(start, end);
    }

    /** Replace the word being typed with the completed word. */
    public void completeWord(String prefix, String word) {
        int end = Math.max(0, getSelectionStart());
        int start = end - prefix.length();
        if (start < 0) return;
        getText().replace(start, end, word);
        setSelection(start + word.length());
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
