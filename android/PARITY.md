# Android parity checklist

This checklist tracks unfinished work. A checked item means a component exists and has local tests; it does not mean the complete feature is available in the app.

## Verification status (2026-12-06)
- Android JVM suite covers timer, recovery, break policy, emergency challenge, calendar and laptop-follow logic. Android debug build passed.
- Desktop full regression passed, including isolated Electron overlay recovery, Discipline, Focus, break collision, Calendar and emergency arithmetic. Google interactions in those tests are mocked.
- Isolated pairing, pinned TLS, authentication, replay, revocation, configuration and remote action tests passed. This is not a live phone-to-laptop test.
- Connected physical phone reported Android 16, Calendar/camera/notification permissions granted, and overlay and exact-alarm access allowed. It was not on the battery-optimization exemption list. These are permission observations, not proof of background delivery or reboot recovery.
- Still needed: physical-device tests for alarms, reboot/process death, strict overlay and emergency recovery, event boundaries and actual paired remote commands; test other Android/OEM behaviors separately. Do not mark complete based on unit tests alone.
- Android reliability milestone adds a settings view for exact-alarm, overlay, notification and battery status; overdue timer/rest recovery wakeups; scheduled Focus boundary wakeups; and app-update wake rearming. These paths need physical-device lifecycle validation.
- On the connected Android 16 phone, after installing the reliability build Android registered the app-update receiver and showed a scheduled exact wake; after its due time the next wake was scheduled one minute later. This verifies one live rearm cycle, not reboot, Doze, or Focus-boundary behavior.

## Session engine
- [x] Pure timer, work-schedule selection, Discipline occurrence, access-window and per-break policy foundations with JVM unit tests.
- [x] Experimental flow runner with saved state, long/mega interrupts and per-break skip/postpone rules; opt-in schedule alarms and Discipline overlay paths exist.
- [x] Sit/stand transitions can be postponed with configured durations and a persisted daily limit; a postponed transition resumes after the selected posture interval.
- [x] Laptop rule-based and flow-based schedules can be replicated as read-only phone schedules with independent timers, including per-direction transition strictness and custom activity display settings.
- [x] Phone-owned rule-based schedules can be created, edited, started and scheduled; custom flow activities expose their overlay, pause, color, message and work-counting settings.
- [x] Scheduled laptop Focus windows have phone-side strict and semi-strict controls and timed emergency access; these paths still need end-to-end physical-device verification.
- [x] Phone-owned schedules can define weekly Strict or Semi-Strict Focus windows. These use the phone's schedule and keep posture reminders active during Important Time; physical-device testing remains necessary.
- [x] Manual phone Focus offers Strict and Semi-Strict modes; an overlapping Strict scheduled session remains Strict. Real-device overlay and lifecycle verification is still required.
- [x] Phone work-activity duration changes can be undone while the same activity is running, without changing counted work or daily limits. Protected breaks and expired or changed activities cannot be restored through undo.
- [x] Phone dashboard can start a postponed break when the minimum gap and protection rules allow, and apply a compatible locally edited flow order while preserving progress and limits. Duration reset survives a service restart if the same activity and deadline remain valid.
- [x] Eligible restart, skip, session/limit/counter reset and flow-order changes can be undone for 30 seconds. Break skip or postponement can restore the break when the state is still compatible; undo never dismisses a newly active protected break.
- [x] The phone dashboard can reset today's counters and limits with confirmation and start a short break subject to protection and minimum-gap rules. Counter reset undo preserves subsequently counted work when the same activity is still running.
- [x] The phone persists whether it is paused manually or waiting for the next activity, and shows Start next for the latter.
- [x] Starting a postponed non-strict break can be undone while it is still the same break and the postponement is still valid. A strict break cannot be dismissed through undo.
- [x] Duration changes to a running non-strict flow or periodic break can be undone or reset while the original deadline still has at least 30 seconds remaining. Strict breaks cannot be shortened this way.
- [x] The laptop remote can request a short break or start Strict or Semi-Strict Focus. Laptop-side protections remain authoritative; these new actions require a desktop update and end-to-end device verification.
- [x] Phone and laptop remote quick-break choices include configured short and long durations, fixed options, and a custom duration within the supported range. Phone Shuffle and Reverse apply to the current session without changing a laptop-owned schedule.
- [x] The phone can start named rests and request named or preset laptop rests, including strict rest. Only a non-strict laptop rest can be ended remotely; live device verification remains outstanding.
- [x] Phone Reset session starts the first activity and resets break progress while retaining today's counts and limits, matching the desktop action.
- [x] Rule-based short-break progress shows remaining counted work instead of a flow estimate.
- [x] Optional phone water reminders support a dismissible, timed fullscreen overlay with notification fallback. They do not cover protected breaks, Focus, rests or Important Time. Enabled state, interval and timeout can sync from a new laptop build; live sync and overlay behavior need device verification.
- [x] Phone activity history has configurable 7–365 day retention and a 1,000-event cap; it remains separate from the laptop log.
- [x] The phone log records observed Focus and Discipline state changes and manual-rest starts and completions; it does not reconstruct events missed while services are stopped.
- [x] Important Time has a main navigation tab and supports planned future and overnight commitments, subject to the existing protected-session editing restrictions.
- [x] Phone voice commands use the device speech service and support timer actions, status, named rests, timed pauses, strict Focus and settings. Actions require confirmation, reject stale activity targets and use timer protections; the Focus service rechecks protection. Desktop voice syntax and stop/complete semantics are not fully matched; device recognition and offline availability depend on Android.
- [x] Optional phone-only screen-off pause uses an independent hold, never pauses breaks or Important Time, and does not interfere with Both mode. This uses screen state rather than desktop system-idle detection.
- [x] Break, posture, water, postponement, reset, Focus and rest events have in-app tone selection, preview and volume, using separate silent notification channels to prevent double playback. Playback respects Android notification access, silent mode, calls and Do Not Disturb. Focus sounds are suppressed during Important Time; device checks remain necessary.
- [ ] Persistent editable rule-based and flow-based schedules, all transition and break controls, daily counters, undo, activity log, sounds and settings.
- [ ] Production timer service, state recovery after process death/reboot, schedule boundaries, and pause ownership for overlapping Focus, Discipline, breaks and access windows.
- [ ] Long/mega break arbitration, minimum gap, all desktop postponement/skip limits and transition behavior, tested against desktop scenarios.

