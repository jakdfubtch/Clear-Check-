package com.clearcheck;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    // Palette — calm clinical teal-green on warm archival off-white
    private static final int PAGE = Color.rgb(244, 246, 245);
    private static final int WHITE = Color.WHITE;
    private static final int BORDER = Color.rgb(225, 232, 229);
    private static final int INK = Color.rgb(21, 36, 33);
    private static final int MUTED = Color.rgb(90, 107, 102);
    private static final int SUBTLE = Color.rgb(126, 140, 136);

    private static final int TEAL = Color.rgb(23, 107, 91);
    private static final int TEAL_SOFT = Color.rgb(227, 239, 234);

    private static final int AMBER = Color.rgb(156, 89, 18);
    private static final int AMBER_SOFT = Color.rgb(253, 242, 228);

    private static final int CRIMSON = Color.rgb(166, 50, 40);
    private static final int CRIMSON_SOFT = Color.rgb(252, 236, 235);

    private static final int SLATE_SOFT = Color.rgb(238, 241, 240);

    private enum Tab { OVERVIEW, APPS, GUIDE }
    private enum Filter { FLAGGED, HIGH, SIDELOADED, SPECIAL, USER, SYSTEM }
    private enum SortMode { RISK, RECENT, NAME }

    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService iconExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Drawable> iconCache = new LruCache<>(80);

    private LinearLayout pageContainer;
    private ScrollView mainScroll;
    private LinearLayout navBar;

    private Tab currentTab = Tab.OVERVIEW;
    private Filter currentFilter = Filter.FLAGGED;
    private SortMode currentSort = SortMode.RISK;
    private String searchQuery = "";

    private SecurityAuditScanner.ScanResult latestResult;
    private boolean scanning = false;
    private String scanError = null;
    private boolean refreshAfterSettings = false;

    // Live references inside Apps tab so typing doesn't rebuild the EditText
    private LinearLayout appsListContainer;
    private TextView appsCountLabel;
    private LinearLayout filterChipsRow;
    private Button sortButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(PAGE);
        getWindow().setNavigationBarColor(WHITE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAGE);
        root.setFitsSystemWindows(true);

        mainScroll = new ScrollView(this);
        mainScroll.setFillViewport(true);
        mainScroll.setBackgroundColor(PAGE);
        mainScroll.setClipToPadding(false);

        pageContainer = new LinearLayout(this);
        pageContainer.setOrientation(LinearLayout.VERTICAL);
        pageContainer.setPadding(dp(18), dp(14), dp(18), dp(26));
        mainScroll.addView(pageContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(mainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        root.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        navBar = buildBottomNav();
        root.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(66)));

        setContentView(root);
        renderCurrentTab(false);
        runScan();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (refreshAfterSettings) {
            refreshAfterSettings = false;
            runScan();
        } else if (currentTab == Tab.OVERVIEW && latestResult != null && !scanning) {
            renderCurrentTab(false);
        }
    }

    @Override
    protected void onDestroy() {
        scanExecutor.shutdownNow();
        iconExecutor.shutdownNow();
        super.onDestroy();
    }

    private LinearLayout buildBottomNav() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(WHITE);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(4), dp(8), dp(4));

        bar.addView(navItem(Tab.OVERVIEW, "Overview", R.drawable.ic_nav_overview));
        bar.addView(navItem(Tab.APPS, "Apps", R.drawable.ic_nav_apps));
        bar.addView(navItem(Tab.GUIDE, "Guide", R.drawable.ic_nav_guide));
        return bar;
    }

    private View navItem(Tab tab, String label, int iconRes) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setTag(tab);
        item.setClickable(true);
        item.setFocusable(true);
        item.setBackground(ripple(Color.TRANSPARENT, dp(14)));
        item.setPadding(dp(8), dp(6), dp(8), dp(6));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        item.addView(icon, iconLp);

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(11);
        text.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.topMargin = dp(3);
        item.addView(text, textLp);

        item.setOnClickListener(v -> {
            if (currentTab != tab) {
                currentTab = tab;
                renderCurrentTab(true);
            }
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        item.setLayoutParams(lp);
        return item;
    }

    private void updateNavHighlight() {
        for (int i = 0; i < navBar.getChildCount(); i++) {
            LinearLayout item = (LinearLayout) navBar.getChildAt(i);
            Tab tab = (Tab) item.getTag();
            boolean active = tab == currentTab;
            ImageView icon = (ImageView) item.getChildAt(0);
            TextView label = (TextView) item.getChildAt(1);
            int color = active ? TEAL : SUBTLE;
            icon.setColorFilter(color);
            label.setTextColor(color);
            label.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            item.setBackground(ripple(active ? TEAL_SOFT : Color.TRANSPARENT, dp(14)));
        }
    }

    private void renderCurrentTab(boolean scrollToTop) {
        updateNavHighlight();
        appsListContainer = null;
        appsCountLabel = null;
        filterChipsRow = null;
        sortButton = null;
        pageContainer.removeAllViews();

        switch (currentTab) {
            case OVERVIEW:
                renderOverviewTab();
                break;
            case APPS:
                renderAppsTab();
                break;
            case GUIDE:
                renderGuideTab();
                break;
        }

        if (scrollToTop) {
            mainScroll.post(() -> mainScroll.scrollTo(0, 0));
        }
    }

    // -------------------------------------------------------------------------
    // Scanning
    // -------------------------------------------------------------------------

    private void runScan() {
        if (scanning) {
            return;
        }
        scanning = true;
        scanError = null;
        renderCurrentTab(false);

        scanExecutor.execute(() -> {
            try {
                SecurityAuditScanner.ScanResult result = SecurityAuditScanner.scan(this);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    scanning = false;
                    latestResult = result;
                    renderCurrentTab(false);
                });
            } catch (SecurityException ex) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    scanning = false;
                    scanError = "Android did not allow reading the installed app list on this device.";
                    renderCurrentTab(false);
                });
            } catch (RuntimeException ex) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    scanning = false;
                    scanError = "The local scan stopped unexpectedly. Please try again.";
                    renderCurrentTab(false);
                });
            }
        });
    }

    // -------------------------------------------------------------------------
    // Overview Tab
    // -------------------------------------------------------------------------

    private void renderOverviewTab() {
        // Brand bar
        LinearLayout brandBar = new LinearLayout(this);
        brandBar.setOrientation(LinearLayout.HORIZONTAL);
        brandBar.setGravity(Gravity.CENTER_VERTICAL);

        ImageView shield = new ImageView(this);
        shield.setImageResource(R.drawable.ic_brand_shield);
        brandBar.addView(shield, new LinearLayout.LayoutParams(dp(26), dp(26)));

        TextView wordmark = text("ClearCheck", 19, INK, true);
        LinearLayout.LayoutParams wmLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wmLp.leftMargin = dp(9);
        brandBar.addView(wordmark, wmLp);

        TextView offlinePill = pill("100% OFFLINE", TEAL, TEAL_SOFT);
        brandBar.addView(offlinePill);
        pageContainer.addView(brandBar, margin(0, 2, 0, 18));

        // Hero status card
        LinearLayout hero = borderedCard(WHITE, BORDER, dp(22));
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));

        if (scanning) {
            LinearLayout loadRow = new LinearLayout(this);
            loadRow.setOrientation(LinearLayout.HORIZONTAL);
            loadRow.setGravity(Gravity.CENTER_VERTICAL);
            ProgressBar spinner = new ProgressBar(this);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(TEAL));
            loadRow.addView(spinner, new LinearLayout.LayoutParams(dp(28), dp(28)));
            TextView msg = text("Scanning installed apps locally…", 17, INK, true);
            LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            msgLp.leftMargin = dp(12);
            loadRow.addView(msg, msgLp);
            hero.addView(loadRow);

            TextView sub = text(
                    "Checking permissions, install sources, active accessibility services, device admins, and hidden launcher flags. Nothing leaves your phone.",
                    13, MUTED, false);
            sub.setLineSpacing(dp(3), 1f);
            hero.addView(sub, margin(0, 10, 0, 0));
        } else if (scanError != null) {
            hero.addView(pill("SCAN UNAVAILABLE", CRIMSON, CRIMSON_SOFT), wrap());
            hero.addView(text("Couldn't inspect installed apps", 20, INK, true), margin(0, 10, 0, 6));
            TextView sub = text(scanError, 13, MUTED, false);
            sub.setLineSpacing(dp(3), 1f);
            hero.addView(sub, margin(0, 0, 0, 14));
            Button retry = primaryButton("Try again");
            retry.setOnClickListener(v -> runScan());
            hero.addView(retry, matchHeight(44));
        } else if (latestResult != null) {
            SecurityAuditScanner.ScanResult r = latestResult;
            int flagged = r.highSignalCount + r.reviewCount;
            String badgeText = r.highSignalCount > 0 ? "SIGNALS TO CHECK"
                    : (flagged > 0 ? "ITEMS TO REVIEW" : "NO HIGH SIGNALS");
            int badgeFg = r.highSignalCount > 0 ? CRIMSON : (flagged > 0 ? AMBER : TEAL);
            int badgeBg = r.highSignalCount > 0 ? CRIMSON_SOFT : (flagged > 0 ? AMBER_SOFT : TEAL_SOFT);

            hero.addView(pill(badgeText, badgeFg, badgeBg), wrap());

            String headline = r.highSignalCount > 0
                    ? r.highSignalCount + (r.highSignalCount == 1 ? " app has high-risk signals" : " apps have high-risk signals")
                    : (flagged > 0
                        ? flagged + (flagged == 1 ? " app worth reviewing" : " apps worth reviewing")
                        : "Routine permission profile");
            TextView headlineView = text(headline, 22, INK, true);
            hero.addView(headlineView, margin(0, 10, 0, 5));

            DateFormat df = DateFormat.getTimeInstance(DateFormat.SHORT);
            TextView meta = text(
                    "Checked " + r.appsChecked + " apps (" + r.userAppsCount + " user-installed) at "
                            + df.format(new Date(r.scannedAtMillis))
                            + (r.uninspectedApps > 0 ? " · " + r.uninspectedApps + " skipped" : ""),
                    12, MUTED, false);
            hero.addView(meta, margin(0, 0, 0, 14));

            // Compact 4-column metric strip
            LinearLayout metrics = new LinearLayout(this);
            metrics.setOrientation(LinearLayout.HORIZONTAL);
            metrics.addView(metricTile(String.valueOf(r.highSignalCount), "High",
                    r.highSignalCount > 0 ? CRIMSON : INK, Filter.HIGH));
            metrics.addView(spacer(8));
            metrics.addView(metricTile(String.valueOf(r.reviewCount), "Review",
                    r.reviewCount > 0 ? AMBER : INK, Filter.FLAGGED));
            metrics.addView(spacer(8));
            metrics.addView(metricTile(String.valueOf(r.sideloadedCount), "Sideloaded",
                    r.sideloadedCount > 0 ? AMBER : INK, Filter.SIDELOADED));
            metrics.addView(spacer(8));
            metrics.addView(metricTile(
                    String.valueOf(r.activeAccessibilityCount + r.activeAdminCount),
                    "Special",
                    (r.activeAccessibilityCount + r.activeAdminCount) > 0 ? TEAL : INK,
                    Filter.SPECIAL));
            hero.addView(metrics, margin(0, 0, 0, 14));

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);

            Button primaryAction = primaryButton(flagged > 0 ? "Review apps" : "Browse apps");
            primaryAction.setOnClickListener(v -> {
                currentFilter = r.highSignalCount > 0 ? Filter.HIGH
                        : (flagged > 0 ? Filter.FLAGGED : Filter.USER);
                currentTab = Tab.APPS;
                renderCurrentTab(true);
            });
            LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(0, dp(44), 1.35f);
            actions.addView(primaryAction, paLp);

            actions.addView(spacer(8));

            Button rescanBtn = secondaryButton("Scan again");
            rescanBtn.setOnClickListener(v -> runScan());
            LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            actions.addView(rescanBtn, rsLp);

            hero.addView(actions, margin(0, 0, 0, 8));

            Button shareBtn = quietButton("Share text report (local)");
            shareBtn.setOnClickListener(v -> shareReport(r));
            hero.addView(shareBtn, matchHeight(38));
        }
        pageContainer.addView(hero, margin(0, 0, 0, 14));

        // Honest scope note
        LinearLayout notice = borderedCard(Color.rgb(236, 241, 239), BORDER, dp(16));
        notice.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView nTitle = text("Honest check, not an antivirus claim", 13, INK, true);
        TextView nBody = text(
                "Android isolates apps from each other. ClearCheck spots risky permissions, sideloaded sources, hidden icons, and active Accessibility/Admin access — signals to review, not proof of malware. It has zero internet permission.",
                12, MUTED, false);
        nBody.setLineSpacing(dp(2), 1f);
        notice.addView(nTitle);
        notice.addView(nBody, margin(0, 4, 0, 0));
        pageContainer.addView(notice, margin(0, 0, 0, 20));

        // Device Security Checks
        pageContainer.addView(sectionLabel("DEVICE SECURITY CHECKS"), margin(2, 0, 0, 8));
        for (DeviceCheck check : buildDeviceChecks()) {
            pageContainer.addView(renderDeviceCheckCard(check), margin(0, 0, 0, 9));
        }
    }

    private View metricTile(String value, String label, int valueColor, Filter targetFilter) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(4), dp(10), dp(4), dp(10));
        tile.setBackground(ripple(PAGE, dp(12)));
        tile.setClickable(true);
        tile.setFocusable(true);
        tile.setOnClickListener(v -> {
            currentFilter = targetFilter;
            currentTab = Tab.APPS;
            renderCurrentTab(true);
        });

        TextView v = text(value, 20, valueColor, true);
        v.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        v.setGravity(Gravity.CENTER);
        TextView l = text(label, 11, MUTED, false);
        l.setGravity(Gravity.CENTER);
        l.setSingleLine(true);
        tile.addView(v);
        tile.addView(l, margin(0, 2, 0, 0));

        return assignWeight(tile, 1f);
    }

    private LinearLayout assignWeight(View view, float weight) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        wrap.setLayoutParams(lp);
        return wrap;
    }

    private View renderDeviceCheckCard(DeviceCheck check) {
        LinearLayout card = borderedCard(WHITE, BORDER, dp(16));
        card.setPadding(dp(14), dp(13), dp(14), dp(13));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = text(check.title, 15, INK, true);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int fg = check.alert ? AMBER : TEAL;
        int bg = check.alert ? AMBER_SOFT : TEAL_SOFT;
        top.addView(pill(check.badge, fg, bg));
        card.addView(top);

        TextView detail = text(check.detail, 13, MUTED, false);
        detail.setLineSpacing(dp(2), 1f);
        card.addView(detail, margin(0, 5, 0, 0));

        if (check.actionLabel != null && check.action != null) {
            Button btn = quietButton(check.actionLabel);
            btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            btn.setPadding(0, 0, dp(8), 0);
            btn.setOnClickListener(v -> check.action.run());
            card.addView(btn, margin(0, 4, 0, -4));
        }
        return card;
    }

    private List<DeviceCheck> buildDeviceChecks() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        boolean hasLock = km != null && km.isDeviceSecure();
        boolean usbDebug = readGlobalInt(Settings.Global.ADB_ENABLED) != 0;
        boolean devOpts = readGlobalInt(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) != 0;
        boolean wifiDebug = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && readGlobalInt("adb_wifi_enabled") != 0;

        int activeAcc = latestResult != null ? latestResult.activeAccessibilityCount : 0;
        int activeAdm = latestResult != null ? latestResult.activeAdminCount : 0;

        List<DeviceCheck> list = new ArrayList<>();
        list.add(new DeviceCheck(
                "Screen lock",
                hasLock ? "OK" : "REVIEW",
                !hasLock,
                hasLock ? "Protected with a PIN, pattern, or password."
                        : "No secure screen lock detected. Set one to protect local data.",
                hasLock ? null : "Open security settings",
                () -> openSettingsIntent(new Intent(Settings.ACTION_SECURITY_SETTINGS))));

        list.add(new DeviceCheck(
                "USB debugging",
                usbDebug ? "ON" : "OFF",
                usbDebug,
                usbDebug ? "USB debugging is enabled. Turn it off when you aren't developing."
                        : "USB debugging is turned off.",
                usbDebug ? "Open developer options" : null,
                () -> openSettingsIntent(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            list.add(new DeviceCheck(
                    "Wireless debugging",
                    wifiDebug ? "ON" : "OFF",
                    wifiDebug,
                    wifiDebug ? "Wireless debugging is enabled. Disable it on untrusted networks."
                            : "Wireless debugging is turned off.",
                    wifiDebug ? "Open developer options" : null,
                    () -> openSettingsIntent(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))));
        }

        list.add(new DeviceCheck(
                "Accessibility services",
                activeAcc > 0 ? activeAcc + " ON" : "NONE",
                activeAcc > 0,
                activeAcc > 0
                        ? activeAcc + " accessibility service(s) active. Confirm you trust every enabled service."
                        : "No third-party accessibility services are currently enabled.",
                "Review accessibility settings",
                () -> openSettingsIntent(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        list.add(new DeviceCheck(
                "Device Admin apps",
                activeAdm > 0 ? activeAdm + " ON" : "NONE",
                activeAdm > 0,
                activeAdm > 0
                        ? activeAdm + " active Device Admin app(s) can restrict uninstallation."
                        : "No active Device Admin apps detected.",
                "Open security settings",
                () -> openSettingsIntent(new Intent(Settings.ACTION_SECURITY_SETTINGS))));

        list.add(new DeviceCheck(
                "Developer options",
                devOpts ? "ON" : "OFF",
                false,
                devOpts ? "Enabled on this phone. Not dangerous alone, but review settings inside."
                        : "Developer options are disabled.",
                devOpts ? "Open developer options" : null,
                () -> openSettingsIntent(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))));

        list.add(new DeviceCheck(
                "Android security patch",
                "API " + Build.VERSION.SDK_INT,
                false,
                "Android " + Build.VERSION.RELEASE + " · Security patch " + Build.VERSION.SECURITY_PATCH
                        + ". Keep system updates and Google Play Protect turned on.",
                "Open security settings",
                () -> openSettingsIntent(new Intent(Settings.ACTION_SECURITY_SETTINGS))));

        return list;
    }

    // -------------------------------------------------------------------------
    // Apps Tab
    // -------------------------------------------------------------------------

    private void renderAppsTab() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = text("App Inspector", 22, INK, true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sortButton = smallPillButton("Sort: " + sortLabel(currentSort));
        sortButton.setOnClickListener(v -> {
            SortMode[] modes = SortMode.values();
            currentSort = modes[(currentSort.ordinal() + 1) % modes.length];
            sortButton.setText("Sort: " + sortLabel(currentSort));
            populateAppsList();
        });
        header.addView(sortButton, wrap());
        pageContainer.addView(header, margin(0, 2, 0, 12));

        // Search input
        EditText search = new EditText(this);
        search.setHint("Search app name or package…");
        search.setHintTextColor(SUBTLE);
        search.setTextColor(INK);
        search.setTextSize(14);
        search.setSingleLine(true);
        search.setPadding(dp(14), dp(11), dp(14), dp(11));
        search.setBackground(borderedShape(WHITE, BORDER, dp(14)));
        search.setText(searchQuery);
        search.setSelection(searchQuery.length());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s != null ? s.toString() : "";
                populateAppsList();
            }
        });
        pageContainer.addView(search, margin(0, 0, 0, 10));

        // Filter chips horizontal scroll
        HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        filterChipsRow = new LinearLayout(this);
        filterChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsScroll.addView(filterChipsRow);
        pageContainer.addView(chipsScroll, margin(0, 0, 0, 10));
        rebuildFilterChips();

        appsCountLabel = text("", 12, MUTED, false);
        pageContainer.addView(appsCountLabel, margin(2, 0, 0, 8));

        appsListContainer = new LinearLayout(this);
        appsListContainer.setOrientation(LinearLayout.VERTICAL);
        pageContainer.addView(appsListContainer);

        populateAppsList();
    }

    private void rebuildFilterChips() {
        if (filterChipsRow == null) {
            return;
        }
        filterChipsRow.removeAllViews();
        for (Filter f : Filter.values()) {
            boolean active = f == currentFilter;
            TextView chip = new TextView(this);
            chip.setText(filterLabel(f));
            chip.setTextSize(12);
            chip.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            chip.setTextColor(active ? WHITE : INK);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(borderedShape(active ? TEAL : WHITE, active ? TEAL : BORDER, dp(18)));
            chip.setOnClickListener(v -> {
                currentFilter = f;
                rebuildFilterChips();
                populateAppsList();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(7);
            filterChipsRow.addView(chip, lp);
        }
    }

    private void populateAppsList() {
        if (appsListContainer == null || appsCountLabel == null) {
            return;
        }
        appsListContainer.removeAllViews();

        if (scanning) {
            appsCountLabel.setText("Scanning installed apps…");
            return;
        }
        if (latestResult == null) {
            appsCountLabel.setText(scanError != null ? scanError : "No scan results yet.");
            return;
        }

        String q = searchQuery.trim().toLowerCase(Locale.ROOT);
        List<SecurityAuditScanner.AppFinding> filtered = new ArrayList<>();
        for (SecurityAuditScanner.AppFinding f : latestResult.findings) {
            if (!matchesFilter(f, currentFilter)) {
                continue;
            }
            if (!q.isEmpty()
                    && !f.appName.toLowerCase(Locale.ROOT).contains(q)
                    && !f.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            filtered.add(f);
        }

        Collections.sort(filtered, (a, b) -> {
            switch (currentSort) {
                case RECENT:
                    return Long.compare(b.firstInstallTime, a.firstInstallTime);
                case NAME:
                    return a.appName.toLowerCase(Locale.ROOT).compareTo(b.appName.toLowerCase(Locale.ROOT));
                case RISK:
                default:
                    int sev = Integer.compare(b.assessment.severity.rank, a.assessment.severity.rank);
                    if (sev != 0) return sev;
                    int sc = Integer.compare(b.assessment.score, a.assessment.score);
                    if (sc != 0) return sc;
                    return a.appName.toLowerCase(Locale.ROOT).compareTo(b.appName.toLowerCase(Locale.ROOT));
            }
        });

        appsCountLabel.setText(filtered.size() + (filtered.size() == 1 ? " app shown" : " apps shown")
                + " · Tap any app for details & certificate");

        if (filtered.isEmpty()) {
            LinearLayout empty = borderedCard(WHITE, BORDER, dp(16));
            empty.setPadding(dp(16), dp(18), dp(16), dp(18));
            empty.addView(text("No apps match this filter", 15, INK, true));
            empty.addView(text("Try switching to another category or clearing your search.", 13, MUTED, false),
                    margin(0, 4, 0, 0));
            appsListContainer.addView(empty);
            return;
        }

        for (SecurityAuditScanner.AppFinding finding : filtered) {
            appsListContainer.addView(renderAppCard(finding), margin(0, 0, 0, 9));
        }
    }

    private boolean matchesFilter(SecurityAuditScanner.AppFinding f, Filter filter) {
        switch (filter) {
            case HIGH:
                return f.assessment.severity == RiskAnalyzer.Severity.HIGH;
            case SIDELOADED:
                return f.sideloaded;
            case SPECIAL:
                return f.accessibilityEnabled || f.deviceAdminActive || f.notificationListenerEnabled;
            case USER:
                return !f.systemApp;
            case SYSTEM:
                return f.systemApp;
            case FLAGGED:
            default:
                return f.assessment.severity != RiskAnalyzer.Severity.ROUTINE;
        }
    }

    private View renderAppCard(SecurityAuditScanner.AppFinding f) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));
        card.setBackground(rippleBordered(WHITE, BORDER, dp(16)));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> showAppDetailDialog(f));

        // Header row: icon + name/pkg + severity pill
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        loadAppIconAsync(icon, f.packageName);
        row.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(f.appName, 15, INK, true);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.END);
        TextView sub = text(f.installerLabel + " · " + f.packageName, 11, MUTED, false);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        info.addView(name);
        info.addView(sub, margin(0, 2, 0, 0));

        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.leftMargin = dp(11);
        infoLp.rightMargin = dp(8);
        row.addView(info, infoLp);

        int fg = severityFg(f.assessment.severity);
        int bg = severityBg(f.assessment.severity);
        String badgeLabel = f.assessment.severity == RiskAnalyzer.Severity.ROUTINE
                ? "ROUTINE"
                : f.assessment.score + " · " + (f.assessment.severity == RiskAnalyzer.Severity.HIGH ? "HIGH" : "REVIEW");
        row.addView(pill(badgeLabel, fg, bg));
        card.addView(row);

        // Concise signal tags (up to 3)
        List<String> tags = new ArrayList<>();
        if (f.accessibilityEnabled) tags.add("Accessibility active");
        if (f.deviceAdminActive) tags.add("Device Admin");
        if (!f.hasLauncherIcon && !f.systemApp) tags.add("No home icon");
        if (f.sideloaded) tags.add("Sideloaded");
        if (f.debuggable && !f.systemApp) tags.add("Debuggable");
        if (f.notificationListenerEnabled) tags.add("Notification access");
        if (tags.isEmpty() && !f.assessment.signals.isEmpty()) {
            tags.add(f.assessment.signals.get(0).title);
        }
        if (tags.isEmpty() && !f.assessment.grantedSensitive.isEmpty()) {
            int max = Math.min(2, f.assessment.grantedSensitive.size());
            for (int i = 0; i < max; i++) {
                tags.add(f.assessment.grantedSensitive.get(i).label);
            }
        }

        if (!tags.isEmpty()) {
            StringBuilder summary = new StringBuilder();
            int limit = Math.min(3, tags.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) summary.append("  ·  ");
                summary.append(tags.get(i));
            }
            if (f.assessment.grantedSensitive.size() > 0) {
                summary.append("  ·  ").append(f.assessment.grantedSensitive.size()).append(" granted");
            }
            TextView tagLine = text(summary.toString(), 12,
                    f.assessment.severity == RiskAnalyzer.Severity.HIGH ? CRIMSON : MUTED, false);
            tagLine.setMaxLines(2);
            tagLine.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(tagLine, margin(51, 7, 0, 0));
        }

        return card;
    }

    private void showAppDetailDialog(SecurityAuditScanner.AppFinding f) {
        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(18), dp(20), dp(10));
        sv.addView(body);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        loadAppIconAsync(icon, f.packageName);
        header.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(text(f.appName, 18, INK, true));
        TextView pkg = text(f.packageName, 12, MUTED, false);
        pkg.setTypeface(Typeface.MONOSPACE);
        titleCol.addView(pkg, margin(0, 2, 0, 0));
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tcLp.leftMargin = dp(12);
        header.addView(titleCol, tcLp);
        body.addView(header, margin(0, 0, 0, 12));

        body.addView(pill(
                f.assessment.severity.label.toUpperCase(Locale.US) + "  ·  SCORE " + f.assessment.score + "/100",
                severityFg(f.assessment.severity),
                severityBg(f.assessment.severity)), wrap());

        // Metadata box
        DateFormat df = DateFormat.getDateInstance(DateFormat.MEDIUM);
        LinearLayout meta = borderedCard(PAGE, BORDER, dp(12));
        meta.setPadding(dp(12), dp(10), dp(12), dp(10));
        meta.addView(metaRow("Source", f.installerLabel));
        meta.addView(metaRow("Type", f.systemApp ? (f.updatedSystemApp ? "Updated system app" : "Preinstalled system") : "User-installed app"));
        meta.addView(metaRow("Version", f.versionName + "  (target API " + f.targetSdkVersion + ")"));
        if (f.firstInstallTime > 0) {
            meta.addView(metaRow("Installed", df.format(new Date(f.firstInstallTime))));
        }
        if (f.lastUpdateTime > 0 && f.lastUpdateTime != f.firstInstallTime) {
            meta.addView(metaRow("Updated", df.format(new Date(f.lastUpdateTime))));
        }
        meta.addView(metaRow("Home icon", f.hasLauncherIcon ? "Visible" : "No launcher shortcut"));
        if (f.debuggable) {
            meta.addView(metaRow("Build flag", "Debuggable (unusual for consumer apps)"));
        }
        body.addView(meta, margin(0, 12, 0, 14));

        // Risk Signals
        if (!f.assessment.signals.isEmpty()) {
            body.addView(sectionLabel("SIGNALS DETECTED (" + f.assessment.signals.size() + ")"), margin(0, 0, 0, 6));
            for (RiskAnalyzer.RiskSignal s : f.assessment.signals) {
                LinearLayout sc = borderedCard(severityBg(s.severity), Color.TRANSPARENT, dp(12));
                sc.setPadding(dp(12), dp(10), dp(12), dp(10));
                sc.addView(text(s.title, 13, severityFg(s.severity), true));
                TextView d = text(s.detail, 12, INK, false);
                d.setLineSpacing(dp(2), 1f);
                sc.addView(d, margin(0, 3, 0, 0));
                body.addView(sc, margin(0, 0, 0, 7));
            }
        }

        // Granted sensitive permissions
        if (!f.assessment.grantedSensitive.isEmpty()) {
            body.addView(sectionLabel("GRANTED SENSITIVE PERMISSIONS (" + f.assessment.grantedSensitive.size() + ")"),
                    margin(0, 8, 0, 6));
            for (RiskAnalyzer.PermissionInfo p : f.assessment.grantedSensitive) {
                LinearLayout pc = new LinearLayout(this);
                pc.setOrientation(LinearLayout.VERTICAL);
                pc.addView(text(p.label, 13, INK, true));
                pc.addView(text(p.explanation, 12, MUTED, false), margin(0, 1, 0, 0));
                body.addView(pc, margin(2, 0, 0, 7));
            }
        }

        // Declared high-risk permissions
        if (!f.assessment.declaredHighRisk.isEmpty()) {
            body.addView(sectionLabel("DECLARED IN MANIFEST (" + f.assessment.declaredHighRisk.size() + ")"),
                    margin(0, 8, 0, 4));
            body.addView(text(
                    "Android hides the live on/off toggle for some special permissions from other apps. Review these inside App Settings if unsure.",
                    11, SUBTLE, false), margin(0, 0, 0, 6));
            for (RiskAnalyzer.PermissionInfo p : f.assessment.declaredHighRisk) {
                LinearLayout pc = new LinearLayout(this);
                pc.setOrientation(LinearLayout.VERTICAL);
                pc.addView(text(p.label, 13, INK, true));
                pc.addView(text(p.explanation, 12, MUTED, false), margin(0, 1, 0, 0));
                body.addView(pc, margin(2, 0, 0, 6));
            }
        }

        // Signing cert SHA-256
        body.addView(sectionLabel("SIGNING CERTIFICATE SHA-256"), margin(0, 10, 0, 4));
        TextView fp = text(f.certSha256, 11, MUTED, false);
        fp.setTypeface(Typeface.MONOSPACE);
        fp.setTextIsSelectable(true);
        body.addView(fp, margin(0, 0, 0, 6));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(sv)
                .setPositiveButton("Open app settings", (d, w) -> openAppSettings(f.packageName))
                .setNeutralButton("Copy details", (d, w) -> copyToClipboard(
                        "ClearCheck App Info",
                        f.appName + " (" + f.packageName + ")\nSource: " + f.installerLabel
                                + "\nScore: " + f.assessment.score + "/100 (" + f.assessment.severity.label + ")"
                                + "\nSHA-256: " + f.certSha256))
                .setNegativeButton("Close", null)
                .create();
        dialog.show();
    }

    private View metaRow(String key, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView k = text(key, 12, MUTED, false);
        row.addView(k, new LinearLayout.LayoutParams(dp(86), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = text(value, 12, INK, true);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(4);
        row.setLayoutParams(lp);
        return row;
    }

    private void loadAppIconAsync(ImageView target, String packageName) {
        target.setTag(packageName);
        Drawable cached = iconCache.get(packageName);
        if (cached != null) {
            target.setImageDrawable(cached);
            return;
        }
        target.setImageResource(R.drawable.ic_brand_shield);
        PackageManager pm = getPackageManager();
        iconExecutor.execute(() -> {
            Drawable loaded = SecurityAuditScanner.loadIconSafely(pm, packageName);
            if (loaded == null) {
                return;
            }
            iconCache.put(packageName, loaded);
            mainHandler.post(() -> {
                if (packageName.equals(target.getTag())) {
                    target.setImageDrawable(loaded);
                }
            });
        });
    }

    // -------------------------------------------------------------------------
    // Guide Tab
    // -------------------------------------------------------------------------

    private void renderGuideTab() {
        pageContainer.addView(text("Guide & Limits", 22, INK, true), margin(0, 2, 0, 6));
        pageContainer.addView(text(
                "How to interpret results honestly and clean up suspicious apps safely.",
                14, MUTED, false), margin(0, 0, 0, 16));

        // Scope comparison
        LinearLayout canCard = borderedCard(WHITE, BORDER, dp(16));
        canCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        canCard.addView(pill("WHAT CLEARCHECK CHECKS", TEAL, TEAL_SOFT), wrap());
        canCard.addView(bulletList(Arrays.asList(
                "Granted sensitive permissions (SMS, call log, mic, camera, background location, contacts).",
                "Risky combinations (e.g., SMS read + internet, accessibility + overlay, hidden icon + sensitive access).",
                "Active Accessibility services & active Device Admins (often abused by spyware/stalkerware).",
                "Install source (Play Store / trusted store vs. sideloaded/unknown) and debuggable flag.",
                "App signing certificate SHA-256 fingerprint, install date, and key device security settings.")),
                margin(0, 10, 0, 0));
        pageContainer.addView(canCard, margin(0, 0, 0, 12));

        LinearLayout cannotCard = borderedCard(WHITE, BORDER, dp(16));
        cannotCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        cannotCard.addView(pill("WHAT ANDROID KEEPS HIDDEN", AMBER, AMBER_SOFT), wrap());
        cannotCard.addView(bulletList(Arrays.asList(
                "Private data, network traffic, or hidden code inside other apps.",
                "Advanced nation-state or zero-day spyware.",
                "Whether a sensitive permission is genuinely needed (e.g., WhatsApp uses mic/contacts legitimately).",
                "Live toggles for special app-ops like Draw Over Apps or Install Unknown Apps.")),
                margin(0, 10, 0, 0));
        pageContainer.addView(cannotCard, margin(0, 0, 0, 16));

        // Removal guide
        pageContainer.addView(sectionLabel("IF YOU FIND A SUSPICIOUS APP"), margin(2, 0, 0, 8));
        LinearLayout steps = borderedCard(WHITE, BORDER, dp(16));
        steps.setPadding(dp(16), dp(14), dp(16), dp(14));
        steps.addView(stepRow("1", "Check Device Admin first",
                "If an app won't uninstall, disable it under Settings → Security → Device admin apps."));
        steps.addView(stepRow("2", "Turn off Accessibility access",
                "Open Settings → Accessibility and disable any downloaded app you don't recognize."));
        steps.addView(stepRow("3", "Uninstall in Safe Mode if needed",
                "Hold the power button, tap-and-hold \"Power off\", and restart into Safe Mode to remove stubborn apps."));
        steps.addView(stepRow("4", "Run Google Play Protect",
                "Open Google Play Store → Profile icon → Play Protect → Scan."));
        steps.addView(stepRow("5", "Rotate passwords from a clean device",
                "If you suspect spying, change your Google, banking, and email passwords and turn on 2FA."));
        pageContainer.addView(steps, margin(0, 0, 0, 16));

        // Quick settings buttons
        pageContainer.addView(sectionLabel("ANDROID SETTINGS SHORTCUTS"), margin(2, 0, 0, 8));
        LinearLayout shortcuts = borderedCard(WHITE, BORDER, dp(16));
        shortcuts.setPadding(dp(12), dp(8), dp(12), dp(8));
        shortcuts.addView(shortcutRow("Security & Play Protect",
                () -> openSettingsIntent(new Intent(Settings.ACTION_SECURITY_SETTINGS))));
        shortcuts.addView(shortcutRow("Accessibility Services",
                () -> openSettingsIntent(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        shortcuts.addView(shortcutRow("Privacy Settings",
                () -> openSettingsIntent(new Intent(Settings.ACTION_PRIVACY_SETTINGS))));
        shortcuts.addView(shortcutRow("All Installed Apps",
                () -> openSettingsIntent(new Intent(Settings.ACTION_APPLICATION_SETTINGS))));
        pageContainer.addView(shortcuts, margin(0, 0, 0, 16));

        // Personal safety note
        LinearLayout safety = borderedCard(AMBER_SOFT, Color.TRANSPARENT, dp(16));
        safety.setPadding(dp(15), dp(14), dp(15), dp(14));
        safety.addView(text("Personal safety note", 14, AMBER, true));
        TextView sBody = text(
                "If you think someone you know installed stalkerware with physical access to your phone, removing it right away can alert them. Consider getting guidance first from Coalition Against Stalkerware (stopstalkerware.org) using a separate, trusted device.",
                12, INK, false);
        sBody.setLineSpacing(dp(2.5f), 1f);
        safety.addView(sBody, margin(0, 5, 0, 0));
        pageContainer.addView(safety, margin(0, 0, 0, 8));
    }

    private View bulletList(List<String> items) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        for (String item : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(text("•", 13, MUTED, true), new LinearLayout.LayoutParams(dp(14), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView body = text(item, 13, MUTED, false);
            body.setLineSpacing(dp(2), 1f);
            row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            box.addView(row, margin(0, 0, 0, 6));
        }
        return box;
    }

    private View stepRow(String num, String title, String detail) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView badge = new TextView(this);
        badge.setText(num);
        badge.setTextSize(12);
        badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badge.setTextColor(TEAL);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(borderedShape(TEAL_SOFT, Color.TRANSPARENT, dp(12)));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        bLp.topMargin = dp(2);
        row.addView(badge, bLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 14, INK, true));
        TextView d = text(detail, 12, MUTED, false);
        d.setLineSpacing(dp(2), 1f);
        col.addView(d, margin(0, 2, 0, 0));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cLp.leftMargin = dp(11);
        row.addView(col, cLp);
        return wrapWithMargin(row, 0, 0, 0, 11);
    }

    private View shortcutRow(String label, Runnable onClick) {
        Button btn = quietButton(label + "  →");
        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btn.setPadding(dp(4), 0, dp(4), 0);
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    // -------------------------------------------------------------------------
    // System Actions & Helpers
    // -------------------------------------------------------------------------

    private void openAppSettings(String packageName) {
        refreshAfterSettings = true;
        Intent intent = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + packageName));
        openSettingsIntent(intent);
    }

    private void openSettingsIntent(Intent intent) {
        refreshAfterSettings = true;
        try {
            if (intent.resolveActivity(getPackageManager()) != null) {
                startActivity(intent);
            } else {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        } catch (RuntimeException ex) {
            Toast.makeText(this, "Could not open that Settings screen on this device.", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareReport(SecurityAuditScanner.ScanResult result) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "ClearCheck Local Security Audit Report");
        send.putExtra(Intent.EXTRA_TEXT, SecurityAuditScanner.buildTextReport(result));
        try {
            startActivity(Intent.createChooser(send, "Share local audit report"));
        } catch (RuntimeException ex) {
            Toast.makeText(this, "No app available to share this report.", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyToClipboard(String label, String content) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, content));
            Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show();
        }
    }

    private int readGlobalInt(String key) {
        try {
            return Settings.Global.getInt(getContentResolver(), key, 0);
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static String filterLabel(Filter f) {
        switch (f) {
            case HIGH: return "High signal";
            case SIDELOADED: return "Sideloaded";
            case SPECIAL: return "Special access";
            case USER: return "All user";
            case SYSTEM: return "System";
            case FLAGGED:
            default: return "Needs review";
        }
    }

    private static String sortLabel(SortMode m) {
        switch (m) {
            case RECENT: return "Recent";
            case NAME: return "Name";
            case RISK:
            default: return "Risk";
        }
    }

    private static int severityFg(RiskAnalyzer.Severity s) {
        switch (s) {
            case HIGH: return CRIMSON;
            case REVIEW: return AMBER;
            case ROUTINE:
            default: return TEAL;
        }
    }

    private static int severityBg(RiskAnalyzer.Severity s) {
        switch (s) {
            case HIGH: return CRIMSON_SOFT;
            case REVIEW: return AMBER_SOFT;
            case ROUTINE:
            default: return TEAL_SOFT;
        }
    }

    // -------------------------------------------------------------------------
    // UI Primitive Helpers
    // -------------------------------------------------------------------------

    private LinearLayout borderedCard(int fill, int stroke, int radiusPx) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(borderedShape(fill, stroke, radiusPx));
        return card;
    }

    private GradientDrawable borderedShape(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (stroke != Color.TRANSPARENT) {
            d.setStroke(Math.max(1, dp(1)), stroke);
        }
        return d;
    }

    private Drawable ripple(int fill, int radiusPx) {
        GradientDrawable content = borderedShape(fill, Color.TRANSPARENT, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(28, 23, 107, 91)), content,
                borderedShape(WHITE, Color.TRANSPARENT, radiusPx));
    }

    private Drawable rippleBordered(int fill, int stroke, int radiusPx) {
        GradientDrawable content = borderedShape(fill, stroke, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(Color.argb(24, 23, 107, 91)), content,
                borderedShape(WHITE, Color.TRANSPARENT, radiusPx));
    }

    private TextView sectionLabel(String label) {
        TextView tv = text(label, 11, TEAL, true);
        tv.setLetterSpacing(0.08f);
        return tv;
    }

    private TextView pill(String label, int fg, int bg) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(10);
        tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tv.setTextColor(fg);
        tv.setLetterSpacing(0.04f);
        tv.setPadding(dp(9), dp(4), dp(9), dp(4));
        tv.setBackground(borderedShape(bg, Color.TRANSPARENT, dp(12)));
        return tv;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return tv;
    }

    private Button primaryButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(WHITE);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(ripple(TEAL, dp(12)));
        return b;
    }

    private Button secondaryButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(TEAL);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(ripple(TEAL_SOFT, dp(12)));
        return b;
    }

    private Button smallPillButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(12);
        b.setTextColor(INK);
        b.setAllCaps(false);
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setStateListAnimator(null);
        b.setBackground(rippleBordered(SLATE_SOFT, BORDER, dp(16)));
        return b;
    }

    private Button quietButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(TEAL);
        b.setAllCaps(false);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setStateListAnimator(null);
        b.setBackground(ripple(Color.TRANSPARENT, dp(10)));
        return b;
    }

    private View spacer(int widthDp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp), 1));
        return v;
    }

    private LinearLayout.LayoutParams margin(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private LinearLayout.LayoutParams matchHeight(int heightDp) {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private View wrapWithMargin(View view, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        view.setLayoutParams(lp);
        return view;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class DeviceCheck {
        final String title;
        final String badge;
        final boolean alert;
        final String detail;
        final String actionLabel;
        final Runnable action;

        DeviceCheck(String title, String badge, boolean alert, String detail, String actionLabel, Runnable action) {
            this.title = title;
            this.badge = badge;
            this.alert = alert;
            this.detail = detail;
            this.actionLabel = actionLabel;
            this.action = action;
        }
    }
}
