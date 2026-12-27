package com.clearcheck;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure Java risk-signal scoring engine for installed Android apps.
 *
 * <p>Important: sensitive permissions and privileged capabilities are risk
 * <em>signals</em>, not proof that an app is malicious.
 */
final class RiskAnalyzer {
    enum Severity {
        ROUTINE("Routine", 0),
        REVIEW("Review", 1),
        HIGH("High signal", 2);

        final String label;
        final int rank;

        Severity(String label, int rank) {
            this.label = label;
            this.rank = rank;
        }
    }

    enum Category {
        MESSAGES("Messages & Calls"),
        AUDIO_CAMERA("Camera & Microphone"),
        LOCATION("Location"),
        PERSONAL_DATA("Contacts & Calendar"),
        FILES_SENSORS("Files & Sensors"),
        SPECIAL("Special Capabilities"),
        NETWORK_BG("Network & Background");

        final String label;

        Category(String label) {
            this.label = label;
        }
    }

    static final class PermissionInfo {
        final String name;
        final String label;
        final String explanation;
        final Category category;
        final int grantedWeight;
        final int declaredWeight;
        final boolean runtimeSensitive;

        PermissionInfo(
                String name,
                String label,
                String explanation,
                Category category,
                int grantedWeight,
                int declaredWeight,
                boolean runtimeSensitive) {
            this.name = name;
            this.label = label;
            this.explanation = explanation;
            this.category = category;
            this.grantedWeight = grantedWeight;
            this.declaredWeight = declaredWeight;
            this.runtimeSensitive = runtimeSensitive;
        }
    }

    static final class RiskSignal {
        final String title;
        final String detail;
        final Severity severity;
        final int scoreBonus;

        RiskSignal(String title, String detail, Severity severity, int scoreBonus) {
            this.title = title;
            this.detail = detail;
            this.severity = severity;
            this.scoreBonus = scoreBonus;
        }
    }

    static final class AppMetricsInput {
        final boolean systemApp;
        final boolean updatedSystemApp;
        final boolean sideloaded;
        final boolean hasLauncherIcon;
        final boolean debuggable;
        final boolean accessibilityEnabled;
        final boolean accessibilityCanReadScreen;
        final boolean accessibilityCanPerformGestures;
        final boolean deviceAdminActive;
        final boolean notificationListenerEnabled;
        final int targetSdkVersion;
        final Set<String> grantedPermissions;
        final Set<String> declaredPermissions;

        AppMetricsInput(
                boolean systemApp,
                boolean updatedSystemApp,
                boolean sideloaded,
                boolean hasLauncherIcon,
                boolean debuggable,
                boolean accessibilityEnabled,
                boolean accessibilityCanReadScreen,
                boolean accessibilityCanPerformGestures,
                boolean deviceAdminActive,
                boolean notificationListenerEnabled,
                int targetSdkVersion,
                Set<String> grantedPermissions,
                Set<String> declaredPermissions) {
            this.systemApp = systemApp;
            this.updatedSystemApp = updatedSystemApp;
            this.sideloaded = sideloaded;
            this.hasLauncherIcon = hasLauncherIcon;
            this.debuggable = debuggable;
            this.accessibilityEnabled = accessibilityEnabled;
            this.accessibilityCanReadScreen = accessibilityCanReadScreen;
            this.accessibilityCanPerformGestures = accessibilityCanPerformGestures;
            this.deviceAdminActive = deviceAdminActive;
            this.notificationListenerEnabled = notificationListenerEnabled;
            this.targetSdkVersion = targetSdkVersion;
            this.grantedPermissions = grantedPermissions;
            this.declaredPermissions = declaredPermissions;
        }
    }

    static final class Assessment {
        final int score;
        final Severity severity;
        final List<RiskSignal> signals;
        final List<PermissionInfo> grantedSensitive;
        final List<PermissionInfo> declaredHighRisk;

