# Skyfall Voice

## One-time setup

1. On **Try voice control**, choose **Allow accessibility**. Read the disclosure and select **Skyfall Portal Bridge** in Android settings. Allow it and return to Skyfall.
2. Allow the microphone while using the app. No provider, pairing code, notification access or separate display overlay permission is needed. **Android speech recognition may process your audio online.** If the phone restricts sideloaded apps, review Android’s security guidance with someone you trust before proceeding.
3. Wait for **Listening** and say “open Clock”, then “read screen”. Choose an unselected tab such as Timer and say “tap” followed by its spoken number. Skyfall checks the same Clock window for a change to selected or checked, then reads the new controls. Say “read more” for another page. If Clock is missing or the tab state is inaccessible, the lesson stays incomplete. Other voice commands still work.
4. Enable the **Skyfall Voice** shortcut on the home screen to try hands-free recovery. Keep your existing wake-word assistant as the default. Ask it to “open Skyfall Voice” on the unlocked phone. When Skyfall announces standby, say **“Skyfall wake up”**. The launcher never accepts a command from another app. The shortcut starts the mic in standby after a stop or a mute, and discards pending requests on recovery. Support varies across Android assistants and launchers.
5. Optional settings for contacts, calls, SMS, keeping the screen awake and AI are in **Voice settings and optional AI tasks**. They are off by default.

Alternatively, use the **Skyfall Voice** Quick Settings tile, the dashboard or Android's assistant gesture. The gesture requires selecting Skyfall under **Default assistant settings**, which can replace the previous assistant's wake word. Android setup, unlocking, security checks and permission prompts may require a helper or another accessible input method.

### Pause, resume and stop

| Say | Effect |
| --- | --- |
| “Pause” | Cancels pending work and enters standby. The microphone stays active. |
| “Skyfall wake up” | Resumes listening for commands during standby. |
| “Mute” | Cancels pending work and turns off recognition. Use the enabled shortcut through your existing assistant, or tap **Resume**. The Skyfall wake phrase alone cannot reactivate a muted microphone. |
| “Move” | Moves the floating panel between the top and bottom of the display. |
| “Repeat”, “help”, “cancel” | Repeats the last reply, gives contextual help or cancels the current request. |
| “Stop” | Closes the session. Screen off, Accessibility shutdown or five minutes without input also end it. |

Speak one instruction at a time. Skyfall pauses recognition while speaking so it cannot hear its own confirmations. Wait for **Listening** to speak again. The panel's **Type** button provides an alternate input. Transient recognizer failures retry automatically during the active session. Android's speech service may process audio online, including in standby or local command mode. There is no background wake word after a session ends.

### Recovery checks

Keep a backup access method available and try these checks with someone nearby. Setup requires the Clock lesson and **two consecutive independent returns per restart case**. While listening, say **“check recovery”** for the next case. You can also request one directly.

| Say | What to do |
| --- | --- |
| “Practice restart” | Say “mute”. Leave Resume alone. |
| “Practice restart stop” | Say “stop”. |
| “Practice restart idle” | Remain silent until the session ends after five minutes. Skyfall requests that the screen stay on during this check. |
| “Practice restart screen off” | Let the screen sleep or turn it off using your normal access method. Wake it and unlock normally. Skyfall cannot unlock Android. |

1. On the unlocked phone, ask your existing assistant to **open Skyfall Voice**. Wait for standby and say **“Skyfall wake up”**.
2. Say **“home”**, wait for the prompt, then say **“open Clock”**. Skyfall checks that Clock came to the foreground from a different app.
3. Say **“no touch used”** only if your assistant reopened Skyfall and you completed the whole attempt without touch or help, including unlocking. Otherwise say **“I used help”**. Android cannot tell Skyfall who opened the shortcut. These results are self-reports.
4. Say **“check recovery”** again to continue. Using the dashboard, Resume or typed input cannot count as an independent return. Help, cancellation or an interrupted attempt resets that case’s streak. Attempts expire after ten minutes, including the idle wait. Disabling the shortcut or changing the detected assistant or recognition configuration clears restart results.

“Practice restart microphone” is a separate optional check. After a recognizer-reported interruption and return to listening, say “report recovery no touch” or “report recovery needed help”. Skyfall cannot tell which app used the mic. A fatal error keeps the mic off and uses Android text-to-speech to explain the next step when available.

### Speech and personal phrases

In **Voice settings and optional AI tasks**, choose a speech recognition language: US English, Indian English or Telugu (experimental). Built-in commands and spoken prompts remain English. Save speech preferences and restart Skyfall Voice to apply them. Android’s installed recognition service determines recognition quality and availability. Mixed-language names are not yet validated.

Add distinct personal phrases for “read screen”, “read text” and “help”. Say the phrase exactly as saved; it never overrides a built-in command, confirms an action, or changes dictated text. Choose **Practise a phrase (no actions)** to listen once and show what the recognizer heard and which alias it matched, without opening an app or taking any other action.

