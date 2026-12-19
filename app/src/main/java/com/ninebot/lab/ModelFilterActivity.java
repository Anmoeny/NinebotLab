package com.ninebot.lab;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** 过滤车型列表：读取内置车型表，支持加入 / 移除，本地改动写入 data 目录。 */
public final class ModelFilterActivity extends Activity {

    private LinearLayout rowsHost;
    private ScrollView rowsScroll;
    private TextView countView;
    private TextView statusView;
    private EditText codeInput;
    private EditText nameInput;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        VehicleModelCatalog.load(this);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
        renderRows();
        status("本地表 " + (VehicleModelCatalog.hasLocalOverride() ? "已启用" : "无改动"));
    }

    private int dp(float value) {
        return AppUi.dp(this, value);
    }

    private View createContentView() {
        LinearLayout root = AppUi.column(this);
        root.setBackground(AppUi.backdrop(this));
        root.setPadding(dp(20), dp(14), dp(20), dp(14));
        root.addView(createHeader());

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout body = AppUi.column(this);
        body.setPadding(0, dp(2), 0, dp(20));

        LinearLayout head = AppUi.row(this);
        head.setPadding(0, 0, 0, dp(4));
        head.addView(AppUi.label(this, "过滤车型列表"), new LinearLayout.LayoutParams(0, -2, 1f));
        countView = AppUi.mono(this, "", 10, AppUi.DIM);
        head.addView(countView);
        body.addView(head);

        TextView note = AppUi.mono(this,
                "内置表 + 本地表合并生效 · 本地写入 data/" + VehicleModelCatalog.STORE_NAME,
                10, AppUi.DIM);
        note.setPadding(0, 0, 0, dp(10));
        body.addView(note);

        LinearLayout listCard = AppUi.card(this);
        listCard.setPadding(dp(4), dp(4), dp(4), dp(4));
        rowsHost = AppUi.column(this);
        rowsScroll = new LabScrollView(this);
        rowsScroll.addView(rowsHost, new LinearLayout.LayoutParams(-1, -2));
        listCard.addView(rowsScroll, new LinearLayout.LayoutParams(-1, dp(569)));
        body.addView(listCard);

        body.addView(AppUi.space(this, 14));
        body.addView(createAddCard());
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        statusView = AppUi.mono(this, "", 10, AppUi.MUTED);
        statusView.setPadding(0, dp(8), 0, 0);
        statusView.setMaxLines(2);
        root.addView(statusView);
        return root;
    }

    private View createHeader() {
        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(14));

        UiIconView back = new UiIconView(this, "back", AppUi.TEXT);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout titles = AppUi.column(this);
        titles.setPadding(dp(12), 0, 0, 0);
        TextView title = AppUi.text(this, "过滤车型列表", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "MODEL FILTER");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        return header;
    }

    private View createAddCard() {
        LinearLayout card = AppUi.card(this);

        LinearLayout head = AppUi.row(this);
        head.addView(AppUi.label(this, "加入车型"), new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(AppUi.mono(this, "ADD", 10, AppUi.DIM));
        card.addView(head);

        codeInput = new EditText(this);
        codeInput.setHint("代号 2TDA");
        codeInput.setSingleLine(true);
        codeInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        codeInput.setTypeface(AppUi.MONO);
        AppUi.input(codeInput);
        codeInput.setFilters(new InputFilter[]{
                new InputFilter.AllCaps(),
                new InputFilter.LengthFilter(4),
                (source, start, end, dest, dstart, dend) -> {
                    for (int index = start; index < end; index++) {
                        if (!Character.isLetterOrDigit(source.charAt(index))) return "";
                    }
                    return null;
                }
        });
        LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(-1, dp(50));
        codeParams.topMargin = dp(10);
        card.addView(codeInput, codeParams);

        nameInput = new EditText(this);
        nameInput.setHint("车型名，例如 FzMix 2026");
        nameInput.setSingleLine(true);
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        AppUi.input(nameInput);
        nameInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, dp(50));
        nameParams.topMargin = dp(8);
        card.addView(nameInput, nameParams);

        LabActionButton addButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_mark, true);
        addButton.setText("加入车型\n写入本地表，立即参与识别");
        addButton.setOnClickListener(view -> submitAdd());
        addButton.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(-1, -2);
        addParams.topMargin = dp(14);
        card.addView(addButton, addParams);

        card.addView(AppUi.space(this, 12));
        card.addView(AppUi.divider(this));
        card.addView(AppUi.space(this, 12));

        LabActionButton clear = new LabActionButton(this, LabActionButton.MODE_LIST, R.drawable.ic_glyph_unlink, false);
        clear.setText("清除本地改动");
        clear.setOnClickListener(view -> confirmClear());
        clear.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        card.addView(clear, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private void submitAdd() {
        String code = codeInput.getText().toString().trim().toUpperCase();
        String name = nameInput.getText().toString().trim();
        if (!code.matches("[A-Z0-9]{4}")) {
            status("代号必须是 4 位字母或数字。");
            return;
        }
        if (name.isEmpty()) {
            status("请填写车型名。");
            return;
        }
        boolean added = VehicleModelCatalog.addEntry(this, code, name);
        if (!added) {
            status("该代号与名称已存在，无需重复添加。");
            return;
        }
        codeInput.setText("");
        nameInput.setText("");
        renderRows();
        status("已加入 " + code + " " + name + " · 已写入本地表");
    }

    private void confirmClear() {
        if (!VehicleModelCatalog.hasLocalOverride()) {
            status("本地表没有改动。");
            return;
        }
        new AppDialog.Builder(this)
                .setTitle("清除本地改动")
                .setMessage("将删除全部新增车型与移除记录，恢复为内置车型表。")
                .setPositiveButton("清除", (dialog, which) -> {
                    VehicleModelCatalog.clearLocal(this);
                    renderRows();
                    status("已恢复内置车型表。");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void renderRows() {
        if (rowsHost == null) return;
        rowsHost.removeAllViews();
        List<VehicleModelCatalog.ModelRow> rows = VehicleModelCatalog.rows();
        for (int index = 0; index < rows.size(); index++) {
            VehicleModelCatalog.ModelRow row = rows.get(index);
            rowsHost.addView(modelRow(row));
            if (index < rows.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(AppUi.BORDER);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
                params.setMargins(dp(12), 0, dp(12), 0);
                rowsHost.addView(divider, params);
            }
        }
        if (countView != null) {
            countView.setText("内置 " + VehicleModelCatalog.builtinCount()
                    + " · 生效 " + rows.size()
                    + (VehicleModelCatalog.hasLocalOverride() ? " · 本地改动" : ""));
        }
    }

    private View modelRow(VehicleModelCatalog.ModelRow row) {
        LinearLayout line = AppUi.row(this);
        line.setPadding(dp(12), dp(10), dp(8), dp(10));
        line.setMinimumHeight(dp(56));

        LinearLayout left = AppUi.column(this);
        LinearLayout titleLine = AppUi.row(this);
        TextView code = AppUi.mono(this, row.code, 11.5f, AppUi.ACCENT);
        titleLine.addView(code);
        TextView name = AppUi.text(this, row.name, 13.5f, AppUi.TEXT);
        name.setTypeface(AppUi.MEDIUM);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-2, -2);
        nameParams.setMargins(dp(9), 0, 0, 0);
        titleLine.addView(name, nameParams);
        left.addView(titleLine);

        TextView meta = AppUi.mono(this, row.local ? "本地" : "内置", 9.5f,
                row.local ? AppUi.ACCENT : AppUi.DIM);
        meta.setPadding(0, dp(4), 0, 0);
        left.addView(meta);

        line.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView remove = AppUi.text(this, "移除", 11.5f, AppUi.ERROR);
        remove.setTypeface(AppUi.MEDIUM);
        remove.setGravity(Gravity.CENTER);
        remove.setPadding(dp(12), dp(7), dp(12), dp(7));
        remove.setBackground(AppUi.shape(this, 0x18FF8A8A, 0, 10));
        remove.setClickable(true);
        remove.setFocusable(true);
        AppMotion.pressFeedback(remove);
        remove.setOnClickListener(view -> {
            VehicleModelCatalog.removeEntry(this, row.code, row.name);
            renderRows();
            status("已移除 " + row.code + " " + row.name);
        });
        line.addView(remove);
        return line;
    }

    private void status(String message) {
        if (statusView == null) return;
        statusView.setText(TextUtils.isEmpty(message) ? "" : message);
    }
}
