/**
 * RhythmDesk Preload Script
 * Exposes safe IPC methods to renderer process
 */

import { contextBridge, ipcRenderer } from 'electron';
import { IPC_CHANNELS, UndoStatus, DisciplineSession, ImportantInterruption } from '../shared/types';
import { OVERLAY_SYNC_CHANNELS } from '../core/overlaySync';
import type { PlannedAccess, CalendarEventView } from '../shared/calendarAccess';

// Type for the exposed API
export interface RhythmDeskAPI {
  remoteAddresses: () => Promise<string[]>;
  remoteStatus: () => Promise<{ running: boolean; host: string | null; devices: { id: string; name: string }[] }>;
  remoteStart: (host: string) => Promise<{ running: boolean; host: string | null; devices: { id: string; name: string }[] }>;
  remoteInvite: () => Promise<{ code: string; expiresAt: number }>;
  remoteRevoke: (id: string) => Promise<{ running: boolean; host: string | null; devices: { id: string; name: string }[] }>;
  remoteStop: () => Promise<{ running: boolean; host: string | null; devices: { id: string; name: string }[] }>;
  getPlannedAccess: () => Promise<{ windows: PlannedAccess[]; promptedDate: string | null }>;
  addPlannedAccess: (reason: PlannedAccess['reason'], start: number, end: number) => Promise<void>;
  removePlannedAccess: (id: string) => Promise<void>;
  markPlannedAccessPrompted: (date: string) => Promise<void>;
  googleCalendarStatus: () => Promise<{ configured: boolean; accounts: { email: string; error: string | null; lastSyncedAt: number | null }[] }>;
  googleCalendarEvents: () => Promise<{ email: string; events: CalendarEventView[] }[]>;
  googleCalendarChooseClient: () => Promise<boolean>;
  googleCalendarConnect: () => Promise<void>;
  googleCalendarDisconnect: (email: string) => Promise<void>;
  googleCalendarRefresh: () => Promise<void>;
  getDisciplineSessions: () => Promise<DisciplineSession[]>;
  getDismissedDiscipline: () => Promise<{ sessionId: string; endsAt: number }[]>;
  startDismissedDiscipline: (id: string) => Promise<void>;
  saveDisciplineSession: (session: DisciplineSession) => Promise<DisciplineSession[]>;
  deleteDisciplineSession: (id: string) => Promise<DisciplineSession[]>;
  emergencyAccess: (edit: boolean) => Promise<{ released: boolean }>;
  beginEmergencyChallenge: (previous: string[]) => Promise<{ prompt: string; index: number; total: number; timeLimitMs: number }>;
  answerEmergencyChallenge: (answer: number) => Promise<{ correct: boolean; prompt?: string; index: number; total: number; complete: boolean; expired?: boolean }>;
  cancelEmergencyChallenge: () => Promise<void>;
  startInterruption: (reason: ImportantInterruption['reason'], minutes: number) => Promise<ImportantInterruption>;
  getInterruption: () => Promise<ImportantInterruption | null>;
  endInterruption: () => Promise<void>;

  // Config
  getConfig: () => Promise<any>;
  saveConfig: (config: any) => Promise<void>;
  getSchedules: () => Promise<any[]>;
  saveSchedule: (schedule: any) => Promise<void>;
  deleteSchedule: (id: string) => Promise<void>;
  getSessionState: () => Promise<any>;
  getFocusSessionState: () => Promise<any>;
  getFocusLockdownState: () => Promise<any>;
  
  // Timer controls
  pause: () => Promise<void>;
  resume: () => Promise<void>;
  pauseForDuration: (minutes: number) => Promise<void>;
  postpone: (minutes: number) => Promise<boolean>;
  skipPhase: () => Promise<boolean>;
  completePhase: () => Promise<void>;
  resetSession: () => Promise<boolean>;
  resetTodayCounters: () => Promise<void>;
  getUndoStatus: () => Promise<UndoStatus | null>;
  undoLastAction: () => Promise<boolean>;
  shuffleFlow: () => Promise<{ success: boolean; message: string }>;
  reverseFlow: () => Promise<{ success: boolean; message: string }>;
  applyFlowOrder: () => Promise<boolean>;
  triggerPendingBreakNow: () => Promise<boolean>;
  startNextActivity: () => Promise<boolean>;
  restartCurrentActivity: () => Promise<boolean>;
  extendBreak: (minutes: number) => Promise<boolean>;
  deferTransition: (minutes: number) => Promise<boolean>;
  preponePhase: (minutes: number) => Promise<boolean>;
  resetPhaseDuration: () => Promise<boolean>;
  startAdHocBreak: (durationMinutes: number) => Promise<boolean>;
  
