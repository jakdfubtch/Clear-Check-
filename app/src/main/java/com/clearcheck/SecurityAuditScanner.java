package com.clearcheck;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.security.MessageDigest;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class SecurityAuditScanner {
    private SecurityAuditScanner() {}

    static ScanResult scan(Context context) {
        PackageManager pm = context.getPackageManager();
        String selfPackage = context.getPackageName();

        // Collect active Accessibility Services (readable by normal apps)
        Map<String, AccessibilityMeta> activeAccessibility = readEnabledAccessibilityServices(context);

        // Collect active Device Admins (readable by normal apps)
        Set<String> activeAdmins = readActiveDeviceAdmins(context);

        // Collect Notification Listeners if Android permits reading the setting
        Set<String> activeNotificationListeners = readNotificationListeners(context);

        // Collect packages that expose a launcher icon
        Set<String> launcherPackages = readLauncherPackages(pm);

        List<ApplicationInfo> installedApps = pm.getInstalledApplications(PackageManager.GET_META_DATA);
        List<AppFinding> findings = new ArrayList<>();
        int uninspectedApps = 0;
        int highCount = 0;
        int reviewCount = 0;
        int sideloadedCount = 0;
        int userAppsCount = 0;

        for (ApplicationInfo app : installedApps) {
            if (selfPackage.equals(app.packageName)) {
                continue;
            }
            try {
                int flags = PackageManager.GET_PERMISSIONS;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    flags |= PackageManager.GET_SIGNING_CERTIFICATES;
                } else {
                    flags |= PackageManager.GET_SIGNATURES;
                }
                PackageInfo packageInfo = pm.getPackageInfo(app.packageName, flags);

                boolean isSystem = (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isUpdatedSystem = (app.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                boolean isDebuggable = (app.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
                if (!isSystem) {
                    userAppsCount++;
                }

                String installerPackage = readInstallerPackage(pm, app.packageName);
                boolean sideloaded = RiskAnalyzer.isSideloaded(installerPackage, isSystem);
                if (sideloaded) {
                    sideloadedCount++;
                }

                Set<String> grantedPerms = new HashSet<>();
                Set<String> declaredPerms = new HashSet<>();
                if (packageInfo.requestedPermissions != null) {
                    int flagLen = packageInfo.requestedPermissionsFlags != null
                            ? packageInfo.requestedPermissionsFlags.length
                            : 0;
                    for (int i = 0; i < packageInfo.requestedPermissions.length; i++) {
                        String perm = packageInfo.requestedPermissions[i];
                        if (perm == null) {
                            continue;
                        }
                        declaredPerms.add(perm);
                        if (i < flagLen && (packageInfo.requestedPermissionsFlags[i]
                                & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) {
                            grantedPerms.add(perm);
                        }
                    }
                }

                AccessibilityMeta accMeta = activeAccessibility.get(app.packageName);
                boolean accEnabled = accMeta != null;
                boolean adminActive = activeAdmins.contains(app.packageName);
                boolean notifListener = activeNotificationListeners.contains(app.packageName);
                boolean hasLauncher = launcherPackages.contains(app.packageName);

                RiskAnalyzer.Assessment assessment = RiskAnalyzer.evaluate(
                        new RiskAnalyzer.AppMetricsInput(
                                isSystem,
                                isUpdatedSystem,
                                sideloaded,
                                hasLauncher,
                                isDebuggable,
                                accEnabled,
                                accMeta != null && accMeta.canRetrieveWindowContent,
                                accMeta != null && accMeta.canPerformGestures,
                                adminActive,
                                notifListener,
                                app.targetSdkVersion,
                                grantedPerms,
                                declaredPerms));

                if (assessment.severity == RiskAnalyzer.Severity.HIGH) {
                    highCount++;
                } else if (assessment.severity == RiskAnalyzer.Severity.REVIEW) {
                    reviewCount++;
                }

                CharSequence labelSeq = app.loadLabel(pm);
                String appName = labelSeq != null ? labelSeq.toString() : app.packageName;
                String certSha256 = computeCertSha256(packageInfo);

                findings.add(new AppFinding(
                        appName,
                        app.packageName,
                        packageInfo.versionName != null ? packageInfo.versionName : "—",
                        RiskAnalyzer.formatInstallerLabel(installerPackage, isSystem, isUpdatedSystem),
                        installerPackage,
                        isSystem,
                        isUpdatedSystem,
                        sideloaded,
                        hasLauncher,
                        isDebuggable,
                        accEnabled,
                        accMeta != null && accMeta.canRetrieveWindowContent,
                        accMeta != null && accMeta.canPerformGestures,
                        adminActive,
                        notifListener,
                        app.targetSdkVersion,
                        packageInfo.firstInstallTime,
                        packageInfo.lastUpdateTime,
                        certSha256,
                        assessment));
            } catch (PackageManager.NameNotFoundException | RuntimeException exception) {
                uninspectedApps++;
            }
        }

        // Default sort: severity desc, score desc, user before system, name asc
        Collections.sort(findings, (a, b) -> {
            int sev = Integer.compare(b.assessment.severity.rank, a.assessment.severity.rank);
            if (sev != 0) return sev;
            int sc = Integer.compare(b.assessment.score, a.assessment.score);
            if (sc != 0) return sc;
            int sys = Boolean.compare(a.systemApp, b.systemApp);
            if (sys != 0) return sys;
            return a.appName.toLowerCase(Locale.ROOT).compareTo(b.appName.toLowerCase(Locale.ROOT));
        });

        int activeAccCount = 0;
        for (String pkg : activeAccessibility.keySet()) {
            if (!selfPackage.equals(pkg)) {
                activeAccCount++;
            }
        }

        return new ScanResult(
                findings,
                findings.size(),
                userAppsCount,
                highCount,
                reviewCount,
                sideloadedCount,
                activeAccCount,
                activeAdmins.size(),
                uninspectedApps,
                System.currentTimeMillis());
    }

    static Drawable loadIconSafely(PackageManager pm, String packageName) {
        try {
            return pm.getApplicationIcon(packageName);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return null;
        }
    }

    private static Map<String, AccessibilityMeta> readEnabledAccessibilityServices(Context context) {
        Map<String, AccessibilityMeta> result = new HashMap<>();
        try {
            AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null) {
                return result;
            }
            List<AccessibilityServiceInfo> list =
                    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (list == null) {
                return result;
            }
            for (AccessibilityServiceInfo info : list) {
                if (info == null || info.getResolveInfo() == null || info.getResolveInfo().serviceInfo == null) {
                    continue;
                }
                String pkg = info.getResolveInfo().serviceInfo.packageName;
                if (pkg == null) {
                    continue;
                }
                int caps = info.getCapabilities();
                boolean canRead = (caps & AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0;
                boolean canGesture = (caps & AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0;
                AccessibilityMeta prev = result.get(pkg);
                if (prev == null) {
                    result.put(pkg, new AccessibilityMeta(canRead, canGesture));
                } else {
                    result.put(pkg, new AccessibilityMeta(
                            prev.canRetrieveWindowContent || canRead,
                            prev.canPerformGestures || canGesture));
                }
            }
        } catch (RuntimeException ignored) {
            // Gracefully skip if device restricts accessibility service inspection.
        }
        return result;
    }

    private static Set<String> readActiveDeviceAdmins(Context context) {
        Set<String> admins = new HashSet<>();
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm == null) {
                return admins;
            }
            List<ComponentName> active = dpm.getActiveAdmins();
            if (active != null) {
                for (ComponentName component : active) {
                    if (component != null && component.getPackageName() != null) {
                        admins.add(component.getPackageName());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Gracefully skip if restricted.
        }
        return admins;
    }

    private static Set<String> readNotificationListeners(Context context) {
        Set<String> listeners = new HashSet<>();
        try {
            String raw = Settings.Secure.getString(
                    context.getContentResolver(), "enabled_notification_listeners");
            if (raw != null && !raw.trim().isEmpty()) {
                for (String entry : raw.split(":")) {
                    ComponentName cn = ComponentName.unflattenFromString(entry.trim());
                    if (cn != null && cn.getPackageName() != null) {
                        listeners.add(cn.getPackageName());
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Android 10+ or OEM builds may hide this setting from regular apps.
        }
        return listeners;
    }

    private static Set<String> readLauncherPackages(PackageManager pm) {
        Set<String> launcher = new HashSet<>();
        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(intent, 0);
            if (resolved != null) {
                for (ResolveInfo info : resolved) {
                    if (info.activityInfo != null && info.activityInfo.packageName != null) {
                        launcher.add(info.activityInfo.packageName);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Leave empty if query fails.
        }
        return launcher;
    }

    @SuppressWarnings("deprecation")
    private static String readInstallerPackage(PackageManager pm, String packageName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                InstallSourceInfo info = pm.getInstallSourceInfo(packageName);
                if (info != null) {
                    if (info.getInstallingPackageName() != null) {
                        return info.getInstallingPackageName();
                    }
                    return info.getInitiatingPackageName();
                }
            }
            return pm.getInstallerPackageName(packageName);
        } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static String computeCertSha256(PackageInfo packageInfo) {
        try {
            Signature signature = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                SigningInfo signingInfo = packageInfo.signingInfo;
                if (signingInfo != null) {
                    Signature[] sigs = signingInfo.hasMultipleSigners()
                            ? signingInfo.getApkContentsSigners()
                            : signingInfo.getSigningCertificateHistory();
                    if (sigs != null && sigs.length > 0) {
                        signature = sigs[0];
                    }
                }
            } else if (packageInfo.signatures != null && packageInfo.signatures.length > 0) {
                signature = packageInfo.signatures[0];
            }
            if (signature == null) {
                return "Unavailable";
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(signature.toByteArray());
            return RiskAnalyzer.formatFingerprint(digest);
        } catch (Exception ignored) {
            return "Unavailable";
        }
    }

    static String buildTextReport(ScanResult result) {
        StringBuilder sb = new StringBuilder();
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
        sb.append("ClearCheck Local Security Audit Report\n");
        sb.append("Scanned: ").append(df.format(new Date(result.scannedAtMillis))).append("\n");
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append("  |  Security patch: ").append(Build.VERSION.SECURITY_PATCH).append("\n");
        sb.append("Summary: ").append(result.appsChecked).append(" apps checked, ")
                .append(result.highSignalCount).append(" high-signal, ")
                .append(result.reviewCount).append(" review, ")
                .append(result.sideloadedCount).append(" non-store/sideloaded, ")
                .append(result.activeAccessibilityCount).append(" active accessibility, ")
                .append(result.activeAdminCount).append(" active device admin\n\n");
        sb.append("Note: Sensitive permissions and risk signals are NOT proof of malware.\n\n");

        int written = 0;
        for (AppFinding f : result.findings) {
            if (f.assessment.severity == RiskAnalyzer.Severity.ROUTINE) {
                continue;
            }
            written++;
            sb.append("[").append(f.assessment.severity.label.toUpperCase(Locale.US))
                    .append(" · ").append(f.assessment.score).append("/100] ")
                    .append(f.appName).append(" (").append(f.packageName).append(")\n");
            sb.append("  Source: ").append(f.installerLabel)
                    .append(" | Version: ").append(f.versionName)
                    .append(f.systemApp ? " | System app" : " | User app")
                    .append("\n");
            for (RiskAnalyzer.RiskSignal s : f.assessment.signals) {
                sb.append("  - ").append(s.title).append("\n");
            }
            if (!f.assessment.grantedSensitive.isEmpty()) {
                sb.append("  Granted: ");
                for (int i = 0; i < f.assessment.grantedSensitive.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(f.assessment.grantedSensitive.get(i).label);
                }
                sb.append("\n");
            }
            sb.append("\n");
        }
        if (written == 0) {
            sb.append("No apps were flagged for review.\n");
        }
        return sb.toString();
    }

    private static final class AccessibilityMeta {
        final boolean canRetrieveWindowContent;
        final boolean canPerformGestures;

        AccessibilityMeta(boolean canRetrieveWindowContent, boolean canPerformGestures) {
            this.canRetrieveWindowContent = canRetrieveWindowContent;
            this.canPerformGestures = canPerformGestures;
        }
    }

    static final class ScanResult {
        final List<AppFinding> findings;
        final int appsChecked;
        final int userAppsCount;
        final int highSignalCount;
        final int reviewCount;
        final int sideloadedCount;
        final int activeAccessibilityCount;
        final int activeAdminCount;
        final int uninspectedApps;
        final long scannedAtMillis;

        ScanResult(
                List<AppFinding> findings,
                int appsChecked,
                int userAppsCount,
                int highSignalCount,
                int reviewCount,
                int sideloadedCount,
                int activeAccessibilityCount,
                int activeAdminCount,
                int uninspectedApps,
                long scannedAtMillis) {
            this.findings = findings;
            this.appsChecked = appsChecked;
            this.userAppsCount = userAppsCount;
            this.highSignalCount = highSignalCount;
            this.reviewCount = reviewCount;
            this.sideloadedCount = sideloadedCount;
            this.activeAccessibilityCount = activeAccessibilityCount;
            this.activeAdminCount = activeAdminCount;
            this.uninspectedApps = uninspectedApps;
            this.scannedAtMillis = scannedAtMillis;
        }
    }

    static final class AppFinding {
        final String appName;
        final String packageName;
        final String versionName;
        final String installerLabel;
        final String installerPackage;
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
        final long firstInstallTime;
        final long lastUpdateTime;
        final String certSha256;
        final RiskAnalyzer.Assessment assessment;

        AppFinding(
                String appName,
                String packageName,
                String versionName,
                String installerLabel,
                String installerPackage,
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
                long firstInstallTime,
                long lastUpdateTime,
                String certSha256,
                RiskAnalyzer.Assessment assessment) {
            this.appName = appName;
            this.packageName = packageName;
            this.versionName = versionName;
            this.installerLabel = installerLabel;
            this.installerPackage = installerPackage;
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
            this.firstInstallTime = firstInstallTime;
            this.lastUpdateTime = lastUpdateTime;
            this.certSha256 = certSha256;
            this.assessment = assessment;
        }
    }
}