**On-device recognition only** is optional and requires Android 13 or later. Skyfall asks Android’s on-device recognizer to verify that the exact language model is installed before listening. If the device cannot verify it, Skyfall gives an error without falling back to network recognition. This applies to recognition only; optional provider-backed tasks are separate. The standard Android speech service may process audio online.

## Calls and messages

- Say “call Alex Smith” or “text Alex Smith saying I will be ten minutes late”. Enable **Recognize saved contact names** for exact display-name lookup. You can also speak a phone number digit by digit. If Skyfall finds several numbers, say “choose two” to select the second. It then reads back the chosen number. If recognition keeps getting a name wrong, say “call spelled A L E X” or “text spelled A L E X saying See you soon”. These use exact saved-name lookup. During review, say “spell the contact name” to hear the chosen spelling without approving the action.
- With direct calling and SMS off, say **“confirm dialer”** or **“confirm draft”**. Check what Android opened. Use “read screen” followed by “tap call” or “tap send” if the app exposes the button. “Dial” always opens the dialer.
- To place calls or submit SMS directly, turn on the relevant options and grant the Android permissions. Listen to the full recipient and message. Say **“confirm call”** or **“confirm message”** only when correct. A bare “confirm” cannot authorize either. Say “cancel” to start over. Review expires after 90 seconds. A direct call ends Skyfall's session to release the microphone.
- These actions use the mobile plan and may incur charges. Set a default SMS SIM on multi-SIM devices. Android can restrict direct SMS, background activity launches or call handling. SMS submission does not verify delivery. Check Messages before retrying. Use the phone's emergency facilities for emergencies.
- Confirmation is not speaker authentication. People or recordings nearby can issue commands. Use a private environment. Recipients and messages are spoken aloud. The direct voice flow does not enable the portal's remote SMS gateway. Android permissions apply to the entire Skyfall app. Review the gateway, notification and trigger settings separately.

## Navigation and dictation

| Say | Effect |
| --- | --- |
| “Open Alight Motion”, “back”, “home”, “recent apps” | Launches an installed app by name or navigates Android. |
| “Read screen”, “read more” | Speaks six controls at a time, including numbers and checked states. |
| “Read text”, “read more” | Reads batches from up to 30 distinct visible text entries. If the screen changes, start reading again. |
| “Tap zero”, “tap thirty seven”, “tap Search” | Choose a number from the most recent “read screen” or “read more”, or use a unique label. If a control changes, read the screen again. The visual “show numbers” overlay is separate. |
| “Scroll down”, “swipe left” | Moves the page down or the finger left. |
| “Volume up”, “volume down”, “notifications”, “quick settings” | Adjusts media volume or opens an Android panel. Protected system windows restrict interaction. |
| “Type Hello Sam”, “append thank you”, “clear field” | Reads back a replacement, addition or clear. Say “confirm” to apply it to the same field. Custom editors may not implement Android text replacement. |

**For longer text**, focus an editable field and say “dictate”. Speak in short phrases. Say “comma”, “period”, “question mark” or “new line” for formatting. Try “delete last word”, “replace red with blue”, “undo”, “clear draft” and “read draft”. Say “literal undo” to enter the word undo. “Finish dictation” reads back the proposed replacement. Say “confirm” to apply it to the same field or “cancel” to close the open session draft without applying it. If local recovery is on, use “discard saved draft” to delete the checkpoint. The in-memory draft is limited to 600 characters. Try “change the second sentence to [new words]” for sentence-level correction.

Say “what can I do here?” for local, read-only suggestions about the active screen. It doesn’t execute the suggestions or claim a control exists if Android hasn’t exposed that control. This is separate from “read screen”, which announces numbered controls.

If you opt in to **Keep a recoverable draft on this device**, Skyfall checkpoints the text of one dictation draft in encrypted app-private storage excluded from backup. A new draft does not silently replace another saved draft. “Save this for later” saves and exits dictation without writing to the current app. Focus an editable field and say “recover saved draft” to reopen the draft in Skyfall; nothing is pasted until “finish dictation” and a separate confirmation. This does not save or send through the messaging app. “Discard saved draft” deletes the saved copy. If recognition is using a network speech service, that service may still process the audio.

### Editing with the grid

On a timeline or drawing surface, say “show grid”. Nine numbered cells run left to right, top to bottom. Say “zoom five” to subdivide the middle cell. Commands refer to the current grid. Say “show grid” to reset it or “hide grid” to dismiss it.

- “Touch two” taps the top middle cell.
- “Hold four” long-presses the middle left cell. “Double tap five” taps twice at the center.
- “Drag seven to nine” moves from the bottom left to the bottom right over about one second.
- “Pinch out five” spreads two fingers. “Pinch in five” moves them together.

