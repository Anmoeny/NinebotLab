package com.ninebot.lab;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 极简 Markdown 渲染：标题、列表、引用、代码块、分隔线、表格行，
 * 以及行内的 **粗体**、`等宽`、[链接](url)、*斜体*。
 * 只负责本 App 内置 README 的展示，不追求完整语法覆盖。
 */
final class MarkdownView extends LinearLayout {

    private final Context context;

    MarkdownView(Context context) {
        super(context);
        this.context = context;
        setOrientation(VERTICAL);
    }

    void setMarkdown(String markdown) {
        removeAllViews();
        if (markdown == null) return;
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        boolean inFence = false;
        StringBuilder fence = new StringBuilder();
        for (String raw : lines) {
            String line = raw;
            String trimmed = line.trim();

            if (trimmed.startsWith("```")) {
                if (inFence) {
                    addCodeBlock(fence.toString());
                    fence.setLength(0);
                    inFence = false;
                } else {
                    inFence = true;
                }
                continue;
            }
            if (inFence) {
                fence.append(line).append('\n');
                continue;
            }

            if (trimmed.isEmpty()) {
                addSpace(6);
                continue;
            }
            if (trimmed.equals("---") || trimmed.equals("***")) {
                addDividerLine();
                continue;
            }

            int level = headingLevel(trimmed);
            if (level > 0) {
                addHeading(trimmed.substring(level).trim(), level);
                continue;
            }
            if (trimmed.startsWith(">")) {
                addQuote(trimmed.substring(1).trim());
                continue;
            }
            if (trimmed.startsWith("|")) {
                addTableLine(trimmed);
                continue;
            }
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
                addBullet(trimmed.substring(2).trim(), 1);
                continue;
            }
            int indent = 0;
            String probe = line;
            while (probe.startsWith("  ")) {
                indent++;
                probe = probe.substring(2);
            }
            if (probe.trim().matches("^\\d+\\.\\s+.*")) {
                String text = probe.trim().replaceFirst("^(\\d+)\\.\\s+", "");
                addOrdered(text, indent);
                continue;
            }
            if (probe.trim().startsWith("- ")) {
                addBullet(probe.trim().substring(2).trim(), indent + 1);
                continue;
            }
            addParagraph(probe.trim());
        }
        if (inFence) addCodeBlock(fence.toString());
    }

    private int headingLevel(String text) {
        int level = 0;
        while (level < text.length() && text.charAt(level) == '#' && level < 6) level++;
        if (level == 0) return 0;
        if (text.length() > level && text.charAt(level) == ' ') return level;
        return 0;
    }

    private void addHeading(String text, int level) {
        float size = level == 1 ? 17f : level == 2 ? 14.5f : 12.5f;
        TextView view = AppUi.text(context, inline(text), size, level <= 2 ? AppUi.TEXT : AppUi.TEXT);
        view.setTypeface(AppUi.MEDIUM);
        view.setLineSpacing(AppUi.dp(context, 4), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = AppUi.dp(context, level == 1 ? 10 : 8);
        params.bottomMargin = AppUi.dp(context, 2);
        addView(view, params);
    }

    private void addParagraph(String text) {
        TextView view = AppUi.text(context, inline(text), 12, AppUi.MUTED);
        view.setLineSpacing(AppUi.dp(context, 5), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = AppUi.dp(context, 3);
        addView(view, params);
    }

    private void addBullet(String text, int indent) {
        LinearLayout row = AppUi.row(context);
        row.setGravity(Gravity.TOP);
        TextView dot = AppUi.mono(context, "·", 12, AppUi.ACCENT);
        row.addView(dot, new LinearLayout.LayoutParams(AppUi.dp(context, 12), -2));
        TextView body = AppUi.text(context, inline(text), 12, AppUi.MUTED);
        body.setLineSpacing(AppUi.dp(context, 4), 1f);
        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.leftMargin = AppUi.dp(context, Math.max(0, indent - 1) * 10);
        params.bottomMargin = AppUi.dp(context, 3);
        addView(row, params);
    }

    private void addOrdered(String text, int indent) {
        TextView view = AppUi.text(context, inline(text), 12, AppUi.MUTED);
        view.setLineSpacing(AppUi.dp(context, 4), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.leftMargin = AppUi.dp(context, 14 + indent * 10);
        params.bottomMargin = AppUi.dp(context, 3);
        addView(view, params);
    }

    private void addQuote(String text) {
        LinearLayout row = AppUi.row(context);
        View bar = new View(context);
        bar.setBackgroundColor(0xFF3A4527);
        row.addView(bar, new LinearLayout.LayoutParams(AppUi.dp(context, 2), -1));
        TextView body = AppUi.text(context, inline(text), 11.5f, AppUi.DIM);
        body.setPadding(AppUi.dp(context, 10), 0, 0, 0);
        body.setLineSpacing(AppUi.dp(context, 4), 1f);
        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = AppUi.dp(context, 4);
        addView(row, params);
    }

    private void addTableLine(String text) {
        if (text.matches("^\\|[\\s:\\-|]+\\|?$")) {
            addDividerLine();
            return;
        }
        String cleaned = text.replace("|", "  ").trim();
        TextView view = AppUi.mono(context, cleaned, 10, AppUi.DIM);
        view.setLineSpacing(AppUi.dp(context, 3), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = AppUi.dp(context, 2);
        addView(view, params);
    }

    private void addCodeBlock(String code) {
        TextView view = AppUi.mono(context, code.trim(), 10, AppUi.TEXT);
        view.setLineSpacing(AppUi.dp(context, 4), 1f);
        view.setPadding(AppUi.dp(context, 12), AppUi.dp(context, 10),
                AppUi.dp(context, 12), AppUi.dp(context, 10));
        view.setBackground(AppUi.shape(context, 0xFF0D1014, AppUi.BORDER, 10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = AppUi.dp(context, 4);
        params.bottomMargin = AppUi.dp(context, 6);
        addView(view, params);
    }

    private void addDividerLine() {
        View line = new View(context);
        line.setBackgroundColor(AppUi.BORDER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.max(1, AppUi.dp(context, 1)));
        params.topMargin = AppUi.dp(context, 6);
        params.bottomMargin = AppUi.dp(context, 6);
        addView(line, params);
    }

    private void addSpace(int dp) {
        View view = new View(context);
        addView(view, new LinearLayout.LayoutParams(1, AppUi.dp(context, dp)));
    }

    // ------------------------------------------------------------- inline

    private CharSequence inline(String text) {
        SpannableStringBuilder builder = new SpannableStringBuilder();
        int index = 0;
        while (index < text.length()) {
            char current = text.charAt(index);
            if (current == '`') {
                int end = text.indexOf('`', index + 1);
                if (end > index) {
                    int start = builder.length();
                    builder.append(text, index + 1, end);
                    builder.setSpan(new TypefaceSpan("monospace"), start, builder.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    builder.setSpan(new ForegroundColorSpan(AppUi.ACCENT), start, builder.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    index = end + 1;
                    continue;
                }
            }
            if (current == '*' && index + 1 < text.length() && text.charAt(index + 1) == '*') {
                int end = text.indexOf("**", index + 2);
                if (end > index) {
                    int start = builder.length();
                    builder.append(text, index + 2, end);
                    builder.setSpan(new StyleSpan(Typeface.BOLD), start, builder.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    builder.setSpan(new ForegroundColorSpan(AppUi.TEXT), start, builder.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    index = end + 2;
                    continue;
                }
            }
            if (current == '[') {
                int close = text.indexOf(']', index + 1);
                if (close > index && close + 1 < text.length() && text.charAt(close + 1) == '(') {
                    int end = text.indexOf(')', close + 2);
                    if (end > close) {
                        int start = builder.length();
                        builder.append(text, index + 1, close);
                        builder.setSpan(new ForegroundColorSpan(AppUi.INFO), start, builder.length(),
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        index = end + 1;
                        continue;
                    }
                }
            }
            builder.append(current);
            index++;
        }
        return builder;
    }
}
