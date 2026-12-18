# Skyfall

An offline Android screen inspector for finding accessibility regressions. Capture a screen, change the design, and compare the two versions to see which controls need attention.

![Skyfall showing the interactive Pulse Music sample and its five findings](docs/skyfall.png)

## Try it

The Android app opens with **Pulse Music**, an illustrated sample with 11 controls. Tap the heart on the map to locate a missing label. Choose **Compare** to see one new finding and three that disappeared since the earlier design. This demo works without granting any permissions.

For the same demo in a desktop browser, build the single-file viewer with `./gradlew bundleViewer` and open [the generated HTML](app/build/generated/viewer/index.html) locally. To review real screens on a laptop, export each capture from the phone, open one report and use **Open report** to load the other.

## Build and run

Use JDK 17, Android SDK platform 35 and build tools 35.0.0. Set `ANDROID_HOME` to the SDK directory or open the project in Android Studio. The Gradle wrapper and Android plugin versions are pinned. An initial build downloads dependencies.

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.skyfall/.MainActivity
```

Use Android 8.0 or later with an up-to-date Android System WebView. The debug APK is for development. Release signing and store distribution are outside this project.

## Inspect a real screen

1. On a device you control, choose **New capture**. Read the disclosure and enable Skyfall in Android Accessibility settings if you want to proceed. Android may restrict accessibility for sideloaded applications.
2. Return to Skyfall, choose **New capture → Start inspector**, and open a screen you have permission to inspect. The floating toolbar closes after two minutes. **Move** switches between the top and bottom edges.
3. Tap **Capture**. The overlay marks missing labels in red, small targets in amber and other tested controls in green. These outlines are a snapshot and disappear after eight seconds or a window change.
4. Tap **Review**. Real screens appear as wireframes. Choose a finding for guidance or open **Controls** to inspect a passing element.
5. Repeat after a UI change, then select **Compare** on the latest capture. Use **Captures** to revisit or delete saved screens. Disable the service in Android settings when finished.

## How it works

| Component | Responsibility |
| --- | --- |
| [InspectorService](app/src/main/java/dev/skyfall/InspectorService.java) | User-initiated capture, accessibility overlay and session lifecycle |
| [ScreenReader](app/src/main/java/dev/skyfall/ScreenReader.java) | Traverses visible nodes, clips bounds, converts pixels to dp and reduces labels to booleans |
| [Archive](app/src/main/java/dev/skyfall/Archive.java) | Atomically replaces a private journal of the latest 20 captures |
| [Audit engine](studio/audit.js) | Evaluates the two checks and compares findings by control and rule |
| [Viewer](studio/viewer.js) | Shared interface for the Android WebView and standalone HTML reports |

The reader checks enabled interactive nodes. A name can come from a description, hint, static text or named non-interactive descendant. Entered values do not count as input labels. A target is flagged if either visible dimension is below 48 dp. Scroll-only containers are drawn but excluded from both rules.

Matching uses a hashed resource ID when available and a tree path otherwise, plus role and occurrence order. A finding marked **Gone** could reflect a removed or reordered control. Compare the same screen in the same state. Clipping, custom drawing, delegate touch regions and incomplete accessibility trees can all affect accuracy. Manually check TalkBack, contrast and focus navigation before shipping.

Traversal stops descending at 48 levels, 1,500 visits or a 1.2 second traversal budget. At most 250 controls are stored. Truncated scans display a warning.

## Data boundaries

The app requests no Internet permission, takes no screenshots and performs no gestures. Accessibility access is sensitive. The tree is requested on **Capture** only. The archive stores the package name, timestamp, dimensions, matching keys, roles, bounds and label presence. Identifiers and geometry can reveal which app or screen you used. Hashes are matching aids and offer no secrecy guarantee.

Export uses Android's document picker and includes one selected capture alongside the built-in samples. Reports contain executable JavaScript. Open only trusted files directly. **Open report** parses and validates the data record without executing imported HTML. Reports opened in the browser stay in memory for that tab.

## Verify

```sh
./gradlew testDebugUnitTest lintDebug
node --test tests/audit.test.js
./gradlew bundleViewer
python -m pip install playwright==1.51.0
python -m playwright install chromium
python tests/viewer.py
```

Use Node 20+ and Python 3.10+. Set `CHROMIUM` to an installed browser executable to skip the browser download. The JVM suite uses Robolectric for Android node handling. The browser suite tests the sample, resizing, comparisons, single-capture export, import validation and a simulated Android bridge. The live toolbar still needs a device check.

## Background

[MobileRun Portal](https://github.com/droidrun/mobilerun-portal) inspired the idea of visualizing Android accessibility nodes. Skyfall independently implements a local review workflow with its own viewer, sample artwork, audit rules and comparison engine. It has no remote automation server.
