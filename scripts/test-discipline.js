const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { app, BrowserWindow } = require('electron');
const userData = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-discipline-'));
app.setPath('userData', userData);

app.whenReady().then(async () => {
  const { getDisciplineOccurrence, findDisciplineOccurrence, validateDisciplineSession, disciplineDuration } = require('../dist/main/shared/discipline');
  assert.deepEqual(disciplineDuration('22:00', '10:33'), { minutes: 753, nextDay: true });
  assert.deepEqual(disciplineDuration('23:45', '00:15'), { minutes: 30, nextDay: true });
  assert.deepEqual(disciplineDuration('10:00', '11:00'), { minutes: 60, nextDay: false });
  assert.equal(disciplineDuration('10:00', '10:00'), null);
  assert.equal(disciplineDuration('', '10:00'), null);
  const { DEFAULT_SCHEDULE, INITIAL_SESSION_STATE } = require('../dist/main/shared/types');
  const { configStore } = require('../dist/main/core/storage/configStore');
  const { RestBlockService, getRestBlockService } = require('../dist/main/core/restBlockService');
  const { TimerEngine } = require('../dist/main/core/timerEngine');
  const { getPostponeOptionsForBreakType } = require('../dist/main/core/overlayPolicy');
  const configService = require('../dist/main/core/configService').default;
  configService.initialize();
  const realNow = Date.now;
  let now = new Date(2026, 10, 30, 22, 0).getTime(); // Monday, local time
  Date.now = () => now;
  const hour = 3_600_000;
  const services = [];
  const session = { id: 'sleep', name: 'Sleep', enabled: true, mode: 'strict', startTime: '22:00', endTime: '07:00', daysOfWeek: [1] };
  function service() { const s = new RestBlockService(); services.push(s); return s; }
  function discard(s) { s.stopTicking(); s.removeAllListeners(); }
  let win;
  try {
    assert.equal(getDisciplineOccurrence(session, now - 1), null);
    const occurrence = getDisciplineOccurrence(session, now);
    assert.equal(occurrence.endsAt - occurrence.startsAt, 9 * hour);
    assert.equal(getDisciplineOccurrence(session, now + 5 * hour).key, occurrence.key, 'After midnight belongs to Monday');
    assert.equal(getDisciplineOccurrence(session, now + 9 * hour), null, 'End boundary is exclusive');
    assert.equal(getDisciplineOccurrence({ ...session, daysOfWeek: [2] }, now + hour * 5), null);
    assert.ok(getDisciplineOccurrence({ ...session, daysOfWeek: [], dates: ['2026-11-30'] }, now + hour * 5));
    assert.equal(getDisciplineOccurrence({ ...session, dates: ['2026-12-01'] }, now + hour * 5), null);
    assert.equal(getDisciplineOccurrence({ ...session, enabled: false }, now), null);
    for (const patch of [{ startTime: '25:00' }, { endTime: '22:00' }, { mode: 'bad' }, { dates: ['2026-02-30'] }, { daysOfWeek: [7] }, { name: '' }]) {
      assert.throws(() => validateDisciplineSession({ ...session, ...patch }));
    }
    assert.equal(findDisciplineOccurrence([{ ...session, id: 'family', mode: 'non-strict' }, session], now, {}).session.id, 'sleep');
    assert.equal(findDisciplineOccurrence([session], now, { [occurrence.key]: occurrence.endsAt }), null);

    // DST boundaries still end at 07:00 local, not 24-hour arithmetic.
    const tz = process.env.TZ;
    process.env.TZ = 'America/New_York';
    const spring = getDisciplineOccurrence({ ...session, daysOfWeek: [] }, new Date(2026, 2, 7, 23).getTime());
    const autumn = getDisciplineOccurrence({ ...session, daysOfWeek: [] }, new Date(2026, 9, 31, 23).getTime());
    assert.equal(spring.endsAt - spring.startsAt, 8 * hour);
    assert.equal(autumn.endsAt - autumn.startsAt, 10 * hour);
    if (tz === undefined) delete process.env.TZ; else process.env.TZ = tz;

    configStore.saveDisciplineSession(session);
    assert.equal(require('../dist/main/core/storage/migration').needsMigration(), false, 'Discipline-only modern configuration must not be migrated away');
    const first = service();
    first.checkDiscipline();
    first.setDisciplineResumeTimer(true);
    assert.equal(first.getState().remainingMs, 9 * hour);
    const beforeJump = now;
    now -= hour;
    first.checkDiscipline();
    assert.equal(first.getState().remainingMs, first.getState().durationMs, 'Clock rollback keeps progress bounded');
    now = beforeJump;
    // Simulate every second of the first four hours, checking authoritative
    // countdowns without waiting in real time or creating timer chains.
    for (let second = 0; second < 4 * 3600; second++) {
      now = beforeJump + second * 1000;
      first.tick();
      assert.equal(first.getState().remainingMs, occurrence.endsAt - now);
    }
    now = beforeJump;
    first.checkDiscipline();
    assert.equal(first.stop(), false, 'Strict cannot stop early');
    discard(first);
    now += 5 * hour;
    const restored = service();
    restored.checkDiscipline();
    assert.equal(restored.getState().remainingMs, 4 * hour, 'Restart keeps original end');
    assert.equal(restored.getState().resumeTimerOnEnd, true);
    assert.equal(restored.getState().name, 'Sleep');
    let ended = 0;
    restored.on('stopped', (_, reason) => { ended++; assert.equal(reason, 'expired'); });
    now += 4 * hour;
    restored.checkDiscipline();
    restored.checkDiscipline();
    assert.equal(ended, 1, 'Expiry fires once');
    assert.equal(restored.isActive(), false);
    discard(restored);

    // Non-strict early exit persists through restart, but only for this occurrence.
    now = occurrence.startsAt;
    configStore.saveDisciplineSession({ ...session, mode: 'non-strict' });
    const flexible = service();
    flexible.checkDiscipline();
    const interruptedExit = flexible.getState();
    assert.equal(flexible.stop(), true);
    // Simulate a crash after recording dismissal but before acknowledging stop.
    configStore.saveDisciplineRuntime({ ...configStore.getDisciplineRuntime(), active: interruptedExit });
    discard(flexible);
    const afterExit = service();
    afterExit.checkDiscipline();
    assert.equal(afterExit.isActive(), false);
    now += 7 * 24 * hour;
    afterExit.checkDiscipline();
    assert.equal(afterExit.isActive(), true, 'Next Monday still runs');
    discard(afterExit);
    now += 10 * hour;
    const afterExpiry = service();
    let recovered = false;
    afterExpiry.on('disciplineRecoveredExpired', () => { recovered = true; });
    afterExpiry.checkDiscipline();
    assert.ok(recovered, 'Restart after the end releases a persisted pause');
    assert.equal(afterExpiry.isActive(), false);
    discard(afterExpiry);

    // Real timer engine: no schedule switch, reminders, cumulative work or
    // postponed breaks during a long session, including jumps over midnight.
    now = occurrence.startsAt;
    configStore.saveDisciplineRuntime({ active: null, dismissed: {} });
    configStore.saveDisciplineSession(session);
    const schedule = { ...structuredClone(DEFAULT_SCHEDULE), id: 'work', name: 'Work', createdAt: now,
      enabled: true, activeDays: ['mon','tue','wed','thu','fri','sat','sun'], startTime: '00:00', endTime: '23:59',
      megaBreak: { ...DEFAULT_SCHEDULE.megaBreak, enabled: true, postponeOptionsMinutes: [5,10] },
    };
    configService.saveSchedule(schedule);
    const engine = new TimerEngine();
    engine.currentSchedule = schedule;
    engine.state = { ...structuredClone(INITIAL_SESSION_STATE), activeScheduleId: 'work', currentPhase: 'sit',
      phaseRemainingMs: 600_000, phaseEndsAt: now + 600_000, phaseStartedAt: now, phaseTotalMs: 600_000,
      isPostponed: true, postponedUntil: now + 120_000, postponedPhase: 'mega-break', postponedBreakType: 'megaBreak' };
    const blocks = getRestBlockService(); services.push(blocks);
    blocks.on('started', () => {
      const resume = blocks.getState().resumeTimerOnEnd ?? !engine.getState().isPaused;
      blocks.setDisciplineResumeTimer(resume);
      if (resume) engine.pause(true);
    });
    blocks.on('stopped', (state) => { if (state.resumeTimerOnEnd) engine.resume(true); });
    let reminders = 0;
    engine.on('waterReminder', () => reminders++);
    engine.lastTickTime = now - 1000;
    engine.tickInternal();
    const held = engine.getState();
    assert.equal(held.isPaused, true);
    now += 8 * hour;
    engine.tickInternal();
    assert.equal(engine.getState().currentPhase, 'sit');
    assert.equal(engine.getState().phaseRemainingMs, held.phaseRemainingMs);
    assert.equal(engine.getState().cumulativeWorkTimeMs, held.cumulativeWorkTimeMs);
    assert.equal(reminders, 0);
    engine.resume(); engine.skipPhase(); engine.resetSession();
    assert.equal(engine.getState().isPaused, true, 'Actions cannot bypass discipline');
    assert.equal(engine.getState().currentPhase, 'sit');
    now += hour;
    engine.tickInternal();
    assert.equal(blocks.isActive(), false);
    assert.equal(engine.getState().isPaused, false);
    assert.equal(engine.getState().phaseEndsAt, now + held.phaseRemainingMs);
    assert.equal(engine.getState().postponedUntil, now + 120_000);
    engine.tickInternal();
    assert.equal(engine.getState().currentPhase, 'sit', 'No overdue break replay on return');
    for (const type of ['megaBreak','sitToStandTransition','standToSitTransition']) {
      assert.equal(getPostponeOptionsForBreakType(schedule, type)[0], 2);
    }
    engine.state.currentPhase = 'mega-break';
    assert.equal(engine.getPostponeOptionsForCurrentPhase()[0], 2);
    engine.state.isPostponed = false;
    engine.state.postponedPhase = null;
    engine.state.postponedUntil = null;
    engine.state.postponedBreakType = null;
    const beforeInvalid = engine.getState();
    for (const minutes of [NaN, Infinity, -1, 0, 999]) assert.equal(engine.postpone(minutes), false);
    assert.deepEqual(engine.getState(), beforeInvalid);
    engine.state.currentPhase = 'sit-to-stand-transition';
    assert.equal(engine.getPostponeOptionsForCurrentPhase()[0], 2);
    engine.startPhase('mega-break');
    assert.equal(engine.postpone(2), true, 'Mega Break accepts the new two-minute option');
    assert.equal(engine.getState().postponedUntil, now + 120_000);
    assert.equal(engine.resetSession(), false, 'Reset preserves the pending Mega Break');
    assert.equal(engine.triggerPendingBreakNow(), true);
    engine.advancePhase(); // Simulate the break finishing before testing transitions.
    engine.resetSession();
    engine.startPhase('sit-to-stand-transition');
    const baseTransition = engine.getState();
    engine.currentSchedule = { ...schedule, allowPostpone: false };
    assert.equal(engine.deferTransition(2), false, 'Allow Postpone off forbids transition deferrals');
    assert.deepEqual(engine.getState(), baseTransition);
    engine.currentSchedule = { ...schedule, allowPostpone: true, strictTransitions: true };
    assert.equal(engine.deferTransition(2), false, 'Strict transitions forbid deferrals even when postponement is enabled');
    engine.currentSchedule = { ...schedule, allowPostpone: true, strictTransitions: false, transitionExtensionOptionsMinutes: [5], maxTransitionExtensionsPerDay: 0 };
    assert.equal(engine.deferTransition(5), false, 'A zero daily limit forbids deferrals');
    engine.currentSchedule = { ...schedule, allowPostpone: true, strictTransitions: false, transitionExtensionOptionsMinutes: [5], maxTransitionExtensionsPerDay: 3 };
    assert.equal(engine.deferTransition(2), false, 'Unselected transition durations are rejected');
    assert.equal(engine.deferTransition(5), true, 'Selected transition duration is accepted');
    engine.currentSchedule = schedule;
    engine.resetSession();
    for (const [transition, source] of [['sit-to-stand-transition', 'sit'], ['stand-to-sit-transition', 'stand']]) {
      engine.startPhase(transition);
      assert.equal(engine.deferTransition(2), true);
      assert.equal(engine.getState().currentPhase, source);
      assert.equal(engine.getState().phaseRemainingMs, 120_000);
      engine.lastTickTime = now;
      for (let second = 0; second < 120; second++) { now += 1000; engine.tickInternal(); }
      assert.equal(engine.getState().currentPhase, transition, 'Deferred transition must replay after two minutes');
      assert.equal(engine.getState().deferredTransition, null);
    }
    const flowSchedule = { ...schedule, mode: 'flow-based', maxTransitionExtensionsPerDay: 10, flowSteps: [
      { id: 'sit', type: 'sit', durationSeconds: 600 },
      { id: 'transition', type: 'sit-to-stand-transition', durationSeconds: 30 },
      { id: 'stand', type: 'stand', durationSeconds: 600 },
    ] };
    configService.saveSchedule(flowSchedule);
    engine.onScheduleUpdated(flowSchedule);
    engine.resetSession();
    engine.skipPhase();
    assert.equal(engine.getState().currentFlowStepIndex, 1);
    assert.equal(engine.deferTransition(2), true);
    assert.equal(engine.getState().currentFlowStepIndex, 0);
    engine.lastTickTime = now;
    for (let second = 0; second < 120; second++) { now += 1000; engine.tickInternal(); }
    assert.equal(engine.getState().currentFlowStepIndex, 1, 'Flow deferral restores the exact transition index');
    assert.equal(engine.getState().phaseRemainingMs, 30_000);
    configService.saveSchedule(schedule);
    engine.onScheduleUpdated(schedule);
    engine.resetSession();

    // Preserve a manual pause that existed before a discipline occurrence.
    now = occurrence.startsAt + 7 * 24 * hour;
    engine.state.isPaused = true; engine.state.pausedAt = now - 60_000;
    engine.tickInternal();
    assert.equal(blocks.getState().resumeTimerOnEnd, false);
    now += 9 * hour; engine.tickInternal();
    assert.equal(engine.getState().isPaused, true);
    discard(blocks);
    engine.stop();

    // Render real bundled React UI using the application's preload and IPC.
    Date.now = realNow;
    require('../dist/main/main/ipc').registerIpcHandlers();
    win = new BrowserWindow({ show: false, width: 1200, height: 900, webPreferences: {
      preload: path.resolve(__dirname, '../dist/main/main/preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: false, backgroundThrottling: false,
    } });
    await win.loadFile(path.resolve(__dirname, '../dist/renderer/index.html'), { hash: '/discipline' });
    await win.webContents.executeJavaScript(`new Promise((resolve, reject) => {
      const ready = () => document.body.innerText.includes('Add Session');
      if (ready()) return resolve();
      const timeout = setTimeout(() => { observer.disconnect(); reject(new Error(document.body.innerText || 'Empty UI')); }, 5000);
      const observer = new MutationObserver(() => { if (ready()) { clearTimeout(timeout); observer.disconnect(); resolve(); } });
      observer.observe(document.body, { childList: true, subtree: true });
    })`);
    const pageText = await win.webContents.executeJavaScript('document.body.innerText');
    assert.ok(pageText.includes('Discipline') && pageText.includes('Add Session'));
    await win.webContents.executeJavaScript(`Array.from(document.querySelectorAll('button')).find(b => b.textContent === 'Add Session').click()`);
    // Wait for React to commit the interaction, without relying on arbitrary sleeps.
    await win.webContents.executeJavaScript(`new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))`);
    assert.ok((await win.webContents.executeJavaScript('document.body.innerText')).includes('New session'));
    assert.match(await win.webContents.executeJavaScript('document.querySelector(".discipline-next-day-warning").innerText'), /next day[\s\S]*9 hr/i);
    const setTimes = async (start, end) => {
      await win.webContents.executeJavaScript(`(() => {
        const inputs = [...document.querySelectorAll('.discipline-form input[type="time"]')];
        const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
        [${JSON.stringify(start)}, ${JSON.stringify(end)}].forEach((value, index) => { setter.call(inputs[index], value); inputs[index].dispatchEvent(new Event('input', { bubbles: true })); inputs[index].dispatchEvent(new Event('change', { bubbles: true })); });
      })()`);
      await win.webContents.executeJavaScript(`new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))`);
    };
    await setTimes('10:00', '11:01');
    assert.match(await win.webContents.executeJavaScript('document.querySelector(".discipline-duration-warning")?.innerText'), /1 hr 1 min/);
    await setTimes('10:00', '11:00');
    assert.equal(await win.webContents.executeJavaScript('!!document.querySelector(".discipline-duration-warning")'), false);
    await setTimes('23:45', '00:15');
    assert.match(await win.webContents.executeJavaScript('document.querySelector(".discipline-next-day-warning")?.innerText'), /30 min/);
    const screenshot = await win.webContents.capturePage();
    fs.writeFileSync('/tmp/rhythmdesk-discipline-form.png', screenshot.toPNG());
    win.destroy(); win = null;
    console.log('Discipline tests passed: recurrence, overnight, dates, DST, validation, priority, strict/non-strict, restart, expiry, timer isolation, pause ownership, 2-minute options, and rendered UI.');
  } finally {
    Date.now = realNow;
    for (const s of services) discard(s);
    if (win && !win.isDestroyed()) win.destroy();
  }
}).then(() => app.exit(0)).catch(error => { console.error(error); app.exit(1); });
