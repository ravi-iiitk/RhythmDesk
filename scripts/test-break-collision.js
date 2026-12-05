const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { app } = require('electron');

const userData = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-break-collision-'));
app.setPath('userData', userData);

app.whenReady().then(() => {
  const { TimerEngine } = require('../dist/main/core/timerEngine');
  const configService = require('../dist/main/core/configService').default;
  const { DEFAULT_SCHEDULE, INITIAL_SESSION_STATE } = require('../dist/main/shared/types');
  const { isLongBreakCoveredByMega } = require('../dist/main/shared/breakTiming');
  const minute = 60_000;
  const schedule = {
    ...DEFAULT_SCHEDULE,
    id: 'break-collision-test',
    name: 'Break collision test',
    createdAt: new Date().toISOString(),
    mode: 'flow-based',
    flowSteps: [
      { id: 'sit', type: 'sit', durationSeconds: 600 },
      { id: 'transition', type: 'sit-to-stand-transition', durationSeconds: 30 },
      { id: 'stand', type: 'stand', durationSeconds: 600 },
    ],
    longBreak: { ...DEFAULT_SCHEDULE.longBreak, enabled: true, everyMinutes: 90 },
    megaBreak: {
      ...DEFAULT_SCHEDULE.megaBreak,
      enabled: true,
      allowSkip: true,
      everyMinutes: 180,
      strictModeEnabled: false,
      postponeOptionsMinutes: [5],
    },
    minBreakGapMinutes: 5,
    strictModeEnabled: false,
  };
  configService.saveSchedule(schedule);

  function engineAtCollision() {
    const engine = new TimerEngine();
    engine.currentSchedule = schedule;
    engine.runtimeFlowSnapshot = structuredClone(schedule.flowSteps);
    engine.state = {
      ...structuredClone(INITIAL_SESSION_STATE),
      activeScheduleId: schedule.id,
      currentPhase: 'sit',
      currentFlowStepIndex: 0,
      phaseStartedAt: Date.now(),
      phaseEndsAt: Date.now() + 5 * minute,
      phaseRemainingMs: 5 * minute,
      phaseTotalMs: 10 * minute,
      cumulativeWorkTimeMs: 180 * minute,
      lastLongBreakAtWorkTimeMs: 90 * minute,
      lastMegaBreakAtWorkTimeMs: 0,
      lastShortBreakAtWorkTimeMs: 160 * minute,
    };
    return engine;
  }

  function assertFreshClocks(engine) {
    const state = engine.getState();
    assert.equal(state.lastLongBreakAtWorkTimeMs, 180 * minute);
    assert.equal(state.lastMegaBreakAtWorkTimeMs, 180 * minute);
    const progress = engine.calculateBreakProgress();
    assert.equal(progress.msUntilNextLongBreak, 90 * minute);
    assert.equal(progress.msUntilNextMegaBreak, 180 * minute);
    assert.equal(isLongBreakCoveredByMega(progress), false);
    engine.checkBreakTriggers();
    assert.notEqual(engine.getState().currentPhase, 'long-break');
  }

  try {
    // Dashboard controls must agree with the engine, including pending breaks
    // while an activity is queued. Only successful skips may be logged.
    const { getActivityLogEntries } = require('../dist/main/core/activityLogService');
    const audit = engineAtCollision();
    audit.currentSchedule = { ...schedule, noSkipEnabled: false,
      transitions: { ...schedule.transitions, sitToStand: { ...schedule.transitions.sitToStand, strictModeEnabled: true } },
      shortBreak: { ...schedule.shortBreak, allowSkip: true, maxSkipsPerDay: 3, strictModeEnabled: true } };
    audit.startPhase('sit-to-stand-transition');
    audit.emitTick();
    assert.equal(audit.getLastEmittedTick().canSkipPhase, false, 'Strict transition Skip is disabled');
    const beforeLog = getActivityLogEntries().length;
    assert.equal(audit.skipPhase(), false);
    assert.equal(getActivityLogEntries().length, beforeLog, 'Blocked skip must not be logged');
    audit.state.isWaitingForNextActivity = true;
    audit.state.waitingNextPhase = 'sit-to-stand-transition';
    audit.emitTick();
    assert.equal(audit.getLastEmittedTick().canSkipPhase, false);
    assert.equal(audit.skipPhase(), false, 'Queued strict transition cannot be skipped');
    audit.state.isPostponed = true;
    audit.state.postponedPhase = 'short-break';
    audit.state.postponedUntil = Date.now() + minute;
    audit.emitTick();
    assert.equal(audit.getLastEmittedTick().canSkipPhase, true, 'Pending break can be skipped independently of the queued phase');
    assert.equal(audit.resetSession(), false, 'Reset cannot clear a pending break');
    assert.equal(audit.applyFlowOrder(), false, 'Applying a flow cannot clear a pending break');
    assert.equal(audit.skipPhase(), true);
    assert.equal(audit.state.isPostponed, false);
    assert.equal(audit.state.isWaitingForNextActivity, true, 'Skipping pending break keeps the queued phase');
    assert.equal(getActivityLogEntries()[0].phase, 'short-break', 'Log identifies the skipped pending break');
    audit.state.isWaitingForNextActivity = false;
    audit.state.waitingNextPhase = null;
    audit.startPhase('short-break');
    audit.state.isPaused = true;
    audit.emitTick();
    assert.equal(audit.getLastEmittedTick().canSkipPhase, false, 'Paused active break Skip is disabled');
    assert.equal(audit.skipPhase(), false);
    assert.equal(audit.resetSession(), false, 'Reset cannot end an active break');
    assert.equal(audit.state.currentPhase, 'short-break');
    for (const mode of ['rule-based', 'flow-based']) {
      for (const [phase, key] of [['short-break', 'shortBreak'], ['long-break', 'longBreak'], ['mega-break', 'megaBreak']]) {
        const skip = engineAtCollision();
        skip.currentSchedule = { ...schedule, mode, noSkipEnabled: true,
          [key]: { ...schedule[key], allowSkip: true, maxSkipsPerDay: 1 } };
        skip.startPhase(phase);
        skip.emitTick();
        assert.equal(skip.getLastEmittedTick().canSkipCurrentBreak, true, `${mode}: ${key} skip is available`);
        skip.skipPhase();
        assert.notEqual(skip.getState().currentPhase, phase, `${mode}: activity skip does not block ${key}`);
        skip.startPhase(phase);
        skip.emitTick();
        assert.equal(skip.getLastEmittedTick().canSkipCurrentBreak, false, `${mode}: ${key} daily skip limit applies`);
        skip.skipPhase();
        assert.equal(skip.getState().currentPhase, phase, `${mode}: ${key} daily skip limit is enforced`);
      }
      const controls = engineAtCollision();
      controls.currentSchedule = { ...schedule, mode, allowPostpone: true,
        shortBreak: { ...schedule.shortBreak, allowPostpone: true, postponeOptionsMinutes: [2, 5], maxPostponesPerDay: 1 },
        longBreak: { ...schedule.longBreak, allowPostpone: false, postponeOptionsMinutes: [2, 10], maxPostponesPerDay: 2 } };
      controls.startPhase('short-break');
      assert.deepEqual(controls.getPostponeOptionsForCurrentPhase(), [2, 5]);
      assert.equal(controls.postpone(10), false, `${mode}: short break rejects long-break duration`);
      assert.equal(controls.postpone(5), true, `${mode}: short break accepts its selected duration`);
      controls.state.isPostponed = false;
      controls.startPhase('short-break');
      assert.equal(controls.canPostpone(), false, `${mode}: short-break daily limit enforced`);
      controls.startPhase('long-break');
      assert.equal(controls.canPostpone(), false, `${mode}: long-break switch is independent`);
      controls.currentSchedule.longBreak.allowPostpone = true;
      assert.deepEqual(controls.getPostponeOptionsForCurrentPhase(), [2, 10]);
      assert.equal(controls.postpone(5), false, `${mode}: long break rejects short-break duration`);
      assert.equal(controls.postpone(10), true, `${mode}: long break has independent limit`);
      controls.state.isPostponed = false;
      controls.currentSchedule.allowPostpone = false;
      for (const phase of ['short-break', 'long-break']) {
        controls.state.postponeCountsToday[phase === 'short-break' ? 'shortBreak' : 'longBreak'] = 0;
        controls.startPhase(phase);
        assert.equal(controls.canPostpone(), true, `${mode}: ${phase} ignores transition postponement switch`);
        assert.equal(controls.postpone(2), true);
        controls.state.isPostponed = false;
      }
    }
    const first = engineAtCollision();
    // Threshold countdowns are not two scheduled breaks: the earlier Mega
    // Break resets the long-break marker on completion.
    const screenshot = engineAtCollision();
    screenshot.state.cumulativeWorkTimeMs = 129 * minute;
    screenshot.state.lastLongBreakAtWorkTimeMs = 94 * minute;
    const screenshotProgress = screenshot.calculateBreakProgress();
    assert.equal(screenshotProgress.msUntilNextMegaBreak, 51 * minute);
    assert.equal(screenshotProgress.msUntilNextLongBreak, 55 * minute);
    assert.equal(isLongBreakCoveredByMega(screenshotProgress), true);

    for (const phase of ['long-break', 'mega-break']) {
      const spacing = engineAtCollision();
      spacing.currentSchedule = { ...schedule, megaBreak: { ...schedule.megaBreak, enabled: phase === 'mega-break' } };
      spacing.state.cumulativeWorkTimeMs = 200 * minute;
      spacing.state.lastShortBreakAtWorkTimeMs = 198 * minute;
      spacing.state.lastLongBreakAtWorkTimeMs = 90 * minute;
      spacing.checkBreakTriggers();
      assert.equal(spacing.state.currentPhase, 'sit', `${phase} respects gap even when overdue`);
      spacing.state.cumulativeWorkTimeMs = 203 * minute;
      spacing.checkBreakTriggers();
      assert.equal(spacing.state.currentPhase, phase, `${phase} starts when the work-time gap ends`);
    }

    // A due higher-tier break must not be starved by repeated flow breaks.
    const noStarvation = engineAtCollision();
    noStarvation.currentSchedule = { ...schedule, megaBreak: { ...schedule.megaBreak, enabled: false }, flowSteps: [
      { id: 'sit', type: 'sit', durationSeconds: 60 },
      { id: 'short', type: 'short-break', durationSeconds: 60 },
    ] };
    noStarvation.runtimeFlowSnapshot = structuredClone(noStarvation.currentSchedule.flowSteps);
    noStarvation.state.cumulativeWorkTimeMs = 181 * minute;
    noStarvation.state.lastLongBreakAtWorkTimeMs = 90 * minute;
    noStarvation.state.lastShortBreakAtWorkTimeMs = 180 * minute;
    noStarvation.advancePhase();
    assert.equal(noStarvation.state.currentPhase, 'sit', 'Due long break suppresses a new flow short break while waiting for the gap');
    noStarvation.state.cumulativeWorkTimeMs = 185 * minute;
    noStarvation.checkBreakTriggers();
    assert.equal(noStarvation.state.currentPhase, 'long-break');

    const due = first.calculateBreakProgress();
    assert.equal(due.msUntilNextLongBreak, 0);
    assert.equal(due.msUntilNextMegaBreak, 0);
    assert.equal(isLongBreakCoveredByMega(due), true);
    assert.equal(isLongBreakCoveredByMega({
      ...due,
      msUntilNextLongBreak: 42.823 * minute,
      msUntilNextMegaBreak: 42.808 * minute,
    }), true);
    assert.equal(isLongBreakCoveredByMega({ ...due, msUntilNextMegaBreak: minute }), false);
    first.checkBreakTriggers();
    assert.equal(first.getState().currentPhase, 'mega-break');
    assert.equal(first.getState().megaBreakCountToday, 1);
    assert.equal(first.getState().longBreakCountToday, 0);

    configService.saveSessionStateImmediate(first.getState());
    const recovered = new TimerEngine();
    assert.equal(recovered.getState().currentPhase, 'mega-break');
    assert.equal(recovered.getState().megaBreakCountToday, 1);
    recovered.advancePhase();
    assertFreshClocks(recovered);

    const skipped = engineAtCollision();
    skipped.checkBreakTriggers();
    skipped.skipPhase();
    assert.notEqual(skipped.getState().currentPhase, 'mega-break');
    assertFreshClocks(skipped);

    const postponed = engineAtCollision();
    postponed.checkBreakTriggers();
    assert.equal(postponed.postpone(5), true);
    assert.equal(postponed.getState().postponedPhase, 'mega-break');
    postponed.checkBreakTriggers();
    assert.equal(postponed.getState().currentPhase, 'sit');
    assert.equal(postponed.getState().longBreakCountToday, 0);
    assert.equal(postponed.triggerPendingBreakNow(), true);
    assert.equal(postponed.getState().megaBreakCountToday, 1);
    postponed.advancePhase();
    assertFreshClocks(postponed);

    // The first fixture can otherwise compete with this all-day fixture
    // during its normal weekday hours and change the active schedule.
    configService.saveSchedule({ ...schedule, enabled: false });
    const shortSchedule = {
      ...schedule,
      id: 'two-minute-break-test',
      name: 'Two-minute break test',
      activeDays: ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'],
      startTime: '00:00',
      endTime: '23:59',
      flowSteps: [
        { id: 'sit', type: 'sit', durationSeconds: 1020 },
        { id: 'sit-transition', type: 'sit-to-stand-transition', durationSeconds: 30 },
        { id: 'stand', type: 'stand', durationSeconds: 600 },
        { id: 'stand-transition', type: 'stand-to-sit-transition', durationSeconds: 30 },
        { id: 'short-break', type: 'short-break', durationSeconds: 120 },
      ],
      shortBreak: { ...schedule.shortBreak, durationMinutes: 5, strictModeEnabled: false, postponeOptionsMinutes: [5] },
      longBreak: { ...schedule.longBreak, enabled: false, postponeOptionsMinutes: [5] },
      megaBreak: { ...schedule.megaBreak, enabled: false },
      postponeOptionsMinutes: [5],
    };
    configService.saveSchedule(shortSchedule);
    const short = new TimerEngine();
    short.currentSchedule = shortSchedule;
    short.runtimeFlowSnapshot = structuredClone(shortSchedule.flowSteps);
    short.state = {
      ...structuredClone(INITIAL_SESSION_STATE),
      activeScheduleId: shortSchedule.id,
      currentPhase: 'short-break',
      currentFlowStepIndex: 4,
      phaseStartedAt: Date.now(),
      phaseEndsAt: Date.now() + 2 * minute,
      phaseRemainingMs: 2 * minute,
      phaseTotalMs: 2 * minute,
      phaseOriginalDurationMs: 2 * minute,
    };
    short.state.postponeCountsToday = { sitToStandTransition: 0, standToSitTransition: 0, shortBreak: 2, longBreak: 5, megaBreak: 0 };
    let displayedTick;
    short.once('tick', tick => { displayedTick = tick; });
    short.emitTick();
    assert.equal(displayedTick.postponeCountToday, 7, 'Dashboard keeps the total');
    assert.equal(displayedTick.currentBreakPostponeCountToday, 2, 'Overlay counts only this break type');
    short.state.postponeCountsToday.shortBreak = 0;
    short.state.postponeCountsToday.longBreak = 0;
    assert.deepEqual(short.getPostponeOptionsForCurrentPhase(), [2, 5]);
    assert.equal(short.postpone(2), true);
    assert.ok(short.getState().postponedUntil - Date.now() > 119_000);
    short.state.currentPhase = 'stand';
    short.state.currentFlowStepIndex = 2;
    short.state.phaseRemainingMs = 5 * minute;
    assert.equal(short.triggerPendingBreakNow(), true);
    assert.equal(short.getState().phaseTotalMs, 2 * minute);
    assert.equal(short.getState().currentFlowStepIndex, 4);
    short.advancePhase();
    assert.equal(short.getState().currentPhase, 'stand');
    assert.equal(short.getState().currentFlowStepIndex, 2);
    short.state.currentPhase = 'long-break';
    assert.deepEqual(short.getPostponeOptionsForCurrentPhase(), [2, 5]);
    short.state.currentPhase = 'short-break';
    short.state.currentFlowStepIndex = 4;
    short.state.phaseRemainingMs = 2 * minute;
    short.state.phaseTotalMs = 2 * minute;
    assert.equal(short.postpone(5), true);
    short.state.postponedUntil = Date.now() - 1;
    short.lastTickTime = Date.now();
    short.tickInternal();
    assert.equal(short.getState().currentPhase, 'short-break');
    assert.equal(short.getState().phaseTotalMs, 2 * minute);

    short.advancePhase();
    short.state.currentPhase = 'short-break';
    short.state.currentFlowStepIndex = 4;
    short.state.phaseRemainingMs = 2 * minute;
    short.state.phaseTotalMs = 2 * minute;
    assert.equal(short.postpone(5), true);
    short.state.postponedUntil = Date.now() - 1;
    configService.saveSessionStateImmediate(short.getState());
    const recoveredShort = new TimerEngine();
    assert.equal(recoveredShort.getState().currentPhase, 'short-break');
    assert.equal(recoveredShort.getState().phaseTotalMs, 2 * minute);

    function engineForUndo() {
      configService.saveSchedule(shortSchedule);
      const engine = new TimerEngine();
      engine.currentSchedule = shortSchedule;
      engine.runtimeFlowSnapshot = structuredClone(shortSchedule.flowSteps);
      engine.state = {
        ...structuredClone(INITIAL_SESSION_STATE),
        activeScheduleId: shortSchedule.id,
        currentPhase: 'sit',
        currentFlowStepIndex: 0,
        phaseStartedAt: Date.now() - 5 * minute,
        phaseEndsAt: Date.now() + 5 * minute,
        phaseRemainingMs: 5 * minute,
        phaseTotalMs: 10 * minute,
        phaseOriginalDurationMs: 10 * minute,
        cumulativeWorkTimeMs: 25 * minute,
        shortBreakCountToday: 3,
      };
      return engine;
    }

    for (const [label, action] of [
      ['Restart', engine => engine.restartCurrentActivity()],
      ['Skip', engine => engine.skipPhase()],
      ['Reset Session', engine => engine.resetSession()],
      ['Reset Counters', engine => engine.resetTodayCounters()],
      ['Shuffle', engine => engine.shuffleFlow()],
      ['Reverse', engine => engine.reverseFlow()],
    ]) {
      const engine = engineForUndo();
      const before = engine.getState();
      const beforeFlow = configService.getSchedules().find(s => s.id === shortSchedule.id).flowSteps;
      engine.runUndoableAction(label, () => action(engine));
      assert.equal(engine.getUndoStatus()?.label, label);
      assert.equal(engine.undoLastAction(), true);
      assert.equal(engine.getUndoStatus(), null);
      assert.equal(engine.getState().currentPhase, before.currentPhase);
      assert.equal(engine.getState().cumulativeWorkTimeMs, before.cumulativeWorkTimeMs);
      assert.equal(engine.getState().shortBreakCountToday, before.shortBreakCountToday);
      assert.deepEqual(configService.getSchedules().find(s => s.id === shortSchedule.id).flowSteps, beforeFlow);
    }

    const invalidUndo = engineForUndo();
    invalidUndo.runUndoableAction('Restart', () => invalidUndo.restartCurrentActivity());
    invalidUndo.state.phaseEndsAt += minute;
    assert.equal(invalidUndo.getUndoStatus(), null);
    assert.equal(invalidUndo.undoLastAction(), false);

    const tickingUndo = engineForUndo();
    const originalWork = tickingUndo.getState().cumulativeWorkTimeMs;
    tickingUndo.runUndoableAction('Reset Counters', () => tickingUndo.resetTodayCounters());
    tickingUndo.state.phaseRemainingMs -= 2_000;
    tickingUndo.state.cumulativeWorkTimeMs += 2_000;
    assert.equal(tickingUndo.getUndoStatus()?.label, 'Reset Counters');
    assert.equal(tickingUndo.undoLastAction(), true);
    assert.equal(tickingUndo.getState().cumulativeWorkTimeMs, originalWork + 2_000);

    const expiredUndo = engineForUndo();
    expiredUndo.runUndoableAction('Restart', () => expiredUndo.restartCurrentActivity());
    expiredUndo.undoEntry.expiresAt = Date.now() - 1;
    assert.equal(expiredUndo.undoLastAction(), false);

    console.log('Break collision, postponed two-minute duration, and dashboard undo passed');
    app.exit(0);
  } catch (error) {
    console.error(error);
    app.exit(1);
  }
}).catch((error) => {
  console.error(error);
  app.exit(1);
});
