# Skyfall Voice

## Get started

Open **Run task** on the dashboard. Enable **Skyfall Portal Bridge** in Android Accessibility, then return. Leave **Local commands only** selected and press **Start voice**. Allow microphone access when Android prompts. Wait for **Listening** and say “open Clock”, then “read screen”.

Android's initial setup, permissions, device unlock and app-specific security checks may require a helper or another assistive input. Skyfall has no always-on wake word. It recognizes English commands in an active session. Your Android speech service may process audio online, including in local command mode.

After setup, start or stop a session from **Start voice**, the **Skyfall Voice** Quick Settings tile, or the system assistant gesture. Add the tile using the Quick Settings editor. Use **Default assistant settings** to select Skyfall where Android offers it. Some launchers and device manufacturers restrict assistant gestures.

The floating panel shows the current state. Speech recognition pauses during spoken replies to avoid hearing its own prompts. Wait for **Listening** before speaking again. Say “move” if the panel covers a target. **Type** accepts a command or a confirmation from the keyboard. **Mute** disables listening until you tap Resume. You can also stop via the foreground notification. Screen-off, accessibility shutdown and five minutes without input end the session.

## Speak one instruction at a time

| Say | What happens |
| --- | --- |
| “Open Alight Motion” | Launches the exact app name if installed. |
| “Show numbers”, “read screen”, “tap zero”, “tap Search” | Shows the portal HUD, reads up to twelve controls or selects a target. Ambiguous labels need a number. |
| “Scroll down”, “swipe left” | Moves the page down or the finger left. |
| “Type Hello Sam” | Replaces the focused field's contents. Custom editors may reject Android's set-text action. |
| “Show grid”, “zoom five”, “touch two”, “confirm” | Divides the screen into nine cells, narrows to the center, then taps the top-middle cell after review. Say “hide grid” to dismiss. |
| “Message 202 555 0123 saying I am on my way” | Opens an SMS draft. Check the recipient and message before sending. |
| “Call 202 555 0123” | Opens the dialer. Verify the number and use the dialer's call button. |
| “Back”, “home”, “recent apps” | Navigates Android. |
| “Repeat”, “help”, “cancel”, “stop” | Repeats the last reply, explains commands, cancels the request or ends the session. |

The grid is intended for sighted users navigating custom drawing surfaces. The numbers run from one to nine in reading order. The accessibility HUD starts at zero. A gesture dispatch does not prove the target app completed the operation.

## Multi-step tasks

1. Under **Run task** select OpenAI, Gemini or **Compatible / Studio**. Enter a model ID supported by your account and an API key if required. Custom endpoints take a full OpenAI Chat Completions URL. HTTPS is required except on localhost or 127.0.0.1. Redirects are disabled. Keys are encrypted with Android Keystore. Saving **Local commands only** forgets the stored provider key.
2. Set a limit from 1 to 25. Keep screenshots off initially. Save settings. Start voice and say “task open Maps and find a nearby café” without a pause after “task”, or type the request and select **Run task**. Typed runs use the panel's Type button for confirmations and do not open the microphone.
3. Skyfall reads the active app's controls and asks for one action at a time. The phone runs the loop. Inference runs wherever your provider is hosted. Opening apps, swiping and navigation can proceed automatically. Each planned tap or edit requires “confirm” or “cancel”. A clarification question accepts a spoken or typed response. Approval expires in 45 seconds and is discarded if the observed screen changes.
4. Review the last 30 runs under **Task history**. The journal records the provider mode, time, action types, control numbers and outcomes. It omits goals, dictated text, screenshots, credentials and provider replies. Stop the active session before clearing history.

Try “task open my delivery app and find vegetarian restaurants, stop before checkout”. Check the items, address, price and recipient yourself. The planner is instructed to stop before payments, trades or transfers. This is guidance to a model, not a guaranteed transaction filter. Never delegate trading decisions or rely on speech recognition to authorize financial transactions. Direct commands use label heuristics for additional confirmations, which can miss unfamiliar controls. For custom interfaces, use the voice grid and check the result of each action.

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

Voice and task settings are separate from the existing portal's remote APIs. Disable unneeded servers and remote connections, and secure the portal token. The planner cannot invoke arbitrary portal methods. It can propose only app launch, indexed tap, focused text replacement, swipe, home, back, clarification or completion. The engine rejects stale plans, unsupported actions, repeated identical actions and exhausted budgets. A stop cancels pending requests and callbacks. It cannot undo an action already dispatched.

## Device acceptance checks

On a test phone verify microphone denial, the listening/speaking transition, tile and assistant launches, notification stop, screen-off cleanup and recovery after a recognition error. Use a disposable draft and a non-sensitive app to test label ambiguity, grid accuracy, changed-screen rejection and provider cancellation. Check that a stopped session does not perform a delayed action. Test the actual target app before relying on the assistant for independent use.
