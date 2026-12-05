// Full Electron application wiring, isolated from the user's app and settings.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { app, BrowserWindow, powerMonitor } = require('electron');
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-app-regression-'));
app.setPath('userData', path.join(root, 'profile'));
process.env.XDG_CONFIG_HOME = path.join(root, 'xdg');
app.disableHardwareAcceleration();
// Exercise the production bundle while keeping app.isPackaged false, so no
// autostart/systemd guardian can be installed by focus-mode tests.
const originalLoadURL = BrowserWindow.prototype.loadURL;
BrowserWindow.prototype.loadURL = function(url, options) {
  if (url.startsWith('http://localhost:5173')) {
    return this.loadFile(path.resolve(__dirname, '../dist/renderer/index.html'), { hash: new URL(url).hash || '/' });
  }
  return originalLoadURL.call(this, url, options);
};
const fatal = [];
app.on('browser-window-created', (_, win) => {
  win.webContents.on('console-message', (_, level, message) => {
    if (level >= 3 && !message.includes('Electron Security Warning')) fatal.push(message);
  });
});
const realNow = Date.now;
let now = new Date(2026, 10, 30, 12).getTime();
Date.now = () => now;
const config = require('../dist/main/core/configService').default;
const { configStore } = require('../dist/main/core/storage/configStore');
const { DEFAULT_SCHEDULE, INITIAL_SESSION_STATE } = require('../dist/main/shared/types');
config.initialize();
// Legacy master switches become independent choices without silently opening
// controls that were previously blocked.
const legacy = { ...structuredClone(DEFAULT_SCHEDULE), id: 'legacy-controls', name: 'Legacy controls', createdAt: now,
  breakControlsIndependent: undefined, noSkipEnabled: true, allowPostpone: false,
  shortBreak: { ...DEFAULT_SCHEDULE.shortBreak, allowPostpone: true },
  longBreak: { ...DEFAULT_SCHEDULE.longBreak, allowPostpone: true },
  megaBreak: { ...DEFAULT_SCHEDULE.megaBreak, allowPostpone: true } };