  // Office Focus Lock controls
  startOfficeFocusLock: (label: string, durationMinutes: number, isStrictMode?: boolean, focusSessionMode?: 'strict' | 'semi-strict' | null) => Promise<any>;
  stopOfficeFocusLock: () => Promise<any>;
  getOfficeFocusLockState: () => Promise<any>;
  
  // Rest Block controls
  startRestBlock: (name: string, durationMinutes: number, isStrictMode?: boolean, presetId?: string | null) => Promise<any>;
  stopRestBlock: () => Promise<{ stopped: boolean; state: any }>;
  getRestBlockState: () => Promise<any>;
  getRestBlockPresets: () => Promise<any[]>;
  saveRestBlockPreset: (preset: any) => Promise<any[]>;
  deleteRestBlockPreset: (presetId: string) => Promise<{ deleted: boolean; presets: any[] }>;
  
  // Window controls
  openSettings: () => Promise<void>;
  closeOverlay: () => Promise<void>;
  minimizeToTray: () => Promise<void>;
  quitApp: () => Promise<void>;
  
  // Sound management
  getAvailableSounds: () => Promise<string[]>;
  playTestSound: (filename: string, volume: number) => Promise<void>;
  
  // Voice commands
  voiceTranscribe: (audioBuffer: ArrayBuffer) => Promise<{ success: boolean; text: string; error: string | null }>;
  voiceTranscribeLocal: (audioBuffer: ArrayBuffer) => Promise<{ success: boolean; text: string; error: string | null }>;
  
  // Activity Log
  getActivityLog: (fromTimestamp?: number, toTimestamp?: number) => Promise<any[]>;
  clearActivityLog: () => Promise<void>;
  
  // Dev mode only
  devClearAllData: () => Promise<{ success: boolean; message: string }>;
  
  // Pause reminder
  dismissPauseReminder: () => Promise<void>;
  
  // Water reminder
  dismissWaterReminder: () => Promise<void>;
  
  // Event listeners
  onTimerTick: (callback: (tick: any) => void) => () => void;
  onNavigateTo: (callback: (path: string) => void) => () => void;
  onPhaseChange: (callback: (data: any) => void) => () => void;
  onShowOverlay: (callback: (data: any) => void) => () => void;
  onHideOverlay: (callback: () => void) => () => void;
  onConfigUpdated: (callback: (config: any) => void) => () => void;
  onFocusLockdownChanged: (callback: (state: any) => void) => () => void;
  onFocusSessionChanged: (callback: (state: any) => void) => () => void;
  onOfficeFocusLockChanged: (callback: (state: any) => void) => () => void;
  onRestBlockChanged: (callback: (state: any) => void) => () => void;
  onShowPauseReminder: (callback: (data: any) => void) => () => void;
  onShowWaterReminder: (callback: (data: any) => void) => () => void;
  
  // Phase 2: Overlay sync (heartbeat)
  sendHeartbeatResponse: () => void;
  onHeartbeatRequest: (callback: () => void) => () => void;
  requestOverlayResync: () => void;
  onOverlayResyncData: (callback: (data: any) => void) => () => void;
  
  // Main window health check
  onHealthCheck: (callback: () => void) => () => void;
  sendHealthCheckResponse: () => void;
}

