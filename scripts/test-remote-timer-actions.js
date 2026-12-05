const assert = require('node:assert/strict');
const { remoteTimerActions } = require('../dist/main/main/remoteTimerActions');
let discipline = false;
const calls = [];
let permitted = false;
let paused = false;
let strictBreak = false;
let tick = null;
const timer = {
  getState: () => ({ currentPhase: 'sit', phaseRemainingMs: 42, isPaused: paused, privateData: 'not shared' }),
  getLastEmittedTick: () => tick,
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
};
(async () => {
  const remote = remoteTimerActions(timer, () => discipline, { pause: () => { paused = true; }, resume: () => { paused = false; } });
  assert.deepEqual(await remote.status('phone'), { phase: 'sit', remainingMs: 42, paused: false, disciplineActive: false, strictBreak: false, importantUntil: null });
  const pairedEvent = remoteTimerActions(timer, () => false, { pause() {}, resume() {} }, () => 123456);
  assert.equal((await pairedEvent.status('phone')).importantUntil, 123456);
  tick = { scheduleName: 'Work', currentPhaseLabel: 'Sitting work', nextPhaseLabel: 'Stand up', phaseTotalMs: 60000, canSkipPhase: false, canPostpone: true, postponeOptions: [2, 5], isWaitingForNextActivity: false, isPostponed: true, privateData: 'not shared' };
  const richer = await remote.status('phone');
  assert.equal(richer.scheduleName, 'Work');
  assert.equal(richer.phaseLabel, 'Sitting work');
  assert.equal(richer.nextLabel, 'Stand up');
  assert.deepEqual(richer.postponeOptions, [2, 5]);
  assert.equal(richer.canSkip, false);
  assert.equal(richer.pendingBreak, true);
  assert.equal('privateData' in richer, false);
  assert.deepEqual(await remote.action('phone', { action: 'skip' }), { applied: false });
  permitted = true;
  assert.deepEqual(await remote.action('phone', { action: 'restart' }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'postpone', minutes: 2 }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'pause' }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'pause' }), { applied: false });
  assert.deepEqual(await remote.action('phone', { action: 'resume' }), { applied: true });
  assert.deepEqual(calls, ['Skip', 'Restart', 'Postpone', 2]);
  for (const action of ['reset-duration', 'start-next', 'start-pending', 'undo']) {
    assert.deepEqual(await remote.action('phone', { action }), { applied: true });
  }
  assert.deepEqual(await remote.action('phone', { action: 'extend', minutes: 5 }), { applied: true });
  assert.deepEqual(await remote.action('phone', { action: 'reduce', minutes: 2 }), { applied: true });
  await assert.rejects(() => remote.action('phone', { action: 'extend', minutes: 0 }), /Unsupported/);
  await assert.rejects(() => remote.action('phone', { action: 'postpone', minutes: 999 }), /Unsupported/);
  await assert.rejects(() => remote.action('phone', { action: 'stop-focus' }), /Unsupported/);
  strictBreak = true;
  assert.equal((await remote.status('phone')).strictBreak, true);
  for (const action of ['reduce', 'reset-duration', 'undo']) {
    assert.deepEqual(await remote.action('phone', { action, minutes: 2 }), { applied: false });
  }
  strictBreak = false;
  discipline = true;
  await assert.rejects(() => remote.action('phone', { action: 'restart' }), /Discipline/);
  assert.equal(calls.length, 11);
  console.log('Remote actions respect Discipline, normal timer rules, validation and undo.');
})().catch(error => { console.error(error); process.exitCode = 1; });
