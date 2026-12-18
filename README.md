# Keyloom

Keyloom generates an editable code draft with Gemini, then offers two delivery paths. The existing path uses Keyloom as a normal Android input method with a separate Bluetooth keyboard app you have tested. The optional **Direct Bluetooth HID** path makes a supported Android phone act as a Bluetooth keyboard from Keyloom itself, with saved computer pairings and explicit output-target selection.

Keyloom is a native Java app (`app.keyloom`), minimum API 27 (Android 8.1). It uses the Android framework directly: no Gradle, Android Studio, overlay, Accessibility service, clipboard bridge, or PC companion is required. Direct HID requires Android API 28+ and a phone firmware that exposes the HID Device profile; the original input-method route remains available on older devices and as a fallback.

## Install from GitHub in Termux

Run these commands on the Android device:

```bash
apt update && apt install -y openssl libcurl curl && curl --version
```

Then download and run the installer from the Keyloom branch (not the unrelated desktop project on `main`):

```bash
curl --retry 5 -fsSL -H 'Accept: application/vnd.github.raw+json' \
  'https://api.github.com/repos/heavensassunder/arena/contents/install-termux.sh?ref=arena%2Ff0f0ae9f-arena' \
  -o "$HOME/install-termux.sh" &&
bash "$HOME/install-termux.sh"
```

The installer checks for Android API 27+, installs the Termux build tools, and uses the existing checkout at `~/keyloom-update`. It clones there only if the directory is absent; later runs update that same clean checkout in place, run the offline tests, build and verify `~/keyloom-update/build/Keyloom.apk`, then open Android's package installer. Confirm **Install** and allow installs from Termux if Android asks. No parallel source/build directory is created.

If the version check is unclear, run `bash ~/install-termux.sh --check`; it prints the Android release and API values it detects. Android 8.1 is API 27. For updates, run `bash ~/install-termux.sh` again. The installer only fast-forwards a clean checkout of the expected branch and reuses its local signing identity.

## Direct Bluetooth HID (experimental)

Direct HID is an optional output path for Android API 28+ phones whose Bluetooth firmware exposes Android's HID Device profile. Keyloom registers a combined keyboard-and-mouse HID profile, asks Android to make the phone discoverable during pairing, and sends keyboard reports directly to connected hosts. Mouse/touchpad controls are hidden while the keyboard path is validated. Some phone vendors disable or restrict this profile, so the feature must be tested on the exact phone and computers before relying on it.

1. Keep Keyloom open and visible. Tap **Computers** → **Pair another computer**, approve Android's discoverability prompt, then use the computer's Bluetooth settings to pair with the phone. Repeat for each computer. You can also use **Connect selected** and **Disconnect selected** in Keyloom.
2. In **Computers**, select any number of bonded targets. Keyloom attempts to send the same keyboard input to every selected computer that is actually connected; there is no two-computer app cap. The phone or Android firmware may still limit simultaneous HID connections, so use the connection list as the source of truth. Select one target to send only to that computer; **Connect selected** does not automatically disconnect other hosts.
3. Mouse/touchpad controls are intentionally hidden until the keyboard HID path is validated.
4. Review the draft and tap **Direct HID**. The confirmation names the selected connected computers; check that the intended editor is focused on each before starting. Keyloom sends standard keyboard reports and cannot inspect the computer, verify focus, or confirm delivery. Disconnects or host-side input handling can leave a partial or altered draft. Test a short sample in a blank editor first; never use it in a terminal or password field.

Direct HID maps printable ASCII to a US keyboard layout, uses Enter for line breaks, and rejects non-ASCII input. Set each PC to English (US); the host must report its Caps Lock LED state for upper/lowercase mapping to match. Lab Mode is not available on the direct path. The HID registration is not a background service: Android can unregister a HID app when it is no longer foreground, so keep Keyloom visible. A direct transfer is stopped if Keyloom leaves the foreground. The existing input-method route remains available as a fallback.

## Existing input-method route

