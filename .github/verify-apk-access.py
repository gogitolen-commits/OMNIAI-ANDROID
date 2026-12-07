"""Verify the final APK, so permissions merged from dependencies are included."""
import re
import subprocess
import sys


def dump(aapt, apk, *args):
    return subprocess.check_output([aapt, "dump", *args, apk], text=True)


def main():
    aapt, apk = sys.argv[1:]
    permissions = dump(aapt, apk, "permissions")
    package = re.search(r"^package: (\S+)", permissions, re.MULTILINE).group(1)
    actual = set(re.findall(r"^uses-permission[^:]*: name='([^']+)'", permissions, re.MULTILINE))
    allowed = {
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.RECEIVE_BOOT_COMPLETED",
        "android.permission.RECORD_AUDIO",
        "android.permission.MODIFY_AUDIO_SETTINGS",
        "android.permission.POST_NOTIFICATIONS",
        "com.android.alarm.permission.SET_ALARM",
        f"{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    }
    if actual != allowed:
        sys.exit(f"Unexpected permissions: {sorted(actual - allowed)}. Missing: {sorted(allowed - actual)}.")
    manifest = subprocess.check_output([aapt, "dump", "xmltree", apk, "AndroidManifest.xml"], text=True)
    forbidden = (
        "BIND_NOTIFICATION_LISTENER_SERVICE", "NotificationListenerService", "BIND_ACCESSIBILITY_SERVICE",
        "AccessibilityService", "MediaProjection", "android.permission.SYSTEM_ALERT_WINDOW",
    )
    extras = [item for item in forbidden if item in manifest]
    if extras:
        sys.exit(f"Unexpected access in merged manifest: {extras}")
    print(f"Verified {len(actual)} permissions in {package} and no sensitive service bindings.")


if __name__ == "__main__":
    main()
