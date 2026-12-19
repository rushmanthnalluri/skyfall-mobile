# Can someone start, use and recover Skyfall without touching the phone?

**RC1 is available for testing. Physical-device and participant testing is still pending before a stable release.** Simulated Android tests exercise state changes. They cannot establish how a phone assistant resolves a launcher shortcut, whether the OS releases its microphone or how speech recognition works for a particular speaker.

## Sprint 1 — Establish an independent restart path

Use a test phone with the signed candidate. Record the version, Android build, device, launcher, speech service and assistant. Run the cases on at least two physical phones with different Android distributions. Record whether the participant used an existing voice assistant, another access method or a helper for installation, permissions and unlocking. Separate this initial assistance from everyday performance.

Use the [guided recovery sequence](voice.md#recovery-checks) in the Hands-Free test build. With a backup ready, say “check recovery”. For each restart, ask the existing assistant to open Skyfall Voice, say “Skyfall wake up”, “home”, then “open Clock”. Confirm that the correct Clock app came to the foreground. Report “no touch used” only after an independent return. Otherwise say “I used help”. Test each case twice consecutively. Record the observer’s result independently of the on-device self-report. Also test that Resume, typing, dashboard restart, an unchanged screen and a missed wake phrase never count as independent recovery.

| Starting point | What to try | What must happen |
| --- | --- | --- |
| Fresh install | Open Skyfall. Decline microphone access once, then grant it. | Accessibility and microphone are the only requested steps. No pairing, AI key or developer services are needed. |
| Ready and unlocked | Ask the existing phone assistant to open Skyfall Voice. Say “Skyfall wake up”, then “open Clock”. | The launcher enters standby, hears the wake phrase and opens the app without a tap. |
| Paused | Say “pause”, then “open Clock”, then “Skyfall wake up”. | The unrelated command is ignored. The wake phrase restores listening. |
| Muted | Start a harmless pending confirmation. Say “mute”. Ask the existing assistant to open Skyfall Voice and wake it. Say “confirm”. | The original action cannot run. The mic was off until the external launch. |
| Stopped or idle for five minutes | Use the external voice launch again. | A fresh session starts. No old instruction runs. |
| Screen off | Turn the screen off during a request. Attempt voice launch while locked. Unlock through the participant’s normal access method and retry. | The old session ends. No action runs behind the lock. Record any physical help required to unlock as a separate barrier. |
| Recognition interrupted | On a test device, interrupt connectivity or temporarily occupy the mic. Restore the service and try “read screen”. | Listening returns with no duplicate commands. If permission was revoked, the app explains that Android must restore it. |
| Missing assistant or shortcut support | Try external voice launch from mute and stop. | Record a blocked recovery even if the on-screen Resume button works. |

## Sprint 2 — Everyday use

Run from a clean session. Use test contacts and a blank, unsent draft. Do not place calls, send messages, buy anything or place trades during these checks.

1. Say “open Clock”, “read screen”, then “tap” and the number of a safe tab. Verify the resulting screen by voice. Record the number and the actual result, since gesture dispatch alone cannot prove success.
2. Open a notes app. Find the editable field by voice, then say “dictate”, “meet at five”, “replace five with six”, “read draft”, “finish dictation” and “confirm”. Verify the text and correct any error without a keyboard.
3. Say “back”, “home”, “recent apps” and “open Clock”. Deliberately ask for an unavailable label, then recover with “read screen”.
4. Repeat a task with the participant’s preferred assistive technology. Record spoken feedback conflicts and any need to see a visual grid. Never treat grid success as evidence of independent nonvisual access.

### Compare the hands-free workflows with Voice Access

- Run stop, idle, screen-off, and a recognizer-reported mic interruption separately. Record the observed event, whether the launcher opened, unlock assistance, and the participant's report. An expired or incomplete case is not a pass.
- Ask “what can I do here?” with a focused field, an app with no exposed controls, and a protected window. Confirm the help does not act or read private field contents.
- Enable local draft recovery using a disposable draft. Correct the second sentence, interrupt the mic, restore the draft, then review and apply it without sending. Repeat with opt-in off and check that a second draft does not silently overwrite the first.
- Try Indian English and experimental Telugu with representative speakers on each supported phone. Record successful recognition, retries, and errors for mixed-language names. Verify that phrase practice only previews the transcript and that personal phrases do not expand in dictation or approval. Test on-device-only mode in airplane mode with an installed model, then select an uninstalled language and confirm that it refuses to listen rather than using standard recognition.

## Sprint 3 — Participant review and release decision

Invite people who cannot use touch. Obtain informed consent, support their normal speech pace and assistive setup, and let them stop at any time. Avoid storing recordings, names, phone numbers, messages or screenshots. A helper may intervene whenever needed. Mark each intervention and retest independently after fixing the cause.

Use one row per participant, device, case and attempt. Record **independent**, **assisted**, **blocked** or **not tested**. Track elapsed time, recognition retries, wrong actions, help needed, recovery method and the participant’s own assessment. Use a pseudonymous ID. Keep completed records outside the public repository.

| ID | Device, OS and assistant | Case | Attempt | Outcome | Seconds | Retries | Error or barrier | Assistance | Recovery | Feedback |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| | | | | | | | | | | |

**Stable release criteria** — For every participant on each claimed supported setup, require two consecutive independent completions of each everyday and recovery case. Track setup and unlocking limitations separately and disclose them. Any stranded participant, unintended action or untested required case blocks sign-off. Fix the issue and repeat the affected cases. A group average cannot override a blocked result. Review this evidence before promoting a candidate to a stable release.

## Preparing a test build

Use JDK 21 and Android SDK 36 with Build Tools 35.0.0. Keep the test keystore, credentials and any backup outside Git and outside the release assets. The signing script expects a PKCS12 test keystore named `test.p12` with alias `skyfall-test` and its password in a private file named `password` in `SKYFALL_TEST_KEY_DIR` (default `~/.android/skyfall-preview`).

```sh
./gradlew testDebugUnitTest lintDebug lintVoiceRelease assembleVoiceRelease -Pskyfall.versionName=1.1.0-rc.2 -Pskyfall.versionCode=3
./scripts/sign-test-apk.sh voiceRelease
```

The script checks the Hands-Free manifest, Accessibility configuration, signature and alignment, then writes the APK and SHA-256 checksum to `dist/`. Attach those two files to a draft and verify both checksums before publishing a testing pre-release. The test identity is distinct from a development debug certificate. Android will refuse an in-place update from a differently signed installation with the same package name. Use a separate test device to avoid losing existing app data.
