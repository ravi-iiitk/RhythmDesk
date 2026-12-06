/**
 * RhythmDesk IPC Handlers
 * Handles communication between main and renderer processes
 */

import { ipcMain, dialog } from 'electron';
import { IPC_CHANNELS } from '../shared/types';
import configService, { configStore } from '../core/configService';
import { validateDisciplineSession } from '../shared/discipline';
import { getTimerEngine } from '../core/timerEngine';
import { getOfficeFocusLockService } from '../core/officeFocusLockService';
import { getRestBlockService } from '../core/restBlockService';
import { showMainWindow, closeOverlay, showOverlay, hideMainWindow, onMainWindowHealthCheckResponse, getMainWindow, getOverlayWindow, isOverlayStrict, sendToAll } from './windowManager';
import { getOverlayPolicy, OverlayPolicyInput, isBreakOrTransitionPhase } from '../core/overlayPolicy';
import { getFocusLockdownState, isFocusLockdownActive, exitFocusLockdown } from './focusLockdown';
import { getFocusSessionService } from '../core/focusSessionService';
import { app } from 'electron';
import { getOverlaySyncService, OVERLAY_SYNC_CHANNELS } from '../core/overlaySync';
import { syncLoginItemWithSettings } from './autostart';
import { getOverlayWatchdog } from '../core/watchdog';
import logger from '../core/logger';
import { clearPauseReminderFlag, isPauseReminderShowing } from './pauseReminderState';
import { importantInterruption } from '../core/importantInterruption';
import { googleCalendar } from './googleCalendar';
import { plannedAccess } from '../core/plannedAccess';
import { RemoteHost } from './remoteHost';
import { remoteTimerActions } from './remoteTimerActions';
import { remoteConfiguration } from './remoteConfiguration';
import type { PlannedAccess } from '../shared/calendarAccess';
import { EMERGENCY_QUESTION_COUNT, EMERGENCY_TIME_LIMIT_MS, EmergencyMathQuestion, generateEmergencyQuestions } from '../shared/emergencyMath';
import {
  getActivityLogEntries,
  clearActivityLog,
  pruneActivityLog,
  logSessionPaused,
  logSessionResumed,
  logBreakPostponed,
  logFlowShuffled,
  logFlowReversed,
  logFlowOrderApplied,
  logActionUndone,
} from '../core/activityLogService';

/**
 * Register all IPC handlers
 */
