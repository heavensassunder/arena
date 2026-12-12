# Keyloom

Keyloom turns an **Android 11 or newer** phone into a Bluetooth keyboard for a computer. Describe a coding task, generate a draft with Gemini, review or edit it, then send the text as individual keystrokes. No PC companion, VS Code extension, third-party keyboard app, clipboard bridge or accessibility service is required.

Keyloom is a native Java app (`app.keyloom`, minimum API 30, target API 35). It uses the Android framework directly. There is no Gradle project or Android Studio requirement.

## Install from GitHub in Termux

On the phone, first make sure Termux can run `curl`. Use APT directly: `pkg` uses `curl` for mirror checks and can fail if `libcurl` was upgraded without OpenSSL.

```bash
apt update && apt install -y openssl libcurl curl && curl --version
```

Once you see a version number, download and run the [Bash installer](install-termux.sh) from the Keyloom branch, not the desktop app on `main`. No source ZIP is needed.

```bash
curl -fsSL -H 'Accept: application/vnd.github.raw+json' \
  'https://api.github.com/repos/heavensassunder/arena/contents/install-termux.sh?ref=arena%2Fbb3569fc-arena' \
  -o "$HOME/install-termux.sh" &&
bash "$HOME/install-termux.sh"
```

The script checks the phone's Android API level, installs missing build tools, clones `arena/bb3569fc-arena` into `~/keyloom-git`, runs the offline tests, builds and verifies `~/keyloom-git/build/Keyloom.apk`, then opens Android’s installer. Confirm **Install** on the phone. If prompted, allow Termux to install apps. To check only the Android version detection without installing anything, run `bash ~/install-termux.sh --check`.

For updates, run `bash ~/install-termux.sh` again. It only fast-forwards a clean checkout of the expected branch and reuses your local signing key. If you installed a separately signed APK before, see the signing note below.

## Build manually from a checkout

Keep the checkout inside Termux’s home directory rather than shared Android storage. From the directory containing `AndroidManifest.xml`:

```sh
apt update
apt install openjdk-21 aapt aapt2 d8 apksigner zip openssl libcurl curl
bash test.sh
bash build.sh
termux-open --view build/Keyloom.apk
```

Allow Termux to install apps if Android asks. The same APK can be installed on both Android 11 and Android 13.

- The first build downloads a pinned, SHA-256-checked API 35 `android.jar` (about 26 MiB) from the Sable Android platforms mirror on GitHub. Later builds use the local copy. To use an installed platform instead, set `ANDROID_JAR` to its absolute path, or set `ANDROID_HOME` to an SDK with `platforms/android-35/android.jar`.
- `build.sh` compiles resources with AAPT2, compiles Java with `javac`, generates DEX with D8, then aligns, signs and verifies the APK. Termux’s `aapt` package supplies `zipalign`.
- The local signing identity is under `${XDG_CONFIG_HOME:-$HOME/.config}/keyloom/`. Keep both files private and back them up if you need to install updates. An APK signed by a different build environment cannot update an existing install. Uninstalling first removes saved keys.

## Test Bluetooth before adding a Gemini key

1. **On the phone**, close any other Bluetooth keyboard app. Tap **Connect PC**. On Android 12 and newer, grant **Nearby devices**. Android 11 uses the legacy Bluetooth permissions. Keyloom does not scan for devices or request location.
2. Tap **Make visible for 2 minutes**. **On the computer**, add a Bluetooth device, select the phone and compare the pairing code on both screens. Keep Keyloom visible. If already paired, tap **Refresh** and select the PC. When the connected name appears, tap **Done**.
3. Open an empty file in VS Code. Select the **English (US)** keyboard layout on the computer and turn off Caps Lock. Disable automatic indentation and pair insertion as described below.
4. Tap **Try a sample** on the phone. This loads a short Python function without making an internet request. Review it and choose a speed (1–16 characters per second).
5. Click in the empty editor, tap **Type on PC**, verify the destination, then **Start in 3s**. Compare the received text with the phone. **Pause** / **Resume** keep your place. **Stop** ends the session; a new session starts at the beginning.

**Keep the intended editor focused.** A Bluetooth keyboard cannot tell which PC window is active, read the file or check the result. Never aim it at a terminal, password field or an untrusted computer. Newlines are real Enter keys. No input begins automatically after generating, pairing or reconnecting. Leaving the app, losing phone-window focus or losing the connection stops typing.

### VS Code input settings

VS Code can add characters of its own while a keyboard is typing. For an exact comparison, these settings in a temporary workspace prevent common edits:

```json
{
  "editor.autoIndent": "none",
  "editor.autoClosingBrackets": "never",
  "editor.autoClosingQuotes": "never",
  "editor.autoClosingComments": "never",
  "editor.formatOnType": false,
  "editor.acceptSuggestionOnEnter": "off"
}
```

The keyboard accepts printable US ASCII and line breaks. Tabs become four spaces; line endings are normalized and trailing line breaks removed. Review any changes before sending. Unsupported characters and drafts over 16,000 characters are rejected **before** transmission. If Android rejects a key report, the session stops rather than replaying a possibly duplicated character. Check the result on the PC.

## Generate code

1. Tap **Add key**. Choose one of three slots, enter a Gemini API key **on the phone**, and save. The default model ID is `gemini-flash-latest`; change it to a text-generation model available to your project if needed.
2. Type a prompt including the programming language, then tap **Generate**. Only the prompt, generation instructions and selected credential are sent to Google over HTTPS. Do not put secrets in a prompt. Keyloom does not upload the PC screen, editor contents or existing draft.
3. Review the editable Gemini draft before typing. Use AI assistance only where permitted. Timing is a fixed, user-selected speed; Keyloom does not simulate mistakes or disguise generated work.

Keys are stored locally using AES-GCM with an Android Keystore key, not embedded in the APK. Tap the key label to replace, remove or explicitly select a key. A quota response stops generation and displays a retry message. There is no automatic account switching or retry loop. An unsuccessful request does not replace the current draft.

## Troubleshooting and tests

- **`CANNOT LINK EXECUTABLE "curl"` or `SSL_set_quic_tls_early_data_enabled`:** run the first APT command above. If `curl --version` still fails, run `apt update && apt full-upgrade`, review the proposed package changes, then test `curl --version` again. `--fix-missing` is not a standalone command and does not fix a mismatched library. For slow downloads, use `termux-change-repo` to choose another Main mirror once curl works.
- **Installer reports an Android version/API check failure:** run `bash ~/install-termux.sh --check`. The installer prints the Android release and SDK values it can read. API 30 is Android 11. If it says it cannot read the API level, share those diagnostic lines; do not reinstall Termux based on that message alone.
- **Keyboard unavailable:** Android version alone is not enough. The manufacturer must enable the classic Bluetooth **HID Device** profile. Keyloom checks registration on **Connect PC**. Close other keyboard apps and retry. Generation and editing still work without HID.
- **Paired but not typing:** remove the old pairing on both devices and pair again from the PC while Keyloom’s connection panel is open. Confirm the PC accepts Bluetooth keyboards. Check the selected layout and slow the slider if the PC misses characters.
- **Tests:** `bash test.sh` runs plain Java tests for character mapping, normalization, countdown, pacing, cancellation, pause/resume and failed reports. To also run the offline Gemini response fixtures, supply a JVM implementation of `org.json`: `JSON_JAR=/path/to/json.jar bash test.sh`. The SDK’s stub `android.jar` is not a runtime implementation.
- **Device check:** on each phone, test the offline sample, pause/resume, stop during the countdown, and switching away mid-transfer. Check that switching back does not restart input. Only then test a live Gemini request with your own key.