        Assessment(
                int score,
                Severity severity,
                List<RiskSignal> signals,
                List<PermissionInfo> grantedSensitive,
                List<PermissionInfo> declaredHighRisk) {
            this.score = score;
            this.severity = severity;
            this.signals = signals;
            this.grantedSensitive = grantedSensitive;
            this.declaredHighRisk = declaredHighRisk;
        }
    }

    private static final Map<String, PermissionInfo> PERMISSIONS = buildCatalog();
    private static final Map<String, String> KNOWN_STORES = buildKnownStores();

    private RiskAnalyzer() {}

    static Map<String, PermissionInfo> catalog() {
        return Collections.unmodifiableMap(PERMISSIONS);
    }

    static PermissionInfo describePermission(String name) {
        return PERMISSIONS.get(name);
    }

    static boolean isKnownStore(String installerPackage) {
        if (installerPackage == null || installerPackage.trim().isEmpty()) {
            return false;
        }
        return KNOWN_STORES.containsKey(installerPackage.trim());
    }

    static String formatInstallerLabel(String installerPackage, boolean systemApp, boolean updatedSystemApp) {
        if (installerPackage != null && !installerPackage.trim().isEmpty()) {
            String known = KNOWN_STORES.get(installerPackage.trim());
            if (known != null) {
                return known;
            }
            if (systemApp && !updatedSystemApp) {
                return "Preinstalled system";
            }
            return "Other source (" + installerPackage + ")";
        }
        if (systemApp) {
            return updatedSystemApp ? "System app (updated)" : "Preinstalled system";
        }
        return "Unknown / sideloaded";
    }

    static boolean isSideloaded(String installerPackage, boolean systemApp) {
        if (systemApp) {
            return false;
        }
        return !isKnownStore(installerPackage);
    }