## Phone protection
- [ ] User-controlled permission onboarding, background execution, lock/overlay lifecycle, permission denial/revocation and recovery.
- [ ] Focus and Discipline UI, activity controls, strict and non-strict rules, fixed session deadlines, and no blocked-screen recovery loops.
- [ ] The timed 20-question emergency challenge is connected to phone protection overlays, with fresh questions after timeout; verify the full exit and recovery on a physical device.
- [ ] Important Time planning, selected device calendars and five-minute refresh exist; verify temporary access and event changes on physical devices, including phone posture continuity while the laptop is paused.
- [ ] Verify time, reboot, sleep, multi-window, navigation, calls, different Android versions and OEM restrictions on real devices.

## Laptop control (same network)
- [x] Isolated HTTPS server, certificate pinning client, paired-device encrypted storage, request signatures, expiring invitation and server-instance replay guard have local tests.
- [x] Experimental Settings pairing code, phone pairing, status, Pause/Resume, Restart, Skip, duration adjustment, Undo and selected postponements; local host/authentication tests pass.
- [x] Phone posture timer keeps running during qualifying Important Time; paired laptop access deadlines are read over the authenticated connection. Transition notifications and actual cross-device behavior still need phone testing.
- [x] Laptop schedules and supported settings are refreshed while the phone app or timer service is running; the laptop remains the source of truth for replicated configuration.
- [x] Paired laptop timer observations can align the phone's matching schedule, including work, transitions and breaks. Important Time keeps posture reminders running; a lost connection holds a laptop-following phone timer after protected reminders. Local tests cover the handoff; real-device end-to-end verification remains required.
- [x] With automatic starts enabled in Both mode, the active laptop schedule can replace a different manual phone schedule after protected activities finish; the phone keeps its current timer during Important Time or when the laptop is unavailable.
- [x] Short-lived QR invitation display and phone scanner with manual fallback; QR payload round-trip tested locally.
- [x] A paired phone can discover a listening laptop on the local network after an address change; it saves an address only after pinned TLS and a signed status request succeed. If the laptop's selected address disappears and exactly one private address remains, the desktop attempts to rebind. Discovery needs updated desktop and phone builds, UDP port 48174, and live-network testing.
- [ ] Test physical-camera pairing and permission denial; verify discovery, laptop listener rebinding and firewall behavior on real networks, including multiple interfaces.
- [ ] Complete remaining dashboard controls and perform end-to-end policy verification. Remote reset session, reset counters, shuffle and reverse are available subject to laptop rules; synced extend/reduce options are shown.
- [ ] Handle offline laptop, changed network/address, certificate/key loss, app restart and revoked devices. Validate end to end on a physical phone.

## Release gate
- [ ] Full feature comparisons with the currently installed desktop app; local tests and Android build pass.
- [ ] Complete safety and recovery review, with actual physical-device tests. Do not install a preview as a full release or claim desktop-equivalent enforcement.
