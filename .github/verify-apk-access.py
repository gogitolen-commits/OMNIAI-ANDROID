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
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION",
        "android.permission.FOREGROUND_SERVICE_MICROPHONE",
        "com.android.alarm.permission.SET_ALARM",
        f"{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    }
    if actual != allowed:
        sys.exit(f"Unexpected permissions: {sorted(actual - allowed)}. Missing: {sorted(allowed - actual)}.")
    manifest = subprocess.check_output([aapt, "dump", "xmltree", apk, "AndroidManifest.xml"], text=True)
    forbidden = (
        "BIND_NOTIFICATION_LISTENER_SERVICE", "NotificationListenerService", "BIND_ACCESSIBILITY_SERVICE",
        "AccessibilityService", "android.permission.SYSTEM_ALERT_WINDOW",
    )
    extras = [item for item in forbidden if item in manifest]
    if extras:
        sys.exit(f"Unexpected access in merged manifest: {extras}")
    services = re.findall(r"E: service[^\n]*\n(.*?)(?=\n\s*E:|\Z)", manifest, re.DOTALL)
    live = [s for s in services if 'com.omniai.app.LiveVisionService' in s]
    if len(live) != 1 or not re.search(r'android:exported[^\n]*=\(type 0x12\)0x0', live[0]):
        sys.exit("LiveVisionService must exist once and be non-exported.")
    if not re.search(r'android:foregroundServiceType[^\n]*=\(type 0x11\)0x20', live[0]):
        sys.exit("LiveVisionService must declare only mediaProjection foreground type.")
    wake = [s for s in services if 'com.omniai.app.WakeTrialService' in s]
    if len(wake) != 1 or not re.search(r'android:exported[^\n]*=\(type 0x12\)0x0', wake[0]):
        sys.exit("Wake trial must be non-exported.")
    if not re.search(r'android:foregroundServiceType[^\n]*=\(type 0x11\)0x80', wake[0]):
        sys.exit("Wake trial must declare only microphone foreground type.")
    tile = [s for s in services if 'com.omniai.app.OmniaiVoiceTile' in s]
    if len(tile) != 1 or 'android.permission.BIND_QUICK_SETTINGS_TILE' not in tile[0]:
        sys.exit("Voice tile must be protected by Android's system binding permission.")
    for name, permission in {
        "OmniaiVoiceService": "BIND_VOICE_INTERACTION",
        "OmniaiVoiceSessionService": "BIND_VOICE_INTERACTION",
        "OmniaiRecognitionBridge": "BIND_SPEECH_RECOGNITION_SERVICE",
    }.items():
        matches = [item for item in services if f'com.omniai.app.{name}"' in item]
        if len(matches) != 1 or f'android.permission.{permission}' not in matches[0]:
            sys.exit(f"Assistant service missing or unprotected: {name}")
    print(f"Verified {len(actual)} permissions in {package} and no sensitive service bindings.")


if __name__ == "__main__":
    main()
