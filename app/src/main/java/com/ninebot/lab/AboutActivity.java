package com.ninebot.lab;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 关于：App 图标、版本号、渲染后的 README。 */
public final class AboutActivity extends Activity {

    private static final String ASSET_README = "readme.md";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
        // 进过关于页就算看过更新提示，清掉首页与更多页的红点
        UpdateChecker.clearBadge(this);
        setContentView(createContentView());
    }

    @Override protected void onResume() {
        super.onResume();
        UpdateInstaller.resumePending(this);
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
        body.setPadding(0, dp(2), 0, dp(24));

        // 赞赏码放在关于页最顶部
        LinearLayout supportCard = AppUi.card(this);
        supportCard.setGravity(Gravity.CENTER_HORIZONTAL);
        supportCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView supportTitle = AppUi.text(this, "赞赏码", 12, AppUi.DIM);
        supportTitle.setTypeface(AppUi.MEDIUM);
        supportTitle.setGravity(Gravity.CENTER);
        supportCard.addView(supportTitle);
        ImageView supportImage = new ImageView(this);
        supportImage.setImageResource(com.ninebot.lab.R.drawable.ic_about_zan);
        supportImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        supportImage.setAdjustViewBounds(true);
        LinearLayout.LayoutParams supportLp = new LinearLayout.LayoutParams(dp(220), -2);
        supportLp.topMargin = dp(8);
        supportCard.addView(supportImage, supportLp);
        TextView supportNote = AppUi.text(this, "如果觉得好用，欢迎扫码支持一下作者", 11.5f, AppUi.MUTED);
        supportNote.setGravity(Gravity.CENTER);
        supportNote.setPadding(0, dp(8), 0, 0);
        supportCard.addView(supportNote);
        body.addView(supportCard);
        body.addView(AppUi.space(this, 14));

        LinearLayout hero = AppUi.card(this);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(84), dp(84));
        iconParams.topMargin = dp(6);
        hero.addView(icon, iconParams);

        TextView appName = AppUi.text(this, "九号仪控", 21, AppUi.TEXT);
        appName.setTypeface(AppUi.MEDIUM);
        appName.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams appNameParams = new LinearLayout.LayoutParams(-2, -2);
        appNameParams.topMargin = dp(14);
        hero.addView(appName, appNameParams);

        TextView version = AppUi.mono(this,
                "v" + BuildConfig.VERSION_NAME + "  (" + BuildConfig.VERSION_CODE + ")",
                11, AppUi.DIM);
        version.setGravity(Gravity.CENTER);
        version.setPadding(0, dp(7), 0, 0);
        hero.addView(version);

        TextView changelog = AppUi.text(this, "更新日志", 11.5f, AppUi.ACCENT);
        changelog.setGravity(Gravity.CENTER);
        changelog.setPaintFlags(changelog.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        changelog.setPadding(dp(4), dp(8), dp(4), dp(2));
        changelog.setClickable(true);
        changelog.setOnClickListener(view -> startActivity(new Intent(this, ChangelogActivity.class)));
        hero.addView(changelog);

        TextView tagline = AppUi.label(this, "NINEBOT LAB · BLE IAP CONSOLE");
        tagline.setGravity(Gravity.CENTER);
        tagline.setPadding(0, dp(9), 0, 0);
        hero.addView(tagline);

        body.addView(hero);
        body.addView(AppUi.space(this, 14));

        LinearLayout readmeCard = AppUi.card(this);
        readmeCard.setPadding(dp(16), dp(14), dp(16), dp(16));
        MarkdownView markdown = new MarkdownView(this);
        markdown.setMarkdown(readme());
        readmeCard.addView(markdown, new LinearLayout.LayoutParams(-1, -2));
        body.addView(readmeCard);

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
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
        TextView title = AppUi.text(this, "关于", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "ABOUT · README");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView check = AppUi.chip(this, "检测更新", AppUi.ACCENT, 0x1FC9F451);
        check.setPadding(dp(12), dp(8), dp(12), dp(8));
        check.setOnClickListener(view -> UpdateUi.manualCheck(this));
        header.addView(check);
        return header;
    }

    private String readme() {
        StringBuilder builder = new StringBuilder();
        try (InputStream stream = getAssets().open(ASSET_README);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
        } catch (Exception error) {
            builder.setLength(0);
            builder.append("# README 缺失\n\n内置文档读取失败：")
                    .append(error.getClass().getSimpleName());
        }
        return builder.toString();
    }
}