Each gesture requires “confirm” and dismisses the grid after dispatch. If the panel covers a target, say “move”. This is a visual aid for users who can see the screen. An app can ignore or reinterpret gestures. Try a disposable project before working on a real edit.

## Multi-step tasks

1. Under **Voice settings and optional AI tasks** select OpenAI, Gemini or **Compatible / Studio**. Enter a model ID supported by your account and an API key if required. Custom endpoints take a full OpenAI Chat Completions URL. HTTPS is required except on localhost or 127.0.0.1. Redirects are disabled. Keys are encrypted with Android Keystore. Saving **Commands without an AI provider** forgets the stored provider key.
2. Set a limit from 1 to 25. Keep screenshots off initially. Save settings. Start voice and say “task open Maps and find a nearby café” without a pause after “task”, or type the request and select **Run task**. Typed runs use the panel's Type button for confirmations and do not open the microphone.
3. Skyfall reads the active app's controls and asks for one action at a time. The phone runs the loop. Inference runs wherever your provider is hosted. Opening apps, swiping and navigation can proceed automatically. Each planned tap or edit requires “confirm” or “cancel”. A clarification question accepts a spoken or typed response. When the planner is waiting for an answer or confirmation, say “change plan” followed by a correction to replace the pending action. Approval expires in 45 seconds, or 90 seconds for long text, and is discarded if the observed screen changes.
4. Review the last 30 runs under **Task history**. The journal records the provider mode, time, action types, control numbers and outcomes. It omits goals, dictated text, screenshots, credentials and provider replies. Stop the active session before clearing history.

### Guided requests

Say **“order food”** to specify the app, food and quantities, budget, and pickup or delivery instructions. Say **“stock quote”** to choose a market app and instrument. Answer each question separately. Say “go back” to correct the previous answer, “start over” to reset or “cancel” to discard everything. Skyfall collects these answers locally until you say **“start task”** after the readback. Android speech recognition may still use a network service.

For example, try “order food”, then your app name, “two vegetarian burritos without cheese”, “twenty dollars including fees” and “pickup”. After review, say “start task”. Check the ingredients, total and destination yourself. The assistant is instructed to prepare a cart and stop before checkout.

Stock lookup asks the provider for the displayed quote, currency and timestamp. Verify them in the original app. The planner is instructed to avoid trade recommendations, order tickets, payments and transfers. Skyfall also blocks planned taps on recognized transaction labels. Label detection is incomplete and can miss custom or non-English controls. Use direct voice commands for your own decisions. Never share credentials, PINs or one-time codes with a planner.

### Optional Studio relay

Studio can relay to one fixed OpenAI-compatible model endpoint. Its HTTP server binds to desktop loopback. Set `SKYFALL_STUDIO_TOKEN` to a strong random token in your desktop environment. Use the same token as the **Compatible / Studio** key on the phone. Set `SKYFALL_PLANNER_URL` to the full upstream chat URL and, if needed, `SKYFALL_PLANNER_KEY` to the upstream credential. Keep these values out of Git. The relay is off unless both the URL and Studio token are configured.

For a USB-connected development phone with authorized ADB, run the following on your computer.

```sh
adb reverse tcp:8899 tcp:8899
python -m companion.skyfall_cli studio
```

Set the phone endpoint to `http://127.0.0.1:8899/v1/chat/completions` and select the upstream model ID. Only the model and messages are forwarded, including any enabled images. Studio's existing reverse WebSocket hub also starts, so use a trusted network. Remove the mapping with `adb reverse --remove tcp:8899` when done.

### Privacy and limitations

AI requests include the goal, clarification, recent actions, foreground package, visible text and controls. Vision adds a full PNG, potentially including overlays, notifications and other apps. Use the optional image mode only with a trusted vision-capable provider. Android 11+ supports accessibility screenshots. Older versions may require projection consent. Do not use private apps, credentials, security prompts or lock screens. Detected password screens and selected system windows block inspection, but the accessibility tree cannot identify every sensitive screen.

Leave **Developer Mode** off unless you use desktop automation. Turning it off stops the remote connections and rotates the local bearer token. The planner cannot invoke arbitrary portal methods. It can propose only app launch, indexed tap, focused text replacement, swipe, home, back, clarification or completion. The engine rejects stale plans, unsupported actions, repeated identical actions and exhausted budgets. A stop cancels pending requests and callbacks. It cannot undo an action already dispatched.

## Device acceptance checks

On a test phone verify microphone denial, the listening/speaking transition, tile and assistant launches, notification stop, screen-off cleanup and recovery after a recognition error. Check that “pause” ignores unrelated speech and “Skyfall wake up” resumes. Keep direct SMS and calls off for initial tests. Use a disposable draft and a non-sensitive app to test label ambiguity, grid accuracy, changed-screen rejection and provider cancellation. Check that a stopped session does not perform a delayed action. Test the actual target app before relying on the assistant for independent use.