1. Open your Bluetooth Keyboard & Mouse app, connect it to the PC, and use its text-input field to confirm ordinary Gboard text reaches the PC.
2. In Keyloom, tap **Keyboard setup**. Enable Keyloom in Android's input-method settings. Android will display its standard warning for third-party keyboards; review it and enable Keyloom only if you trust this app. Keyloom's input method sends the locally staged draft to the focused text field and does not make network requests.
3. In the Bluetooth app, focus its text-entry field. Switch the Android keyboard from Gboard to **Keyloom** using the keyboard switcher. The Keyloom keyboard has Start, Pause, Stop, and Switch controls.
4. On the PC, focus a blank VS Code editor—not a terminal or password prompt. In Keyloom, load the offline sample first, review it, choose a speed, and tap **Prepare for keyboard app**.
5. Return to the Bluetooth keyboard app, confirm the correct text field is focused, select Keyloom if needed, and tap **Start in 3s**. Pause/stop are available in the keyboard panel. Your prepared draft remains saved across switching apps, restarting the IME, and completed/stopped/failed attempts, so you do not need to prepare it again just because you switched away. A partially delivered transfer does not automatically resume; check the PC result before starting it again because it may contain partial output.

The input-method route is not a screen overlay and does not tap Gboard. In ordinary mode it commits each reviewed character, including line breaks, to the focused Android field one at a time at the selected fixed speed. Lab Mode is an explicit exception that sends its synthetic character, correction, cursor-navigation, and pause plan. Whether the third-party keyboard app forwards those inputs correctly depends on that app; test a short multiline sample on the actual device/app pair. Keyloom cannot see the PC display or determine which PC window has focus. Do not use it to enter secrets or type into a terminal.

For code fidelity, use the English (US) layout on the PC and disable VS Code auto-indent and automatic bracket/quote insertion in a temporary workspace. Tabs are converted to four spaces, line endings are normalized, trailing line breaks removed, unsupported characters rejected, and drafts are limited to 100,000 characters. A stopped partial transfer is not resumed automatically.

## Generate and review code

1. Tap **Add key** and save a Gemini API key on the phone. The default model is `gemini-flash-latest`; change it to a text-generation model available to your project if needed.
2. Describe the task, including the programming language. The **Approximate code size** selector offers Standard, roughly 30-minute-size (about 4,500 characters), 1-hour-size (about 9,000), 2-hour-size (about 15,000), 3-hour-size (about 22,500), 4-hour-size (about 30,000), and 5-hour-size (about 37,500). These are rough size requests, not typing-time guarantees; Gemini may return less, and drafts are capped at 100,000 characters. The request allows up to 32,768 output tokens, but the selected model may support less; large presets can be shorter than their character targets or be rejected as incomplete. Larger outputs may use more quota. Only the prompt, selected size instruction, and credential are sent to Google over HTTPS. Do not include secrets.
3. Generation runs in a user-visible foreground notification and continues if you leave Keyloom or open another screen; use Cancel in Keyloom or the notification to stop it. After returning, review the result and explicitly choose whether to load it over the current draft. Android force-stop or system termination can still interrupt a request. Review and edit the returned draft before preparing it for the keyboard app. A quota error stops generation; keys are selected manually, with no automatic rotation or retry loop.

To use code you already have, tap **Import file** beside the draft heading and choose a text-based source file (for example `.py`, `.html`, or `.js`) from Android's file picker. Importing replaces a non-empty draft only after confirmation. The selected file is read into the editable draft; it is not uploaded by Keyloom. Newlines and tabs are normalized for typing, and the same 100,000-character limit and review/preflight checks apply. The picker may also show cloud-backed document providers, which can retrieve a file through that provider.

Keys are stored locally using AES-GCM with an Android Keystore key, not embedded in the APK. Android backup is disabled. The editable draft is saved in Keyloom's app-private preferences, and the input-method route keeps its prepared copy and Lab Mode settings across app/IME switches, process recreation, and typing attempts. Clearing or editing the draft invalidates the prepared copy so stale text cannot be sent; preparing again replaces it. Direct HID sends from the reviewed draft in memory and does not upload it.

