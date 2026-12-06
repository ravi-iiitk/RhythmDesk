import { RemoteServerHandler } from './pairedRemoteServer';

interface RemoteTimer {
  getState(): { currentPhase: string; phaseRemainingMs: number; isPaused: boolean; activeScheduleId?: string | null; currentFlowStepIndex?: number; phaseStartedAt?: number };
  getLastEmittedTick(): { scheduleName: string | null; currentPhaseLabel: string; nextPhaseLabel: string; phaseTotalMs: number; canSkipPhase?: boolean; canPostpone: boolean; postponeOptions: number[]; isWaitingForNextActivity: boolean; isPostponed: boolean; isFlowStale?: boolean; configuredDurations?: { shortBreakDurationMinutes?: number; longBreakDurationMinutes?: number } } | null;
  getCurrentSchedule?(): { id: string; flowSteps?: Array<{ id: string; type: string; durationSeconds: number }> } | null;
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
  resetSession(): boolean;
  resetTodayCounters(): void;
  shuffleFlow(): { success: boolean; message: string };
  reverseFlow(): { success: boolean; message: string };
  startAdHocBreak(minutes: number): boolean;
}

/** Remote actions use the timer's normal rules and undo path, never a separate bypass. */
export function remoteTimerActions(timer: RemoteTimer, disciplineActive: () => boolean, controls: { pause(): void; resume(): void }, importantUntil: () => number | null = () => null, configuration?: () => unknown, disciplineDetails?: () => { name: string; endsAt: number } | null, focusDetails?: () => { name: string; mode: string | null; endsAt: number | null } | null, startFocus?: (minutes: number, mode: 'strict' | 'semi-strict') => boolean, rest?: { status(): { name: string; strict: boolean; remainingMs: number } | null; start(name: string, minutes: number, strict: boolean): boolean; stop(): boolean }): RemoteServerHandler {
  return {
    configuration: async () => {
      if (!configuration) throw new Error('Configuration unavailable');
      return configuration();
    },
    status: async () => {
      const state = timer.getState();
      const tick = timer.getLastEmittedTick();
      const discipline = disciplineDetails?.();
      const focus = focusDetails?.();
      const restState = rest?.status();
      const schedule = timer.getCurrentSchedule?.();
      const step = schedule && schedule.id === state.activeScheduleId && state.currentFlowStepIndex !== undefined ? schedule.flowSteps?.[state.currentFlowStepIndex] : undefined;
      return { phase: state.currentPhase, remainingMs: state.phaseRemainingMs, paused: state.isPaused, disciplineActive: disciplineActive(), ...(discipline ? { disciplineName: discipline.name, disciplineEndsAt: discipline.endsAt } : {}), focusActive: !!focus, ...(focus ? { focusName: focus.name, focusMode: focus.mode, focusEndsAt: focus.endsAt } : {}), ...(rest ? { rest: restState ?? null } : {}), strictBreak: timer.isStrictBreakActive(), importantUntil: importantUntil(), ...(typeof state.activeScheduleId === 'string' ? { scheduleId: state.activeScheduleId } : {}), ...(typeof state.currentFlowStepIndex === 'number' ? { flowStepIndex: state.currentFlowStepIndex } : {}), ...(typeof state.phaseStartedAt === 'number' ? { phaseStartedAt: state.phaseStartedAt } : {}), ...(tick ? {
        scheduleName: tick.scheduleName, phaseLabel: tick.currentPhaseLabel, nextLabel: tick.nextPhaseLabel,
        totalMs: tick.phaseTotalMs, canSkip: tick.canSkipPhase ?? false, canPostpone: tick.canPostpone,
        postponeOptions: tick.postponeOptions, waitingNext: tick.isWaitingForNextActivity, pendingBreak: tick.isPostponed, flowStale: tick.isFlowStale ?? false,
        ...(tick.configuredDurations ? { quickShortMinutes: tick.configuredDurations.shortBreakDurationMinutes, quickLongMinutes: tick.configuredDurations.longBreakDurationMinutes } : {}),
        ...(step && step.type === state.currentPhase ? { flowStepId: step.id, flowStepDurationSeconds: step.durationSeconds } : {}),
      } : {}) };
    },
    action: async (_id, payload) => {
      if (disciplineActive()) throw new Error('Controls are unavailable during Discipline.');
      if (!payload || typeof payload !== 'object' || Array.isArray(payload)) throw new Error('Invalid action.');
      const { action, minutes, mode, name, strict } = payload as { action?: unknown; minutes?: unknown; mode?: unknown; name?: unknown; strict?: unknown };
      if (rest?.status() && action !== 'stop-rest') return { applied: false };
      // Duration reduction, reset or undo can shorten or leave an enforced break.
      // Skip and postpone remain independently governed by the schedule settings.
      if (timer.isStrictBreakActive() && (action === 'reduce' || action === 'reset-duration' || action === 'undo' || action === 'reset-session' || action === 'reset-counters' || action === 'shuffle' || action === 'reverse')) return { applied: false };
      if (action === 'reset-counters' && focusDetails?.()) return { applied: false };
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
      else if (action === 'reset-session') applied = timer.runUndoableAction('Reset Session', () => timer.resetSession());
      else if (action === 'reset-counters') applied = timer.runUndoableAction('Reset Counters', () => { timer.resetTodayCounters(); return true; });
      else if (action === 'shuffle') applied = timer.runUndoableAction('Shuffle', () => timer.shuffleFlow().success);
      else if (action === 'reverse') applied = timer.runUndoableAction('Reverse', () => timer.reverseFlow().success);
      else if (action === 'start-break' && typeof minutes === 'number' && Number.isSafeInteger(minutes) && minutes >= 1 && minutes <= 60) applied = !timer.isStrictBreakActive() && !focusDetails?.() && timer.runUndoableAction('Start break', () => timer.startAdHocBreak(minutes));
      else if (action === 'start-focus' && typeof minutes === 'number' && Number.isSafeInteger(minutes) && minutes >= 1 && minutes <= 240 && (mode === 'strict' || mode === 'semi-strict')) applied = !timer.isStrictBreakActive() && !focusDetails?.() && !!startFocus?.(minutes, mode);
      else if (action === 'start-rest' && typeof name === 'string' && name.trim().length > 0 && name.length <= 80 && typeof strict === 'boolean' && typeof minutes === 'number' && Number.isSafeInteger(minutes) && minutes >= 1 && minutes <= 720) applied = !timer.isStrictBreakActive() && !focusDetails?.() && !!rest?.start(name.trim(), minutes, strict);
      else if (action === 'stop-rest') applied = !rest?.status()?.strict && !!rest?.stop();
      else throw new Error('Unsupported action.');
      return { applied };
    },
  };
}
