package com.xiaodou.invitewatch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int C_BG = Color.parseColor("#F6F2E7");
    private static final int C_GREEN_DARK = Color.parseColor("#0A3B2C");
    private static final int C_GREEN = Color.parseColor("#146B4A");
    private static final int C_TEXT_MAIN = Color.parseColor("#1D2B24");
    private static final int C_TEXT_SUB = Color.parseColor("#5B6B62");
    private static final int C_TEXT_HINT = Color.parseColor("#8A948E");
    private static final int C_AMBER = Color.parseColor("#A45B16");
    private static final long AUTO_INTERVAL_MS = 60_000L;

    private SharedPreferences prefs;
    private Handler handler;
    private ExecutorService executor;
    private final List<Sources.Obs> allCodes = new ArrayList<>();
    private final List<Sources.Obs> visibleCodes = new ArrayList<>();
    private final List<String> lastErrors = new ArrayList<>();
    private ObsAdapter adapter;

    private TextView tvCount;
    private TextView tvUpdated;
    private TextView tvStatus;
    private TextView tvEmpty;
    private Button btnFetch;
    private ProgressBar progress;
    private Switch swAuto;
    private ListView listView;
    private final TextView[] chips = new TextView[3];

    private int filterMode = 0;          // 0 优先推荐 / 1 1 小时内 / 2 全部记录
    private int okSources = 0;
    private int totalSources = 10;
    private long lastFetchedAt = 0L;
    private boolean loading = false;
    private boolean destroyed = false;
    private boolean hasStatusData = false;

    private final Runnable autoRunnable = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            if (swAuto != null && swAuto.isChecked()) {
                if (!loading) startFetch(false);
                handler.postDelayed(this, AUTO_INTERVAL_MS);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(C_GREEN_DARK);
        getWindow().setNavigationBarColor(C_BG);

        prefs = getSharedPreferences("xiaodou_watch", MODE_PRIVATE);
        handler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor();
        adapter = new ObsAdapter();

        setContentView(buildUi());
        loadCache();
        restoreAutoSetting();

        handler.postDelayed(() -> startFetch(false), 350);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (swAuto != null && swAuto.isChecked()) {
            if (hasStatusData && lastFetchedAt > 0L
                    && System.currentTimeMillis() - lastFetchedAt > AUTO_INTERVAL_MS
                    && !loading) {
                startFetch(false);
            }
            scheduleAuto();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (handler != null) handler.removeCallbacks(autoRunnable);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (handler != null) handler.removeCallbacksAndMessages(null);
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }

    // ------------------------------------------------------------------
    // 界面构建
    // ------------------------------------------------------------------

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);
        root.setFitsSystemWindows(true);

        // 顶部品牌区
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundResource(R.drawable.header_bg);
        header.setPadding(dp(20), dp(16), dp(20), dp(24));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("小豆邀请码");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLetterSpacing(0.03f);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        badge.setText("10 个公开来源");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(10), dp(5), dp(10), dp(5));
        badge.setBackgroundResource(R.drawable.badge_bg);
        titleRow.addView(badge, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        header.addView(titleRow);

        TextView subtitle = new TextView(this);
        subtitle.setText("公开网络实时聚合 · 邀请码以 App 内为准");
        subtitle.setTextColor(Color.parseColor("#C7E8D9"));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(5);
        header.addView(subtitle, subLp);

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 概况卡片
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(18), dp(16), dp(18), dp(14));
        card.setElevation(dp(3));

        LinearLayout countRow = new LinearLayout(this);
        countRow.setOrientation(LinearLayout.HORIZONTAL);
        countRow.setGravity(Gravity.BOTTOM);

        tvCount = new TextView(this);
        tvCount.setText("0");
        tvCount.setTextColor(C_GREEN_DARK);
        tvCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        tvCount.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvCount.setIncludeFontPadding(false);
        countRow.addView(tvCount, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView unit = new TextView(this);
        unit.setText("个候选");
        unit.setTextColor(C_TEXT_SUB);
        unit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams unitLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unitLp.leftMargin = dp(6);
        unitLp.bottomMargin = dp(4);
        countRow.addView(unit, unitLp);

        View spacer = new View(this);
        countRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        tvUpdated = new TextView(this);
        tvUpdated.setText("尚未更新");
        tvUpdated.setTextColor(C_TEXT_HINT);
        tvUpdated.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvUpdated.setGravity(Gravity.END);
        LinearLayout.LayoutParams updLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        updLp.bottomMargin = dp(6);
        countRow.addView(tvUpdated, updLp);
        card.addView(countRow);

        tvStatus = new TextView(this);
        tvStatus.setText("还没有数据，点下方按钮立即抓取");
        tvStatus.setTextColor(C_TEXT_SUB);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvStatus.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(7);
        card.addView(tvStatus, statusLp);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        progLp.topMargin = dp(10);
        card.addView(progress, progLp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionLp.topMargin = dp(12);

        btnFetch = new Button(this);
        btnFetch.setAllCaps(false);
        btnFetch.setText("立即刷新");
        btnFetch.setTextColor(Color.WHITE);
        btnFetch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btnFetch.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        btnFetch.setBackgroundResource(R.drawable.btn_primary);
        btnFetch.setPadding(0, 0, 0, 0);
        btnFetch.setMinHeight(0);
        btnFetch.setMinWidth(0);
        btnFetch.setStateListAnimator(null);
        btnFetch.setOnClickListener(v -> startFetch(true));
        actionRow.addView(btnFetch, new LinearLayout.LayoutParams(
                0, dp(44), 1f));

        swAuto = new Switch(this);
        swAuto.setText("自动监控");
        swAuto.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        swAuto.setTextColor(C_TEXT_SUB);
        swAuto.setShowText(true);
        swAuto.setPadding(0, 0, 0, 0);
        swAuto.setContentDescription("每 60 秒自动刷新");
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.leftMargin = dp(10);
        actionRow.addView(swAuto, swLp);
        card.addView(actionRow, actionLp);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(dp(16), dp(14), dp(16), 0);
        root.addView(card, cardLp);

        // 筛选标签
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {"优先推荐", "1 小时内", "全部记录"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(6), dp(8), dp(6), dp(8));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(v -> {
                filterMode = idx;
                applyFilter();
            });
            chips[i] = chip;
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (i < 2) chipLp.rightMargin = dp(8);
            filterRow.addView(chip, chipLp);
        }
        LinearLayout.LayoutParams filterLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        filterLp.setMargins(dp(16), dp(12), dp(16), dp(2));
        root.addView(filterRow, filterLp);

        // 列表与空状态
        FrameLayout listContainer = new FrameLayout(this);
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(new ColorDrawable(Color.TRANSPARENT));
        listView.setVerticalScrollBarEnabled(false);
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(4), 0, dp(8));
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < visibleCodes.size()) {
                showDetail(visibleCodes.get(position));
            }
        });
        listContainer.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvEmpty = new TextView(this);
        tvEmpty.setText("还没有抓取到候选\n点上方「立即刷新」重试");
        tvEmpty.setTextColor(C_TEXT_HINT);
        tvEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvEmpty.setGravity(Gravity.CENTER);
        tvEmpty.setLineSpacing(dp(4), 1f);
        tvEmpty.setPadding(dp(32), dp(32), dp(32), dp(32));
        tvEmpty.setVisibility(View.GONE);
        listContainer.addView(tvEmpty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(listContainer, listLp);

        // 底部提示
        TextView note = new TextView(this);
        note.setText("公开来源聚合 · 先到先得 · 以 App 内结果为准 · 请勿批量尝试");
        note.setTextColor(C_TEXT_HINT);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        note.setGravity(Gravity.CENTER);
        note.setBackgroundResource(R.drawable.note_bg);
        note.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.setMargins(dp(16), dp(2), dp(16), dp(10));
        root.addView(note, noteLp);

        return root;
    }

    private void restoreAutoSetting() {
        boolean auto = prefs.getBoolean("auto_enabled", true);
        swAuto.setOnCheckedChangeListener(null);
        swAuto.setChecked(auto);
        swAuto.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean("auto_enabled", isChecked).apply();
            if (isChecked) {
                Toast.makeText(this, "已开启自动监控：每 60 秒刷新", Toast.LENGTH_SHORT).show();
                if (!loading) startFetch(false);
                scheduleAuto();
            } else {
                handler.removeCallbacks(autoRunnable);
                Toast.makeText(this, "已关闭自动监控", Toast.LENGTH_SHORT).show();
            }
        });
        if (auto) scheduleAuto();
    }

    private void scheduleAuto() {
        handler.removeCallbacks(autoRunnable);
        if (swAuto != null && swAuto.isChecked()) {
            handler.postDelayed(autoRunnable, AUTO_INTERVAL_MS);
        }
    }

    // ------------------------------------------------------------------
    // 数据加载 / 刷新
    // ------------------------------------------------------------------

    private void loadCache() {
        String raw = prefs.getString("cache_codes", "");
        List<Sources.Obs> cached = Sources.decodeCache(raw);
        if (!cached.isEmpty()) {
            allCodes.clear();
            allCodes.addAll(cached);
            lastFetchedAt = prefs.getLong("cache_at", 0L);
            hasStatusData = false;
        }
        applyFilter();
        if (lastFetchedAt > 0L) {
            tvUpdated.setText("缓存于 " + formatTime(lastFetchedAt));
        }
    }

    private void startFetch(boolean manual) {
        if (loading || destroyed) {
            if (manual) Toast.makeText(this, "正在抓取中，请稍等…", Toast.LENGTH_SHORT).show();
            return;
        }
        loading = true;
        btnFetch.setEnabled(false);
        btnFetch.setText("正在抓取…");
        progress.setVisibility(View.VISIBLE);
        tvStatus.setText("正在抓取 " + totalSources + " 个公开来源，请稍等…");
        tvStatus.setTextColor(C_TEXT_SUB);
        tvStatus.setClickable(false);
        if (visibleCodes.isEmpty()) {
            tvEmpty.setText("正在抓取公开来源…");
            tvEmpty.setVisibility(View.VISIBLE);
            listView.setVisibility(View.GONE);
        }

        final boolean wasManual = manual;
        executor.execute(() -> {
            Sources.FetchResult result;
            try {
                result = Sources.fetchAll();
            } catch (Throwable t) {
                result = new Sources.FetchResult();
                result.totalSources = 10;
                result.okSources = 0;
                result.fetchedAt = System.currentTimeMillis();
                result.errors.add("抓取异常：" + t.getClass().getSimpleName());
            }
            final Sources.FetchResult r = result;
            if (destroyed) return;
            handler.post(() -> {
                if (destroyed) return;
                loading = false;
                totalSources = r.totalSources;
                okSources = r.okSources;
                lastErrors.clear();
                lastErrors.addAll(r.errors);
                hasStatusData = true;
                if (!r.codes.isEmpty()) {
                    allCodes.clear();
                    allCodes.addAll(r.codes);
                    lastFetchedAt = r.fetchedAt;
                    prefs.edit()
                            .putString("cache_codes", Sources.encodeCache(r.codes))
                            .putLong("cache_at", r.fetchedAt)
                            .apply();
                }
                btnFetch.setEnabled(true);
                btnFetch.setText("立即刷新");
                progress.setVisibility(View.GONE);
                if (lastFetchedAt > 0L) {
                    tvUpdated.setText("更新于 " + formatTime(lastFetchedAt));
                }
                applyFilter();

                if (r.errors.isEmpty()) {
                    tvStatus.setText("显示 " + visibleCodes.size() + " 个候选 · "
                            + okSources + " 个来源正常");
                    tvStatus.setTextColor(C_TEXT_SUB);
                    tvStatus.setClickable(false);
                    if (wasManual) {
                        Toast.makeText(this, "刷新完成：" + allCodes.size() + " 个候选",
                                Toast.LENGTH_SHORT).show();
                    }
                } else {
                    tvStatus.setText(okSources + "/" + totalSources + " 个来源正常 · "
                            + r.errors.size() + " 个失败，点此查看");
                    tvStatus.setTextColor(C_AMBER);
                    tvStatus.setClickable(true);
                    tvStatus.setOnClickListener(v -> showErrorsDialog());
                    if (wasManual) {
                        Toast.makeText(this, "刷新完成，但有 " + r.errors.size() + " 个来源失败",
                                Toast.LENGTH_SHORT).show();
                    }
                }
            });
        });
    }

    private void applyFilter() {
        visibleCodes.clear();
        long now = System.currentTimeMillis();
        for (Sources.Obs o : allCodes) {
            if (filterMode == 0) {
                if (o.isUsableCandidate() && o.score >= 20) visibleCodes.add(o);
            } else if (filterMode == 1) {
                if (o.isUsableCandidate() && o.foundAt > 0L && now - o.foundAt <= 3600_000L) {
                    visibleCodes.add(o);
                }
            } else {
                visibleCodes.add(o);
            }
        }
        tvCount.setText(String.valueOf(allCodes.size()));
        for (int i = 0; i < 3; i++) {
            boolean selected = i == filterMode;
            chips[i].setBackgroundResource(selected ? R.drawable.chip_selected : R.drawable.chip_normal);
            chips[i].setTextColor(selected ? Color.WHITE : C_TEXT_SUB);
            chips[i].setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        }
        if (adapter != null) adapter.notifyDataSetChanged();

        if (!loading) {
            if (visibleCodes.isEmpty()) {
                listView.setVisibility(View.GONE);
                tvEmpty.setVisibility(View.VISIBLE);
                if (filterMode == 1 && !allCodes.isEmpty()) {
                    tvEmpty.setText("最近 1 小时没有新码\n切到「优先推荐」或「全部记录」看看");
                } else if (allCodes.isEmpty()) {
                    tvEmpty.setText("还没有抓取到候选\n点上方「立即刷新」重试");
                } else {
                    tvEmpty.setText("当前筛选下没有候选\n切到「全部记录」看看");
                }
            } else {
                listView.setVisibility(View.VISIBLE);
                tvEmpty.setVisibility(View.GONE);
            }
            if (!hasStatusData) {
                if (allCodes.isEmpty()) {
                    tvStatus.setText("还没有数据，点下方按钮立即抓取");
                } else {
                    tvStatus.setText("显示 " + visibleCodes.size()
                            + " 个候选 · 已加载上次结果，正在准备刷新…");
                }
                tvStatus.setTextColor(C_TEXT_SUB);
            } else if (lastErrors.isEmpty()) {
                tvStatus.setText("显示 " + visibleCodes.size() + " 个候选 · "
                        + okSources + " 个来源正常");
                tvStatus.setTextColor(C_TEXT_SUB);
                tvStatus.setClickable(false);
            }
        }
    }

    private void showErrorsDialog() {
        if (lastErrors.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (String e : lastErrors) sb.append("· ").append(e).append("\n");
        sb.append("\n其余来源的结果仍然可用；可稍后点「立即刷新」重试。");
        new AlertDialog.Builder(this)
                .setTitle("部分来源抓取失败")
                .setMessage(sb.toString().trim())
                .setPositiveButton("知道了", null)
                .show();
    }

    // ------------------------------------------------------------------
    // 详情与交互
    // ------------------------------------------------------------------

    private void showDetail(final Sources.Obs o) {
        StringBuilder sb = new StringBuilder();
        sb.append("来源：").append(o.source);
        if (!TextUtils.isEmpty(o.platform) && !o.platform.equals(o.source)) {
            sb.append(" · ").append(o.platform);
        }
        sb.append("\n评分：").append(o.score).append(" / 100 · ").append(o.statusLabel());
        sb.append("\n发现：");
        if (o.foundAt > 0L) {
            sb.append(formatFullTime(o.foundAt)).append("（").append(freshness(o.foundAt)).append("）");
        } else {
            sb.append("时间未知");
        }
        sb.append("\n有效期：").append(expiryText(o));
        if (!TextUtils.isEmpty(o.snippet)) {
            sb.append("\n\n说明：").append(o.snippet);
        }
        sb.append("\n\n提示：邀请码先到先得，以 App 内显示为准，请勿批量尝试。");

        new AlertDialog.Builder(this)
                .setTitle(o.code)
                .setMessage(sb.toString())
                .setPositiveButton("复制邀请码", (dialog, which) -> copyCode(o.code))
                .setNeutralButton("打开官方页", (dialog, which) -> openUrl(o.officialUrl()))
                .setNegativeButton("来源页", (dialog, which) -> {
                    if (o.sourceUrl != null && o.sourceUrl.startsWith("http")) {
                        openUrl(o.sourceUrl);
                    } else {
                        Toast.makeText(this, "这个来源没有公开页面链接", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void copyCode(String code) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("小豆邀请码", code));
                Toast.makeText(this, "已复制：" + code, Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "复制失败，请手动长按复制", Toast.LENGTH_SHORT).show();
        }
    }

    private void openUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的浏览器打开这个链接", Toast.LENGTH_SHORT).show();
        }
    }

    private String expiryText(Sources.Obs o) {
        if (!TextUtils.isEmpty(o.expiryNote)) return o.expiryNote;
        if (o.expiresAt > 0L) return formatFullTime(o.expiresAt);
        return "以 App 内为准";
    }

    private String freshness(long foundAt) {
        if (foundAt <= 0L) return "时间未知";
        long diff = System.currentTimeMillis() - foundAt;
        if (diff < 60_000L) return "刚刚";
        long min = diff / 60_000L;
        if (min < 60L) return min + " 分钟前";
        long h = min / 60L;
        if (h < 24L) return h + " 小时前";
        if (h < 48L) return "昨天";
        return (h / 24L) + " 天前";
    }

    private String formatFullTime(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(ts));
    }

    private String formatTime(long ts) {
        Date d = new Date(ts);
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(d);
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
        if (day.equals(today)) {
            return new SimpleDateFormat("HH:mm", Locale.CHINA).format(d);
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(d);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable rounded(int color, int radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    // ------------------------------------------------------------------
    // 列表适配器
    // ------------------------------------------------------------------

    private final class ObsAdapter extends BaseAdapter {

        @Override public int getCount() {
            return visibleCodes.size();
        }

        @Override public Object getItem(int position) {
            return visibleCodes.get(position);
        }

        @Override public long getItemId(int position) {
            return position;
        }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                FrameLayout outer = new FrameLayout(MainActivity.this);
                outer.setPadding(dp(16), dp(5), dp(16), dp(5));

                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.card_bg);
                card.setPadding(dp(16), dp(14), dp(16), dp(13));
                card.setElevation(dp(2));
                outer.addView(card, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                LinearLayout top = new LinearLayout(MainActivity.this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);

                TextView code = new TextView(MainActivity.this);
                code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
                code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                code.setTextColor(C_GREEN_DARK);
                code.setLetterSpacing(0.06f);
                code.setIncludeFontPadding(false);
                top.addView(code, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView score = new TextView(MainActivity.this);
                score.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                score.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                score.setTextColor(Color.WHITE);
                score.setGravity(Gravity.CENTER);
                score.setPadding(dp(9), dp(4), dp(9), dp(4));
                score.setIncludeFontPadding(false);
                LinearLayout.LayoutParams scoreLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                scoreLp.rightMargin = dp(6);
                top.addView(score, scoreLp);

                TextView status = new TextView(MainActivity.this);
                status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                status.setGravity(Gravity.CENTER);
                status.setPadding(dp(8), dp(4), dp(8), dp(4));
                status.setIncludeFontPadding(false);
                top.addView(status, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                card.addView(top);

                TextView meta = new TextView(MainActivity.this);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                meta.setTextColor(C_TEXT_SUB);
                meta.setSingleLine(true);
                meta.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                metaLp.topMargin = dp(8);
                card.addView(meta, metaLp);

                TextView sub = new TextView(MainActivity.this);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                sub.setTextColor(C_TEXT_HINT);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                subLp.topMargin = dp(4);
                card.addView(sub, subLp);

                h = new Holder(code, score, status, meta, sub);
                outer.setTag(h);
                convertView = outer;
            } else {
                h = (Holder) convertView.getTag();
            }

            final Sources.Obs o = visibleCodes.get(position);
            h.code.setText(o.code);
            h.score.setText(o.score + " 分");
            int scoreColor = o.score >= 80 ? C_GREEN : (o.score >= 60 ? Color.parseColor("#B7791F")
                    : Color.parseColor("#7B8981"));
            h.score.setBackground(rounded(scoreColor, dp(10)));

            h.status.setText(o.statusLabel());
            if (o.isUsableCandidate()) {
                h.status.setTextColor(C_GREEN);
                h.status.setBackground(rounded(Color.parseColor("#E4F2EA"), dp(10)));
            } else if ("likely_expired".equals(o.status)) {
                h.status.setTextColor(C_AMBER);
                h.status.setBackground(rounded(Color.parseColor("#FBEFE3"), dp(10)));
            } else {
                h.status.setTextColor(Color.parseColor("#7B827D"));
                h.status.setBackground(rounded(Color.parseColor("#F0F0EC"), dp(10)));
            }

            h.meta.setText(o.source + " · " + freshness(o.foundAt));
            String sub = "有效期：" + expiryText(o);
            if (!TextUtils.isEmpty(o.platform)) sub += " · " + o.platform;
            h.sub.setText(sub);

            return convertView;
        }
    }

    private static final class Holder {
        final TextView code;
        final TextView score;
        final TextView status;
        final TextView meta;
        final TextView sub;

        Holder(TextView code, TextView score, TextView status, TextView meta, TextView sub) {
            this.code = code;
            this.score = score;
            this.status = status;
            this.meta = meta;
            this.sub = sub;
        }
    }
}