import { RemoteServerHandler } from './pairedRemoteServer';

interface RemoteTimer {
  getState(): { currentPhase: string; phaseRemainingMs: number; isPaused: boolean };
  getLastEmittedTick(): { scheduleName: string | null; currentPhaseLabel: string; nextPhaseLabel: string; phaseTotalMs: number; canSkipPhase?: boolean; canPostpone: boolean; postponeOptions: number[]; isWaitingForNextActivity: boolean; isPostponed: boolean } | null;
  runUndoableAction(label: string, action: () => boolean): boolean;
  restartCurrentActivity(): boolean;
  skipPhase(): boolean;
  postpone(minutes: number): boolean;
  extendBreak(minutes: number): boolean;
  preponePhase(minutes: number): boolean;
  resetPhaseDuration(): boolean;
  startNextActivity(): boolean;
  triggerPendingBreakNow(): boolean;
  undoLastAction(): boolean;
  isStrictBreakActive(): boolean;
}

/** Remote actions use the timer's normal rules and undo path, never a separate bypass. */
export function remoteTimerActions(timer: RemoteTimer, disciplineActive: () => boolean, controls: { pause(): void; resume(): void }, importantUntil: () => number | null = () => null, configuration?: () => unknown): RemoteServerHandler {
  return {
    configuration: async () => {
      if (!configuration) throw new Error('Configuration unavailable');
      return configuration();
    },
    status: async () => {
      const state = timer.getState();
      const tick = timer.getLastEmittedTick();
      return { phase: state.currentPhase, remainingMs: state.phaseRemainingMs, paused: state.isPaused, disciplineActive: disciplineActive(), strictBreak: timer.isStrictBreakActive(), importantUntil: importantUntil(), ...(tick ? {
        scheduleName: tick.scheduleName, phaseLabel: tick.currentPhaseLabel, nextLabel: tick.nextPhaseLabel,
        totalMs: tick.phaseTotalMs, canSkip: tick.canSkipPhase ?? false, canPostpone: tick.canPostpone,
        postponeOptions: tick.postponeOptions, waitingNext: tick.isWaitingForNextActivity, pendingBreak: tick.isPostponed,
      } : {}) };
    },
    action: async (_id, payload) => {
      if (disciplineActive()) throw new Error('Controls are unavailable during Discipline.');
      if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw new Error('Invalid action.');
      const { action, minutes } = payload as { action?: unknown; minutes?: unknown };
      // Duration reduction, reset or undo can shorten or leave an enforced break.
      // Skip and postpone remain independently governed by the schedule settings.
      if (timer.isStrictBreakActive() && (action === 'reduce' || action === 'reset-duration' || action === 'undo')) return { applied: false };
      let applied = false;
      if (action === 'restart') applied = timer.runUndoableAction('Restart', () => timer.restartCurrentActivity());
      else if (action === 'pause' || action === 'resume') {
        const before = timer.getState().isPaused;
        if (action === 'pause') controls.pause(); else controls.resume();
        applied = timer.getState().isPaused !== before;
      }
      else if (action === 'skip') applied = timer.runUndoableAction('Skip', () => timer.skipPhase());
      else if (action === 'postpone' && typeof minutes === 'number' && Number.isSafeInteger(minutes) && minutes >= 1 && minutes <= 60) applied = timer.runUndoableAction('Postpone', () => timer.postpone(minutes));
      else if (action === 'extend' && typeof minutes === 'number' && Number.isSafeInteger(minutes) && minutes >= 1 && minutes <= 60) applied = timer.runUndoableAction('Extend', () => timer.extendBreak(minutes));
      else if (action === 'reduce' && typeof minutes === 'number' && Number.isSafeInteger(minutes) && minutes >= 1 && minutes <= 60) applied = timer.runUndoableAction('Reduce', () => timer.preponePhase(minutes));
      else if (action === 'reset-duration') applied = timer.runUndoableAction('Reset duration', () => timer.resetPhaseDuration());
      else if (action === 'start-next') applied = timer.runUndoableAction('Start next activity', () => timer.startNextActivity());
      else if (action === 'start-pending') applied = timer.runUndoableAction('Start pending break', () => timer.triggerPendingBreakNow());
      else if (action === 'undo') applied = timer.undoLastAction();
      else throw new Error('Unsupported action.');
      return { applied };
    },
  };
}