**Lab Mode** is an optional, visibly labeled demo setting in the same app and is off by default. For a controlled demo on your own PC/AI, check **Lab Mode · synthetic demo** before preparing the reviewed draft, then review the plan confirmation showing estimated active time, automatic-rest count, the configured probabilities and planned simulated typo/correction counts. The **Mistake probability** slider ranges from 0% to 10% per eligible letter (default 3%); eligible letters are separated by at least 12 characters between typo events. Select **Verbatim-only** to prohibit simulated alterations. The **Automatic rest probability** slider ranges from 0% to 100% (default 50%) per code-boundary opportunity; opportunities are considered after roughly 250–600 characters, with a fallback so long lines cannot defer them indefinitely. The **Maximum automatic rest duration** slider ranges from zero to 120 seconds (default 120); zero disables automatic rests. Rest durations are randomized up to this maximum. Manual Pause/Resume and Stop remain available, with **Skip this pause** during an automatic rest. Lab Mode varies synthetic pacing across 0–3.5 characters per second: zero CPS represents a pause, new targets drawn from 0.45–3.5 CPS are blended into short active pace bands that change every few characters (usually around 1–2 seconds of active typing), and per-character delays vary under a hard 3.5 CPS ceiling. Short syntax-aware hesitations occur around indentation, operators, punctuation, and block boundaries, with longer ones more likely after a closing brace; these are separate from configurable automatic rests. Simulated corrections stay at the active insertion point: they briefly type a mistake, pause, then backspace and retype that short segment. Lab Mode no longer sends cursor-navigation keys to repair an earlier line, avoiding reliance on third-party keyboard apps and editors to translate those keys consistently. An 8% fatigue slowdown accrues across the draft. A capital letter after a non-capital character adds a 150–400 ms Shift-transition delay. The keyboard shows this exact plan's estimate (including random delays and automatic rests) and a live estimate of planned time remaining; manual pauses, the start countdown and device/app overhead are excluded. Estimates are not timing guarantees. A private CSV ground-truth log is written to Keyloom's app-private files after a Lab Mode run ends; it includes the reviewed draft (Base64), profile seed and plan version, planned configuration and timestamped actions with planned and actual waits and whether automatic rests were skipped. Base64 is encoding, not encryption. Use **Delete local Lab Mode logs** in the app to remove these logs. Keep the device private. This is a synthetic demo, not a way to conceal AI assistance; use AI only where permitted. With Lab Mode off, the original accurate fixed-speed typing behavior is unchanged.

## Build manually from a Termux checkout

```sh
apt update
apt install openjdk-21 aapt aapt2 d8 apksigner zip openssl libcurl curl
bash test.sh
bash build.sh
termux-open --view build/Keyloom.apk
```

The first build downloads a pinned, SHA-256-checked API 35 compilation `android.jar` (about 26 MiB) from the Sable Android platforms mirror on GitHub. The APK itself declares minimum API 27. To use an installed platform for compilation, set `ANDROID_JAR` to its absolute path, or set `ANDROID_HOME` to an SDK containing `platforms/android-35/android.jar`.

The local signing identity is under `${XDG_CONFIG_HOME:-$HOME/.config}/keyloom/`. Keep both signing files private and back them up if you need to update an installed copy. An APK signed with a different identity cannot update an existing install; uninstalling first removes saved API keys.

## Troubleshooting

- **Android version check:** `bash ~/install-termux.sh --check` prints the detected release and API. API 27 is Android 8.1. Updating Termux packages does not update Android itself.
- **`CANNOT LINK EXECUTABLE "curl"` or `SSL_set_quic_tls_early_data_enabled`:** run `apt update && apt install -y openssl libcurl curl`, then `curl --version`. If that still fails, use `apt update && apt full-upgrade`, review the proposed package changes, and retry. `--fix-missing` is not a standalone command. For slow downloads, use `termux-change-repo` to choose another Main mirror.
- **Keyloom not listed as a keyboard:** tap **Keyboard setup** again and enable it in Android's language/input settings. When the Bluetooth app's text field is focused, switch input methods from the keyboard switcher.
- **Text appears on the tablet but not the PC:** the Bluetooth app may not forward text committed by an input method the same way it forwards Gboard typing. Stop, check both fields, and do not assume the transfer succeeded. This path must be verified on the actual tablet and keyboard-app version.
- **Tests:** `bash test.sh` runs JVM checks for draft normalization/preflight, per-character pacing, countdown, cancellation, pause/resume, and offline Gemini request/response fixtures. Supply `JSON_JAR=/path/to/json.jar` to run the Gemini fixtures.
