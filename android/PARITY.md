# Android parity checklist

This checklist tracks unfinished work. A checked item means a component exists and has local tests; it does not mean the complete feature is available in the app.

## Session engine
- [x] Pure timer, work-schedule selection, Discipline occurrence, access-window and per-break policy foundations with JVM unit tests.
- [x] Experimental flow runner with saved state, long/mega interrupts and per-break skip/postpone rules; opt-in schedule alarms and Discipline overlay paths exist.
- [x] Sit/stand transitions can be postponed with configured durations and a persisted daily limit; a postponed transition resumes after the selected posture interval.
- [x] Laptop rule-based and flow-based schedules can be replicated as read-only phone schedules with independent timers, including per-direction transition strictness and custom activity display settings.
- [x] Scheduled laptop Focus windows have phone-side strict and semi-strict controls and timed emergency access; these paths still need end-to-end physical-device verification.
- [ ] Persistent editable rule-based and flow-based schedules, all transition and break controls, daily counters, undo, activity log, sounds and settings.
- [ ] Production timer service, state recovery after process death/reboot, schedule boundaries, and pause ownership for overlapping Focus, Discipline, breaks and access windows.
- [ ] Long/mega break arbitration, minimum gap, all desktop postponement/skip limits and transition behavior, tested against desktop scenarios.

## Phone protection
- [ ] User-controlled permission onboarding, background execution, lock/overlay lifecycle, permission denial/revocation and recovery.
- [ ] Focus and Discipline UI, activity controls, strict and non-strict rules, fixed session deadlines, and no blocked-screen recovery loops.
- [ ] Connect the tested timed 20-question arithmetic challenge to a secure emergency exit; expired challenges require 20 fresh questions.
- [ ] Important Time planning, connected calendars, five-minute synchronization and temporary access only during qualifying events.
- [ ] Verify time, reboot, sleep, multi-window, navigation, calls, different Android versions and OEM restrictions on real devices.

## Laptop control (same network)
- [x] Isolated HTTPS server, certificate pinning client, paired-device encrypted storage, request signatures, expiring invitation and server-instance replay guard have local tests.
- [x] Experimental Settings pairing code, phone pairing, status, Pause/Resume, Restart, Skip, duration adjustment, Undo and selected postponements; local host/authentication tests pass.
- [x] Phone posture timer keeps running during qualifying Important Time; paired laptop access deadlines are read over the authenticated connection. Transition notifications and actual cross-device behavior still need phone testing.
- [x] Laptop schedules and supported settings are refreshed while the phone app or timer service is running; the laptop remains the source of truth for replicated configuration.
- [x] Short-lived QR invitation display and phone scanner with manual fallback; QR payload round-trip tested locally.
- [ ] Test physical-camera pairing and permission denial; add discovery and handle network-address changes.
- [ ] Complete dashboard controls, synchronize or import laptop schedules, and perform end-to-end policy verification.
- [ ] Handle offline laptop, changed network/address, certificate/key loss, app restart and revoked devices. Validate end to end on a physical phone.

## Release gate
- [ ] Full feature comparisons with the currently installed desktop app; local tests and Android build pass.
- [ ] Complete safety and recovery review, with actual physical-device tests. Do not install a preview as a full release or claim desktop-equivalent enforcement.
