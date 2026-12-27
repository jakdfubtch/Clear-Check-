package com.clearcheck;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int INK = Color.rgb(28, 45, 42);
    private static final int MUTED = Color.rgb(99, 115, 110);
    private static final int GREEN = Color.rgb(23, 107, 91);
    private static final int PAGE = Color.rgb(245, 247, 246);
    private static final int WHITE = Color.WHITE;

    private final ExecutorService scanExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private LinearLayout content;
    private LinearLayout deviceChecksContent;
    private TextView scanStatus;
    private Button scanButton;
    private boolean refreshAfterSettings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(PAGE);
        getWindow().setNavigationBarColor(PAGE);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setFitsSystemWindows(true);
        scrollView.setBackgroundColor(PAGE);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22), dp(24), dp(22), dp(32));
        scrollView.addView(content);
        setContentView(scrollView);
        renderHeader();
        renderDeviceChecks();
        renderAppSection();
        runScan();
    }

    @Override
    protected void onDestroy() {
        scanExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (deviceChecksContent != null) {
            refreshDeviceChecks();
        }
        if (refreshAfterSettings) {
            refreshAfterSettings = false;
            runScan();
        }
    }

    private void renderHeader() {
        TextView brand = text("CLEARCHECK  /  PERSONAL SECURITY", 12, GREEN, true);
        content.addView(brand, margin(0, 4, 0, 22));

        TextView title = text("A clearer view of your phone.", 30, INK, true);
        content.addView(title, margin(0, 0, 0, 9));

        TextView intro = text(
                "Review app permissions and a few important device settings. Findings are saved nowhere and stay on this phone.",
                15, MUTED, false);
        intro.setLineSpacing(dp(3), 1f);
        content.addView(intro, margin(0, 0, 0, 22));

        LinearLayout notice = card();
        TextView noticeTitle = text("A helpful check, not an antivirus scan", 15, INK, true);
        TextView noticeBody = text(
                "Android limits what apps can inspect. A permission is not proof of abuse, and this audit cannot detect all malware or spyware.",
                13, MUTED, false);
        noticeBody.setLineSpacing(dp(3), 1f);
        notice.addView(noticeTitle);
        notice.addView(noticeBody, margin(0, 7, 0, 0));
        content.addView(notice, margin(0, 0, 0, 22));
    }

    private void renderDeviceChecks() {
        sectionTitle("DEVICE CHECK");
        TextView deviceDescription = text(
                "A few settings worth reviewing. You can change them in Android Settings.",
                14, MUTED, false);
        content.addView(deviceDescription, margin(0, 0, 0, 12));

        deviceChecksContent = new LinearLayout(this);
        deviceChecksContent.setOrientation(LinearLayout.VERTICAL);
        content.addView(deviceChecksContent);
        refreshDeviceChecks();

        Button settingsButton = button("Open security settings");
        settingsButton.setOnClickListener(view -> openSecuritySettings());
        content.addView(settingsButton, margin(0, 1, 0, 27));
    }

    private void refreshDeviceChecks() {
        deviceChecksContent.removeAllViews();
        for (DeviceCheck check : getDeviceChecks()) {
            LinearLayout row = card();
            TextView status = text(
                    check.review ? "REVIEW" : "OK",
                    11,
                    check.review ? Color.rgb(150, 91, 24) : GREEN,
                    true);
            row.addView(status, margin(0, 0, 0, 7));
            row.addView(text(check.title, 16, INK, true));
            TextView explanation = text(check.detail, 13, MUTED, false);
            explanation.setLineSpacing(dp(2), 1f);
            row.addView(explanation, margin(0, 5, 0, 0));
            deviceChecksContent.addView(row, margin(0, 0, 0, 9));
        }
    }

    private void openSecuritySettings() {
        refreshAfterSettings = true;
        startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
    }

    private List<DeviceCheck> getDeviceChecks() {
        KeyguardManager keyguardManager = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        boolean hasScreenLock = keyguardManager != null && keyguardManager.isDeviceSecure();
        boolean developerOptions = Settings.Global.getInt(
                getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
        boolean usbDebugging = Settings.Global.getInt(
                getContentResolver(), Settings.Global.ADB_ENABLED, 0) != 0;

        return Arrays.asList(
                new DeviceCheck(
                        "Screen lock",
                        hasScreenLock ? "A secure screen lock is set." : "No secure screen lock was detected. Consider setting a PIN, pattern, or password.",
                        !hasScreenLock),
                new DeviceCheck(
                        "USB debugging",
                        usbDebugging ? "USB debugging is on. Turn it off when you are not actively using it." : "USB debugging is off.",
                        usbDebugging),
                new DeviceCheck(
                        "Developer options",
                        developerOptions
                                ? "Developer options are enabled. This is not a vulnerability by itself; disable options you do not use."
                                : "Developer options are not enabled.",
                        false),
                new DeviceCheck(
                        "Android security update",
                        "Installed security patch: " + Build.VERSION.SECURITY_PATCH + ". Check Android Settings for available updates.",
                        false));
    }

    private void renderAppSection() {
        sectionTitle("APP PERMISSIONS");
        TextView description = text(
                "Apps with selected sensitive permissions currently granted. These permissions may be needed for legitimate features.",
                14, MUTED, false);
        content.addView(description, margin(0, 0, 0, 14));

        LinearLayout scanControls = new LinearLayout(this);
        scanControls.setGravity(Gravity.CENTER_VERTICAL);
        scanControls.setOrientation(LinearLayout.HORIZONTAL);
        scanStatus = text("Preparing your local scan...", 13, MUTED, false);
        scanControls.addView(scanStatus, new LinearLayout.LayoutParams(0, dp(48), 1f));
        scanButton = button("Scan again");
        scanButton.setOnClickListener(view -> runScan());
        scanControls.addView(scanButton, wrap());
        content.addView(scanControls, margin(0, 0, 0, 11));
    }

    private void runScan() {
        scanButton.setEnabled(false);
        scanStatus.setText("Checking installed apps on this device...");
        scanExecutor.execute(() -> {
            try {
                SecurityAuditScanner.ScanResult result = SecurityAuditScanner.scan(this);
                mainHandler.post(() -> showScanResults(result));
            } catch (SecurityException exception) {
                mainHandler.post(() -> showScanError(
                        "Android did not allow the installed-app check. Review package visibility settings."));
            }
        });
    }

    private void showScanError(String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        scanStatus.setText(message);
        scanButton.setEnabled(true);
    }

    private void showScanResults(SecurityAuditScanner.ScanResult result) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        scanStatus.setText(result.findings.size() + " apps to review  |  "
                + result.appsChecked + " apps checked"
                + (result.uninspectedApps > 0
                ? "  |  " + result.uninspectedApps + " changed during scan"
                : ""));
        scanButton.setEnabled(true);

        int firstAppIndex = content.indexOfChild((View) scanStatus.getParent()) + 1;
        while (content.getChildCount() > firstAppIndex) {
            content.removeViewAt(firstAppIndex);
        }

        if (result.findings.isEmpty()) {
            LinearLayout emptyCard = card();
            emptyCard.addView(text("No selected sensitive permissions found.", 16, INK, true));
            emptyCard.addView(text(
                    "This does not certify that every app is safe. You can still review Android's security settings and keep your device updated.",
                    13, MUTED, false), margin(0, 7, 0, 0));
            content.addView(emptyCard, margin(0, 0, 0, 12));
            return;
        }

        for (SecurityAuditScanner.AppFinding finding : result.findings) {
            LinearLayout appCard = card();
            String appType = finding.systemApp ? "System app" : "Installed app";
            appCard.addView(text(finding.appName, 16, INK, true));
            appCard.addView(text(appType + "  /  " + finding.packageName, 11, MUTED, false),
                    margin(0, 4, 0, 8));
            appCard.addView(text(joinPermissions(finding.permissions), 13, MUTED, false));
            Button detailsButton = button("Review app settings");
            detailsButton.setOnClickListener(view -> openAppSettings(finding.packageName));
            appCard.addView(detailsButton, margin(0, 10, 0, 0));
            content.addView(appCard, margin(0, 0, 0, 9));
        }
    }

    private void openAppSettings(String packageName) {
        refreshAfterSettings = true;
        Intent intent = new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + packageName));
        startActivity(intent);
    }

    private String joinPermissions(List<String> permissions) {
        StringBuilder result = new StringBuilder();
        for (String permission : permissions) {
            if (result.length() > 0) {
                result.append("  /  ");
            }
            result.append(permission);
        }
        return result.toString();
    }

    private void sectionTitle(String title) {
        content.addView(text(title, 12, GREEN, true), margin(0, 0, 0, 7));
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(15), dp(16), dp(15));
        card.setBackground(background(WHITE, dp(18)));
        return card;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) {
            text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return text;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(13);
        button.setTextColor(GREEN);
        button.setAllCaps(false);
        button.setMinHeight(dp(44));
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackground(background(Color.rgb(228, 240, 236), dp(14)));
        return button;
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private LinearLayout.LayoutParams margin(int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private static final class DeviceCheck {
        final String title;
        final String detail;
        final boolean review;

        DeviceCheck(String title, String detail, boolean review) {
            this.title = title;
            this.detail = detail;
            this.review = review;
        }
    }
}