    static Assessment evaluate(AppMetricsInput input) {
        List<PermissionInfo> grantedSensitive = new ArrayList<>();
        List<PermissionInfo> declaredHighRisk = new ArrayList<>();
        List<RiskSignal> signals = new ArrayList<>();

        int score = 0;

        for (PermissionInfo info : PERMISSIONS.values()) {
            boolean isGranted = input.grantedPermissions.contains(info.name);
            boolean isDeclared = input.declaredPermissions.contains(info.name);

            if (info.runtimeSensitive && isGranted) {
                grantedSensitive.add(info);
                score += input.systemApp ? Math.max(1, info.grantedWeight / 3) : info.grantedWeight;
            } else if (!info.runtimeSensitive && isDeclared) {
                declaredHighRisk.add(info);
                score += input.systemApp ? Math.max(0, info.declaredWeight / 3) : info.declaredWeight;
            }
        }

        boolean hasInternet = input.declaredPermissions.contains("android.permission.INTERNET");
        boolean hasBoot = input.declaredPermissions.contains("android.permission.RECEIVE_BOOT_COMPLETED");
        boolean hasOverlay = input.declaredPermissions.contains("android.permission.SYSTEM_ALERT_WINDOW");
        boolean hasInstallPkgs = input.declaredPermissions.contains("android.permission.REQUEST_INSTALL_PACKAGES");
        boolean hasUsageStats = input.declaredPermissions.contains("android.permission.PACKAGE_USAGE_STATS");
        boolean hasManageStorage = input.declaredPermissions.contains("android.permission.MANAGE_EXTERNAL_STORAGE");
        boolean hasSmsRead = input.grantedPermissions.contains("android.permission.READ_SMS")
                || input.grantedPermissions.contains("android.permission.RECEIVE_SMS");
        boolean hasSmsSend = input.grantedPermissions.contains("android.permission.SEND_SMS");
        boolean hasCallLog = input.grantedPermissions.contains("android.permission.READ_CALL_LOG")
                || input.grantedPermissions.contains("android.permission.WRITE_CALL_LOG");
        boolean hasBgLocation = input.grantedPermissions.contains("android.permission.ACCESS_BACKGROUND_LOCATION");
        boolean hasMic = input.grantedPermissions.contains("android.permission.RECORD_AUDIO");
        boolean hasCamera = input.grantedPermissions.contains("android.permission.CAMERA");
        boolean hasContacts = input.grantedPermissions.contains("android.permission.READ_CONTACTS");
        boolean hasAnySensitiveGranted = !grantedSensitive.isEmpty();

        // Active privileged capabilities
        if (input.accessibilityEnabled) {
            int bonus = input.systemApp ? 12 : (input.accessibilityCanReadScreen ? 32 : 24);
            String capNote = input.accessibilityCanReadScreen
                    ? " This service can read text and screen content from other apps."
                    : "";
            if (input.accessibilityCanPerformGestures) {
                capNote += " It can also perform taps and swipes on your behalf.";
            }
            signals.add(new RiskSignal(
                    "Accessibility service is active",
                    "Enabled accessibility services have very broad control over Android." + capNote
                            + " Only keep services on if you recognize and trust the app.",
                    input.systemApp ? Severity.REVIEW : Severity.HIGH,
                    bonus));
            score += bonus;
        }

        if (input.deviceAdminActive) {
            int bonus = input.systemApp ? 10 : 28;
            signals.add(new RiskSignal(
                    "Active Device Admin",
                    "Device Admin apps can enforce lock policies and prevent normal uninstallation. "
                            + "Remove admin access in Settings before uninstalling if unrecognized.",
                    input.systemApp ? Severity.REVIEW : Severity.HIGH,
                    bonus));
            score += bonus;
        }

        if (input.notificationListenerEnabled) {
            int bonus = input.systemApp ? 6 : 18;
            signals.add(new RiskSignal(
                    "Notification access enabled",
                    "This app can read incoming notifications, including message previews and one-time login codes.",
                    input.systemApp ? Severity.ROUTINE : Severity.REVIEW,
                    bonus));
            score += bonus;
        }

        // High-risk combinations (non-system apps prioritized to reduce system noise)
        if (!input.systemApp) {
            if (input.accessibilityEnabled && hasOverlay) {
                signals.add(new RiskSignal(
                        "Accessibility + screen overlay combo",
                        "Active accessibility control combined with overlay permission is commonly abused "
                                + "by banking trojans to draw fake login screens or intercept taps.",
                        Severity.HIGH,
                        22));
                score += 22;
            }

            if (hasSmsRead && hasInternet) {
                signals.add(new RiskSignal(
                        "Can read SMS and access the internet",
                        "Apps with SMS read access and network access can receive or forward two-factor "
                                + "login codes (OTPs). Confirm this is your messaging app or carrier tool.",
                        input.sideloaded ? Severity.HIGH : Severity.REVIEW,
                        input.sideloaded ? 26 : 12));
                score += input.sideloaded ? 26 : 12;
            }

            if (hasSmsSend && input.sideloaded) {
                signals.add(new RiskSignal(
                        "Sideloaded app can send SMS",
                        "A non-store app with SMS send permission could send premium texts or spread links silently.",
                        Severity.HIGH,
                        20));
                score += 20;
            }

            if (hasBgLocation && (hasMic || hasCallLog || hasSmsRead || hasCamera)) {
                signals.add(new RiskSignal(
                        "Background tracking & surveillance combo",
                        "Combines always-on location with microphone, camera, call history, or SMS access. "
                                + "Review whether this app truly requires continuous access.",
                        Severity.HIGH,
                        22));
                score += 22;
            }

            if (!input.hasLauncherIcon && (hasAnySensitiveGranted || input.accessibilityEnabled || input.deviceAdminActive)) {
                signals.add(new RiskSignal(
                        "No home-screen icon with sensitive access",
                        "This installed app has no launcher shortcut yet holds sensitive permissions or "
                                + "active special access. Some legitimate plugins work this way, but spyware also hides its icon.",
                        Severity.HIGH,
                        20));
                score += 20;
            }

            if (input.sideloaded) {
                int bonus = hasAnySensitiveGranted || input.accessibilityEnabled || input.deviceAdminActive ? 14 : 6;
                signals.add(new RiskSignal(
                        "Installed outside known app stores",
                        "No standard store installer (like Google Play or Galaxy Store) was recorded. "
                                + "Sideloaded apps bypass store screening — verify you intentionally installed it.",
                        hasAnySensitiveGranted ? Severity.REVIEW : Severity.ROUTINE,
                        bonus));
                score += bonus;
            }

            if (hasInstallPkgs && input.sideloaded) {
                signals.add(new RiskSignal(
                        "Sideloaded app can request APK installs",
                        "Apps outside known stores that declare install-packages permission can prompt "
                                + "you to install additional apps (dropper pattern).",
                        Severity.REVIEW,
                        14));
                score += 14;
            }

            if (input.debuggable && hasAnySensitiveGranted) {
                signals.add(new RiskSignal(
                        "Debuggable build with sensitive access",
                        "Consumer apps from stores are almost never shipped debuggable. This flag is "
                                + "common in test builds or modified/repackaged APKs.",
                        Severity.REVIEW,
                        16));
                score += 16;
            }

            if (hasUsageStats && hasInternet && input.sideloaded) {
                signals.add(new RiskSignal(
                        "Tracks app usage (sideloaded)",
                        "Declares usage-access permission alongside internet access from a non-store source.",
                        Severity.REVIEW,
                        10));
                score += 10;
            }

            if (hasManageStorage && input.sideloaded) {
                signals.add(new RiskSignal(
                        "Requests all-files access (sideloaded)",
                        "Broad storage access lets an app read photos, downloads, and documents across shared storage.",
                        Severity.REVIEW,
                        8));
                score += 8;
            }

            if (input.targetSdkVersion > 0 && input.targetSdkVersion < 28 && hasAnySensitiveGranted) {
                signals.add(new RiskSignal(
                        "Targets older Android version (API " + input.targetSdkVersion + ")",
                        "Older target SDKs may miss modern background and permission safeguards.",
                        Severity.REVIEW,
                        8));
                score += 8;
            }

            if (hasBoot && hasBgLocation && hasContacts && !hasMic && !hasSmsRead) {
                signals.add(new RiskSignal(
                        "Persistent background location & contacts",
                        "Starts at reboot and has access to background location and contacts.",
                        Severity.REVIEW,
                        8));
                score += 8;
            }
        }

        // Cap score 0..100
        int cappedScore = Math.max(0, Math.min(100, score));

        Severity severity;
        boolean hasHighSignal = false;
        boolean hasReviewSignal = false;
        for (RiskSignal signal : signals) {
            if (signal.severity == Severity.HIGH) {
                hasHighSignal = true;
            } else if (signal.severity == Severity.REVIEW) {
                hasReviewSignal = true;
            }
        }

        if (hasHighSignal || (!input.systemApp && cappedScore >= 55)) {
            severity = Severity.HIGH;
        } else if (hasReviewSignal || (!input.systemApp && cappedScore >= 24)
                || (input.systemApp && (input.accessibilityEnabled || input.deviceAdminActive))) {
            severity = Severity.REVIEW;
        } else {
            severity = Severity.ROUTINE;
        }

        // Sort signals highest severity first
        signals.sort((a, b) -> {
            int cmp = Integer.compare(b.severity.rank, a.severity.rank);
            return cmp != 0 ? cmp : Integer.compare(b.scoreBonus, a.scoreBonus);
        });

        grantedSensitive.sort((a, b) -> Integer.compare(b.grantedWeight, a.grantedWeight));
        declaredHighRisk.sort((a, b) -> Integer.compare(b.declaredWeight, a.declaredWeight));

        return new Assessment(cappedScore, severity, signals, grantedSensitive, declaredHighRisk);
    }

