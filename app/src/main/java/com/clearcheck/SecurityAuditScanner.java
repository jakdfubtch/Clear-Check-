package com.clearcheck;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class SecurityAuditScanner {
    private static final Map<String, String> SENSITIVE_PERMISSIONS = createPermissionLabels();

    private SecurityAuditScanner() {}

    static ScanResult scan(Context context) {
        PackageManager packageManager = context.getPackageManager();
        List<ApplicationInfo> installedApps =
                packageManager.getInstalledApplications(PackageManager.GET_META_DATA);
        List<AppFinding> findings = new ArrayList<>();
        int uninspectedApps = 0;

        for (ApplicationInfo app : installedApps) {
            try {
                PackageInfo packageInfo =
                        packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS);
                List<String> grantedPermissions = getGrantedSensitivePermissions(packageInfo);
                if (!grantedPermissions.isEmpty()) {
                    findings.add(new AppFinding(
                            app.loadLabel(packageManager).toString(),
                            app.packageName,
                            grantedPermissions,
                            (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0));
                }
            } catch (PackageManager.NameNotFoundException exception) {
                // The app may have been uninstalled while the scan was in progress.
                uninspectedApps++;
            }
        }

        Collections.sort(findings, Comparator.comparing(
                (AppFinding finding) -> finding.appName.toLowerCase(java.util.Locale.ROOT)));
        return new ScanResult(findings, installedApps.size() - uninspectedApps, uninspectedApps);
    }

    private static List<String> getGrantedSensitivePermissions(PackageInfo packageInfo) {
        List<String> granted = new ArrayList<>();
        if (packageInfo.requestedPermissions == null || packageInfo.requestedPermissionsFlags == null) {
            return granted;
        }

        int permissionCount = Math.min(
                packageInfo.requestedPermissions.length,
                packageInfo.requestedPermissionsFlags.length);
        for (int i = 0; i < permissionCount; i++) {
            String label = SENSITIVE_PERMISSIONS.get(packageInfo.requestedPermissions[i]);
            boolean isGranted = (packageInfo.requestedPermissionsFlags[i]
                    & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
            if (label != null && isGranted) {
                granted.add(label);
            }
        }
        Collections.sort(granted);
        return granted;
    }

    private static Map<String, String> createPermissionLabels() {
        Map<String, String> permissions = new HashMap<>();
        permissions.put("android.permission.ACCESS_COARSE_LOCATION", "Approximate location");
        permissions.put("android.permission.ACCESS_FINE_LOCATION", "Precise location");
        permissions.put("android.permission.ACCESS_BACKGROUND_LOCATION", "Background location");
        permissions.put("android.permission.CAMERA", "Camera");
        permissions.put("android.permission.RECORD_AUDIO", "Microphone");
        permissions.put("android.permission.READ_CONTACTS", "Read contacts");
        permissions.put("android.permission.WRITE_CONTACTS", "Edit contacts");
        permissions.put("android.permission.READ_CALENDAR", "Read calendar");
        permissions.put("android.permission.WRITE_CALENDAR", "Edit calendar");
        permissions.put("android.permission.READ_SMS", "Read SMS");
        permissions.put("android.permission.RECEIVE_SMS", "Receive SMS");
        permissions.put("android.permission.SEND_SMS", "Send SMS");
        permissions.put("android.permission.READ_CALL_LOG", "Read call history");
        permissions.put("android.permission.WRITE_CALL_LOG", "Edit call history");
        permissions.put("android.permission.READ_PHONE_STATE", "Phone status");
        permissions.put("android.permission.CALL_PHONE", "Place calls");
        permissions.put("android.permission.BODY_SENSORS", "Body sensors");
        permissions.put("android.permission.BODY_SENSORS_BACKGROUND", "Background body sensors");
        return permissions;
    }

    static final class ScanResult {
        final List<AppFinding> findings;
        final int appsChecked;
        final int uninspectedApps;

        ScanResult(List<AppFinding> findings, int appsChecked, int uninspectedApps) {
            this.findings = findings;
            this.appsChecked = appsChecked;
            this.uninspectedApps = uninspectedApps;
        }
    }

    static final class AppFinding {
        final String appName;
        final String packageName;
        final List<String> permissions;
        final boolean systemApp;

        AppFinding(String appName, String packageName, List<String> permissions, boolean systemApp) {
            this.appName = appName;
            this.packageName = packageName;
            this.permissions = permissions;
            this.systemApp = systemApp;
        }
    }
}
