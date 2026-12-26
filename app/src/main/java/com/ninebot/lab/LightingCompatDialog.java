package com.ninebot.lab;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 氛围灯工坊首次进入的兼容性风险确认。
 *
 * <p>必须由用户手动输入「我已确认上述风险」才能继续；输入框禁用长按、选择、复制粘贴，
 * 防止直接粘贴确认文字绕过确认。
 */
final class LightingCompatDialog extends Dialog {
    static final String CONFIRM_PHRASE = "我已确认上述风险";

    interface OnConfirmed {
        void onConfirmed();
    }

    private LightingCompatDialog(Context context, OnConfirmed callback) {
        super(context);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = AppUi.column(context);
        root.setPadding(dp(24), dp(12), dp(24), dp(24));
        root.setBackground(AppUi.shape(context, AppUi.SURFACE, AppUi.BORDER, 20));

        View grip = new View(context);
        grip.setBackground(AppUi.shape(context, 0xFF333B47, 0, 2));
        LinearLayout.LayoutParams gripLp = new LinearLayout.LayoutParams(dp(34), dp(4));
        gripLp.gravity = Gravity.CENTER_HORIZONTAL;
        gripLp.bottomMargin = dp(20);
        root.addView(grip, gripLp);

        TextView title = AppUi.text(context, "兼容性提示", 22, AppUi.TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));
        root.addView(AppUi.space(context, 12));

        String message =
                "氛围灯工坊会生成一份修改过灯光配置的 DIS 控制器固件并刷写到车辆。\n\n"
                + "· 不同车型、不同固件版本对灯效配置的兼容性不一致，刷入后可能出现灯光异常、仪表/控制器不工作甚至无法启动；\n"
                + "· 写入前请确认固件与你的车型、硬件版本匹配，并自行备份原固件；\n"
                + "· 因使用氛围灯工坊导致的设备异常、数据丢失或其它损失，由使用者自行承担。\n\n"
                + "如果你不确定自己的车型是否兼容，请不要使用本功能。";
        TextView messageView = AppUi.text(context, message, 14, AppUi.MUTED);
        messageView.setLineSpacing(dp(5), 1);
        root.addView(messageView, new LinearLayout.LayoutParams(-1, -2));

        root.addView(AppUi.space(context, 18));
        TextView prompt = AppUi.text(context, "请手动输入「" + CONFIRM_PHRASE + "」以继续（不支持复制粘贴）：", 13, AppUi.TEXT);
        root.addView(prompt, new LinearLayout.LayoutParams(-1, -2));
        root.addView(AppUi.space(context, 8));

        EditText input = new EditText(context) {
            @Override
            public boolean onTextContextMenuItem(int id) {
                // 禁用复制 / 剪切 / 粘贴 / 全选等所有编辑菜单动作
                return false;
            }
        };
        AppUi.input(input);
        input.setSelectAllOnFocus(false);
        input.setTextIsSelectable(false);
        input.setLongClickable(false);
        input.setFocusableInTouchMode(true);
        input.setSingleLine(true);
        input.setHint("在此输入确认文字");
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setTypeface(AppUi.MONO);
        input.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) { return false; }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) { return false; }
            @Override public void onDestroyActionMode(ActionMode mode) { }
        });
        input.setCustomInsertionActionModeCallback(new ActionMode.Callback() {
            @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) { return false; }
            @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) { return false; }
            @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) { return false; }
            @Override public void onDestroyActionMode(ActionMode mode) { }
        });
        root.addView(input, new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(AppUi.space(context, 18));
        TextView confirm = AppUi.button(context, "确认并进入", true);
        confirm.setEnabled(false);
        root.addView(confirm, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(-1, -2);
        cancelLp.topMargin = dp(8);
        TextView cancel = AppUi.button(context, "取消", false);
        root.addView(cancel, cancelLp);

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                confirm.setEnabled(CONFIRM_PHRASE.contentEquals(s == null ? "" : s.toString().trim()));
            }
        });
        confirm.setOnClickListener(view -> {
            if (!CONFIRM_PHRASE.contentEquals(String.valueOf(input.getText()).trim())) return;
            dismiss();
            if (callback != null) callback.onConfirmed();
        });
        cancel.setOnClickListener(view -> dismiss());
        setCancelable(true);
        setCanceledOnTouchOutside(false);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -2));
        setContentView(scroll);
    }

    static void show(Context context, OnConfirmed callback) {
        if (context == null || !(context instanceof android.app.Activity)
                || ((android.app.Activity) context).isFinishing()) return;
        new LightingCompatDialog(context, callback).show();
    }

    @Override public void show() {
        Window window = getWindow();
        if (window != null) window.setWindowAnimations(R.style.AppSheetAnimation);
        super.show();
        window = getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setLayout(Math.min(getContext().getResources().getDisplayMetrics().widthPixels - dp(20), dp(520)), -2);
        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = .6f;
        params.y = dp(10);
        window.setAttributes(params);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        // 高度上限，避免小屏时按钮被键盘完全挡住
        Window w = getWindow();
        if (w != null) {
            int maxH = (int) (getContext().getResources().getDisplayMetrics().heightPixels * 0.86f);
            w.setLayout(w.getAttributes().width, Math.min(maxH, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private int dp(float value) { return AppUi.dp(getContext(), value); }
}
