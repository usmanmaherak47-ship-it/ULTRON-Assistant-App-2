# ULTRON AI Assistant — v1.0.6 Browser Agent + Living Character Update

Native Android Kotlin app customized from the supplied SARA Starter Kit. Package ID remains `com.sara.assistant` so the new APK can update the installed app without changing its application identity.

## Phone and build
- Target device reported by the user: Infinix X6528, Android 13.
- Build in Termux using `bash setup.sh` once, then `bash build.sh`.
- Output: `~/storage/downloads/ULTRON.apk` (or `$HOME/ULTRON.apk` if shared Downloads is unavailable).
- Add the Gemini API key inside ULTRON under Settings > AI & Accounts. Do not paste API keys into chat.

## Included project modules
Gemini Live voice, phone Accessibility actions, WhatsApp helper, Auto Tasks, Recall/Memory, PDF/text Documents, Code Studio, Termux command bridge with approval, privacy controls, animated backgrounds, animated reactor waves, and red edge glow. Actual use depends on API access, Android permissions and network.

## ULTRON visual behaviour
- Urdu language lock and Charon voice preset by default.
- Neutral, professional operating style; emotion/mood/nok-jhok prompts disabled.
- Main activity is locked to landscape and immersive fullscreen. The dashboard artwork is drawn edge-to-edge at full brightness without blurred/dimmed side fills. The original 16:9 bitmap is horizontally adapted to the phone viewport to keep all panels and touch targets visible; this can widen the artwork slightly on 20:9 screens.
- Dashboard overlays animate reactor arcs, eye glow and timed eyelid blinks, orbiting particles, brighter red energy waves, and the microphone waveform. The mic control toggles the Gemini Live session; waveform and jaw response follow the PCM audio currently played.
- The robot artwork stays fixed in place; only its eye glow/blink and mechanical lower jaw animate. The separate procedural lower-jaw overlay opens/closes from the PCM amplitude currently playing through AudioTrack. It is audio-reactive, not a phoneme-perfect 3D rig.
- Character preview also gets pulsing eye glow, animated background waves and PCM-driven mechanical jaw. Custom human characters can use the existing adjustable mouth overlay.
- Landscape lists and settings groups use compact pages instead of vertical scrolling. Saved chat transcripts use previous/next pages; the live chat shows the latest messages.
- Accessibility is exposed through Settings > Phone & Messaging. Android requires the user to switch the ULTRON Accessibility service on manually in system settings; apps cannot silently grant this protected permission.

## Dashboard behaviour
The submitted ULTRON dashboard image and robot artwork are bundled as app resources. Touch targets map to the original 1536x864 artboard after the full-screen image is scaled to the current landscape viewport. The browser action currently opens URLs in Android's external browser; it is not a fully embedded browser engine.

## Crash diagnostics
- On Android 11+, the app records the previous process exit reason on the next launch.
- Unhandled exceptions and screen-startup errors are written to `Downloads/ULTRON_crash.txt` so they can be read even when Android limits logcat access.
- If a screen cannot be built, an emergency error screen appears with a copy-report button.

## Verification status
Source structure, resource XML, shell scripts, image resources and ZIP integrity are checked in this workspace. This workspace does not contain the Android SDK or Gradle 8.9, so the updated APK has not been compiled or run here. Final compilation, orientation, animation smoothness, voice synchronisation, Accessibility and touch-zone verification must be performed on the target phone.


## v1.0.6 changes
- **Browser agent**: the dashboard Web Browser panel is now a real in-app WebView (search, URL bar, back/forward/reload/home, saved pages, downloads, fullscreen). Voice tools `browser_search`, `browser_open`, `browser_read`, `browser_links`, `browser_click`, `browser_type`, `browser_scroll`, `browser_nav` drive it, so every search/lookup is shown in that panel. `open_app` still launches real phone apps. The Auto-Task agent keeps using Chrome so it can read the screen.
- **Living character**: breathing zoom, audio-driven zoom in/out while speaking, sway, red light ripples and wavy beams from the eyes, sound waves on both sides of the helmet, scan line, rare glitch, running lights on panel borders, animated menu highlight, agent status text in the browser header.
- **All other screens**: animated ambient background (waves, rising particles, breathing glow) and press animation on cards.
- **Voice**: deeper playback pitch (Settings > Character & Voice > Awaaz ki bhaari) plus a deep-voice instruction in the system prompt.
- **Settings**: Email / Gmail ID (Settings > Phone & Messaging, used only to pre-fill the Google sign-in email field; passwords are never typed or saved), browser data clear, Memory Core layout fixed.
- **Crash report**: real crashes/ANR are separated from Android memory/battery kills (the earlier "reason code 3" report was a LOW_MEMORY kill, not a code crash). Reports include device RAM, last actions and fixes, and are saved to Downloads/ULTRON_crash.txt.
- Google may refuse sign-in inside embedded WebViews; searching and browsing work normally. Not compiled here: build on the phone and test.

## v1.0.8 OTA updates (GitHub)
1. One time in Termux: `bash github_setup.sh` (installs git + gh, logs in, creates a public repo, uploads the code).
2. In ULTRON: Settings > About > GitHub repo badlo > `owner/ULTRON`.
3. For every update: raise `versionName` and `versionCode` in `app/build.gradle.kts`, then `bash release.sh "what changed"` (builds, pushes, creates a GitHub Release with ULTRON.apk).
4. On the phone: Settings > About > Check for Updates (also checked automatically at app start every 6 hours). The app downloads the APK and opens the Android install screen; allow "Install unknown apps" for ULTRON once.
Notes: the repo must be public for the app to read releases without a token. Updates install only over the same signing key, so keep building on the same phone/keystore. Never commit API keys.

## v1.0.9 (phase 1)
- Browser history (last 100 pages, saved in Store), tool `browser_history`, `WebAgent.capturePreview()` and tool `browser_screenshot`.
- `ActivityLog`: last 200 real events (tools, URLs, files, Termux commands, errors). Settings > Connection > Activity Monitor shows them live.
- Local project previews (Sites/Coder/Actions) open in the internal browser panel; Chrome is only a fallback when the ULTRON screen is closed. Failed loads show the real error inside the panel and in the log.
- Not compiled by the author of this change: run `bash build.sh` and check for BUILD SUCCESSFUL.

## v1.0.10
- Female voice (Aoede by default, normal pitch) and a warm, expressive tone (Settings > Emotion style: Warm/Cheerful/Calm/Professional). The system prompt says ULTRON was created by Usman.
- `Mind.kt`: ULTRON's own diary (`note_to_self`, `my_notes`), automatic project memory (`my_projects`), and persistent missions that split big jobs into small steps (`mission_create`, `mission_step_done`, `mission_status`, `mission_cancel`). Everything is injected into the prompt each session.
- `Backup.kt`: full backup (memories, chats, diary, projects, missions, settings without API keys, text files of websites). 7 internal copies + Downloads/ULTRON_backup.json, auto every 12 h, restore from Settings > Memory Core.
- Memory Core: big animated count-up tiles; larger text and entrance animations in Settings lists; Coder prompts now demand more powerful websites.
- Not compiled by the author of this change.

## Git workflow (small updates)
- `bash github_login.sh` logs in without a browser (token or device code).
- `bash github_setup.sh` creates a new repo and uploads the code once.
- `bash apply_patch.sh patch.zip "message" [release]` applies only the changed files, commits and pushes only the diff; add `release` to also build the APK and publish a GitHub Release for the in-app updater.
