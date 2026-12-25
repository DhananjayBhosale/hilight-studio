# Changelog

All notable changes to HiLight Studio are documented here.

## 1.0.20-rc.1 — 2026-12-25 on Google Play open testing; GitHub edition not released yet

Added
- The notification inspector shows what HiLight decided for each notification, for example "App rule matched. No light: Do Not Disturb." A notification that no rule matched has an "Add app rule" button.
- A new rule starts with a color that no other rule uses.
- "Low battery warning" in Setup → Device signals: three red blinks when an unplugged phone falls to 15%. It is off by default. Battery Saver and "Pause on low battery" don't hide it; quiet hours, Do Not Disturb and face-down mode do.
- A Quick Settings tile can be added from Setup.
- Motion that shows what changed: rules slide to their new place, options unfold from their switch, a new rule or saved style scrolls into view, Stop drains with the time left of a test, and the Live screen changes smoothly. With "Remove animations" on, everything changes at once.

Changed
- The notification inspector leaves out ongoing notifications such as music, timers and calls. They never light, and they pushed the real ones off the list.
- Play edition only: the first open after this update shows a small card with what is new, on a close-up of the camera bar. A tap outside the card closes it. The card opens dark, the camera bar slides in and its lights come on one by one; the light then plays each line in turn, and a tap on a line plays it again. The support choices are below. A monthly supporter sees a thank-you instead. A lifetime supporter gets a pop-up of their own: "Thank you for supporting HiLight Studio" with their light ring, its heart beating with the light.
- Play edition only: a lifetime supporter gets a ring of light around the heart in the support card.
- Play edition only: the app is now called HiLight Studio, like the GitHub edition. The privacy text says what internet access is for: Google Play uses it for app updates and support payments.
- Clearer Live, Apps, Style and Setup screens in English and Japanese. Unsaved edits survive rotation, and controls fit at large text sizes.
- An "alert only once" update lights a text rule the first time it matches.
- "Learn the next message" ends after five minutes.
- Do Not Disturb stops a flash that is already playing, and quiet hours start on their minute.
- The light process turns the LEDs off and ends when the app is uninstalled. The renderer revision is now 15, so an older running renderer is replaced after the update.

Fixed
- The app starts even when a saved setting is damaged.
- Switching HiLight off is repeated until storage takes it, so an old look can't stay lit.
- An older alert no longer replaces a newer one, and shown notifications no longer flash again after a reconnect.
- A rule for one person no longer lights for everyone in a group that person is in.
- Importing rules keeps chats that share a name, and imported rules can always be exported again.
- The inspector no longer keeps message text in memory.

Not confirmed on a phone yet: root on KernelSU, stopping the light after an uninstall, and the smoothness of the new motion.

## 1.0.19-rc.1 — 2026-11-11