const api: RhythmDeskAPI = {
  remoteAddresses: () => ipcRenderer.invoke('remote:addresses'),
  remoteStatus: () => ipcRenderer.invoke('remote:status'),
  remoteStart: host => ipcRenderer.invoke('remote:start', host),
  remoteInvite: () => ipcRenderer.invoke('remote:invite'),
  remoteRevoke: id => ipcRenderer.invoke('remote:revoke', id),
  remoteStop: () => ipcRenderer.invoke('remote:stop'),
  getPlannedAccess: () => ipcRenderer.invoke('planned-access:get'),
  addPlannedAccess: (reason, start, end) => ipcRenderer.invoke('planned-access:add', reason, start, end),
  removePlannedAccess: id => ipcRenderer.invoke('planned-access:remove', id),
  markPlannedAccessPrompted: date => ipcRenderer.invoke('planned-access:prompted', date),
  googleCalendarStatus: () => ipcRenderer.invoke('google-calendar:status'),
  googleCalendarEvents: () => ipcRenderer.invoke('google-calendar:events'),
  googleCalendarChooseClient: () => ipcRenderer.invoke('google-calendar:choose-client'),
  googleCalendarConnect: () => ipcRenderer.invoke('google-calendar:connect'),
  googleCalendarDisconnect: email => ipcRenderer.invoke('google-calendar:disconnect', email),
  googleCalendarRefresh: () => ipcRenderer.invoke('google-calendar:refresh'),
  // Config operations
  getDisciplineSessions: () => ipcRenderer.invoke(IPC_CHANNELS.GET_DISCIPLINE_SESSIONS),
  getDismissedDiscipline: () => ipcRenderer.invoke(IPC_CHANNELS.GET_DISMISSED_DISCIPLINE),
  startDismissedDiscipline: (id) => ipcRenderer.invoke(IPC_CHANNELS.START_DISMISSED_DISCIPLINE, id),
  saveDisciplineSession: (session) => ipcRenderer.invoke(IPC_CHANNELS.SAVE_DISCIPLINE_SESSION, session),
  deleteDisciplineSession: (id) => ipcRenderer.invoke(IPC_CHANNELS.DELETE_DISCIPLINE_SESSION, id),
  emergencyAccess: (edit) => ipcRenderer.invoke(IPC_CHANNELS.EMERGENCY_ACCESS, edit),
  beginEmergencyChallenge: previous => ipcRenderer.invoke('emergency:begin-challenge', previous),
  answerEmergencyChallenge: answer => ipcRenderer.invoke('emergency:answer-challenge', answer),
  cancelEmergencyChallenge: () => ipcRenderer.invoke('emergency:cancel-challenge'),
  startInterruption: (reason, minutes) => ipcRenderer.invoke(IPC_CHANNELS.START_INTERRUPTION, reason, minutes),
  getInterruption: () => ipcRenderer.invoke(IPC_CHANNELS.GET_INTERRUPTION),
  endInterruption: () => ipcRenderer.invoke(IPC_CHANNELS.END_INTERRUPTION),
  getConfig: () => ipcRenderer.invoke(IPC_CHANNELS.GET_CONFIG),
  saveConfig: (config) => ipcRenderer.invoke(IPC_CHANNELS.SAVE_CONFIG, config),
  getSchedules: () => ipcRenderer.invoke(IPC_CHANNELS.GET_SCHEDULES),
  saveSchedule: (schedule) => ipcRenderer.invoke(IPC_CHANNELS.SAVE_SCHEDULE, schedule),
  deleteSchedule: (id) => ipcRenderer.invoke(IPC_CHANNELS.DELETE_SCHEDULE, id),
  getSessionState: () => ipcRenderer.invoke(IPC_CHANNELS.GET_SESSION_STATE),
  getFocusSessionState: () => ipcRenderer.invoke(IPC_CHANNELS.GET_FOCUS_SESSION_STATE),
  getFocusLockdownState: () => ipcRenderer.invoke(IPC_CHANNELS.GET_FOCUS_LOCKDOWN_STATE),

  // Timer controls
  pause: () => ipcRenderer.invoke(IPC_CHANNELS.PAUSE),
  resume: () => ipcRenderer.invoke(IPC_CHANNELS.RESUME),
  pauseForDuration: (minutes) => ipcRenderer.invoke(IPC_CHANNELS.PAUSE_FOR_DURATION, minutes),
  postpone: (minutes) => ipcRenderer.invoke(IPC_CHANNELS.POSTPONE, minutes),
  skipPhase: () => ipcRenderer.invoke(IPC_CHANNELS.SKIP_PHASE),
  completePhase: () => ipcRenderer.invoke(IPC_CHANNELS.COMPLETE_PHASE),
  resetSession: () => ipcRenderer.invoke(IPC_CHANNELS.RESET_SESSION),
  resetTodayCounters: () => ipcRenderer.invoke(IPC_CHANNELS.RESET_TODAY_COUNTERS),
  getUndoStatus: () => ipcRenderer.invoke(IPC_CHANNELS.GET_UNDO_STATUS),
  undoLastAction: () => ipcRenderer.invoke(IPC_CHANNELS.UNDO_LAST_ACTION),
  shuffleFlow: () => ipcRenderer.invoke(IPC_CHANNELS.SHUFFLE_FLOW),
  reverseFlow: () => ipcRenderer.invoke(IPC_CHANNELS.REVERSE_FLOW),
  applyFlowOrder: () => ipcRenderer.invoke(IPC_CHANNELS.APPLY_FLOW_ORDER),
  triggerPendingBreakNow: () => ipcRenderer.invoke(IPC_CHANNELS.TRIGGER_PENDING_BREAK_NOW),
  startNextActivity: () => ipcRenderer.invoke(IPC_CHANNELS.START_NEXT_ACTIVITY),
  restartCurrentActivity: () => ipcRenderer.invoke(IPC_CHANNELS.RESTART_CURRENT_ACTIVITY),
  extendBreak: (minutes) => ipcRenderer.invoke(IPC_CHANNELS.EXTEND_BREAK, minutes),
  deferTransition: (minutes) => ipcRenderer.invoke(IPC_CHANNELS.DEFER_TRANSITION, minutes),
  preponePhase: (minutes) => ipcRenderer.invoke(IPC_CHANNELS.PREPONE_PHASE, minutes),
  resetPhaseDuration: () => ipcRenderer.invoke(IPC_CHANNELS.RESET_PHASE_DURATION),
  startAdHocBreak: (durationMinutes) => ipcRenderer.invoke(IPC_CHANNELS.START_AD_HOC_BREAK, durationMinutes),

  // Office Focus Lock controls
  startOfficeFocusLock: (label, durationMinutes, isStrictMode = false, focusSessionMode = null) => ipcRenderer.invoke(IPC_CHANNELS.START_OFFICE_FOCUS_LOCK, label, durationMinutes, isStrictMode, focusSessionMode),
  stopOfficeFocusLock: () => ipcRenderer.invoke(IPC_CHANNELS.STOP_OFFICE_FOCUS_LOCK),
  getOfficeFocusLockState: () => ipcRenderer.invoke(IPC_CHANNELS.GET_OFFICE_FOCUS_LOCK_STATE),

  // Rest Block controls
  startRestBlock: (name, durationMinutes, isStrictMode = false, presetId = null) => ipcRenderer.invoke(IPC_CHANNELS.START_REST_BLOCK, name, durationMinutes, isStrictMode, presetId),
  stopRestBlock: () => ipcRenderer.invoke(IPC_CHANNELS.STOP_REST_BLOCK),
  getRestBlockState: () => ipcRenderer.invoke(IPC_CHANNELS.GET_REST_BLOCK_STATE),
  getRestBlockPresets: () => ipcRenderer.invoke(IPC_CHANNELS.GET_REST_BLOCK_PRESETS),
  saveRestBlockPreset: (preset) => ipcRenderer.invoke(IPC_CHANNELS.SAVE_REST_BLOCK_PRESET, preset),
  deleteRestBlockPreset: (presetId) => ipcRenderer.invoke(IPC_CHANNELS.DELETE_REST_BLOCK_PRESET, presetId),

  // Pause reminder
  dismissPauseReminder: () => ipcRenderer.invoke(IPC_CHANNELS.DISMISS_PAUSE_REMINDER),

  // Water reminder
  dismissWaterReminder: () => ipcRenderer.invoke(IPC_CHANNELS.DISMISS_WATER_REMINDER),

  // Window controls
  openSettings: () => ipcRenderer.invoke(IPC_CHANNELS.OPEN_SETTINGS),
  closeOverlay: () => ipcRenderer.invoke(IPC_CHANNELS.CLOSE_OVERLAY),
  minimizeToTray: () => ipcRenderer.invoke(IPC_CHANNELS.MINIMIZE_TO_TRAY),
  quitApp: () => ipcRenderer.invoke(IPC_CHANNELS.QUIT_APP),

  // Sound management
  getAvailableSounds: () => ipcRenderer.invoke(IPC_CHANNELS.GET_AVAILABLE_SOUNDS),
  playTestSound: (filename, volume) => ipcRenderer.invoke(IPC_CHANNELS.PLAY_TEST_SOUND, filename, volume),

  // Voice commands
  voiceTranscribe: (audioBuffer) => ipcRenderer.invoke(IPC_CHANNELS.VOICE_TRANSCRIBE, audioBuffer),
  voiceTranscribeLocal: (audioBuffer) => ipcRenderer.invoke(IPC_CHANNELS.VOICE_TRANSCRIBE_LOCAL, audioBuffer),

  // Activity Log
  getActivityLog: (fromTimestamp?: number, toTimestamp?: number) => ipcRenderer.invoke(IPC_CHANNELS.GET_ACTIVITY_LOG, fromTimestamp, toTimestamp),
  clearActivityLog: () => ipcRenderer.invoke(IPC_CHANNELS.CLEAR_ACTIVITY_LOG),

  // Dev mode only
  devClearAllData: () => ipcRenderer.invoke(IPC_CHANNELS.DEV_CLEAR_ALL_DATA),

  // Event listeners with cleanup
  onNavigateTo: (callback) => {
    const handler = (_event: unknown, route: string) => callback(route);
    ipcRenderer.on(IPC_CHANNELS.NAVIGATE_TO, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.NAVIGATE_TO, handler);
  },
  onTimerTick: (callback) => {
    const handler = (_event: any, tick: any) => callback(tick);
    ipcRenderer.on(IPC_CHANNELS.TIMER_TICK, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.TIMER_TICK, handler);
  },

  onPhaseChange: (callback) => {
    const handler = (_event: any, data: any) => callback(data);
    ipcRenderer.on(IPC_CHANNELS.PHASE_CHANGE, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.PHASE_CHANGE, handler);
  },

  onShowOverlay: (callback) => {
    const handler = (_event: any, data: any) => callback(data);
    ipcRenderer.on(IPC_CHANNELS.SHOW_OVERLAY, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.SHOW_OVERLAY, handler);
  },

  onHideOverlay: (callback) => {
    const handler = () => callback();
    ipcRenderer.on(IPC_CHANNELS.HIDE_OVERLAY, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.HIDE_OVERLAY, handler);
  },

  onConfigUpdated: (callback) => {
    const handler = (_event: any, config: any) => callback(config);
    ipcRenderer.on(IPC_CHANNELS.CONFIG_UPDATED, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.CONFIG_UPDATED, handler);
  },

  onFocusLockdownChanged: (callback) => {
    const handler = (_event: any, state: any) => callback(state);
    ipcRenderer.on(IPC_CHANNELS.FOCUS_LOCKDOWN_CHANGED, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.FOCUS_LOCKDOWN_CHANGED, handler);
  },

  onFocusSessionChanged: (callback) => {
    const handler = (_event: any, state: any) => callback(state);
    ipcRenderer.on(IPC_CHANNELS.FOCUS_SESSION_CHANGED, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.FOCUS_SESSION_CHANGED, handler);
  },

  onOfficeFocusLockChanged: (callback) => {
    const handler = (_event: any, state: any) => callback(state);
    ipcRenderer.on(IPC_CHANNELS.OFFICE_FOCUS_LOCK_CHANGED, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.OFFICE_FOCUS_LOCK_CHANGED, handler);
  },

  onRestBlockChanged: (callback) => {
    const handler = (_event: any, state: any) => callback(state);
    ipcRenderer.on(IPC_CHANNELS.REST_BLOCK_CHANGED, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.REST_BLOCK_CHANGED, handler);
  },

  onShowPauseReminder: (callback) => {
    const handler = (_event: any, data: any) => callback(data);
    ipcRenderer.on(IPC_CHANNELS.SHOW_PAUSE_REMINDER, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.SHOW_PAUSE_REMINDER, handler);
  },

  onShowWaterReminder: (callback) => {
    const handler = (_event: any, data: any) => callback(data);
    ipcRenderer.on(IPC_CHANNELS.SHOW_WATER_REMINDER, handler);
    return () => ipcRenderer.removeListener(IPC_CHANNELS.SHOW_WATER_REMINDER, handler);
  },

  // Phase 2: Overlay sync (heartbeat)
  sendHeartbeatResponse: () => {
    ipcRenderer.send(OVERLAY_SYNC_CHANNELS.HEARTBEAT_RESPONSE);
  },
  
  onHeartbeatRequest: (callback) => {
    const handler = () => callback();
    ipcRenderer.on(OVERLAY_SYNC_CHANNELS.HEARTBEAT_REQUEST, handler);
    return () => ipcRenderer.removeListener(OVERLAY_SYNC_CHANNELS.HEARTBEAT_REQUEST, handler);
  },

  requestOverlayResync: () => {
    ipcRenderer.send(OVERLAY_SYNC_CHANNELS.RESYNC_REQUEST);
  },

  onOverlayResyncData: (callback) => {
    const handler = (_event: any, data: any) => callback(data);
    ipcRenderer.on(OVERLAY_SYNC_CHANNELS.RESYNC_DATA, handler);
    return () => ipcRenderer.removeListener(OVERLAY_SYNC_CHANNELS.RESYNC_DATA, handler);
  },

  // Main window health check
  onHealthCheck: (callback) => {
    const handler = () => callback();
    ipcRenderer.on('main-window:health-check', handler);
    return () => ipcRenderer.removeListener('main-window:health-check', handler);
  },

  sendHealthCheckResponse: () => {
    ipcRenderer.send('main-window:health-check-response');
  },
};

contextBridge.exposeInMainWorld('rhythmDesk', api);

// Type declaration for window object
declare global {
  interface Window {
    rhythmDesk: RhythmDeskAPI;
  }
}