export function registerIpcHandlers(calendarReady: Promise<void> = Promise.resolve()): void {
  const timerEngine = getTimerEngine();
  const challenges = new Map<number, { questions: EmergencyMathQuestion[]; index: number; expiresAt: number }>();
  const remoteHost = new RemoteHost(app.getPath('userData'), remoteTimerActions(timerEngine, () => getRestBlockService().isDisciplineActive(), { pause: () => pauseTimer(), resume: () => resumeTimer() }, () => importantInterruption.get()?.endsAt ?? null, () => {
    return remoteConfiguration(configService.getSchedules(), configService.getGeneralSettings(), configStore.getDisciplineSessions());
  }, () => {
    const rest = getRestBlockService().getState();
    return rest.isActive && rest.kind === 'discipline' && rest.endsAt ? { name: rest.name, endsAt: rest.endsAt } : null;
  }, () => {
    const scheduled = getFocusSessionService();
    const session = scheduled.getActiveSession();
    const office = getOfficeFocusLockService().getState();
    const state = timerEngine.getState();
    if (session) {
      const remaining = scheduled.getTimeUntilEndMs();
      return { name: session.name, mode: session.mode ?? null, endsAt: remaining === null ? null : Date.now() + remaining };
    }
    if (office.isActive) return { name: office.label, mode: office.focusSessionMode ?? null, endsAt: office.startedAt ? office.startedAt + office.durationMs : null };
    if (state.isFocusSessionActive) return { name: 'Focus', mode: null, endsAt: state.focusSessionEndsAt };
    if (isFocusLockdownActive()) return { name: 'Focus', mode: null, endsAt: null };
    return null;
  }, (minutes, mode) => {
    if (getRestBlockService().isActive() || isFocusLockdownActive() || getFocusSessionService().isActive() || timerEngine.getState().isFocusSessionActive || getOfficeFocusLockService().isActive()) return false;
    return getOfficeFocusLockService().start('Focus Session', minutes, mode === 'strict', mode);
  }, {
    status: () => { const value = getRestBlockService().getState(); return value.isActive && value.kind !== 'discipline' ? { name: value.name, strict: value.isStrictMode, remainingMs: value.remainingMs } : null; },
    start: (name, minutes, strict) => { const service = getRestBlockService(); if (service.isActive() || isFocusLockdownActive() || getFocusSessionService().isActive() || timerEngine.getState().isFocusSessionActive || getOfficeFocusLockService().isActive()) return false; return service.start(name, minutes, strict); },
    stop: () => getRestBlockService().stop(),
  }));
  const ensureRemoteSettings = (senderId: number) => {
    if (getMainWindow()?.webContents.id !== senderId || isFocusLockdownActive() || getRestBlockService().isStrictDisciplineActive() || (getOverlayWindow()?.isVisible() && isOverlayStrict())) throw new Error('Open laptop pairing from Settings outside a strict session.');
  };
  ipcMain.handle('remote:addresses', event => { ensureRemoteSettings(event.sender.id); return RemoteHost.addresses(); });
  ipcMain.handle('remote:status', event => { ensureRemoteSettings(event.sender.id); return remoteHost.status(); });
  ipcMain.handle('remote:start', async (event, host: unknown) => { ensureRemoteSettings(event.sender.id); if (typeof host !== 'string') throw new Error('Invalid network address.'); await remoteHost.start(host); return remoteHost.status(); });
  ipcMain.handle('remote:invite', event => { ensureRemoteSettings(event.sender.id); return remoteHost.invite(); });
  ipcMain.handle('remote:revoke', async (event, id: unknown) => { ensureRemoteSettings(event.sender.id); if (typeof id !== 'string') throw new Error('Invalid phone.'); await remoteHost.revoke(id); return remoteHost.status(); });
  ipcMain.handle('remote:stop', async event => { ensureRemoteSettings(event.sender.id); await remoteHost.stop(); return remoteHost.status(); });
  const challengeSenders = new Set<number>();

  ipcMain.handle('emergency:begin-challenge', (event, previous: unknown) => {
    if (getOverlayWindow()?.webContents.id !== event.sender.id) throw new Error('Emergency access must be started from the active overlay.');
    const history = Array.isArray(previous) ? previous.filter((value): value is string => typeof value === 'string' && value.length <= 200).slice(-300) : [];
    let questions: EmergencyMathQuestion[];
    try { questions = generateEmergencyQuestions(history); } catch { questions = generateEmergencyQuestions(); }
    const senderId = event.sender.id;
    challenges.set(senderId, { questions, index: 0, expiresAt: Date.now() + EMERGENCY_TIME_LIMIT_MS });
    if (!challengeSenders.has(senderId)) {
      challengeSenders.add(senderId);
      event.sender.once('destroyed', () => { challenges.delete(senderId); challengeSenders.delete(senderId); });
    }
    return { prompt: questions[0].prompt, index: 0, total: EMERGENCY_QUESTION_COUNT, timeLimitMs: EMERGENCY_TIME_LIMIT_MS };
  });
  ipcMain.handle('emergency:answer-challenge', (event, answer: unknown) => {
    const challenge = challenges.get(event.sender.id);
    if (!challenge || challenge.index >= challenge.questions.length) throw new Error('Start the emergency challenge first.');
    if (Date.now() >= challenge.expiresAt) {
      challenges.delete(event.sender.id);
      return { correct: false, index: 0, total: EMERGENCY_QUESTION_COUNT, complete: false, expired: true };
    }
    const correct = typeof answer === 'number' && Number.isSafeInteger(answer) && answer === challenge.questions[challenge.index].answer;
    if (correct) challenge.index++;
    return { correct, prompt: challenge.questions[challenge.index]?.prompt, index: challenge.index, total: challenge.questions.length, complete: challenge.index === challenge.questions.length };
  });
  ipcMain.handle('emergency:cancel-challenge', event => { challenges.delete(event.sender.id); });

  ipcMain.handle('planned-access:get', () => ({ windows: plannedAccess.list(), promptedDate: plannedAccess.promptedDate() }));
  const ensurePlanningAvailable = (senderId: number) => {
    if (getMainWindow()?.webContents.id !== senderId || (!importantInterruption.get() && (isFocusLockdownActive() || getRestBlockService().isStrictDisciplineActive() || (getOverlayWindow()?.isVisible() && isOverlayStrict())))) {
      throw new Error('Plan commitments before a strict overlay starts.');
    }
  };
  ipcMain.handle('planned-access:add', (event, reason: PlannedAccess['reason'], start: number, end: number) => { ensurePlanningAvailable(event.sender.id); plannedAccess.add(reason, start, end); });
  ipcMain.handle('planned-access:remove', (event, id: string) => { ensurePlanningAvailable(event.sender.id); if (typeof id !== 'string') throw new Error('Invalid commitment.'); plannedAccess.remove(id); });
  ipcMain.handle('planned-access:prompted', (_event, date: string) => { if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) throw new Error('Invalid date.'); plannedAccess.markPrompted(date); });

  ipcMain.handle('google-calendar:status', async () => { await calendarReady; return googleCalendar.status(); });
  ipcMain.handle('google-calendar:events', async () => { await calendarReady; return googleCalendar.eventsByAccount(); });
  ipcMain.handle('google-calendar:choose-client', async () => {
    await calendarReady;
    const result = await dialog.showOpenDialog({ title: 'Choose Google Desktop OAuth client', properties: ['openFile'], filters: [{ name: 'JSON', extensions: ['json'] }] });
    if (result.canceled || !result.filePaths[0]) return false;
    await googleCalendar.configureClient(result.filePaths[0]);
    return true;
  });
  ipcMain.handle('google-calendar:connect', async () => { await calendarReady; await googleCalendar.connect(); });
  ipcMain.handle('google-calendar:disconnect', async (_event, email: unknown) => {
    await calendarReady;
    if (typeof email !== 'string') throw new Error('Invalid account.');
    return googleCalendar.disconnect(email);
  });
  ipcMain.handle('google-calendar:refresh', async () => { await calendarReady; await googleCalendar.refresh(); });

  ipcMain.handle(IPC_CHANNELS.GET_INTERRUPTION, () => importantInterruption.get());
  ipcMain.handle(IPC_CHANNELS.END_INTERRUPTION, () => { if (importantInterruption.get()?.source !== 'calendar-or-planned') importantInterruption.end(); });
  ipcMain.handle(IPC_CHANNELS.START_INTERRUPTION, () => { throw new Error('Plan an interview or assignment in the daily check-in, or connect Google Calendar.'); });

  ipcMain.handle(IPC_CHANNELS.EMERGENCY_ACCESS, (_event, edit: boolean) => {
    const challenge = challenges.get(_event.sender.id);
    if (!challenge || challenge.index !== EMERGENCY_QUESTION_COUNT) throw new Error('Answer all emergency questions first.');
    challenges.delete(_event.sender.id);
    const rest = getRestBlockService();
    const focus = getFocusSessionService();
    const office = getOfficeFocusLockService();
    const wasDiscipline = rest.isDisciplineActive();
    const wasScheduledFocus = focus.isActive();
    const state = timerEngine.getState();
    const wasFocus = focus.isActive() || office.isActive() || state.isFocusSessionActive || isFocusLockdownActive();
    if (!wasDiscipline && !wasFocus) return { released: false };
    const disciplineId = wasDiscipline ? rest.getState().presetId : null;
    const schedule = timerEngine.getCurrentSchedule();
    const scheduleId = schedule?.id ?? state.activeScheduleId;
    const now = Date.now();
    // Persist currently overlapping occurrences before releasing the screen.
    rest.dismissCurrentOccurrences(now);
    const schedules = configStore.getSchedules().filter(item => item.enabled);
    if (schedule && !schedules.some(item => item.id === schedule.id)) schedules.push(schedule);
    for (const item of schedules) focus.dismissCurrentOccurrences(item, now);
    if (rest.isActive()) rest.stopForEmergency();
    focus.forceEnd();
    if (office.isActive()) office.stop();
    const main = getMainWindow();
    if (main && isFocusLockdownActive()) exitFocusLockdown(main);
    timerEngine.clearFocusSessionState();
    if (timerEngine.getState().currentPhase !== 'idle') timerEngine.pause();
    configStore.setEmergencyRecoveryPaused(timerEngine.getState().isPaused);
    clearPauseReminderFlag();
    closeOverlay();
    sendToAll(IPC_CHANNELS.FOCUS_LOCKDOWN_CHANGED, getFocusLockdownState());
    sendToAll(IPC_CHANNELS.FOCUS_SESSION_CHANGED, { isActive: false, activeSession: null });
    if (edit === true) {
      const route = wasDiscipline ? `/discipline${disciplineId ? `?edit=${encodeURIComponent(disciplineId)}` : ''}`
        : wasScheduledFocus && scheduleId ? `/schedules?edit=${encodeURIComponent(scheduleId)}` : '/';
      showMainWindow();
      const target = getMainWindow();
      if (target) {
        const navigate = () => { if (!target.isDestroyed()) target.webContents.send(IPC_CHANNELS.NAVIGATE_TO, route); };
        if (target.webContents.isLoading()) target.webContents.once('did-finish-load', navigate);
        else navigate();
      }
    }
    return { released: true };
  });

  ipcMain.handle(IPC_CHANNELS.GET_DISCIPLINE_SESSIONS, () => configStore.getDisciplineSessions());
  ipcMain.handle(IPC_CHANNELS.GET_DISMISSED_DISCIPLINE, () => getRestBlockService().getDismissedOccurrences());
  ipcMain.handle(IPC_CHANNELS.START_DISMISSED_DISCIPLINE, (_event, id: string) => {
    if (typeof id !== 'string') throw new Error('Invalid Discipline session.');
    getRestBlockService().startDismissedOccurrence(id);
  });
  ipcMain.handle(IPC_CHANNELS.SAVE_DISCIPLINE_SESSION, (_event, session) => {
    if (getRestBlockService().isDisciplineActive()) throw new Error('End the current discipline session before editing sessions.');
    validateDisciplineSession(session);
    configStore.saveDisciplineSession({ ...session, name: session.name.trim() });
    getRestBlockService().preserveDismissalAfterEdit(session);
    getRestBlockService().checkDiscipline();
    return configStore.getDisciplineSessions();
  });
  ipcMain.handle(IPC_CHANNELS.DELETE_DISCIPLINE_SESSION, (_event, id: string) => {
    if (getRestBlockService().isDisciplineActive()) throw new Error('End the current discipline session before deleting sessions.');
    configStore.deleteDisciplineSession(id);
    return configStore.getDisciplineSessions();
  });

  // Config handlers
  ipcMain.handle(IPC_CHANNELS.GET_CONFIG, () => {
    return configService.getConfig();
  });

  ipcMain.handle(IPC_CHANNELS.SAVE_CONFIG, (_event, config) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    configService.saveConfig(config);
    // Apply autostart immediately when settings are saved
    const generalSettings = config?.generalSettings;
    if (generalSettings !== undefined) {
      syncLoginItemWithSettings(generalSettings.startOnLogin ?? false);
    }
    // Notify timer engine so idle detection and other features can re-init
    timerEngine.emit('configSaved');
  });

  ipcMain.handle(IPC_CHANNELS.GET_SCHEDULES, () => {
    return configService.getSchedules();
  });

  ipcMain.handle(IPC_CHANNELS.SAVE_SCHEDULE, (_event, schedule) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    if (isFocusLockdownActive() || getFocusSessionService().isActive()) {
      logger.warn('IPC', 'SAVE_SCHEDULE blocked — scheduled focus session is active');
      throw new Error('Schedule changes are blocked while a Focus Session is active.');
    }
    configService.saveSchedule(schedule);
    // Notify timer engine if this is the active schedule
    timerEngine.onScheduleUpdated(schedule);
  });

  ipcMain.handle(IPC_CHANNELS.DELETE_SCHEDULE, (_event, id) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    if (isFocusLockdownActive() || getFocusSessionService().isActive()) {
      logger.warn('IPC', 'DELETE_SCHEDULE blocked — scheduled focus session is active', { id });
      throw new Error('Schedule changes are blocked while a Focus Session is active.');
    }
    configService.deleteSchedule(id);
  });

  ipcMain.handle(IPC_CHANNELS.GET_SESSION_STATE, () => {
    return timerEngine.getState();
  });

  ipcMain.handle(IPC_CHANNELS.GET_FOCUS_LOCKDOWN_STATE, () => {
    return getFocusLockdownState();
  });

  // Timer control handlers
  const pauseTimer = () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    const state = timerEngine.getState();
    timerEngine.pause();
    logSessionPaused(state.currentPhase, (timerEngine as any).currentSchedule?.name);
    // Only close overlay during work/idle phases — keep it open for breaks, transitions,
    // and custom steps with showOverlay so the user sees the paused state on the overlay.
    const schedule = timerEngine.getCurrentSchedule();
    const currentFlowStep = schedule?.mode === 'flow-based' && schedule.flowSteps
      && state.currentFlowStepIndex !== undefined
      ? schedule.flowSteps[state.currentFlowStepIndex]
      : undefined;
    if (!isFocusLockdownActive() && !getFocusSessionService().isActive()
      && !state.isFocusSessionActive && !getOfficeFocusLockService().isActive()
      && !isBreakOrTransitionPhase(state.currentPhase, currentFlowStep)) {
      closeOverlay();
    }
  };
  ipcMain.handle(IPC_CHANNELS.PAUSE, pauseTimer);

  const resumeTimer = () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    const preResumeState = timerEngine.getState();
    const pausedForMs = preResumeState.pausedAt ? Date.now() - preResumeState.pausedAt : undefined;
    timerEngine.resume();
    logSessionResumed(pausedForMs, (timerEngine as any).currentSchedule?.name);
    // After resume, check if the current phase still needs an overlay
    // (e.g. if a break was paused mid-way, reopen the break overlay)
    const state = timerEngine.getState();
    const schedule = timerEngine.getCurrentSchedule();
    const officeFocusLockService = getOfficeFocusLockService();
    const currentFlowStep = schedule?.mode === 'flow-based' && schedule.flowSteps
      && state.currentFlowStepIndex !== undefined
      ? schedule.flowSteps[state.currentFlowStepIndex]
      : undefined;
    const input: OverlayPolicyInput = {
      phase: state.currentPhase,
      schedule,
      focusLockActive: officeFocusLockService.isActive()
        || getFocusSessionService().isActive()
        || state.isFocusSessionActive,
      focusLockState: officeFocusLockService.getState(),
      focusSessionMode: getFocusSessionService().getActiveSession()?.mode
        ?? officeFocusLockService.getState().focusSessionMode
        ?? null,
      isPaused: false,
      isPostponed: state.isPostponed,
      isWaitingForNextActivity: state.isWaitingForNextActivity,
      currentFlowStep,
    };
    const policy = getOverlayPolicy(input);
    if (policy.showOverlay) {
      // Phase needs overlay — reopen it
      showOverlay(policy.strictMode);
    } else {
      // Phase does not need overlay — close any open one (pause reminder)
      closeOverlay();
    }
    // Always clear pause reminder flag on resume to prevent stale overlays
    clearPauseReminderFlag();
  };
  ipcMain.handle(IPC_CHANNELS.RESUME, resumeTimer);

  ipcMain.handle(IPC_CHANNELS.PAUSE_FOR_DURATION, (_event, minutes: number) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    timerEngine.pauseForDuration(minutes);
    if (!isFocusLockdownActive() && !getFocusSessionService().isActive()
      && !timerEngine.getState().isFocusSessionActive && !getOfficeFocusLockService().isActive()) closeOverlay();
  });

  ipcMain.handle(IPC_CHANNELS.POSTPONE, (_event, minutes: number) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    const state = timerEngine.getState();
    const result = timerEngine.runUndoableAction('Postpone', () => timerEngine.postpone(minutes));
    if (result) {
      logBreakPostponed(minutes, state.currentPhase, (timerEngine as any).currentSchedule?.name);
    }
    return result;
  });

  ipcMain.handle(IPC_CHANNELS.SKIP_PHASE, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Skip', () => timerEngine.skipPhase());
  });

  ipcMain.handle(IPC_CHANNELS.COMPLETE_PHASE, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    timerEngine.runUndoableAction('Complete', () => timerEngine.completePhase());
  });

  ipcMain.handle(IPC_CHANNELS.RESET_SESSION, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Reset Session', () => timerEngine.resetSession());
  });

  ipcMain.handle(IPC_CHANNELS.RESET_TODAY_COUNTERS, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    timerEngine.runUndoableAction('Reset Counters', () => timerEngine.resetTodayCounters());
  });

  ipcMain.handle(IPC_CHANNELS.GET_UNDO_STATUS, () => timerEngine.getUndoStatus());
  ipcMain.handle(IPC_CHANNELS.UNDO_LAST_ACTION, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    const status = timerEngine.getUndoStatus();
    const undone = timerEngine.undoLastAction();
    if (undone && status) logActionUndone(status.label, timerEngine.getCurrentSchedule()?.name);
    return undone;
  });

  ipcMain.handle(IPC_CHANNELS.SHUFFLE_FLOW, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    const result = timerEngine.runUndoableAction('Shuffle', () => timerEngine.shuffleFlow());
    logFlowShuffled(undefined, (timerEngine as any).currentSchedule?.name);
    return result;
  });

  ipcMain.handle(IPC_CHANNELS.REVERSE_FLOW, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    const result = timerEngine.runUndoableAction('Reverse', () => timerEngine.reverseFlow());
    logFlowReversed(undefined, (timerEngine as any).currentSchedule?.name);
    return result;
  });

  ipcMain.handle(IPC_CHANNELS.APPLY_FLOW_ORDER, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    let applied: boolean;
    if (isFocusLockdownActive() || getFocusSessionService().isActive()
      || timerEngine.getState().isFocusSessionActive || getOfficeFocusLockService().isActive()) {
      applied = timerEngine.runUndoableAction('Apply flow order', () => timerEngine.applyFlowOrder());
    } else {
      applied = timerEngine.applyFlowOrder();
    }
    if (applied) logFlowOrderApplied((timerEngine as any).currentSchedule?.name);
    return applied;
  });

  ipcMain.handle(IPC_CHANNELS.TRIGGER_PENDING_BREAK_NOW, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Start pending break', () => timerEngine.triggerPendingBreakNow());
  });

  ipcMain.handle(IPC_CHANNELS.START_NEXT_ACTIVITY, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Start next activity', () => timerEngine.startNextActivity());
  });

  ipcMain.handle(IPC_CHANNELS.RESTART_CURRENT_ACTIVITY, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Restart', () => timerEngine.restartCurrentActivity());
  });

  ipcMain.handle(IPC_CHANNELS.EXTEND_BREAK, (_event, minutes: number) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Extend', () => timerEngine.extendBreak(minutes));
  });

  ipcMain.handle(IPC_CHANNELS.DEFER_TRANSITION, (_event, minutes: number) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Extend activity', () => timerEngine.deferTransition(minutes));
  });

  ipcMain.handle(IPC_CHANNELS.PREPONE_PHASE, (_event, minutes: number) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Reduce', () => timerEngine.preponePhase(minutes));
  });

  ipcMain.handle(IPC_CHANNELS.RESET_PHASE_DURATION, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Reset duration', () => timerEngine.resetPhaseDuration());
  });

  ipcMain.handle(IPC_CHANNELS.START_AD_HOC_BREAK, (_event, durationMinutes: number) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    return timerEngine.runUndoableAction('Start break', () => timerEngine.startAdHocBreak(durationMinutes));
  });

  // Window control handlers
  ipcMain.handle(IPC_CHANNELS.OPEN_SETTINGS, () => {
    showMainWindow();
  });

  ipcMain.handle(IPC_CHANNELS.CLOSE_OVERLAY, () => {
    if (isFocusLockdownActive()) {
      logger.warn('IPC', 'CLOSE_OVERLAY blocked — focus session is active');
      return;
    }
    const syncService = getOverlaySyncService();
    if (syncService.getState().isOverlayActive) {
      syncService.stop();
    }
    closeOverlay();
    clearPauseReminderFlag();
  });

  ipcMain.handle(IPC_CHANNELS.DISMISS_PAUSE_REMINDER, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    clearPauseReminderFlag();
    if (isFocusLockdownActive()) {
      // Dismissing a reminder reveals the focus overlay; it must not unlock
      // the screen or leave an invisible reminder forcing the window open.
      return;
    }
    const syncService = getOverlaySyncService();
    if (syncService.getState().isOverlayActive) {
      syncService.stop();
    }
    closeOverlay();
    clearPauseReminderFlag();
  });

  ipcMain.handle(IPC_CHANNELS.DISMISS_WATER_REMINDER, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    timerEngine.dismissWaterReminder();
    const state = timerEngine.getState();
    const schedule = timerEngine.getCurrentSchedule();
    const officeFocusLock = getOfficeFocusLockService();
    const currentFlowStep = schedule?.mode === 'flow-based' && schedule.flowSteps
      && state.currentFlowStepIndex !== undefined
      ? schedule.flowSteps[state.currentFlowStepIndex]
      : undefined;
    const policy = getOverlayPolicy({
      phase: state.currentPhase,
      schedule,
      focusLockActive: officeFocusLock.isActive()
        || getFocusSessionService().isActive()
        || state.isFocusSessionActive,
      focusLockState: officeFocusLock.getState(),
      focusSessionMode: getFocusSessionService().getActiveSession()?.mode
        ?? officeFocusLock.getState().focusSessionMode
        ?? null,
      isPaused: state.isPaused,
      isPostponed: state.isPostponed,
      isWaitingForNextActivity: state.isWaitingForNextActivity,
      currentFlowStep,
    });
    // Keep any schedule/focus overlay that should still be visible after the reminder.
    if (!policy.showOverlay && !isPauseReminderShowing()) {
      closeOverlay();
    }
  });

  ipcMain.handle(IPC_CHANNELS.MINIMIZE_TO_TRAY, () => {
    if (isFocusLockdownActive()) {
      logger.warn('IPC', 'MINIMIZE_TO_TRAY blocked — focus session is active');
      return;
    }
    hideMainWindow();
  });

  ipcMain.handle(IPC_CHANNELS.QUIT_APP, () => {
    if (isFocusLockdownActive()) {
      logger.warn('IPC', 'QUIT_APP blocked — focus session is active');
      return; // silently reject
    }
    app.quit();
  });

  ipcMain.handle(IPC_CHANNELS.GET_FOCUS_SESSION_STATE, () => {
    const svc = getFocusSessionService();
    return {
      isActive: svc.isActive(),
      activeSession: svc.getActiveSession(),
      timeUntilEndMs: svc.getTimeUntilEndMs(),
    };
  });

  // Office Focus Lock handlers
  const officeFocusLockService = getOfficeFocusLockService();

  ipcMain.handle(IPC_CHANNELS.START_OFFICE_FOCUS_LOCK, (_event, label: string, durationMinutes: number, isStrictMode: boolean = false, focusSessionMode: 'strict' | 'semi-strict' | null = null) => {
    if (getRestBlockService().isDisciplineActive()) return false;
    if (isFocusLockdownActive() || getFocusSessionService().isActive()) {
      const reason = 'Another Focus Session is already active.';
      logger.warn('IPC', 'START_OFFICE_FOCUS_LOCK blocked — focus lockdown is active', { reason });
      return { ...officeFocusLockService.getState(), blocked: true, reason };
    }
    if (getRestBlockService().isActive()) {
      const reason = 'End the active Rest Block before starting Focus Mode.';
      logger.warn('IPC', 'START_OFFICE_FOCUS_LOCK blocked — rest block is active', { reason });
      return { ...officeFocusLockService.getState(), blocked: true, reason };
    }
    officeFocusLockService.start(label, durationMinutes, isStrictMode, focusSessionMode);
    return officeFocusLockService.getState();
  });

  ipcMain.handle(IPC_CHANNELS.STOP_OFFICE_FOCUS_LOCK, () => {
    officeFocusLockService.stop();
    return officeFocusLockService.getState();
  });

  ipcMain.handle(IPC_CHANNELS.GET_OFFICE_FOCUS_LOCK_STATE, () => {
    return officeFocusLockService.getState();
  });

  // Rest Block handlers
  const restBlockService = getRestBlockService();

  ipcMain.handle(IPC_CHANNELS.START_REST_BLOCK, (_event, name: string, durationMinutes: number, isStrictMode: boolean = false, presetId: string | null = null) => {
    if (isFocusLockdownActive() || getFocusSessionService().isActive()) {
      const reason = 'Rest Blocks cannot start while Focus Mode is active.';
      logger.warn('IPC', 'START_REST_BLOCK blocked — focus lockdown is active', { reason });
      return { ...restBlockService.getState(), blocked: true, reason };
    }
    if (restBlockService.isActive()) {
      const reason = 'Another Rest Block is already active.';
      logger.warn('IPC', 'START_REST_BLOCK blocked — rest block is already active', { reason });
      return { ...restBlockService.getState(), blocked: true, reason };
    }
    restBlockService.start(name, durationMinutes, isStrictMode, presetId);
    return restBlockService.getState();
  });

  ipcMain.handle(IPC_CHANNELS.STOP_REST_BLOCK, () => {
    const stopped = restBlockService.stop();
    return { stopped, state: restBlockService.getState() };
  });

  ipcMain.handle(IPC_CHANNELS.GET_REST_BLOCK_STATE, () => {
    return restBlockService.getState();
  });

  ipcMain.handle(IPC_CHANNELS.GET_REST_BLOCK_PRESETS, () => {
    return restBlockService.getPresets();
  });

  ipcMain.handle(IPC_CHANNELS.SAVE_REST_BLOCK_PRESET, (_event, preset) => {
    restBlockService.savePreset(preset);
    return restBlockService.getPresets();
  });

  ipcMain.handle(IPC_CHANNELS.DELETE_REST_BLOCK_PRESET, (_event, presetId: string) => {
    const deleted = restBlockService.deletePreset(presetId);
    return { deleted, presets: restBlockService.getPresets() };
  });

  // Activity Log handlers
  ipcMain.handle(IPC_CHANNELS.GET_ACTIVITY_LOG, (_event, fromTimestamp?: number, toTimestamp?: number) => {
    // Prune old entries on each fetch based on retention setting
    const config = configService.getConfig();
    const retentionDays = config?.generalSettings?.logRetentionDays ?? 30;
    pruneActivityLog(retentionDays);
    return getActivityLogEntries(fromTimestamp, toTimestamp);
  });

  ipcMain.handle(IPC_CHANNELS.CLEAR_ACTIVITY_LOG, () => {
    clearActivityLog();
  });

  // Phase 2: Overlay sync heartbeat handler
  // Report to BOTH watchdog systems to keep them in sync
  ipcMain.on(OVERLAY_SYNC_CHANNELS.HEARTBEAT_RESPONSE, () => {
    logger.debug('IPC', '[OVERLAY_SYNC] heartbeat response received');
    getOverlaySyncService().onHeartbeatResponse();
    getOverlayWatchdog().reportHeartbeat();
  });

  ipcMain.on(OVERLAY_SYNC_CHANNELS.RESYNC_REQUEST, (event) => {
    logger.warn('IPC', '[OVERLAY_SYNC] resync requested by overlay renderer');
    getOverlaySyncService().requestResync();

    const latestTick = timerEngine.getLastEmittedTick();
    const restBlock = restBlockService.getState();
    const state = timerEngine.getState();

    const tick = latestTick
      ? { ...latestTick, restBlock }
      : null;

    // Include pause reminder data so renderer doesn't race-close the overlay
    const pauseReminder = (state.isPaused && isPauseReminderShowing() && state.pausedAt)
      ? { pausedForMs: Date.now() - state.pausedAt, pausedAt: state.pausedAt }
      : null;

    event.sender.send(OVERLAY_SYNC_CHANNELS.RESYNC_DATA, {
      requestedAt: Date.now(),
      tick,
      restBlock,
      overlayStateVersion: restBlock.startedAt ?? Date.now(),
      pauseReminder,
    });

    logger.info('IPC', '[OVERLAY_SYNC] resync data sent to overlay', {
      hasTick: !!tick,
      restBlockActive: restBlock.isActive,
      currentPhase: tick?.currentPhase,
      remainingMs: restBlock.remainingMs,
    });

    getOverlaySyncService().confirmResync();
  });

  // Main window health check response handler
  ipcMain.on('main-window:health-check-response', () => {
    onMainWindowHealthCheckResponse();
  });

  // Sound management
  ipcMain.handle(IPC_CHANNELS.GET_AVAILABLE_SOUNDS, () => {
    const { getSoundService } = require('../core/soundService');
    return getSoundService().getAvailableSounds();
  });

  ipcMain.handle(IPC_CHANNELS.PLAY_TEST_SOUND, (_event: any, filename: string, volume: number) => {
    const { getSoundService } = require('../core/soundService');
    return getSoundService().playTestSound(filename, volume);
  });

  // Voice commands: Transcribe audio via OpenAI Whisper API
  ipcMain.handle(IPC_CHANNELS.VOICE_TRANSCRIBE, async (_event, audioBuffer: ArrayBuffer) => {
    const settings = configService.getGeneralSettings();
    const apiKey = settings.openaiApiKey;
    if (!apiKey) {
      return { success: false, text: '', error: 'No OpenAI API key configured. Add it in Settings.' };
    }

    try {
      // Build multipart form data manually (no external deps)
      const boundary = '----RhythmDeskVoice' + Date.now();
      const wavBuffer = Buffer.from(audioBuffer);

      const formParts: Buffer[] = [];
      // file field
      formParts.push(Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="voice.wav"\r\nContent-Type: audio/wav\r\n\r\n`
      ));
      formParts.push(wavBuffer);
      formParts.push(Buffer.from('\r\n'));
      // model field
      formParts.push(Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="model"\r\n\r\nwhisper-1\r\n`
      ));
      // language field (optimize for English)
      formParts.push(Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="language"\r\n\r\nen\r\n`
      ));
      // prompt field (helps Whisper understand context)
      formParts.push(Buffer.from(
        `--${boundary}\r\nContent-Disposition: form-data; name="prompt"\r\n\r\nRhythmDesk voice command: pause, resume, break, skip, extend, reduce, shuffle, reverse, reset, time left\r\n`
      ));
      formParts.push(Buffer.from(`--${boundary}--\r\n`));

      const body = Buffer.concat(formParts);

      const { net } = require('electron');
      const response = await net.fetch('https://api.openai.com/v1/audio/transcriptions', {
        method: 'POST',
        headers: {
          'Authorization': `Bearer ${apiKey}`,
          'Content-Type': `multipart/form-data; boundary=${boundary}`,
        },
        body,
      });

      if (!response.ok) {
        const errText = await response.text();
        logger.warn('Voice', 'Whisper API error', { status: response.status, error: errText });
        if (response.status === 401) {
          return { success: false, text: '', error: 'Invalid API key. Check Settings.' };
        }
        return { success: false, text: '', error: `API error: ${response.status}` };
      }

      const result = await response.json();
      const text = (result.text || '').trim();
      logger.info('Voice', 'Transcription result', { text });
      return { success: true, text, error: null };
    } catch (err: any) {
      logger.error('Voice', 'Transcription failed', { error: err.message });
      return { success: false, text: '', error: `Failed: ${err.message}` };
    }
  });

  // Voice commands: Local transcription via whisper.cpp CLI binary
  ipcMain.handle(IPC_CHANNELS.VOICE_TRANSCRIBE_LOCAL, async (_event, audioBuffer: ArrayBuffer) => {
    try {
      const fs = require('fs');
      const path = require('path');
      const os = require('os');
      const { execFile } = require('child_process');

      // Write WAV buffer to temp file
      const tmpDir = os.tmpdir();
      const tmpFile = path.join(tmpDir, `rhythmdesk-voice-${Date.now()}.wav`);
      fs.writeFileSync(tmpFile, Buffer.from(audioBuffer));

      // Find resources directory
      const resourcesDir = app.isPackaged
        ? path.join(process.resourcesPath, 'resources')
        : path.join(app.getAppPath(), 'resources');

      // Find model file
      const modelPath = path.join(resourcesDir, 'models', 'ggml-base.en.bin');
      if (!fs.existsSync(modelPath)) {
        return { success: false, text: '', error: 'Whisper model not found. Download ggml-base.en.bin to resources/models/' };
      }

      // Find whisper-cli binary
      const binDir = path.join(resourcesDir, 'bin');
      const whisperBin = path.join(binDir, 'whisper-cli');
      if (!fs.existsSync(whisperBin)) {
        return { success: false, text: '', error: 'whisper-cli binary not found in resources/bin/' };
      }

      // Run whisper-cli with LD_LIBRARY_PATH set to find shared libs
      const text = await new Promise<string>((resolve, reject) => {
        const args = [
          '-m', modelPath,
          '-f', tmpFile,
          '-l', 'en',
          '--no-timestamps',
        ];
        const env = { ...process.env, LD_LIBRARY_PATH: binDir };
        execFile(whisperBin, args, { env, timeout: 30000 }, (err: any, stdout: string, stderr: string) => {
          if (err) {
            reject(new Error(stderr || err.message));
          } else {
            resolve(stdout);
          }
        });
      });

      // Clean up temp file
      try { fs.unlinkSync(tmpFile); } catch (_e) { /* ignore */ }

      // Parse output - whisper-cli outputs text lines (may have leading whitespace)
      const cleanText = text
        .split('\n')
        .map((line: string) => line.trim())
        .filter((line: string) => line.length > 0 && !line.startsWith('['))
        .join(' ')
        .trim();

      logger.info('Voice', 'Local transcription result', { text: cleanText });
      return { success: true, text: cleanText, error: null };
    } catch (err: any) {
      logger.error('Voice', 'Local transcription failed', { error: err.message });
      return { success: false, text: '', error: `Local transcription failed: ${err.message}` };
    }
  });

  // Dev mode: Clear all data (config + session)
  ipcMain.handle(IPC_CHANNELS.DEV_CLEAR_ALL_DATA, () => {
    if (getRestBlockService().isDisciplineActive()) return false;
    if (process.env.NODE_ENV !== 'development') {
      return { success: false, message: 'Only available in dev mode' };
    }
    
    const { configStore, sessionSnapshot } = require('../core/configService');
    configStore.clear();
    sessionSnapshot.clearSnapshot();
    
    // Reset timer engine state
    timerEngine.resetSession();
    
    return { success: true, message: 'All data cleared. Restart app for full reset.' };
  });
}