    static String formatFingerprint(byte[] certBytes) {
        if (certBytes == null || certBytes.length == 0) {
            return "Unavailable";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < certBytes.length; i++) {
            if (i > 0) {
                sb.append(':');
            }
            sb.append(String.format(Locale.US, "%02X", certBytes[i] & 0xFF));
        }
        return sb.toString();
    }

    private static Map<String, String> buildKnownStores() {
        Map<String, String> stores = new HashMap<>();
        stores.put("com.android.vending", "Google Play");
        stores.put("com.sec.android.app.samsungapps", "Galaxy Store");
        stores.put("com.amazon.venezia", "Amazon Appstore");
        stores.put("org.fdroid.fdroid", "F-Droid");
        stores.put("org.fdroid.basic", "F-Droid Basic");
        stores.put("com.aurora.store", "Aurora Store");
        stores.put("com.huawei.appmarket", "AppGallery");
        stores.put("com.xiaomi.mipicks", "Xiaomi GetApps");
        stores.put("com.oppo.market", "OPPO App Market");
        stores.put("com.google.android.packageinstaller", "System Installer");
        return stores;
    }

    private static Map<String, PermissionInfo> buildCatalog() {
        Map<String, PermissionInfo> m = new LinkedHashMap<>();

        // Runtime sensitive permissions
        add(m, "android.permission.READ_SMS", "Read SMS",
                "Can read text messages including two-factor login codes.",
                Category.MESSAGES, 16, 0, true);
        add(m, "android.permission.RECEIVE_SMS", "Receive SMS",
                "Can intercept incoming text messages as they arrive.",
                Category.MESSAGES, 15, 0, true);
        add(m, "android.permission.SEND_SMS", "Send SMS",
                "Can send text messages, potentially incurring charges.",
                Category.MESSAGES, 15, 0, true);
        add(m, "android.permission.READ_CALL_LOG", "Read call history",
                "Can see who you called, received calls from, and when.",
                Category.MESSAGES, 14, 0, true);
        add(m, "android.permission.WRITE_CALL_LOG", "Edit call history",
                "Can alter or erase entries in your call log.",
                Category.MESSAGES, 12, 0, true);
        add(m, "android.permission.PROCESS_OUTGOING_CALLS", "Monitor outgoing calls",
                "Can see and redirect numbers you dial.",
                Category.MESSAGES, 12, 0, true);
        add(m, "android.permission.CALL_PHONE", "Place calls",
                "Can initiate phone calls without opening the dialer.",
                Category.MESSAGES, 8, 0, true);
        add(m, "android.permission.READ_PHONE_STATE", "Phone status",
                "Can check device/call state and active phone status.",
                Category.MESSAGES, 5, 0, true);
        add(m, "android.permission.READ_PHONE_NUMBERS", "Phone numbers",
                "Can read the device's phone numbers.",
                Category.MESSAGES, 6, 0, true);

        add(m, "android.permission.RECORD_AUDIO", "Microphone",
                "Can record audio through the phone's microphone.",
                Category.AUDIO_CAMERA, 14, 0, true);
        add(m, "android.permission.CAMERA", "Camera",
                "Can take photos and record video.",
                Category.AUDIO_CAMERA, 10, 0, true);

        add(m, "android.permission.ACCESS_BACKGROUND_LOCATION", "Background location",
                "Can track your location even when the app is closed.",
                Category.LOCATION, 16, 0, true);
        add(m, "android.permission.ACCESS_FINE_LOCATION", "Precise location",
                "Can determine your exact GPS location.",
                Category.LOCATION, 8, 0, true);
        add(m, "android.permission.ACCESS_COARSE_LOCATION", "Approximate location",
                "Can estimate your general neighborhood/city area.",
                Category.LOCATION, 3, 0, true);

        add(m, "android.permission.READ_CONTACTS", "Read contacts",
                "Can read names, phone numbers, and emails in your address book.",
                Category.PERSONAL_DATA, 8, 0, true);
        add(m, "android.permission.WRITE_CONTACTS", "Edit contacts",
                "Can add, modify, or delete contacts.",
                Category.PERSONAL_DATA, 7, 0, true);
        add(m, "android.permission.READ_CALENDAR", "Read calendar",
                "Can view your schedule, attendees, and event details.",
                Category.PERSONAL_DATA, 6, 0, true);
        add(m, "android.permission.WRITE_CALENDAR", "Edit calendar",
                "Can create or modify calendar events.",
                Category.PERSONAL_DATA, 5, 0, true);

        add(m, "android.permission.READ_EXTERNAL_STORAGE", "Read shared files",
                "Can read files stored in shared device storage.",
                Category.FILES_SENSORS, 5, 0, true);
        add(m, "android.permission.WRITE_EXTERNAL_STORAGE", "Write shared files",
                "Can modify files stored in shared device storage.",
                Category.FILES_SENSORS, 5, 0, true);
        add(m, "android.permission.READ_MEDIA_IMAGES", "Read photos",
                "Can access photos and images on your device.",
                Category.FILES_SENSORS, 4, 0, true);
        add(m, "android.permission.READ_MEDIA_VIDEO", "Read videos",
                "Can access video files on your device.",
                Category.FILES_SENSORS, 4, 0, true);
        add(m, "android.permission.READ_MEDIA_AUDIO", "Read audio files",
                "Can access audio recordings and music files.",
                Category.FILES_SENSORS, 4, 0, true);
        add(m, "android.permission.BODY_SENSORS", "Body sensors",
                "Can read health sensors such as heart rate.",
                Category.FILES_SENSORS, 5, 0, true);
        add(m, "android.permission.BODY_SENSORS_BACKGROUND", "Background body sensors",
                "Can read body sensors in the background.",
                Category.FILES_SENSORS, 10, 0, true);

        // Declared / special capabilities (Android restricts reading live AppOps state for other apps)
        add(m, "android.permission.BIND_ACCESSIBILITY_SERVICE", "Declares accessibility service",
                "Manifest declares an accessibility service. Check active status above or in Settings → Accessibility.",
                Category.SPECIAL, 0, 8, false);
        add(m, "android.permission.BIND_DEVICE_ADMIN", "Declares device admin",
                "Manifest declares a Device Admin receiver capable of blocking uninstall if activated.",
                Category.SPECIAL, 0, 7, false);
        add(m, "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", "Declares notification listener",
                "Can request access to read incoming notifications if enabled in Settings.",
                Category.SPECIAL, 0, 6, false);
        add(m, "android.permission.SYSTEM_ALERT_WINDOW", "Draw over other apps",
                "Can request permission to display floating windows or overlays on top of other apps.",
                Category.SPECIAL, 0, 6, false);
        add(m, "android.permission.REQUEST_INSTALL_PACKAGES", "Install other apps",
                "Can prompt you to install additional APK files on the device.",
                Category.SPECIAL, 0, 5, false);
        add(m, "android.permission.PACKAGE_USAGE_STATS", "Usage access",
                "Can request access to track which apps you open and for how long.",
                Category.SPECIAL, 0, 4, false);
        add(m, "android.permission.MANAGE_EXTERNAL_STORAGE", "All-files access",
                "Can request broad access to all files in shared storage.",
                Category.FILES_SENSORS, 0, 4, false);
        add(m, "android.permission.QUERY_ALL_PACKAGES", "Lists installed apps",
                "Declared broad package visibility to see all installed apps.",
                Category.SPECIAL, 0, 2, false);
        add(m, "android.permission.RECEIVE_BOOT_COMPLETED", "Starts at boot",
                "Declared receiver to run automatically after the phone restarts.",
                Category.NETWORK_BG, 0, 1, false);
        add(m, "android.permission.INTERNET", "Internet access",
                "Allowed to send and receive data over the network.",
                Category.NETWORK_BG, 0, 1, false);

        return m;
    }

    private static void add(
            Map<String, PermissionInfo> map,
            String name,
            String label,
            String explanation,
            Category category,
            int grantedWeight,
            int declaredWeight,
            boolean runtimeSensitive) {
        map.put(name, new PermissionInfo(name, label, explanation, category,
                grantedWeight, declaredWeight, runtimeSensitive));
    }

    static Set<String> setOf(String... items) {
        return new HashSet<>(Arrays.asList(items));
    }
}