- Fixed a likely cause of root startup timing out (`phase cleanup, failure timeout`) after a reboot or with a leftover renderer: the cleanup scan no longer starts a `readlink` process per kernel thread. An old renderer now gets TERM, then KILL after about five seconds if the exact same process is still running; the overall limit is 15 seconds. Copy LED diagnostics adds `renderer_stuck` and `other_renderer_running`. After a reboot, root no longer tries to stop the previous boot's renderer; the app forgets it, because that stop call is what timed out under KernelSU. False "renderer stuck" reports are also fewer. A previous renderer that already exited, or whose process ID now belongs to a kernel thread, no longer makes every root retry fail. This has been unit tested only and needs confirmation on a rooted Pixel 11 Pro with KernelSU.
- Fixed a crash reported by Play (IllegalStateException in Shizuku's permission check, 4 crash clusters in 1.0.18-rc.1): HiLight now treats a Shizuku that has not accepted it as Failed and shows "Shizuku didn't accept HiLight. Restart the app to connect again." with a new Restart app button next to Retry and Open Shizuku, instead of crashing. Checked on a Pixel 11 Pro XL in both editions: stopping Shizuku while the app was open no longer crashed it, and Restart app reconnected. A stuck Shizuku status check no longer blocks the next one after Shizuku comes back.
- Root is found again after a reboot or app update without a hard restart: while root shows Unavailable, HiLight looks for su again about every five seconds, and starts root by itself when it appears and HiLight is on. Needs confirmation on a rooted Pixel 11 Pro.
- The Live screen now says "Not connected" when no renderer is connected (tap opens Setup), "Paused" with the reason when a guard holds the LEDs dark, and "resting" during the duty-cycle rest, instead of showing "on".
- The app no longer freezes if the renderer stalls: Shizuku status checks run off the main thread and wait at most one second, reporting the last known status as unconfirmed.
- Copy LED diagnostics (schema 4) adds Shizuku state and the reasons the light may stay dark (notification access, quiet hours, Do Not Disturb, face-down, screen). Fixed fields only, no raw error text or notification content.
- Added "Color follows battery level" in Setup → Device signals: while charging, the color moves from red through amber to green with the battery. It works with every charging style and the battery-level bar, and is off by default.
- Added a Call style choice for the incoming-call signal in Setup → Device signals, with the same styles as charging. Pulse remains the default, so nothing changes until you pick another style. The call light no longer restarts its animation every two seconds while ringing. The renderer revision is now 9, so an older running renderer is replaced after the update.
- Grouped Setup into five collapsible sections: Connection and permissions, When lights show, Device signals, Testing and diagnostics, and App. Connection opens by itself when the renderer or notification access needs attention. Open and closed sections and the scroll position survive switching tabs, and TalkBack reads Expanded or Collapsed with each section title.
- Shorter text throughout: helper lines under settings, cards and buttons are now one sentence or removed (English and Japanese). Confirmation and safety warnings are unchanged.
- The "Try an effect" buttons can no longer be tapped while they are disabled (switch off or no renderer); before, a tap started a test that showed nothing.
- Play edition only: a redesigned support pop-up with eight animated LEDs (a still rainbow when animations are turned off), the two prices, Maybe later and one line of renewal terms. It also shows once on the first open after an update, never on a fresh install, never for supporters (it waits for Google Play to confirm ownership), and at most once per version; it counts as shown only after you answer it, so rotating the phone can't lose it. Monthly support is remembered offline, a purchase Google Play has not confirmed shows Try again, and the attribution card's caption was removed.
- Play edition only: the support buttons now always respond to a tap, explain why Google Play could not load the product, and offer Try again. Try again also re-checks owned purchases, so a purchase whose acknowledgement failed is retried, and "already owned" now grants the badge. Tapping while prices are still loading waits instead of showing "unavailable", a cancelled pending payment no longer leaves "Payment is pending", monthly supporters are remembered when offline, and the log names Google Play's reason when a product is missing. The buttons can no longer stay on "connecting" after Play disconnects.
- Existing rules, settings and renderer ownership safeguards remain intact. Stuck-LED (#28) and recording-only tally (#42) reports are not addressed in this version.
- Experimental GitHub release; the separate Play edition is intended for Open testing.

## 1.0.18-rc.1 — 2026-10-06

- Added charging styles including heartbeat, pulse and rainbow in Setup → Device signals. Existing blinking defaults, charged color, battery gauge and brief display limits are preserved.
- Fixed Shizuku recovery when its manager returns before the previous renderer finishes exiting. Disconnect now cancels queued reconnects without leaving an unnecessary reconnection block.
- Improved root recovery from unreadable cached status and previous-boot heartbeats, and restored root startup when availability arrives during initial renderer discovery.
- Existing rules, settings and renderer ownership safeguards remain intact. These recovery changes need affected-device confirmation; the reported KernelSU cleanup timeout is not confirmed resolved.
- Experimental GitHub release; the separate Play edition is intended for Open testing.

## 1.0.15-rc.1 — 2026-09-20

- Release candidate for GitHub, version code 17; not a confirmed fix for the KernelSU reports.
- Root cleanup uses Android’s platform shell explicitly, retaining exact process checks and cleanup deadlines. The faster process scan from the targeted test is retained.
- Copy LED diagnostics now includes fixed root startup/failure fields and handoff state, without raw logs or notification content.
- Setup shows retry guidance and the previous error when root is available but the renderer is disconnected.
- Existing rules, preferences and permission requirements are unchanged. Affected-device confirmation is still required before general rollout.

## [1.0.14-experimental] - 2026-09-18

- Fixed command-output and stdin handling that could stall root startup; startup errors now identify the failed stage. The reported KernelSU case still needs affected-device confirmation.
- Added selectable 1–3 second pending-notification reminders with safe minimum gaps and overdue reconciliation when Android wakes the app. Deep sleep can still delay reminders.
- Added private rule export/import with validation, duplicate detection and conflict protection.
- Added optional app-icon colors for notification rules, with background extraction and manual-color fallback.
- Added expandable groups, independent identities and ordering controls for multiple rules per app. Existing rule cards may display in storage/priority order rather than the previous automatic visual sort.
- Added an optional static two-second battery-level gauge on plug-in and at the configured charged threshold. Existing light restrictions still apply.
- Retained all renderer safety limits. Recording-only camera detection remains unavailable. Physical LED behavior is not proven by emulator tests.

## [1.0.13-experimental] - 2026-09-12

- Fixed two root-recovery blockers: a departed renderer's PID being reused by an unrelated process,
  and AUTO remaining on an ADB fallback after the root renderer has safely exited and root is available
  again. Exact process ownership and successor cleanup remain required. The overnight Magisk report
  still needs confirmation on the affected phone.
- Added an optional **Notify when Shizuku stops** setting. After a previously working connection is
  lost, a notification opens Setup. An opted-in user can also receive a recovery notice after reboot;
  this does not start a renderer or request root permission at boot. Notification permission is required.
- Added Meter, Strobe, Heartbeat, Bounce, Radar, Converge and Glitch animations, adapted from
  [PR #39](https://github.com/DhananjayBhosale/hilight-studio/pull/39) by @saboooor. Existing duration,
  brightness, rest and cleanup limits still apply. Renderer implementation revision is now 8.
- Preserved existing rules, saved looks, quiet hours and notification behavior. See the
  [September 12 feedback audit](docs/FEEDBACK-2026-09-12.md) for reviewed requests and remaining limits.

## [1.0.12-experimental] - 2026-09-07

- Fixed helper heartbeat scheduling and freshness across wall-clock corrections, and added safe
  retry for a disconnected root renderer. Renderer implementation revision is now 7.
- Fixed automatic Shizuku routing after replacing an older renderer during an app update.
- Added complete saved presets and gradient endpoints to app rules, preserving existing rule looks.
- Added silent-notification filtering and app exclusions for the Any app rule.
- Added optional brief reminders for pending notifications, with dismissal/unlock cleanup and
  existing quiet/battery guards. Device sleep may delay reminders.
- Added optional day-specific quiet hours while retaining the existing daily schedule.
- Added optional charging indicators and DND activation signals, plus incoming-call indication for
  apps that supply Android's explicit incoming-call notification marker.
- Made delayed notification tests report known blockers before their countdown, including DND.
- Clarified that camera/microphone activity does not identify video recording. The one-minute
  activity limit remains unchanged. See [the complete feedback audit](docs/FEEDBACK-2026-09.md).

## [1.0.11-experimental] - 2026-09-02

- Kept an ordinary notification alert running when the notification itself wakes the screen, while
  still stopping it on unlock and still stopping per-rule **Only while the screen is off** alerts as
  soon as the screen wakes. This addresses the lifecycle sequence reported for Discord's first alert
  and was confirmed working by the reporter on September 6.
- Added a clear message when an in-app preview or end-to-end notification test is currently blocked
  by quiet hours, Battery Saver, low battery, or the applicable face-down guard.
- Split the former **When to stay dark** settings into **When HiLight can glow** and **When HiLight
  should pause**, with each live suppression reason shown beside the section that controls it.
- Added a compact Dhananjay Tech attribution link at the top of Settings.

## [1.0.10-experimental] - 2026-08-29

- Bumped the privileged renderer implementation revision to 5 so Shizuku, ADB, and root restart an
  older revision instead of silently reusing the released v1.0.9 renderer.
- Made cleanup readback treat nonzero RGB as shadowing, RGB-dark but inexact ARGB as Binder-accepted
  and unverified, and only an exact ARGB match as framework-effective. This changes diagnostics only;
  LED writes, cleanup attempts, session release, and timing remain unchanged.
- Ignored late state deliveries after renderer shutdown so they cannot mutate release revisions,
  re-arm cleanup without a render thread, or restart the privacy observer.
- Made the app picker include installed packages remembered from named notifications, even when they
  have no launcher activity. Forgetting remembered chats removes these extra picker entries.
- Made notification and while-open rules discoverably coexist for the same app, and added a safe
  **Copy settings to another app** action for whole-app rules without carrying chat or keyword data.
- Added exact typed entry to time-slider value pills. Typed seconds reject non-finite values and are
  clamped to the slider's currently unlocked range, so duration safety confirmations still apply.
- Added a five-second delayed self-test notification so the screen can be locked before it posts.
- Added **Only while the phone is face down** as both a global guard and an option on individual
  notification rules. The first use requires a shared **Needs testing — use with care** acknowledgement.
  A foreground service watches the gravity/accelerometer signal with hysteresis and a settling window;
  missing, stale, or unavailable readings fail closed and leave the LED array fully off. Lifting the
  phone cancels a gated alert through the normal renderer release path.

## [1.0.9-experimental] - 2026-08-27

- Added a bounded stuck-LED mitigation. After the existing pre-release black sequence, the renderer
  closes its normal session and repeats alpha-black → canonical black through three fresh,
  low-priority sessions. The same three-pass recovery runs before a new renderer reports ready.
- Added a hard renderer compatibility fence: the 1.0.9 candidate uses renderer revision 4, status
  schema 6, and Shizuku service version 1004. Visible/current state is never replayed to an unknown
  or mismatched daemon. A minimal disabled state may be sent to hold output dark while Shizuku removes
  and rebinds a mismatch once, then fails closed if ownership cannot be resolved.
- Split state receipt, render-thread settlement, and full release into separate revisions. Handoffs
  now wait for a closed session and terminal cleanup, while ADB and root helpers use cooperative
  shutdown cleanup before their process exits.
- Required every ADB/root helper launch to carry a valid explicit instance ID and added a singleton
  process lock. After the old process or binder is proven gone, the app makes the new renderer finish
  one disabled cleanup request before replaying desired output. A newly observed bridge instance is
  retargeted and receives the saved state once with `arm=false`, so a restarted helper does not stay
  dark or restart the auto-off clock.
- Added truthful cleanup outcomes for Binder acceptance, framework readback, shadowing, I/O failure,
  and exhaustion. **Copy LED diagnostics** exports only allowlisted lifecycle data, and **Retry LED
  cleanup** runs the black-only three-pass recovery while HiLight is off and idle.
- Enforced the five-minute ambient ceiling in the renderer itself, including raw bridge documents.
- Kept temporary dark frames inside an animation separate from terminal shutdown: a Breathe trough
  closes only the normal visible session, while expiry, master-off, source changes, and a configuration
  that never produced visible output run the full recovery cycle once.

The mitigation never asks an RGB channel to light, but framework acceptance and readback do not prove
that the physical panel switched off. Pixel 11 Pro testing remains required before claiming the
reported hardware latch is eliminated.

## [1.0.8-experimental] - 2026-08-25

- Released the light session whenever a rendered frame is dark, so an idle or temporarily dark
  HiLight effect no longer masks Android's own effects such as Gemini lighting.
- Restored saved **While open** rules when Android reconnects HiLight after a reboot or the app
  process returns, and replaced the ten-second event snapshot with retained activity lifecycle
  tracking. Already-open apps and temporary system overlays are now handled reliably. Usage access
  remains required.
- Sent alpha-only black followed by canonical black before releasing an animated alert. This made
  Android process two distinct black states, but did not eliminate every reported Pixel 11 Pro latch.
- Cleared and released privacy-activity output as soon as microphone or camera use ends, including
  when the array was already idle before that activity started.

## [1.0.7-experimental] - 2026-08-23

- Enabled reproducible, developer-signed builds for the initial F-Droid submission. This release
  contains no app behavior changes from 1.0.6.

## [1.0.6-experimental] - 2026-08-23

- Added a manual **Check for updates** action under Setup. It includes experimental GitHub
  prereleases, reports whether the installed version is current, and opens the matching release page
  when an update is available. It never checks in the background.
- Added **privacy activity rules** for microphone and camera use. A rule can cover any app or one
  selected app, stops immediately when the activity ends, and defaults to 10 seconds lit followed by
  a 10-second cooldown for at most one minute per continuous use. The animation, colours, timing,
  speed, and brightness are all configurable.
- Added **automatic root support**. Rooted phones use a root-owned renderer after the root manager's
  one-time approval, with no Shizuku or ADB setup. Failed or denied root access falls back cleanly to
  the existing setup choices.
- Made renderer handoff fail closed: the next root, Shizuku, or ADB renderer cannot drive the array
  until the previous one has acknowledged an idle state or stopped.
- Enabled R8 code shrinking and optimized resource shrinking for release builds. Removed the duplicate
  full-size launcher bitmap and stored the in-app copy as a smaller lossless WebP, cutting the local
  release artifact from about 45 MB to about 2.7 MB.
- Added release checks that build the standalone helper and prove R8 kept the ADB and Shizuku entry
  points.

## [1.0.5-experimental] - 2026-08-22

- Added **Japanese**. Every user-visible string moved out of the code and into resources, and the app
  now declares its languages, so Android's own per-app language picker can show HiLight in Japanese
  while the rest of the phone stays in English.
- Terms are fixed by a glossary rather than translated string by string, so the same English word does
  not become two Japanese ones. Product names (HiLight, Shizuku, ADB, LED) stay in Latin script, and
  Android's own Japanese is followed for the system features HiLight talks about, so a button and the
  Settings screen it opens agree with each other.
- Two things extraction turned up that were bugs in English too: the Quick Settings tile chose its
  accent colour by comparing a *label* to the word "Rainbow", and the catch-all rule stored its own
  name, so a rule created in one language kept that name in the other.
- Added **per-contact rules**: a colour for one person or one chat, so a message from a chosen contact
  lights the array differently from everything else in the same app. Works with WhatsApp, Google
  Messages, Telegram, Signal, Slack, Discord and anything else that names the sender in its
  notification, and needs no permission beyond the notification access the app already asks for.
- Chats are never typed in. HiLight offers the chats it has already seen, the system contact picker,
  or a "learn the next message" mode that captures the name exactly as the app writes it. A rule
  remembers the chat's stable id on first sighting, so renaming a contact no longer breaks it.
- Added a **notification inspector** under Setup, which shows what HiLight reads from each
  notification and can be copied or shared to explain why a rule is not firing. Message text is never
  shown and never exported.
- Added **Forget remembered chats** under Setup, which clears the remembered chat names without
  touching existing rules.
- Rule cards now show when a rule last matched, so a rule that never fires is visibly a rule that
  never matched rather than an array that is broken.

## [1.0.4-experimental] - 2026-08-20

- Released the first APK signed with HiLight Studio's permanent release certificate, establishing
  a stable update identity for future GitHub releases.
- Released the HiLight session as soon as the array goes dark, so system effects such as calls and
  Gemini can resume without waiting for the helper to stop or the phone to reboot.

## [1.0.3-experimental] - 2026-08-20

- Fixed notification alerts that could leave the LEDs lit indefinitely, end early after an
  unrelated settings update, or continue after the phone was unlocked.
- Added a **Pause in Battery Saver** option and changed the default low-battery pause from 20% to
  10%.
- Reset the brightness taper after the array has been dark, so a newly armed effect starts at full
  brightness.
- Made renderer handoff explicit so only one renderer drives the array at a time.
- Changed ADB setup to a two-line reset-then-start flow, with separate commands for PowerShell and
  Windows Command Prompt.

## [1.0.2-experimental] - 2026-08-19

- Corrected the ADB command shown in the app's setup screen.
- Added automated tests for LED duty-cycle, taper, rest, and quiet-hours safety behavior.
- Hardened the release workflow, build verification, and contributor resources.

## [1.0.1-experimental]

- Added the unified HiLight Studio logo across the app and repository.

## [1.0.0-experimental]

- First experimental GitHub release.
