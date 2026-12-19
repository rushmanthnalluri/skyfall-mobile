import unittest
import xml.etree.ElementTree as ET

from scripts.verify_voice_release import ANDROID, APP_ID, COMPONENTS, PERMISSIONS, PLATFORM_BIND, accessibility_paths, verify


class VoiceReleaseVerificationTests(unittest.TestCase):
    def setUp(self):
        self.manifest = ET.Element("manifest", package=APP_ID)
        self.sdk = ET.SubElement(self.manifest, "uses-sdk", {ANDROID + "targetSdkVersion": "36"})
        for permission in PERMISSIONS:
            ET.SubElement(self.manifest, "uses-permission", {ANDROID + "name": permission})
        self.app = ET.SubElement(self.manifest, "application", {
            ANDROID + "allowBackup": "false",
            ANDROID + "usesCleartextTraffic": "false",
        })
        for (tag, name), exported in COMPONENTS.items():
            attrs = {ANDROID + "name": name, ANDROID + "exported": str(exported).lower()}
            if name in PLATFORM_BIND:
                attrs[ANDROID + "permission"] = PLATFORM_BIND[name]
            if name.endswith(".VoiceLauncherActivity"):
                attrs[ANDROID + "taskAffinity"] = APP_ID + ".handsfree.launch"
            if name.endswith(".VoiceMicService"):
                attrs[ANDROID + "foregroundServiceType"] = "microphone"
            ET.SubElement(self.app, tag, attrs)
        service = next(node for node in self.app.findall("service")
                       if node.get(ANDROID + "name").endswith(".SkyfallAccessibilityService"))
        self.metadata = ET.SubElement(service, "meta-data", {
            ANDROID + "name": "android.accessibilityservice",
            ANDROID + "resource": "@ref/0x7f150001",
        })
        self.accessibility = ET.Element("accessibility-service", {
            ANDROID + "canPerformGestures": "true",
            ANDROID + "canRetrieveWindowContent": "true",
            ANDROID + "isAccessibilityTool": "true",
        })

    def test_accepts_only_the_voice_contract(self):
        verify(self.manifest, self.accessibility)

    def test_rejects_outdated_target_api(self):
        self.sdk.set(ANDROID + "targetSdkVersion", "35")
        with self.assertRaisesRegex(ValueError, "API 36"):
            verify(self.manifest, self.accessibility)

    def test_requires_accessibility_tool_metadata(self):
        self.accessibility.attrib.pop(ANDROID + "isAccessibilityTool")
        with self.assertRaisesRegex(ValueError, "accessibility tool"):
            verify(self.manifest, self.accessibility)

    def test_rejects_extra_permission_even_on_sdk_specific_tag(self):
        ET.SubElement(self.manifest, "uses-permission-sdk-23", {ANDROID + "name": "android.permission.INTERNET"})
        with self.assertRaisesRegex(ValueError, "permissions"):
            verify(self.manifest, self.accessibility)

    def test_rejects_new_entry_points_even_when_private(self):
        ET.SubElement(self.app, "service", {
            ANDROID + "name": "dev.skyfall.portal.transport.ReverseUplinkService",
            ANDROID + "exported": "false",
        })
        with self.assertRaisesRegex(ValueError, "component"):
            verify(self.manifest, self.accessibility)

    def test_rejects_debuggable_and_screenshot_capability(self):
        self.app.set(ANDROID + "debuggable", "true")
        with self.assertRaisesRegex(ValueError, "debuggable"):
            verify(self.manifest, self.accessibility)
        self.app.set(ANDROID + "debuggable", "false")
        self.accessibility.set(ANDROID + "canTakeScreenshot", "true")
        with self.assertRaisesRegex(ValueError, "screenshots"):
            verify(self.manifest, self.accessibility)

    def test_follows_packaged_resource_path_and_checks_all_configurations(self):
        dump = (
            "    resource 0x7f150001 xml/skyfall_accessibility_config\n"
            "      () (file) res/k2.xml type=XML\n"
            "      (v31) (file) res/Zc.xml type=XML\n"
            "    resource 0x7f150002 xml/unrelated\n"
            "      () (file) res/other.xml type=XML\n"
        )
        self.assertEqual(accessibility_paths(self.manifest, dump), ["/res/Zc.xml", "/res/k2.xml"])
        self.metadata.set(ANDROID + "resource", "@xml/skyfall_accessibility_config")
        self.assertEqual(len(accessibility_paths(self.manifest, dump)), 2)
        self.metadata.set(ANDROID + "resource", "@ref/0x7f150002")
        with self.assertRaisesRegex(ValueError, "resolve"):
            accessibility_paths(self.manifest, dump)
