const assert = require('node:assert/strict');
const { remoteTimerActions } = require('../dist/main/main/remoteTimerActions');
let discipline = false;
const calls = [];
let permitted = false;
let paused = false;
let strictBreak = false;
let tick = null;
let identity = {};
let currentSchedule = null;
const timer = {
  getState: () => ({ currentPhase: 'sit', phaseRemainingMs: 42, isPaused: paused, privateData: 'not shared', ...identity }),
  getLastEmittedTick: () => tick,
  getCurrentSchedule: () => currentSchedule,
  runUndoableAction: (label, action) => { calls.push(label); return action(); },
  restartCurrentActivity: () => permitted,
  skipPhase: () => permitted,
  postpone: minutes => { calls.push(minutes); return permitted; },
  extendBreak: minutes => { calls.push(minutes); return permitted; },
  preponePhase: minutes => { calls.push(minutes); return permitted; },
  resetPhaseDuration: () => permitted,
  startNextActivity: () => permitted,
  triggerPendingBreakNow: () => permitted,
  undoLastAction: () => permitted,
  isStrictBreakActive: () => strictBreak,
  resetSession: () => permitted,
  resetTodayCounters: () => {},
  shuffleFlow: () => ({ success: permitted, message: '' }),
  reverseFlow: () => ({ success: permitted, message: '' }),
  startAdHocBreak: () => permitted,
};
(async () => {
  const remote = remoteTimerActions(timer, () => discipline, { pause: () => { paused = true; }, resume: () => { paused = false; } });
  assert.deepEqual(await remote.status('phone'), { phase: 'sit', remainingMs: 42, paused: false, disciplineActive: false, focusActive: false, strictBreak: false, importantUntil: null });
  identity = { activeScheduleId: 'work', currentFlowStepIndex: 2, phaseStartedAt: 12345 };
  assert.equal((await remote.status('phone')).scheduleId, 'work');
  assert.equal((await remote.status('phone')).flowStepIndex, 2);
  assert.equal((await remote.status('phone')).phaseStartedAt, 12345);
  const pairedEvent = remoteTimerActions(timer, () => false, { pause() {}, resume() {} }, () => 123456);
  assert.equal((await pairedEvent.status('phone')).importantUntil, 123456);
  const pairedDiscipline = remoteTimerActions(timer, () => true, { pause() {}, resume() {} }, () => null, undefined, () => ({ name: 'Night Rituals', endsAt: 456789 }));
  const disciplineStatus = await pairedDiscipline.status('phone');
  assert.equal(disciplineStatus.disciplineActive, true);
  assert.equal(disciplineStatus.disciplineName, 'Night Rituals');
  assert.equal(disciplineStatus.disciplineEndsAt, 456789);
  const pairedFocus = remoteTimerActions(timer, () => false, { pause() {}, resume() {} }, () => null, undefined, undefined, () => ({ name: 'Deep Work', mode: 'strict', endsAt: 987654 }));
  const focusStatus = await pairedFocus.status('phone');
  assert.equal(focusStatus.focusActive, true);
  assert.equal(focusStatus.focusName, 'Deep Work');
  assert.equal(focusStatus.focusMode, 'strict');
  assert.equal(focusStatus.focusEndsAt, 987654);
  tick = { scheduleName: 'Work', currentPhaseLabel: 'Sitting work', nextPhaseLabel: 'Stand up', phaseTotalMs: 60000, canSkipPhase: false, canPostpone: true, postponeOptions: [2, 5], isWaitingForNextActivity: false, isPostponed: true, configuredDurations: { shortBreakDurationMinutes: 3, longBreakDurationMinutes: 12 }, privateData: 'not shared' };
  currentSchedule = { id: 'work', flowSteps: [{ id: 'a', type: 'stand', durationSeconds: 30 }, { id: 'b', type: 'custom', durationSeconds: 30 }, { id: 'c', type: 'sit', durationSeconds: 60 }] };
  const richer = await remote.status('phone');
  assert.equal(richer.scheduleName, 'Work');
  assert.equal(richer.phaseLabel, 'Sitting work');
  assert.equal(richer.nextLabel, 'Stand up');
  assert.deepEqual(richer.postponeOptions, [2, 5]);
  assert.equal(richer.canSkip, false);
  assert.equal(richer.pendingBreak, true);
  assert.equal(richer.quickShortMinutes, 3);
  assert.equal(richer.quickLongMinutes, 12);
  assert.equal(richer.flowStepId, 'c');
  assert.equal(richer.flowStepDurationSeconds, 60);
  assert.equal(richer.flowStale, false);
  assert.equal('privateData' in richer, false);
  assert.deepEqual(await remote.action('phone', { action: 'skip' }), { applied: false });
  permitted = true;
  assert.deepEqual(await remote.action('phone', { action: 'restart' }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'postpone', minutes: 2 }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'pause' }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'pause' }), { applied: false });
  assert.deepEqual(await remote.action('phone', { action: 'resume' }), { applied: true });
  assert.deepEqual(calls, ['Skip', 'Restart', 'Postpone', 2]);
  for (const action of ['reset-session', 'reset-counters', 'shuffle', 'reverse']) assert.deepEqual(await remote.action('phone', { action }), { applied: true });
  assert.deepEqual(await pairedFocus.action('phone', { action: 'reset-counters' }), { applied: false });
  assert.deepEqual(await pairedFocus.action('phone', { action: 'start-break', minutes: 5 }), { applied: false });
  assert.deepEqual(await pairedFocus.action('phone', { action: 'start-focus', minutes: 30, mode: 'strict' }), { applied: false });
  const focusStarter = remoteTimerActions(timer, () => false, { pause() {}, resume() {} }, () => null, undefined, undefined, () => null, (minutes, mode) => minutes === 30 && mode === 'strict');
  let activeRest = null;
  const restControl = { status: () => activeRest, start: (name, minutes, strict) => { if (activeRest) return false; activeRest = { name, strict, remainingMs: minutes * 60000 }; return true; }, stop: () => { if (!activeRest || activeRest.strict) return false; activeRest = null; return true; } };
  const remoteRest = remoteTimerActions(timer, () => discipline, { pause() {}, resume() {} }, () => null, undefined, undefined, () => null, undefined, restControl);
  assert.deepEqual(await remoteRest.action('phone', { action: 'start-rest', name: 'Lunch', minutes: 60, strict: false }), { applied: true });
  assert.equal((await remoteRest.status('phone')).rest.name, 'Lunch');
  assert.deepEqual(await remoteRest.action('phone', { action: 'skip' }), { applied: false });
  assert.deepEqual(await remoteRest.action('phone', { action: 'stop-rest' }), { applied: true });
  assert.deepEqual(await remoteRest.action('phone', { action: 'start-rest', name: 'Sleep', minutes: 60, strict: true }), { applied: true });
  assert.deepEqual(await remoteRest.action('phone', { action: 'stop-rest' }), { applied: false });
  activeRest = null;
  await assert.rejects(() => remoteRest.action('phone', { action: 'start-rest', name: 'x', minutes: 0, strict: false }), /Unsupported/);
  strictBreak = true;
  assert.deepEqual(await remoteRest.action('phone', { action: 'start-rest', name: 'Lunch', minutes: 5, strict: false }), { applied: false });
  strictBreak = false;
  const restDuringFocus = remoteTimerActions(timer, () => false, { pause() {}, resume() {} }, () => null, undefined, undefined, () => ({ name: 'Focus', mode: 'strict', endsAt: null }), undefined, restControl);
  assert.deepEqual(await restDuringFocus.action('phone', { action: 'start-rest', name: 'Lunch', minutes: 5, strict: false }), { applied: false });
  assert.deepEqual(await focusStarter.action('phone', { action: 'start-focus', minutes: 30, mode: 'strict' }), { applied: true });
  await assert.rejects(() => focusStarter.action('phone', { action: 'start-focus', minutes: 999, mode: 'strict' }), /Unsupported/);
  assert.deepEqual(await remote.action('phone', { action: 'start-break', minutes: 5 }), { applied: true });
  for (const action of ['reset-duration', 'start-next', 'start-pending', 'undo']) {
    assert.deepEqual(await remote.action('phone', { action }), { applied: true });
  }
  assert.deepEqual(await remote.action('phone', { action: 'extend', minutes: 5 }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'reduce', minutes: 2 }), { applied: true });
  await assert.rejects(() => remote.action('phone', { action: 'extend', minutes: 0 }), /Unsupported/);
  await assert.rejects(() => remote.action('phone', { action: 'postpone', minutes: 999 }), /Unsupported/);
  await assert.rejects(() => remote.action('phone', { action: 'stop-focus' }), /Unsupported/);
  strictBreak = true;
  assert.deepEqual(await remote.action('phone', { action: 'start-break', minutes: 5 }), { applied: false });
  assert.deepEqual(await focusStarter.action('phone', { action: 'start-focus', minutes: 30, mode: 'strict' }), { applied: false });
  assert.equal((await remote.status('phone')).strictBreak, true);
  for (const action of ['reduce', 'reset-duration', 'undo', 'reset-session', 'reset-counters', 'shuffle', 'reverse']) {
    assert.deepEqual(await remote.action('phone', { action, minutes: 2 }), { applied: false });
  }
  strictBreak = false;
  discipline = true;
  await assert.rejects(() => remote.action('phone', { action: 'restart' }), /Discipline/);
  assert.equal(calls.length, 16);
  console.log('Remote actions respect Discipline, normal timer rules, validation and undo.');
})().catch(error => { console.error(error); process.exitCode = 1; });
