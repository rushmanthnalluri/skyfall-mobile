"""Check the actual packaged Voice APK against its permission and component contract."""

import argparse
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
APP_ID = "dev.skyfall.portal.voice"
COMPONENT_PACKAGE = "dev.skyfall.portal."
PERMISSIONS = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.READ_CONTACTS",
    "android.permission.RECORD_AUDIO",
}
OPTIONAL_PERMISSION = APP_ID + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
COMPONENTS = {
    ("activity", COMPONENT_PACKAGE + "ui.MainActivity"): True,
    ("activity", COMPONENT_PACKAGE + "voice.VoiceActivity"): False,
    ("activity", COMPONENT_PACKAGE + "voice.VoiceStartActivity"): False,
    ("activity", COMPONENT_PACKAGE + "voice.VoiceLauncherActivity"): True,
    ("activity", COMPONENT_PACKAGE + "voice.AssistActivity"): True,
    ("service", COMPONENT_PACKAGE + "voice.VoiceMicService"): False,
    ("service", COMPONENT_PACKAGE + "voice.VoiceTile"): True,
    ("service", COMPONENT_PACKAGE + "service.SkyfallAccessibilityService"): False,
}
PLATFORM_BIND = {
    COMPONENT_PACKAGE + "voice.VoiceTile": "android.permission.BIND_QUICK_SETTINGS_TILE",
    COMPONENT_PACKAGE + "service.SkyfallAccessibilityService": "android.permission.BIND_ACCESSIBILITY_SERVICE",
}


def verify(manifest, accessibility):
    if manifest.get("package") != APP_ID:
        raise ValueError(f"Expected application ID {APP_ID}.")
    sdk = manifest.find("uses-sdk")
    target = sdk.get(ANDROID + "targetSdkVersion", "") if sdk is not None else ""
    if not target.isdecimal() or int(target) < 36:
        raise ValueError(f"Expected target Android API 36 or higher, got {target!r}.")
    requested = {
        item.get(ANDROID + "name")
        for item in manifest
        if item.tag.startswith("uses-permission")
    }
    if not (PERMISSIONS <= requested <= PERMISSIONS | {OPTIONAL_PERMISSION}):
        raise ValueError(f"Unexpected Voice APK permissions: {sorted(requested)}")
    app = manifest.find("application")
    if app is None:
        raise ValueError("Missing application.")
    for key, expected in (("allowBackup", "false"), ("usesCleartextTraffic", "false"), ("debuggable", "false")):
        default = "false" if key == "debuggable" else None
        if app.get(ANDROID + key, default) != expected:
            raise ValueError(f"Unexpected application {key}.")
    present = set()
    for item in app:
        if item.tag not in {"activity", "activity-alias", "service", "receiver", "provider"}:
            continue
        name = item.get(ANDROID + "name", "")
        exported = item.get(ANDROID + "exported", "false")
        key = (item.tag, name)
        if key not in COMPONENTS:
            # AndroidX's own private initialization is not a device-control entry point.
            if key == ("provider", "androidx.startup.InitializationProvider") and exported == "false":
                continue
            raise ValueError(f"Unexpected Voice APK component: {item.tag} {name}")
        if exported != str(COMPONENTS[key]).lower():
            raise ValueError(f"Unexpected exported state: {name}")
        if name in PLATFORM_BIND and item.get(ANDROID + "permission") != PLATFORM_BIND[name]:
            raise ValueError(f"System binding protection missing: {name}")
        if name == COMPONENT_PACKAGE + "voice.VoiceLauncherActivity":
            if item.get(ANDROID + "taskAffinity") != APP_ID + ".handsfree.launch":
                raise ValueError("The voice shortcut needs its own task affinity.")
        if name == COMPONENT_PACKAGE + "voice.VoiceMicService":
            if item.get(ANDROID + "foregroundServiceType") not in {"microphone", "0x80", "128"}:
                raise ValueError("Voice foreground service must be microphone only.")
        present.add(key)
    if present != COMPONENTS.keys():
        raise ValueError(f"Required voice components missing: {COMPONENTS.keys() - present}")
    if accessibility.tag != "accessibility-service":
        raise ValueError("Missing accessibility-service configuration.")
    if accessibility.get(ANDROID + "canTakeScreenshot", "false") != "false":
        raise ValueError("The voice service must not be allowed to take screenshots.")
    if accessibility.get(ANDROID + "isAccessibilityTool") != "true":
        raise ValueError("The voice service must be labeled as an accessibility tool.")
    if any(accessibility.get(ANDROID + key) != "true" for key in ("canPerformGestures", "canRetrieveWindowContent")):
        raise ValueError("The voice service must retain gestures and screen navigation.")


def accessibility_paths(manifest, resources):
    """Follow the service resource reference, including AAPT-shortened archive paths."""
    app = manifest.find("application")
    if app is None:
        raise ValueError("Missing application.")
    service = next((node for node in app.findall("service") if
                    node.get(ANDROID + "name") == COMPONENT_PACKAGE + "service.SkyfallAccessibilityService"), None)
    if service is None:
        raise ValueError("Missing voice accessibility service.")
    refs = [item.get(ANDROID + "resource", "") for item in service.findall("meta-data")
            if item.get(ANDROID + "name") == "android.accessibilityservice"]
    if len(refs) != 1:
        raise ValueError("Expected one accessibility metadata reference.")

    symbolic = "xml/skyfall_accessibility_config"
    ref = refs[0]
    number = re.fullmatch(r"@(?:ref/)?(0x[0-9a-fA-F]+|[0-9]+)", ref)
    if number:
        value = number.group(1)
        resource_id = int(value, 16 if value.startswith("0x") else 10)
    elif ref in {"@" + symbolic, "@" + APP_ID + ":" + symbolic}:
        resource_id = None
    else:
        raise ValueError(f"Unexpected accessibility metadata reference: {ref!r}")

    found = False
    paths = []
    for line in resources.splitlines():
        header = re.match(r"\s*resource\s+(0x[0-9a-fA-F]+)\s+(\S+)", line)
        if header:
            rid, name = header.groups()
            found = name.rsplit(":", 1)[-1] == symbolic and (resource_id is None or int(rid, 16) == resource_id)
        elif line.lstrip().startswith(("type ", "Package ")):
            found = False
        elif found:
            path = re.search(r"\(file\)\s+(res/[^\s]+\.xml)(?:\s|$)", line)
            if path:
                paths.append("/" + path.group(1))
            elif line.strip().startswith("("):
                raise ValueError(f"Unexpected accessibility resource entry: {line.strip()}")
    if not paths:
        raise ValueError("Could not resolve the packaged accessibility XML.")
    return sorted(set(paths))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    sdk = Path(os.environ.get("ANDROID_HOME", ""))
    parser.add_argument("--apkanalyzer", default=str(sdk / "cmdline-tools/latest/bin/apkanalyzer"))
    parser.add_argument("--aapt2", default=str(sdk / "build-tools/35.0.0/aapt2"))
    args = parser.parse_args()

    def dump(*command):
        return ET.fromstring(subprocess.check_output([args.apkanalyzer, *command, str(args.apk)], text=True))

    manifest = dump("manifest", "print")
    resources = subprocess.check_output([args.aapt2, "dump", "resources", str(args.apk)], text=True)
    for path in accessibility_paths(manifest, resources):
        verify(manifest, dump("resources", "xml", "--file", path))
    print(f"Verified voice APK manifest and accessibility config: {args.apk.name}")


if __name__ == "__main__":
    main()