configStore.store.set('schedules', [legacy]);
const migrated = configStore.getScheduleById('legacy-controls');
assert.equal(migrated.breakControlsIndependent, true);
assert.equal(migrated.shortBreak.allowSkip, false);
assert.equal(migrated.longBreak.allowSkip, false);
assert.equal(migrated.megaBreak.allowSkip, false);
assert.equal(migrated.shortBreak.allowPostpone, false);
assert.equal(migrated.longBreak.allowPostpone, false);
assert.equal(migrated.megaBreak.allowPostpone, true, 'Mega postponement was already independent');
configStore.deleteSchedule('legacy-controls');
config.saveGeneralSettings({ ...config.getGeneralSettings(), soundEnabled: false, autoIdlePause: false, showNotifications: false, voiceMode: 'off', waterReminderEnabled: false });
const schedule = { ...structuredClone(DEFAULT_SCHEDULE), id: 'regression-work', name: 'Regression work', createdAt: now,
  enabled: true, activeDays: ['mon','tue','wed','thu','fri','sat','sun'], startTime: '00:00', endTime: '23:59',
  strictModeEnabled: false, noSkipEnabled: false,
  shortBreak: { ...DEFAULT_SCHEDULE.shortBreak, enabled: false, allowPostpone: true, postponeOptionsMinutes: [5], strictModeEnabled: false },
  longBreak: { ...DEFAULT_SCHEDULE.longBreak, enabled: false },
  megaBreak: { ...DEFAULT_SCHEDULE.megaBreak, enabled: false },
};
config.saveSchedule(schedule);
config.saveSessionStateImmediate(structuredClone(INITIAL_SESSION_STATE));
require('../dist/main/main/main');
const timeout = setTimeout(() => { console.error('Application regression timed out'); app.exit(1); }, 90_000);
async function ready(win, text) {
  if (win.webContents.isLoading()) await new Promise(resolve => win.webContents.once('did-finish-load', resolve));
  await win.webContents.executeJavaScript(`new Promise((resolve, reject) => {
    const ready = () => document.body.innerText.toLowerCase().includes(${JSON.stringify(text.toLowerCase())});
    if (ready()) return resolve();
    const timeout = setTimeout(() => { observer.disconnect(); reject(new Error(document.body.innerText || 'Empty renderer')); }, 5000);
    const observer = new MutationObserver(() => { if (ready()) { clearTimeout(timeout); observer.disconnect(); resolve(); } });
    observer.observe(document.body, { childList: true, subtree: true, characterData: true });
  })`);
}
async function api(win, name, ...args) {
  return win.webContents.executeJavaScript(`window.rhythmDesk[${JSON.stringify(name)}](...${JSON.stringify(args)})`);
}
app.whenReady().then(async () => {
  // Main's ready handler was registered first and wires the real lifecycle.
  const wm = require('../dist/main/main/windowManager');
  const engine = require('../dist/main/core/timerEngine').getTimerEngine();
  const blocks = require('../dist/main/core/restBlockService').getRestBlockService();
  const focus = require('../dist/main/core/focusSessionService').getFocusSessionService();
  const office = require('../dist/main/core/officeFocusLockService').getOfficeFocusLockService();
  const lockdown = require('../dist/main/main/focusLockdown');
  const shutdown = require('../dist/main/core/shutdown');
  const plannedAccess = require('../dist/main/core/plannedAccess').plannedAccess;
  const { getActivityLogEntries } = require('../dist/main/core/activityLogService');
  const main = wm.getMainWindow();
  await ready(main, 'Dashboard');
  await ready(main, 'Any important commitments today?');
  await new Promise(resolve => setTimeout(resolve, 250));
  fs.writeFileSync('/tmp/rhythmdesk-daily-access.png', (await main.webContents.capturePage()).toPNG());
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'Plan important time').click()`);
  await ready(main, 'Plan today');
  assert.ok((await main.webContents.executeJavaScript('document.body.innerText')).includes('Google Calendar'));
  fs.writeFileSync('/tmp/rhythmdesk-important-time.png', (await main.webContents.capturePage()).toPNG());
  await main.webContents.executeJavaScript(`location.hash = '/'`);
  await new Promise(resolve => setTimeout(resolve, 250));
  engine.stop(); // deterministic simulated clock; event wiring remains live
  assert.equal(engine.getState().currentPhase, 'sit');
  let previous = engine.getState().phaseRemainingMs;
  now += 1000; engine.tickInternal();
  assert.equal(engine.getState().phaseRemainingMs, previous - 1000);
  await api(main, 'pause');
  previous = engine.getState().phaseRemainingMs;
  now += 1000; engine.tickInternal();
  assert.equal(engine.getState().phaseRemainingMs, previous);
  await api(main, 'resume');
  assert.equal(engine.getState().isPaused, false);
  assert.equal(engine.getState().phaseEndsAt, now + previous);

  // Existing saved choices gain 2 minutes on the actual break overlay.
  engine.startPhase('short-break');
  engine.pause();
  engine.emitTick();
  await new Promise(resolve => setTimeout(resolve, 150));
  assert.equal(await main.webContents.executeJavaScript(`[...document.querySelectorAll('button')].find(button => button.textContent.trim().endsWith('Skip')).disabled`), true, 'Dashboard disables Skip for a paused break');
  assert.equal(await main.webContents.executeJavaScript(`[...document.querySelectorAll('button')].find(button => button.textContent.includes('Reset Session')).disabled`), true, 'Dashboard protects the active break from reset');
  fs.writeFileSync('/tmp/rhythmdesk-dashboard-fixed.png', (await main.webContents.capturePage()).toPNG());
  engine.resume();
  engine.emitTick();
  const breakOverlay = wm.getOverlayWindow();
  await ready(breakOverlay, 'Postpone');
  assert.equal(await breakOverlay.webContents.executeJavaScript(`!!document.querySelector('button[title="Extend this break by 2 minutes"]')`), true);
  assert.equal(await breakOverlay.webContents.executeJavaScript(`!!document.querySelector('button[title="Postpone for 2 minutes"]')`), true);
  const breakRemaining = engine.getState().phaseRemainingMs;
  await breakOverlay.webContents.executeJavaScript(`document.querySelector('button[title="Extend this break by 2 minutes"]').click()`);
  await new Promise(resolve => setTimeout(resolve, 150));
  assert.equal(engine.getState().phaseRemainingMs, breakRemaining + 120_000);
  await breakOverlay.webContents.executeJavaScript(`document.querySelector('button[title="Postpone for 2 minutes"]').click()`);
  await new Promise(resolve => setTimeout(resolve, 150));
  assert.equal(engine.getState().postponedUntil, now + 120_000);
  assert.equal(engine.resetSession(), false, 'Reset preserves the pending break');
  assert.equal(await api(main, 'skipPhase'), true);
  engine.resetSession();

  // A planned commitment can suspend a strict break without losing its time.
  engine.currentSchedule = { ...schedule, shortBreak: { ...schedule.shortBreak, strictModeEnabled: true } };
  engine.startPhase('short-break');
  engine.emitTick();
  const heldRemaining = engine.getState().phaseRemainingMs;
  assert.ok(wm.getOverlayWindow());
  plannedAccess.add('Important Call', now, now + 60_000, now);
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal(engine.getState().isPaused, true, 'The break timer pauses during the commitment');
  assert.equal(wm.getOverlayWindow(), null, 'The strict break overlay is suppressed during the commitment');
  now += 60_001;
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal(engine.getState().isPaused, false, 'The break timer resumes after the commitment');
  assert.equal(engine.getState().phaseRemainingMs, heldRemaining, 'The break keeps its remaining duration');
  assert.ok(wm.getOverlayWindow(), 'The strict break overlay returns');
  engine.startPhase('sit');
  engine.currentSchedule = schedule;
  wm.closeOverlay();

  // The activity switches do not override active or postponed break settings.
  engine.currentSchedule = { ...schedule, noSkipEnabled: true, allowPostpone: false,
    shortBreak: { ...schedule.shortBreak, allowSkip: true, allowPostpone: true, maxSkipsPerDay: 5 } };
  engine.startPhase('short-break');
  engine.emitTick();
  assert.equal(engine.getLastEmittedTick().noSkipEnabled, false);
  assert.equal(engine.getLastEmittedTick().canPostpone, true);
  assert.equal(await api(main, 'postpone', 2), true, 'Break can postpone with transition postponement off');
  engine.emitTick();
  assert.equal(engine.getLastEmittedTick().canSkipPendingBreak, true);
  await api(main, 'skipPhase');
  assert.equal(engine.getState().isPostponed, false, 'Pending break can be skipped with activity skip off');
  engine.currentSchedule = schedule;
  engine.resetSession();

  // Both manual rest modes still work and release their own pauses exactly once.
  await api(main, 'startRestBlock', 'Rest regression', 30, true);
  await ready(wm.getOverlayWindow(), 'Rest regression');
  assert.equal(engine.getState().isPaused, true);
  assert.equal((await api(main, 'stopRestBlock')).stopped, false);
  now += 30 * 60_000; blocks.tick();
  assert.equal(blocks.isActive(), false);
  assert.equal(engine.getState().isPaused, false);
  assert.equal(getActivityLogEntries().filter(e => e.event === 'rest_block_ended').length, 1);
  assert.equal(wm.getOverlayWindow(), null);
  engine.pause();
  await api(main, 'startRestBlock', 'Flexible rest', 10, false);
  assert.equal((await api(main, 'stopRestBlock')).stopped, true);
  assert.equal(engine.getState().isPaused, true, 'Manual pause survives rest');
  engine.resume();

  // Scheduled focus remains functional and is preempted by discipline.
  schedule.focusSessions = [{ id: 'focus', name: 'Focus regression', startTime: '12:00', endTime: '17:00', daysOfWeek: [], enabled: true, mode: 'strict' }];
  config.saveSchedule(schedule);
  engine.onScheduleUpdated(schedule);
  engine.resetSession();
  engine.pause(true); // Focus can start while the schedule is already paused.
  engine.tickInternal();
  assert.equal(focus.isActive(), true);
  assert.equal(lockdown.isFocusLockdownActive(), true);
  await ready(wm.getOverlayWindow(), 'Focus regression');
  await ready(wm.getOverlayWindow(), 'Resume');
  const pausedFocusOverlay = wm.getOverlayWindow();
  await pausedFocusOverlay.webContents.executeJavaScript('new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))');
  fs.writeFileSync('/tmp/rhythmdesk-paused-focus-fixed.png', (await pausedFocusOverlay.webContents.capturePage()).toPNG());
  pausedFocusOverlay.reload();
  await ready(pausedFocusOverlay, 'Focus regression');
  await ready(pausedFocusOverlay, 'Resume');
  engine.emit('pauseReminder', { pausedAt: now - 600_000, pausedForMs: 600_000 });
  await ready(pausedFocusOverlay, 'Schedule is Paused');
  await pausedFocusOverlay.webContents.executeJavaScript(`window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))`);
  await ready(pausedFocusOverlay, 'Focus regression');
  assert.equal(require('../dist/main/main/pauseReminderState').isPauseReminderShowing(), false);
  assert.equal(engine.getState().isPaused, true, 'Dismissing a reminder does not resume the activity');
  const focusEndsAt = engine.getState().focusSessionEndsAt;
  await api(pausedFocusOverlay, 'closeOverlay');
  assert.equal(wm.getOverlayWindow(), pausedFocusOverlay, 'Paused focus keeps the screen locked');
  await pausedFocusOverlay.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.includes('Resume')).click()
  `);
  assert.equal(engine.getState().isPaused, false, 'Resume from the focus overlay must work');
  assert.equal(engine.getState().focusSessionEndsAt, focusEndsAt, 'Resume preserves the focus deadline');
  assert.equal(lockdown.isFocusLockdownActive(), true);
  assert.equal(wm.getOverlayWindow(), pausedFocusOverlay, 'Resume must not release the focus overlay');
  await ready(pausedFocusOverlay, 'Activity controls');
  now += 60_000;
  engine.tickInternal();
  const remainingBeforeRestart = engine.getState().phaseRemainingMs;
  await pausedFocusOverlay.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.includes('Restart')).click()
  `);
  await ready(pausedFocusOverlay, 'Undo Restart');
  assert.ok(engine.getState().phaseRemainingMs > remainingBeforeRestart, 'Restart resets the activity timer');
  assert.equal(engine.getState().focusSessionEndsAt, focusEndsAt, 'Restart preserves focus deadline');
  assert.equal((await api(pausedFocusOverlay, 'getUndoStatus')).label, 'Restart');
  assert.equal(await api(pausedFocusOverlay, 'undoLastAction'), true);
  assert.equal(engine.getState().phaseRemainingMs, remainingBeforeRestart, 'Undo restores activity time');
  await api(pausedFocusOverlay, 'pause');
  assert.equal(engine.getState().isPaused, true);
  assert.equal(wm.getOverlayWindow(), pausedFocusOverlay, 'Pause keeps overlay visible');
  assert.equal(engine.getState().focusSessionEndsAt, focusEndsAt);
  await api(pausedFocusOverlay, 'resume');
  await api(pausedFocusOverlay, 'pauseForDuration', 5);
  assert.equal(engine.getState().isPaused, true);
  assert.equal(wm.getOverlayWindow(), pausedFocusOverlay, 'Timed pause keeps overlay visible');
  assert.equal(engine.getState().focusSessionEndsAt, focusEndsAt);
  await api(pausedFocusOverlay, 'resume');
  assert.equal(await api(pausedFocusOverlay, 'extendBreak', 2), true);
  assert.equal(await api(pausedFocusOverlay, 'undoLastAction'), true);
  const before = engine.getState().currentPhase;
  await api(pausedFocusOverlay, 'skipPhase');
  assert.notEqual(engine.getState().currentPhase, before, 'Focus permits activity skips allowed by the schedule');
  assert.equal(await api(pausedFocusOverlay, 'undoLastAction'), true);
  assert.equal(engine.getState().currentPhase, before);
  assert.equal(engine.getState().focusSessionEndsAt, focusEndsAt);
  assert.equal(wm.getOverlayWindow(), pausedFocusOverlay, 'Activity actions keep focus overlay visible');
  await pausedFocusOverlay.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.includes('More')).click()
  `);
  await ready(pausedFocusOverlay, 'Reset session');
  now += 1000; engine.tickInternal();
  const workBeforeReset = engine.getState().cumulativeWorkTimeMs;
  assert.ok(workBeforeReset > 0);
  await api(pausedFocusOverlay, 'resetTodayCounters');
  assert.equal(engine.getState().cumulativeWorkTimeMs, 0);
  assert.equal(await api(pausedFocusOverlay, 'undoLastAction'), true);
  assert.equal(engine.getState().cumulativeWorkTimeMs, workBeforeReset);
  await api(pausedFocusOverlay, 'resetSession');
  assert.equal(engine.getState().focusSessionEndsAt, focusEndsAt, 'Reset session preserves focus deadline');
  assert.equal(await api(pausedFocusOverlay, 'undoLastAction'), true);
  assert.equal(lockdown.isFocusLockdownActive(), true);
  assert.equal(wm.getOverlayWindow(), pausedFocusOverlay);
  fs.writeFileSync('/tmp/rhythmdesk-focus-controls.png', (await pausedFocusOverlay.webContents.capturePage()).toPNG());
  let quitPrevented = false;
  app.emit('before-quit', { preventDefault: () => { quitPrevented = true; } });
  assert.ok(quitPrevented);
  assert.equal(shutdown.isShuttingDown(), false, 'Shutdown listener cannot bypass focus');

  const discipline = { id: 'family', name: 'Family time', enabled: true, mode: 'strict', startTime: '12:00', endTime: '16:00', daysOfWeek: [] };
  await api(main, 'saveDisciplineSession', discipline);
  await ready(wm.getOverlayWindow(), 'Family time');
  assert.equal(focus.isActive(), false);
  assert.equal(lockdown.isFocusLockdownActive(), false);
  assert.equal(engine.getState().isPaused, true);
  assert.equal(wm.isOverlayStrict(), true);
  assert.equal(office.start('Stale action', 20), false);
  const originalState = engine.getState();
  for (const method of ['resume', 'pause', 'skipPhase', 'resetSession', 'undoLastAction', 'completePhase']) await api(main, method);
  assert.deepEqual(engine.getState(), originalState);
  assert.equal((await api(main, 'stopRestBlock')).stopped, false);
  await api(main, 'closeOverlay');
  assert.ok(wm.getOverlayWindow() && !wm.getOverlayWindow().isDestroyed());
  await assert.rejects(api(main, 'deleteDisciplineSession', discipline.id));
  app.emit('before-quit', { preventDefault: () => {} });
  assert.equal(shutdown.isShuttingDown(), false, 'Strict discipline blocks all app quit listeners');
  const overlay = wm.getOverlayWindow();
  let text = await overlay.webContents.executeJavaScript('document.body.innerText');
  assert.ok(text.includes('Discipline Session') && text.includes('Strict Mode') && text.includes('Until'));
  assert.ok(!text.includes('End This Session Early'));
  assert.ok(!text.includes('Focus regression'), 'Discipline must not display a stale focus banner');
  fs.writeFileSync('/tmp/rhythmdesk-discipline-overlay.png', (await overlay.webContents.capturePage()).toPNG());
  overlay.reload();
  await ready(overlay, 'Family time');
  overlay.destroy();
  assert.equal(wm.recoverOverlayIfNeeded(true, true), true);
  await ready(wm.getOverlayWindow(), 'Family time');
  now += 60_000; blocks.tick(); engine.tickInternal();
  assert.equal(engine.getState().cumulativeWorkTimeMs, originalState.cumulativeWorkTimeMs);
  assert.equal(blocks.getState().endsAt, new Date(2026, 10, 30, 16).getTime());

  now = new Date(2026, 10, 30, 16).getTime();
  blocks.checkDiscipline();
  engine.tickInternal();
  assert.equal(blocks.isActive(), false);
  assert.equal(focus.isActive(), true, 'Still-valid focus resumes after discipline');
  assert.equal(engine.getState().isPaused, false);
  assert.equal(config.getSessionState().isPaused, false, 'Resume is durable before clearing the discipline recovery record');
  assert.equal(getActivityLogEntries().filter(e => e.event === 'discipline_ended').length, 1);
  await api(main, 'pause');
  assert.equal(engine.getState().isPaused, true);
  now = new Date(2026, 10, 30, 17).getTime();
  assert.equal(focus.getTimeUntilEndMs(now), 0, 'Focus countdown must not wrap to 24 hours at expiry');
  focus.check(schedule, now);
  assert.equal(focus.isActive(), false);
  assert.equal(lockdown.isFocusLockdownActive(), false);
  assert.equal(engine.getState().isPaused, true, 'Focus ends on time even while activity remains paused');
  // The periodic lifecycle check releases the now-unneeded work overlay.
  for (let i = 0; i < 30 && wm.getOverlayWindow(); i++) await new Promise(resolve => setTimeout(resolve, 100));
  assert.equal(wm.getOverlayWindow(), null, 'Expired focus releases the screen');

  // Semi-strict focus allows break controls while respecting Mega Break settings.
  const semiSchedule = { ...schedule, noSkipEnabled: true, autoStartNextActivity: false,
    shortBreak: { ...schedule.shortBreak, strictModeEnabled: true },
    megaBreak: { ...schedule.megaBreak, enabled: true, allowSkip: true, allowPostpone: false, postponeOptionsMinutes: [10] } };
  config.saveSchedule(semiSchedule);
  engine.onScheduleUpdated(semiSchedule);
  engine.resetSession();
  engine.pause();
  await api(main, 'startOfficeFocusLock', 'Semi-strict regression', 30, false, 'semi-strict');
  assert.equal(office.isActive(), true);
  engine.tickInternal(); // The real app broadcasts this state on its next tick.
  await ready(wm.getOverlayWindow(), 'Semi-strict regression');
  await ready(wm.getOverlayWindow(), 'Resume');
  await api(wm.getOverlayWindow(), 'resume');
  assert.equal(engine.getState().isPaused, false);
  assert.equal(office.isActive(), true, 'Manual focus remains active after resume');
  const manualStartedAt = office.getState().startedAt;
  const manualPhase = engine.getState().currentPhase;
  await api(main, 'skipPhase');
  assert.equal(engine.getState().currentPhase, manualPhase, 'Schedule no-skip still applies to work during Focus');
  now += 1000; engine.tickInternal();
  assert.equal(await api(main, 'restartCurrentActivity'), true);
  assert.equal(office.getState().startedAt, manualStartedAt);
  assert.equal(await api(main, 'undoLastAction'), true);
  engine.maybeStartPhase('stand');
  engine.emitTick();
  await ready(wm.getOverlayWindow(), 'Start next activity');
  assert.equal(await api(wm.getOverlayWindow(), 'startNextActivity'), true);
  assert.equal(engine.getState().isWaitingForNextActivity, false);
  assert.equal(office.getState().startedAt, manualStartedAt);
  engine.startPhase('short-break');
  assert.equal(await api(main, 'restartCurrentActivity'), false, 'Strict activity cannot be restarted');
  await api(main, 'completePhase');
  assert.equal(engine.getState().currentPhase, 'short-break', 'Strict activity cannot be completed early');
  engine.currentSchedule = { ...semiSchedule, allowPostpone: true, shortBreak: { ...semiSchedule.shortBreak, allowPostpone: false } };
  engine.emitTick();
  assert.equal(await api(main, 'postpone', 2), false, 'Semi-strict Focus respects short-break postponement setting');
  assert.equal(engine.getLastEmittedTick().canPostpone, false);
  engine.currentSchedule = { ...semiSchedule, allowPostpone: false, shortBreak: { ...semiSchedule.shortBreak, allowPostpone: true } };
  engine.emitTick();
  assert.equal(engine.getLastEmittedTick().canPostpone, true, 'Short break postponement is independent of transition postponement');
  engine.currentSchedule = semiSchedule;
  engine.currentSchedule = { ...semiSchedule, shortBreak: { ...semiSchedule.shortBreak, allowSkip: false } };
  engine.emitTick();
  assert.equal(engine.getLastEmittedTick().canSkipCurrentBreak, false, 'Per-break skip is disabled during Semi-Strict Focus');
  await api(main, 'skipPhase');
  assert.equal(engine.getState().currentPhase, 'short-break', 'Disabled short-break skip is enforced');
  for (const [phase, key] of [['long-break', 'longBreak'], ['mega-break', 'megaBreak']]) {
    engine.currentSchedule = { ...semiSchedule, [key]: { ...semiSchedule[key], allowSkip: false } };
    engine.startPhase(phase);
    engine.emitTick();
    assert.equal(engine.getLastEmittedTick().canSkipCurrentBreak, false, `${key} skip setting is reflected in the overlay`);
    await api(main, 'skipPhase');
    assert.equal(engine.getState().currentPhase, phase, `${key} skip is blocked`);
  }
  for (const [phase, key] of [['short-break', 'shortBreak'], ['long-break', 'longBreak']]) {
    engine.currentSchedule = { ...semiSchedule, autoStartNextActivity: true, [key]: { ...semiSchedule[key], allowSkip: true, maxSkipsPerDay: 5 } };
    engine.startPhase(phase);
    engine.emitTick();
    assert.equal(engine.getLastEmittedTick().noSkipEnabled, false);
    await api(main, 'skipPhase');
    assert.notEqual(engine.getState().currentPhase, phase, `${key} can be skipped despite disabled activity skip`);
  }
  engine.currentSchedule = semiSchedule;
  engine.startPhase('mega-break');
  const manualOverlay = wm.getOverlayWindow();
  engine.emitTick();
  assert.equal(await api(main, 'postpone', 2), false, 'Disabled Mega Break postponement is enforced in Semi-Strict Focus');
  assert.equal(engine.getLastEmittedTick().canPostpone, false);
  engine.currentSchedule = { ...semiSchedule, megaBreak: { ...semiSchedule.megaBreak, allowPostpone: true, maxPostponesPerDay: 0 } };
  assert.equal(await api(main, 'postpone', 2), false, 'The Mega Break daily limit is enforced in Semi-Strict Focus');
  engine.currentSchedule = { ...semiSchedule, megaBreak: { ...semiSchedule.megaBreak, allowPostpone: true, maxPostponesPerDay: 1 } };
  assert.equal(await api(main, 'postpone', 2), true);
  assert.equal(engine.getState().postponedUntil, now + 120_000);
  assert.equal(wm.getOverlayWindow(), manualOverlay, 'Postpone must not close focus overlay');
  assert.equal(office.getState().startedAt, manualStartedAt);
  engine.currentSchedule = { ...engine.currentSchedule, megaBreak: { ...engine.currentSchedule.megaBreak, allowSkip: false } };
  engine.emitTick();
  assert.equal(engine.getLastEmittedTick().canSkipPendingBreak, false);
  await api(main, 'skipPhase');
  assert.equal(engine.getState().isPostponed, true, 'Disabled Mega Break skip also protects pending breaks');
  engine.currentSchedule = { ...engine.currentSchedule, megaBreak: { ...engine.currentSchedule.megaBreak, allowSkip: true } };
  await api(main, 'skipPhase');
  assert.equal(engine.getState().isPostponed, false);
  await api(main, 'stopOfficeFocusLock');
  assert.equal(office.isActive(), false);
  assert.equal(await api(main, 'getUndoStatus'), null, 'Undo cannot cross a focus boundary');
  assert.equal(lockdown.isFocusLockdownActive(), false);
  // Flow order actions can be used inside Focus without changing its lock or timer.
  const flowSchedule = { ...semiSchedule, mode: 'flow-based', noSkipEnabled: false, autoStartNextActivity: true,
    flowSteps: [
      { id: 'sit', type: 'sit', durationSeconds: 600 },
      { id: 'up', type: 'sit-to-stand-transition', durationSeconds: 30 },
      { id: 'stand', type: 'stand', durationSeconds: 600 },
      { id: 'down', type: 'stand-to-sit-transition', durationSeconds: 30 },
    ] };
  config.saveSchedule(flowSchedule);
  engine.onScheduleUpdated(flowSchedule);
  engine.resetSession();
  engine.startPhase('stand-to-sit-transition');
  engine.state.currentFlowStepIndex = 3;
  assert.equal(engine.deferTransition(15), true);
  engine.emitTick();
  await ready(main, '15 min continued');
  assert.equal(engine.getState().phaseTotalMs, 15 * 60_000);
  engine.resetSession();
  await api(main, 'startOfficeFocusLock', 'Flow controls', 30, true, 'strict');
  engine.tickInternal();
  const flowOverlay = wm.getOverlayWindow();
  await ready(flowOverlay, 'Flow controls');
  const focusStart = office.getState().startedAt;
  await flowOverlay.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.includes('More')).click()
  `);
  await ready(flowOverlay, 'Shuffle');
  assert.equal((await api(flowOverlay, 'shuffleFlow')).success, true);
  assert.equal(engine.getCurrentSchedule().flowSteps[0].type, 'stand');
  assert.equal(office.getState().startedAt, focusStart);
  assert.equal(await api(flowOverlay, 'undoLastAction'), true);
  assert.equal(engine.getCurrentSchedule().flowSteps[0].type, 'sit');
  assert.equal((await api(flowOverlay, 'reverseFlow')).success, true);
  await api(flowOverlay, 'applyFlowOrder');
  assert.equal(office.getState().startedAt, focusStart);
  assert.equal(lockdown.isFocusLockdownActive(), true);
  assert.equal(wm.getOverlayWindow(), flowOverlay);
  assert.equal(await api(flowOverlay, 'undoLastAction'), true);
  fs.writeFileSync('/tmp/rhythmdesk-focus-controls-expanded.png', (await flowOverlay.webContents.capturePage()).toPNG());
  await api(main, 'stopOfficeFocusLock');
  const scheduledFlow = { ...flowSchedule, focusSessions: [{ id: 'scheduled-flow', name: 'Scheduled flow', startTime: '17:00', endTime: '18:00', daysOfWeek: [], enabled: true, mode: 'strict' }] };
  config.saveSchedule(scheduledFlow);
  engine.onScheduleUpdated(scheduledFlow);
  engine.tickInternal();
  assert.equal(focus.isActive(), true);
  const scheduledOverlay = wm.getOverlayWindow();
  await ready(scheduledOverlay, 'Scheduled flow');
  const scheduledEnd = engine.getState().focusSessionEndsAt;
  for (const method of ['shuffleFlow', 'reverseFlow', 'applyFlowOrder', 'resetSession', 'resetTodayCounters']) {
    await api(scheduledOverlay, method);
    assert.equal(engine.getState().focusSessionEndsAt, scheduledEnd, `${method} must preserve the scheduled Focus deadline`);
    assert.equal(lockdown.isFocusLockdownActive(), true, `${method} must preserve lockdown`);
    assert.equal(wm.getOverlayWindow(), scheduledOverlay, `${method} must keep the overlay`);
  }
  focus.check(null, now);
  for (const duration of [NaN, Infinity, -1, 0]) {
    assert.equal(office.start('Invalid duration', duration), false);
    assert.equal(blocks.start('Invalid duration', duration), false);
  }

  // Non-strict early exit is one occurrence only and supports no work schedule.
  config.deleteSchedule(schedule.id);
  engine.tickInternal();
  assert.equal(engine.getState().currentPhase, 'idle');
  await api(main, 'saveDisciplineSession', { ...discipline, id: 'sleep', name: 'Sleep regression', mode: 'non-strict', startTime: '17:00', endTime: '07:00' });
  await ready(wm.getOverlayWindow(), 'Sleep regression');
  text = await wm.getOverlayWindow().webContents.executeJavaScript('document.body.innerText');
  assert.ok(text.includes('End This Session Early'));
  assert.equal((await api(main, 'stopRestBlock')).stopped, true);
  blocks.checkDiscipline();
  assert.equal(blocks.isActive(), false);
  engine.tickInternal();
  assert.equal(wm.getOverlayWindow(), null);
  assert.ok(Object.keys(configStore.getDisciplineRuntime().dismissed).length);

  // Existing emergency recovery remains available even for strict discipline.
  configStore.saveDisciplineSession({ ...discipline, id: 'emergency', startTime: '17:00', endTime: '18:00' });
  blocks.checkDiscipline();
  assert.equal(blocks.isStrictDisciplineActive(), true);
  assert.equal(blocks.stopForEmergency(), true);
  blocks.checkDiscipline();
  assert.equal(blocks.isActive(), false);
  assert.equal(wm.getOverlayWindow(), null);

  // Exercise the visible recovery path in a real renderer, including the challenge,
  // edit navigation, overlapping occurrences, persistence and future days.
  const emergencySchedule = { ...flowSchedule, focusSessions: [
    { id: 'recover-one', name: 'Recovery focus', startTime: '17:00', endTime: '18:00', daysOfWeek: [], enabled: true, mode: 'strict' },
    { id: 'recover-two', name: 'Overlapping focus', startTime: '17:00', endTime: '18:00', daysOfWeek: [], enabled: true, mode: 'strict' },
  ] };
  config.saveSchedule(emergencySchedule);
  engine.tickInternal();
  focus.check(emergencySchedule, now);
  let focusRecovery = wm.getOverlayWindow();
  await ready(focusRecovery, 'Recovery focus');
  await ready(focusRecovery, 'Emergency access');
  const focusDeadline = engine.getState().focusSessionEndsAt;
  assert.equal(await focusRecovery.webContents.executeJavaScript(`!!document.querySelector('.interruption-access-link')`), false, 'Strict overlays do not offer arbitrary manual access');
  await assert.rejects(() => api(main, 'startInterruption', 'Interview', 30), /Plan an interview or assignment/, 'Manual temporary access requires a valid planned or calendar window');
  await assert.rejects(() => api(focusRecovery, 'addPlannedAccess', 'Interview', now, now + 60_000), /Plan commitments before a strict overlay starts/);
  await assert.rejects(() => api(main, 'addPlannedAccess', 'Interview', now, now + 60_000), /Plan commitments before a strict overlay starts/);
  plannedAccess.add('Interview', now, now + 60_000, now);
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal((await api(main, 'getInterruption')).reason, 'Interview');
  assert.equal(engine.getState().focusSessionEndsAt, focusDeadline, 'Interruption preserves Focus deadline');
  assert.equal(focus.isActive(), true);
  assert.equal(lockdown.isFocusLockdownActive(), false);
  assert.equal(wm.getOverlayWindow(), null);
  wm.showOverlay(true);
  assert.equal(wm.recoverOverlayIfNeeded(true, true), false);
  engine.emit('pauseReminder', { pausedAt: now - 300000, pausedForMs: 300000 });
  assert.equal(wm.getOverlayWindow(), null, 'Overlay recovery and pause reminders respect access');
  assert.ok(configStore.getImportantInterruption(), 'Access deadline is persisted');
  now += 60_001;
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal(lockdown.isFocusLockdownActive(), true);
  focusRecovery = wm.getOverlayWindow();
  await ready(focusRecovery, 'Recovery focus');
  const calendar = require('../dist/main/main/googleCalendar').googleCalendar;
  const calendarEvent = (id, end) => ({ id, start: { dateTime: new Date(now - 1000).toISOString() }, end: { dateTime: new Date(end).toISOString() } });
  calendar.accounts.set('one@example.test', { events: [calendarEvent('first', now + 60_000)], error: null, lastSyncedAt: now });
  calendar.accounts.set('two@example.test', { events: [calendarEvent('second', now + 120_000)], error: null, lastSyncedAt: now });
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal((await api(main, 'getInterruption')).reason, 'Calendar event');
  assert.equal(wm.getOverlayWindow(), null, 'Busy calendar events release the overlay');
  now += 60_001;
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.ok(await api(main, 'getInterruption'), 'Overlapping events keep access open');
  assert.equal(wm.getOverlayWindow(), null);
  now += 60_000;
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal(await api(main, 'getInterruption'), null);
  assert.equal(lockdown.isFocusLockdownActive(), true, 'Focus resumes after the final event ends');
  calendar.accounts.clear();
  focusRecovery = wm.getOverlayWindow();
  await ready(focusRecovery, 'Recovery focus');
  const beforeLaterAccess = now;
  plannedAccess.add('Timed Assignment', now, now + 120 * 60_000, now);
  await new Promise(resolve => setTimeout(resolve, 1200));
  now = new Date(2026, 10, 30, 18, 1).getTime();
  focus.check(emergencySchedule, now);
  assert.equal(focus.isActive(), false, 'Focus can end during temporary access');
  plannedAccess.list(now).forEach(item => plannedAccess.remove(item.id));
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal(lockdown.isFocusLockdownActive(), false, 'An ended Focus session must not relock');
  now = beforeLaterAccess;
  focus.check(emergencySchedule, now);
  focusRecovery = wm.getOverlayWindow();
  await ready(focusRecovery, 'Recovery focus');
  let testedEmergencyTimeout = false;
  async function solveEmergency(win) {
    const linkVisible = await win.webContents.executeJavaScript(`(() => {
      const rect = [...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'Emergency access').getBoundingClientRect();
      return rect.top >= 0 && rect.left >= 0 && rect.bottom <= innerHeight && rect.right <= innerWidth;
    })()`);
    assert.equal(linkVisible, true, 'Emergency access link must be visible without scrolling');
    await assert.rejects(() => api(win, 'emergencyAccess', false), /Answer all emergency questions first/, 'The main process enforces the challenge');
    await win.webContents.executeJavaScript(`document.querySelector('.emergency-access-link').click()`);
    await ready(win, 'Question 1 of 20');
    const challengeVisible = await win.webContents.executeJavaScript(`(() => {
      const rect = document.querySelector('.emergency-challenge').getBoundingClientRect();
      return rect.top >= 0 && rect.left >= 0 && rect.bottom <= innerHeight && rect.right <= innerWidth;
    })()`);
    assert.equal(challengeVisible, true, 'The question and answer controls must fit on screen');
    await new Promise(resolve => setTimeout(resolve, 250));
    fs.writeFileSync('/tmp/rhythmdesk-emergency-question.png', (await win.webContents.capturePage()).toPNG());
    assert.equal(await win.webContents.executeJavaScript(`document.body.innerText.includes('End this occurrence')`), false, 'The exit is locked before solving');
    async function answer(value) {
      await win.webContents.executeJavaScript(`(() => {
        const input = document.querySelector('#emergency-answer');
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, ${JSON.stringify(String(value))});
        input.dispatchEvent(new Event('input', { bubbles: true }));
        document.querySelector('.emergency-challenge').requestSubmit();
      })()`);
    }
    async function currentAnswer() {
      const prompt = await win.webContents.executeJavaScript(`document.querySelector('.emergency-question').textContent`);
      const expression = prompt.replace(/×/g, '*').replace(/−/g, '-').replace(/\s*=\s*\?$/, '');
      assert.match(expression, /^[\d\s+*\-]+$/);
      return Function(`"use strict"; return (${expression})`)();
    }
    await answer((await currentAnswer()) + 1);
    await ready(win, 'not correct');
    assert.equal(await win.webContents.executeJavaScript(`document.querySelector('.emergency-question-progress').textContent`), 'Question 1 of 20', 'Wrong answers do not advance');
    if (!testedEmergencyTimeout) {
      testedEmergencyTimeout = true;
      const savedNow = now;
      now += 10 * 60_000;
      await answer(await currentAnswer());
      await ready(win, 'Time is up');
      await assert.rejects(() => api(win, 'emergencyAccess', false), /Answer all emergency questions first/, 'Expired challenge cannot release the screen');
      now = savedNow;
      await win.webContents.executeJavaScript(`[...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'Start new challenge').click()`);
      await ready(win, 'Question 1 of 20');
    }
    for (let i = 0; i < 20; i++) {
      await answer(await currentAnswer());
      if (i < 19) await ready(win, `Question ${i + 2} of 20`);
    }
    await ready(win, 'End this occurrence');
    const choicesVisible = await win.webContents.executeJavaScript(`(() => {
      const rect = [...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'End this occurrence').getBoundingClientRect();
      return rect.top >= 0 && rect.left >= 0 && rect.bottom <= innerHeight && rect.right <= innerWidth;
    })()`);
    assert.equal(choicesVisible, true, 'Emergency choices must be visible without scrolling');
  }
  await solveEmergency(focusRecovery);
  fs.writeFileSync('/tmp/rhythmdesk-focus-emergency.png', (await focusRecovery.webContents.capturePage()).toPNG());
  await focusRecovery.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'End and edit').click()
  `).catch(() => {});
  await ready(main, 'Edit Schedule');
  assert.equal(focus.isActive(), false);
  assert.equal(lockdown.isFocusLockdownActive(), false);
  assert.equal(engine.getState().isFocusSessionActive, false);
  assert.equal(config.getSessionState().isFocusSessionActive, false);
  assert.equal(engine.getState().isPaused, true);
  assert.equal(focus.check(emergencySchedule, now), false, 'Overlapping active focus occurrences remain dismissed');
  const { FocusSessionService } = require('../dist/main/core/focusSessionService');
  const freshFocus = new FocusSessionService();
  assert.equal(freshFocus.check(emergencySchedule, now), false, 'Focus dismissal survives service reconstruction');
  const extendedFocus = { ...emergencySchedule, focusSessions: emergencySchedule.focusSessions.map(item => ({ ...item, endTime: '23:00' })) };
  assert.equal(freshFocus.check(extendedFocus, now + 2 * 60 * 60_000), false, 'Editing the end time must not re-lock the dismissed occurrence');
  assert.equal(freshFocus.check(emergencySchedule, now + 24 * 60 * 60_000), true, 'Future focus occurrences still run');

  const recoveryDiscipline = { ...discipline, id: 'recovery-discipline', name: 'Recovery ritual', startTime: '17:00', endTime: '18:00' };
  configStore.saveDisciplineSession(recoveryDiscipline);
  configStore.saveDisciplineSession({ ...recoveryDiscipline, id: 'recovery-discipline-2', name: 'Overlapping ritual' });
  blocks.checkDiscipline(now);
  let disciplineRecovery = wm.getOverlayWindow();
  await ready(disciplineRecovery, 'Recovery ritual');
  const disciplineDeadline = blocks.getState().endsAt;
  plannedAccess.add('Important Call', now, now + 60_000, now);
  await new Promise(resolve => setTimeout(resolve, 1200));
  assert.equal(blocks.isDisciplineActive(), true);
  assert.equal(blocks.getState().endsAt, disciplineDeadline);
  assert.equal(wm.getOverlayWindow(), null);
  now += 60_001;
  await new Promise(resolve => setTimeout(resolve, 1200));
  disciplineRecovery = wm.getOverlayWindow();
  await ready(disciplineRecovery, 'Recovery ritual');
  assert.equal(blocks.isDisciplineActive(), true, 'Discipline returns when access expires');
  await solveEmergency(disciplineRecovery);
  fs.writeFileSync('/tmp/rhythmdesk-discipline-emergency.png', (await disciplineRecovery.webContents.capturePage()).toPNG());
  await disciplineRecovery.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'End and edit').click()
  `).catch(() => {});
  await ready(main, 'Edit session');
  const editingName = await main.webContents.executeJavaScript(`document.querySelector('input[maxlength="120"]')?.value`);
  assert.equal(editingName, 'Recovery ritual', 'End and edit opens the correct ritual');
  assert.equal(blocks.isActive(), false);
  blocks.checkDiscipline(now);
  assert.equal(blocks.isActive(), false, 'Overlapping active rituals remain dismissed');
  // Saving a dismissed ritual is safe; restarting is an explicit, visible action.
  await main.webContents.executeJavaScript(`document.querySelector('.discipline-form').requestSubmit()`);
  for (let i = 0; i < 50 && await main.webContents.executeJavaScript(`!!document.querySelector('.discipline-form')`); i++) await new Promise(resolve => setTimeout(resolve, 50));
  assert.equal(await main.webContents.executeJavaScript(`!!document.querySelector('.discipline-form')`), false, 'Save completes before restart is offered');
  await ready(main, 'Start this occurrence');
  const dismissedState = await api(main, 'getDismissedDiscipline');
  assert.ok(dismissedState.some(item => item.sessionId === recoveryDiscipline.id));
  await assert.rejects(api(main, 'startDismissedDiscipline', 'missing-session'));
  assert.deepEqual(await api(main, 'getDismissedDiscipline'), dismissedState, 'Invalid restart must not change dismissed occurrences');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('.card')].find(card => card.querySelector('h2')?.textContent.includes('Recovery ritual')).querySelector('.discipline-dismissed-notice button').click()`);
  for (let i = 0; i < 30 && !wm.getOverlayWindow(); i++) await new Promise(resolve => setTimeout(resolve, 50));
  await ready(wm.getOverlayWindow(), 'Recovery ritual');
  assert.equal(blocks.getState().presetId, recoveryDiscipline.id, 'Explicit restart selects the requested ritual');
  assert.equal(blocks.getState().endsAt, new Date(2026, 10, 30, 18).getTime(), 'Restart keeps the original scheduled end');
  const restartedRecovery = wm.getOverlayWindow();
  await solveEmergency(restartedRecovery);
  await restartedRecovery.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'End this occurrence').click()
  `).catch(() => {});
  assert.equal(blocks.isActive(), false);
  await api(main, 'saveDisciplineSession', { ...recoveryDiscipline, startTime: '18:00', endTime: '17:30' });
  assert.equal(blocks.isActive(), false, 'Editing into an active overnight window must not re-lock the screen');
  configStore.saveDisciplineSession({ ...recoveryDiscipline, endTime: '23:00' });
  blocks.checkDiscipline(now + 2 * 60 * 60_000);
  assert.equal(blocks.isActive(), false, 'Editing the end time must not re-lock the dismissed ritual');
  const { RestBlockService } = require('../dist/main/core/restBlockService');
  const freshBlocks = new RestBlockService();
  freshBlocks.checkDiscipline(now);
  assert.equal(freshBlocks.isActive(), false, 'Discipline dismissal survives service reconstruction');
  freshBlocks.checkDiscipline(now + 24 * 60 * 60_000);
  assert.equal(freshBlocks.isActive(), true, 'Future ritual occurrences still run');
  freshBlocks.stopTicking();
  await new Promise(resolve => setTimeout(resolve, 2200));
  assert.equal(wm.getOverlayWindow(), null, 'Recovery stays accessible while paused');
  engine.startPhase('short-break');
  await api(main, 'startOfficeFocusLock', 'Manual recovery', 30, true, 'strict');
  engine.tickInternal();
  const manualRecovery = wm.getOverlayWindow();
  await ready(manualRecovery, 'Manual recovery');
  await solveEmergency(manualRecovery);
  assert.ok((await manualRecovery.webContents.executeJavaScript('document.body.innerText')).includes('End and open dashboard'));
  await manualRecovery.webContents.executeJavaScript(`
    [...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'End this occurrence').click()
  `).catch(() => {});
  await new Promise(resolve => setTimeout(resolve, 2200));
  assert.equal(office.isActive(), false, 'Manual Focus ends via emergency access');
  assert.equal(wm.getOverlayWindow(), null, 'An interrupted break cannot immediately re-lock recovery');
  assert.equal(engine.getState().isPaused, true);
  await api(main, 'resume');
  assert.equal(configStore.isEmergencyRecoveryPaused(), false, 'Resume restores normal overlay policy');
  config.deleteSchedule(emergencySchedule.id);
  engine.tickInternal();

  // Navigate every screen in the real app bundle, including the new form.
  for (const [route, content] of [['/','No Active Schedule'], ['/schedules','Schedules'], ['/discipline','Add Session'], ['/important-time','Plan today'], ['/log','Activity Log'], ['/settings','Settings'], ['/help','Help']]) {
    await main.webContents.executeJavaScript(`location.hash = ${JSON.stringify(route)}`);
    await ready(main, content);
  }
  const editedSchedule = { ...schedule, id: 'separate-break-options', name: 'Separate break options', enabled: false, shortBreakEnabled: true, longBreakEnabled: true,
    allowPostpone: false, strictTransitions: true, strictModeEnabled: true,
    shortBreak: { ...schedule.shortBreak, allowPostpone: true, postponeOptionsMinutes: [2, 5], maxPostponesPerDay: 1 },
    longBreak: { ...schedule.longBreak, allowPostpone: false, postponeOptionsMinutes: [2, 10], maxPostponesPerDay: 2 } };
  config.saveSchedule(editedSchedule);
  await main.webContents.executeJavaScript(`location.hash = '/schedules?edit=separate-break-options'`);
  await ready(main, 'Allow long break postponement');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').checked`), false, 'Legacy blocked settings appear as not allowed');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset').disabled`), true);
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset').disabled`), false, 'One Allow switch enables the transition options');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#shortBreak-postpone-limit').value`), '1');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Strict short break').querySelector('input').click()`);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow short break skip').querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#shortBreak-skip-limit').disabled`), true);
  await main.webContents.executeJavaScript(`(() => { const input = document.querySelector('#longBreak-skip-limit'); Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, '4'); input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Allow long break postponement')).querySelector('input').click()`);
  await main.webContents.executeJavaScript(`(() => { const input = document.querySelector('#longBreak-postpone-limit'); Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, '4'); input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  await main.webContents.executeJavaScript(`document.querySelector('form.card').requestSubmit()`);
  await ready(main, 'saved successfully');
  const savedBreakOptions = config.getSchedules().find(item => item.id === editedSchedule.id);
  assert.equal(savedBreakOptions.allowPostpone, true);
  assert.equal(savedBreakOptions.strictTransitions, false, 'Enabling transition postponement clears the legacy strict restriction');
  engine.currentSchedule = savedBreakOptions;
  assert.equal(engine.transitionExtensionEnabled(), true, 'Activity Strict Mode does not block explicitly allowed transition postponement');
  assert.equal(savedBreakOptions.shortBreak.allowPostpone, true);
  assert.deepEqual(savedBreakOptions.shortBreak.postponeOptionsMinutes, [2, 5]);
  assert.equal(savedBreakOptions.shortBreak.maxPostponesPerDay, 1);
  assert.equal(savedBreakOptions.shortBreak.strictModeEnabled, !editedSchedule.shortBreak.strictModeEnabled);
  assert.equal(savedBreakOptions.shortBreak.allowSkip, false);
  assert.equal(savedBreakOptions.longBreak.strictModeEnabled, editedSchedule.longBreak.strictModeEnabled);
  assert.equal(savedBreakOptions.longBreak.maxSkipsPerDay, 4);
  assert.equal(savedBreakOptions.longBreak.allowPostpone, true);
  assert.deepEqual(savedBreakOptions.longBreak.postponeOptionsMinutes, [2, 10]);
  assert.equal(savedBreakOptions.longBreak.maxPostponesPerDay, 4);
  await main.webContents.executeJavaScript(`location.hash = '/schedules?edit=separate-break-options'`);
  await ready(main, 'Allow long break postponement');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#shortBreak-postpone-limit').value`), '1');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#longBreak-postpone-limit').value`), '4');
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  await main.webContents.executeJavaScript(`document.querySelector('form.card').requestSubmit()`);
  await ready(main, 'saved successfully');
  const disabledTransition = config.getSchedules().find(item => item.id === editedSchedule.id);
  assert.equal(disabledTransition.allowPostpone, false);
  assert.equal(disabledTransition.strictTransitions, false);
  engine.currentSchedule = disabledTransition;
  assert.equal(engine.transitionExtensionEnabled(), false, 'Disabling the control is enforced by the timer');
  await main.webContents.executeJavaScript(`location.hash = '/schedules?edit=separate-break-options'`);
  await ready(main, 'Allow transition postponement');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').checked`), false, 'Disabled transition choice survives reopening');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="number"]').value`), '3', 'Disabling retains the saved limit');
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"]').scrollIntoView({ block: 'start' })`);
  await new Promise(resolve => setTimeout(resolve, 150));
  fs.writeFileSync('/tmp/rhythmdesk-transition-settings-ui.png', (await main.webContents.capturePage()).toPNG());
  const dependencyChecks = await main.webContents.executeJavaScript(`(() => {
    const shortSection = document.querySelector('[data-section="shortBreak-postponement"]');
    const longSection = document.querySelector('[data-section="longBreak-postponement"]');
    const transition = document.querySelector('[data-section="transition-postponement"]');
    const checkbox = (node) => node.querySelector('input[type="checkbox"]');
    const label = text => [...document.querySelectorAll('label')].find(item => item.textContent.includes(text));
    return { shortOn: !shortSection.querySelector('fieldset').disabled, longOn: !longSection.querySelector('fieldset').disabled,
      transitionOn: !transition.querySelector('fieldset').disabled, strict: checkbox(transition).checked,
      megaIndependent: !!label('Allow Mega Break Postpone') };
  })()`);
  assert.deepEqual({ shortOn: dependencyChecks.shortOn, longOn: dependencyChecks.longOn, transitionOn: dependencyChecks.transitionOn },
    { shortOn: true, longOn: true, transitionOn: true });
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset').disabled`), true, 'Turning transition postponement off disables its options');
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset').disabled`), false);
  await main.webContents.executeJavaScript(`(() => { const input = document.querySelector('[data-section="transition-postponement"] input[type="number"]'); Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, '0'); input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset button').disabled`), true, 'A zero transition limit disables duration choices');
  await main.webContents.executeJavaScript(`(() => { const input = document.querySelector('[data-section="transition-postponement"] input[type="number"]'); Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, '3'); input.dispatchEvent(new Event('input', { bubbles: true })); })()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset button').disabled`), false, 'Restoring the limit makes durations usable again');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow short break postponement').querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="shortBreak-postponement"] fieldset').disabled`), true);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow short break postponement').querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#shortBreak-postpone-limit').value`), '1', 'Disabled settings retain their values');
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="longBreak-postponement"] input[type="checkbox"]').disabled`), false, 'Individual switches stay configurable while the main switch is off');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').disabled`), false, 'Transition switch stays configurable');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset').disabled`), true);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow long break postponement').querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow long break postponement').querySelector('input').checked`), false);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="longBreak-postponement"] fieldset').disabled`), true, 'The break switch prevents postponement');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow long break postponement').querySelector('input').click()`);
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').checked`), true);
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="longBreak-postponement"] fieldset').disabled`), false, 'Break postponement remains available when transition postponement is off');
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] input[type="checkbox"]').click()`);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Enable Long Breaks')).querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="longBreak-postponement"] fieldset').disabled`), true, 'A disabled long break disables its postpone settings');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Enable Long Breaks')).querySelector('input').click()`);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Enable Mega Breaks')).querySelector('input').click()`);
  const megaFieldsetEnabled = await main.webContents.executeJavaScript(`document.querySelector('[data-section="mega-break"] fieldset').disabled`);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Allow Mega Break Postpone')).querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="mega-break"] fieldset').disabled`), !megaFieldsetEnabled, 'Mega Break postponement controls follow its own switch');
  if (megaFieldsetEnabled === false) assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="mega-break"] fieldset button:nth-child(2)').matches(':disabled')`), true, 'Duration choices are disabled with Mega postponement');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Allow Mega Break Postpone')).querySelector('input').click()`);
  await main.webContents.executeJavaScript(`(() => { const input = [...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow Mega Break Skip').querySelector('input'); if (input.checked) input.click(); })()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#megaBreak-skip-limit').disabled`), true, 'Mega Break skip limit follows its own switch');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.trim() === 'Allow Mega Break Skip').querySelector('input').click()`);
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Disable activity skip')).querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#longBreak-skip-limit').disabled`), false, 'Break skip remains independent of activity skip');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('#megaBreak-skip-limit').disabled`), false);
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="longBreak-postponement"]').scrollIntoView({ block: 'start' })`);
  await new Promise(resolve => setTimeout(resolve, 150));
  fs.writeFileSync('/tmp/rhythmdesk-break-settings-ui.png', (await main.webContents.capturePage()).toPNG());
  await main.webContents.executeJavaScript(`document.querySelector('[data-section="mega-break"]').scrollIntoView({ block: 'start' })`);
  await new Promise(resolve => setTimeout(resolve, 150));
  fs.writeFileSync('/tmp/rhythmdesk-mega-settings-ui.png', (await main.webContents.capturePage()).toPNG());
  await main.webContents.executeJavaScript(`document.querySelector('#megaBreak-skip-limit').scrollIntoView({ block: 'center' })`);
  await new Promise(resolve => setTimeout(resolve, 150));
  fs.writeFileSync('/tmp/rhythmdesk-mega-skip-ui.png', (await main.webContents.capturePage()).toPNG());
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Disable activity skip')).scrollIntoView({ block: 'center' })`);
  await new Promise(resolve => setTimeout(resolve, 150));
  fs.writeFileSync('/tmp/rhythmdesk-activity-settings-ui.png', (await main.webContents.capturePage()).toPNG());
  const ruleLayout = await main.webContents.executeJavaScript(`(() => {
    const label = text => [...document.querySelectorAll('label')].find(item => item.textContent.includes(text));
    const before = (a, b) => !!(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
    return before(label('Allow Pause on Transitions'), document.querySelector('[data-section="transition-postponement"]'))
      && before(label('Enable Short Breaks'), document.querySelector('[data-section="shortBreak-postponement"]'))
      && before(label('Enable Long Breaks'), document.querySelector('[data-section="longBreak-postponement"]'))
      && before(document.querySelector('[data-section="longBreak-postponement"]'), document.querySelector('[data-section="mega-break"]'));
  })()`);
  assert.equal(ruleLayout, true, 'Rule-based postponement controls follow their related activities and breaks');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('button')].find(button => button.textContent.trim() === 'Flow-Based').click()`);
  await ready(main, 'Applies to every short break in this flow');
  const flowLayout = await main.webContents.executeJavaScript(`(() => {
    const before = (a, b) => !!(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
    return before(document.querySelector('.flow-steps'), document.querySelector('[data-section="shortBreak-postponement"]'))
      && before(document.querySelector('[data-section="shortBreak-postponement"]'), document.querySelector('[data-section="transition-postponement"]'))
      && before(document.querySelector('[data-section="longBreak-postponement"]'), document.querySelector('[data-section="mega-break"]'));
  })()`);
  assert.equal(flowLayout, true, 'Flow postponement controls follow the flow and precede long and Mega Breaks');
  const soundService = require('../dist/main/core/soundService').getSoundService();
  const originalPlaySoundFile = soundService.playSoundFile;
  const originalSettings = config.getGeneralSettings();
  let playedVolume = null;
  soundService.playSoundFile = async (_file, volume) => { playedVolume = volume; };
  config.saveGeneralSettings({ ...originalSettings, soundEnabled: true, soundVolume: 17,
    soundConfig: { volume: 80, sounds: { break_start: { enabled: true, file: 'chime.wav' } } } });
  await soundService.playSound('break_start');
  assert.equal(playedVolume, 0.17, 'The sound volume setting overrides legacy per-sound configuration');
  soundService.playSoundFile = originalPlaySoundFile;
  config.saveGeneralSettings(originalSettings);
  const noFlowBreaks = { ...editedSchedule, id: 'no-flow-breaks', name: 'No flow breaks', mode: 'flow-based',
    longBreakEnabled: false, megaBreak: { ...editedSchedule.megaBreak, enabled: false },
    flowSteps: [{ id: 'sit-only', type: 'sit', durationSeconds: 600 }, { id: 'stand-only', type: 'stand', durationSeconds: 600 }] };
  config.saveSchedule(noFlowBreaks);
  await main.webContents.executeJavaScript(`location.hash = '/settings'`);
  await ready(main, 'Enable Sound Notifications');
  await main.webContents.executeJavaScript(`location.hash = '/schedules?edit=no-flow-breaks'`);
  await ready(main, 'Add a sit/stand transition to the flow');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="shortBreak-postponement"] fieldset').disabled`), true, 'No flow short break disables its postponement settings');
  assert.equal(await main.webContents.executeJavaScript(`document.querySelector('[data-section="transition-postponement"] fieldset').disabled`), true, 'No transition disables transition settings');
  assert.equal(await main.webContents.executeJavaScript(`(() => { const label = [...document.querySelectorAll('label')].find(item => item.textContent.includes('Minimum Gap Between Breaks')); return label.parentElement.querySelector('input').disabled; })()`), true, 'Break spacing is unavailable without long or Mega Breaks');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Enable Long Breaks')).querySelector('input').click()`);
  assert.equal(await main.webContents.executeJavaScript(`(() => { const labels = [...document.querySelectorAll('label')]; const transition = labels.find(item => item.textContent.trim() === 'Transitions'); const short = labels.find(item => item.textContent.trim() === 'Short Breaks'); return !transition.querySelector('input').disabled && !short.querySelector('input').disabled; })()`), true, 'Cumulative-work checkboxes remain configurable before adding flow steps');
  await main.webContents.executeJavaScript(`location.hash = '/settings'`);
  await ready(main, 'Enable Sound Notifications');
  assert.equal(await main.webContents.executeJavaScript(`document.body.innerText.includes('Idle threshold:')`), false, 'Idle options are hidden when auto-pause is off');
  assert.equal(await main.webContents.executeJavaScript(`document.body.innerText.includes('Reminder interval:')`), false, 'Water options are hidden when reminders are off');
  assert.equal(await main.webContents.executeJavaScript(`document.body.innerText.includes('Volume:')`), false, 'Volume controls are hidden when sound is off');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('label')].find(label => label.textContent.includes('Enable Sound Notifications')).querySelector('input').click()`);
  await ready(main, 'Volume:');
  await main.webContents.executeJavaScript(`[...document.querySelectorAll('button')].find(button => button.textContent.includes('Configure Sound Events')).click()`);
  await ready(main, 'Break Starting');
  await main.webContents.executeJavaScript(`(() => { const event = [...document.querySelectorAll('span')].find(node => node.textContent.trim() === 'Break Starting').parentElement; event.querySelector('input').click(); })()`);
  assert.equal(await main.webContents.executeJavaScript(`(() => { const event = [...document.querySelectorAll('span')].find(node => node.textContent.trim() === 'Break Starting').parentElement; return event.querySelector('select').disabled && event.querySelector('button').disabled; })()`), true, 'Disabled sound events disable their sound and preview controls');
  assert.deepEqual(fatal, [], 'No renderer console errors');
  powerMonitor.emit('unlock-screen');
  engine.stop();
  console.log('Full app regression passed: boot, IPC, pause/resume, rest expiry, focus/discipline priority, quit enforcement, overlay reload/recovery, non-strict exit, no-schedule operation, emergency release, and every UI route.');
  clearTimeout(timeout);
  Date.now = realNow;
  app.exit(0);
}).catch(error => { console.error(error); clearTimeout(timeout); Date.now = realNow; app.exit(1); });
