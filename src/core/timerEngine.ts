import { withTwoMinutePostpone } from '../shared/types';
/**
 * RhythmDesk Timer Engine
 * Core business logic for tracking work phases, breaks, and transitions
 * 
 * IMPORTANT RULES:
 * - Cumulative work time = sit + stand + transitions + short breaks
 * - Long and Mega breaks reset lower-tier break clocks, not cumulative work time
 * - Long and Mega breaks trigger from cumulative work time
 * - Mega Break has highest break priority, then Long, then Short
 * - Paused/postponed time does NOT count toward cumulative time
 */

import { EventEmitter } from 'events';
import { powerMonitor } from 'electron';
import {
  Schedule,
  SessionState,
  PhaseType,
  TimerTick,
  BreakType,
  BreakProgress,
  UndoStatus,
  ConfiguredDurations,
  FlowStep,
  DeferredTransitionState,
  INITIAL_BREAK_SKIP_COUNTS,
  INITIAL_POSTPONE_COUNTS,
  computeFlowConfigHash,
  normalizePostponeDurationOptions,
  boundedDailyActionLimit,
  MAX_TRANSITION_EXTENSIONS_PER_DAY,
  hasDailyActionCapacity,
  normalizeTransitionExtensionOptions,
} from '../shared/types';
import { getOfficeFocusLockService } from './officeFocusLockService';
import { getFocusSessionService } from './focusSessionService';
import { getRestBlockService } from './restBlockService';
import { 
  minutesToMs, 
  secondsToMs, 
  getTodayDateString,
} from '../shared/timeUtils';
import { TIMER_TICK_INTERVAL_MS, SIMULATE_MODE_SPEED } from '../shared/constants';
import configService, { configStore } from './configService';
import { resolveActiveSchedule } from './scheduleResolver';
import { phaseToBreakType, getMaxPostponesForBreakType } from './overlayPolicy';
import logger from './logger';
import { isWithinBreakGap } from './breakSpacing';
import { 
  isFlowBasedSchedule, 
  getFlowStepDurationMs,
} from './flowUtils';
import {
  TransitionType,
  computeNextFlowPhase,
  computeThenFlowPhase,
  computeNextRuleBasedPhase,
  computeThenRuleBasedPhase,
  computeResetState,
  isBreakPhase,
  findFirstWorkPhaseIndex,
  findPhaseIndex,
  isValidFlowIndex,
  logTransition,
} from './transitions';
import {
  BreakPhaseType,
  BreakState,
  resolveBreakConflict,
  shouldClearPendingOnBreakEntry,
  shouldSkipFlowBreakStep,
  isBreakPhase as isBreakPhaseType,
} from './breakConflict';
import {
  validateSessionState,
  normalizeSessionState,
  logValidationResult,
} from './sessionValidator';
import {
  logSessionEvent,
  normalizeFlowIndex,
  validateRuntimeState,
  attemptSafeRecovery,
  createDebugSnapshot,
} from './sessionDebug';
import {
  checkRuntimeInvariants,
  validateTransitionPreconditions,
  logInvariantViolations,
  TransitionContext,
} from './runtimeInvariants';
import { trace } from './traceLogger';
import { getPhaseDisplayLabel } from './displayLabels';
import { logBreakSkipped } from './activityLogService';

const TIME_JUMP_THRESHOLD_MS = 5000; // 5 seconds - indicates sleep/wake or time jump
const STATE_SAVE_DEBOUNCE_MS = 5000; // Save state every 5 seconds max
const UNDO_WINDOW_MS = 10_000;
const FOCUS_ACTIVITY_ACTIONS = new Set([
  'startNextActivity', 'pauseForDuration', 'extendPhase', 'deferTransition',
  'resetPhaseDuration', 'preponePhase', 'startAdHocBreak', 'triggerPendingBreakNow',
  'postpone', 'skipPhase', 'completePhase', 'restartCurrentActivity',
  'resetSession', 'resetTodayCounters', 'shuffleFlow', 'reverseFlow', 'applyFlowOrder',
]);

interface UndoSnapshot {
  state: SessionState;
  schedule: Schedule | null;
  runtimeFlowSnapshot: FlowStep[] | null;
  preBreakPhase: PhaseType | null;
  focusIdentity: string;
}

interface UndoEntry {
  label: string;
  expiresAt: number;
  before: UndoSnapshot;
  after: UndoSnapshot;
}

export class TimerEngine extends EventEmitter {
  private state: SessionState;
  private currentSchedule: Schedule | null = null;
  private lastEmittedTick: TimerTick | null = null;
  private tickInterval: NodeJS.Timeout | null = null;
  private lastTickTime: number = 0;
  private lastStateSaveTime: number = 0;
  private stateChanged: boolean = false;
  // Track the phase we were in before a break interrupted
  private preBreakPhase: PhaseType | null = null;
  private undoEntry: UndoEntry | null = null;
  
  // PHASE 1.5: Frozen flow snapshot for active runtime
  // This prevents config edits from leaking into active session
  // Only updated on session start or explicit reset
  private runtimeFlowSnapshot: FlowStep[] | null = null;
  
  // Pause reminder: tracks when the last pause reminder was shown
  private pauseReminderLastShownAt: number = 0;
  private static readonly PAUSE_REMINDER_INTERVAL_MS = 5 * 60 * 1000; // 5 minutes
  
  // Water reminder: tracks when the last water reminder was shown
  private waterReminderLastShownAt: number = 0;
  private waterReminderActive: boolean = false; // True when water overlay is showing

  /**
   * PHASE 1.5: Get the runtime flow steps (frozen snapshot)
   * Returns the frozen snapshot if available, otherwise falls back to config
   * This ensures config edits don't affect active runtime until reset
   */
  private getRuntimeFlowSteps(): FlowStep[] | undefined {
    // Use frozen snapshot if available
    if (this.runtimeFlowSnapshot && this.runtimeFlowSnapshot.length > 0) {
      return this.runtimeFlowSnapshot;
    }
    // Fall back to schedule config (for recovery/initial state)
    return this.currentSchedule?.flowSteps;
  }

  /**
   * PHASE 1.5: Freeze the current flow config as runtime snapshot
   * Called when session starts or is explicitly reset
   */
  private freezeFlowSnapshot(): void {
    if (this.currentSchedule && isFlowBasedSchedule(this.currentSchedule)) {
      // Deep copy to prevent mutation
      this.runtimeFlowSnapshot = JSON.parse(JSON.stringify(this.currentSchedule.flowSteps));
      logger.info('TimerEngine', 'Flow snapshot frozen', {
        stepCount: this.runtimeFlowSnapshot?.length,
        hash: this.runtimeFlowSnapshot ? computeFlowConfigHash(this.runtimeFlowSnapshot) : undefined,
      });
    } else {
      this.runtimeFlowSnapshot = null;
    }
  }

  /**
   * ARCHITECTURE HARDENING: Create transition context for invariant checks
   */
  private getTransitionContext(): TransitionContext {
    return {
      schedule: this.currentSchedule,
      runtimeFlowSnapshot: this.runtimeFlowSnapshot,
    };
  }

  /**
   * ARCHITECTURE HARDENING: Validate current state against runtime invariants
   * Called before committing state changes to prevent invalid states
   */
  private validateStateInvariants(label: string): boolean {
    const context = this.getTransitionContext();
    const result = checkRuntimeInvariants(this.state, context);
    
    if (!result.valid) {
      logInvariantViolations(result.violations, label);
      return false;
    }
    
    return true;
  }

  /**
   * ARCHITECTURE HARDENING: Validate preconditions before transition
   */
  private canPerformTransition(transitionType: string): { allowed: boolean; reason?: string } {
    const context = this.getTransitionContext();
    const result = validateTransitionPreconditions(transitionType, this.state, context);
    
    if (!result.valid) {
      logger.debug('TimerEngine', `Transition ${transitionType} blocked`, {
        failedPreconditions: result.failedPreconditions,
      });
      return { allowed: false, reason: result.failedPreconditions[0] };
    }
    
    return { allowed: true };
  }

  /** Focus and Discipline protect session-level changes. */
  private isFocusLocked(): boolean {
    return getRestBlockService().isDisciplineActive() || this.state.isFocusSessionActive
      || getFocusSessionService().isActive()
      || getOfficeFocusLockService().isActive();
  }

  private blockIfFocusLocked(action: string): boolean {
    if (getRestBlockService().isDisciplineActive()) return true;
    // Activity controls do not change ownership or timing of the focus lock.
    if (FOCUS_ACTIVITY_ACTIONS.has(action)) return false;
    if (!this.isFocusLocked()) return false;
    logger.warn('TimerEngine', `${action} blocked — focus mode is active`);
    return true;
  }

  constructor() {
    super();
    this.state = configService.getSessionState();
    this.state.deferredTransition ??= null;
    this.validateAndResetDailyCounters();
    this.recoverStateFromTimestamps();
    this.setupPowerMonitor();
  }

  private captureUndoSnapshot(): UndoSnapshot {
    const office = getOfficeFocusLockService().getState();
    return {
      state: structuredClone(this.state),
      schedule: this.currentSchedule ? structuredClone(this.currentSchedule) : null,
      runtimeFlowSnapshot: this.runtimeFlowSnapshot ? structuredClone(this.runtimeFlowSnapshot) : null,
      preBreakPhase: this.preBreakPhase,
      focusIdentity: JSON.stringify([this.state.isFocusSessionActive, this.state.activeFocusSessionId,
        this.state.focusSessionEndsAt, office.isActive, office.startedAt, office.durationMs]),
    };
  }

  runUndoableAction<T>(label: string, action: () => T): T {
    const before = this.captureUndoSnapshot();
    const result = action();
    const after = this.captureUndoSnapshot();
    if (JSON.stringify(before) !== JSON.stringify(after)) {
      this.undoEntry = { label, expiresAt: Date.now() + UNDO_WINDOW_MS, before, after };
    }
    return result;
  }

  private isUndoValid(entry: UndoEntry): boolean {
    if (Date.now() >= entry.expiresAt || getRestBlockService().isDisciplineActive()) return false;
    const currentFocus = this.captureUndoSnapshot().focusIdentity;
    if (currentFocus !== entry.after.focusIdentity || currentFocus !== entry.before.focusIdentity) return false;
    if (this.state.activeScheduleId !== entry.after.state.activeScheduleId) return false;
    if (this.state.phaseStartedAt !== entry.after.state.phaseStartedAt) return false;
    if (!entry.before.state.isPaused && entry.before.state.phaseEndsAt > 0
      && Date.now() >= entry.before.state.phaseEndsAt) return false;
    if (entry.before.state.isPostponed && entry.before.state.postponedUntil
      && Date.now() >= entry.before.state.postponedUntil) return false;

    const currentState = { ...this.state, phaseRemainingMs: 0, cumulativeWorkTimeMs: 0 };
    const afterState = { ...entry.after.state, phaseRemainingMs: 0, cumulativeWorkTimeMs: 0 };
    if (JSON.stringify(currentState) !== JSON.stringify(afterState)) return false;
    const savedSchedule = configService.getSchedules().find(s => s.id === entry.after.schedule?.id) ?? null;
    return JSON.stringify(savedSchedule) === JSON.stringify(entry.after.schedule);
  }

  getUndoStatus(): UndoStatus | null {
    if (!this.undoEntry) return null;
    if (!this.isUndoValid(this.undoEntry)) {
      this.undoEntry = null;
      return null;
    }
    return { label: this.undoEntry.label, expiresAt: this.undoEntry.expiresAt };
  }

  undoLastAction(): boolean {
    const entry = this.undoEntry;
    if (!entry || !this.isUndoValid(entry)) {
      this.undoEntry = null;
      return false;
    }
    this.undoEntry = null;
    const now = Date.now();
    const previousPhase = this.state.currentPhase;
    const currentWorkDelta = Math.max(0,
      this.state.cumulativeWorkTimeMs - entry.after.state.cumulativeWorkTimeMs);
    this.state = structuredClone(entry.before.state);
    if (this.isWorkPhase(this.state.currentPhase)
      && this.isWorkPhase(entry.after.state.currentPhase)) {
      this.state.cumulativeWorkTimeMs += currentWorkDelta;
    }
    this.state.phaseRemainingMs = this.state.isPaused
      ? entry.before.state.phaseRemainingMs
      : Math.max(0, this.state.phaseEndsAt - now);
    this.currentSchedule = entry.before.schedule ? structuredClone(entry.before.schedule) : null;
    this.runtimeFlowSnapshot = entry.before.runtimeFlowSnapshot
      ? structuredClone(entry.before.runtimeFlowSnapshot) : null;
    this.preBreakPhase = entry.before.preBreakPhase;

    if (JSON.stringify(entry.before.schedule) !== JSON.stringify(entry.after.schedule)
      && this.currentSchedule) {
      configService.saveSchedule(this.currentSchedule);
      this.emit('scheduleChange', this.currentSchedule);
    }
    this.lastTickTime = now;
    this.saveStateImmediately();
    if (previousPhase !== this.state.currentPhase) {
      this.emit('phaseChange', { prevPhase: previousPhase, newPhase: this.state.currentPhase });
    }
    this.emitTick();
    logger.info('TimerEngine', 'Undid dashboard action', { action: entry.label });
    return true;
  }

  /**
   * Setup power monitor for sleep/wake events
   */
  private setupPowerMonitor(): void {
    powerMonitor.on('suspend', () => {
      logger.info('TimerEngine', 'System suspending - saving state');
      this.saveStateImmediately();
    });

    powerMonitor.on('resume', () => {
      logger.info('TimerEngine', 'System resuming - recovering state');
      this.recoverStateFromTimestamps();
    });

    powerMonitor.on('lock-screen', () => {
      logger.debug('TimerEngine', 'Screen locked');
    });

    powerMonitor.on('unlock-screen', () => {
      logger.debug('TimerEngine', 'Screen unlocked - checking state');
      this.recoverStateFromTimestamps();
    });
  }

  /**
   * Recover state from persisted timestamps
   * Used after sleep/wake, time jumps, or app restart
   * 
   * RECOVERY BEHAVIOR:
   * - Validates session state against current schedule
   * - Normalizes any inconsistencies (flow index, postpone state, etc.)
   * - Handles stale phases (>5 min old) by resetting to idle
   * - Preserves postponed breaks correctly
   */
  private recoverStateFromTimestamps(): void {
    const now = Date.now();
    
    // Phase 1.5: Log recovery start
    logSessionEvent({
      event: 'restartRecovery',
      phase: this.state.currentPhase,
      index: this.state.currentFlowStepIndex,
      pendingBreak: this.state.postponedPhase,
      postponeUntil: this.state.postponedUntil,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      scheduleId: this.state.activeScheduleId,
    });
    
    // Skip if idle
    if (this.state.currentPhase === 'idle') return;
    
    // If paused, nothing to recover
    if (this.state.isPaused) return;

    // If waiting for user to start next activity, nothing to recover
    // phaseEndsAt is stale (from the completed phase) - don't let it trigger a reset
    if (this.state.isWaitingForNextActivity) return;
    
    // Validate and normalize state first
    const schedules = configService.getSchedules();
    const activeSchedule = this.state.activeScheduleId 
      ? schedules.find(s => s.id === this.state.activeScheduleId) 
      : null;
    
    // Validate state
    const validation = validateSessionState(this.state, activeSchedule ?? null);
    if (!validation.valid || validation.warnings.length > 0) {
      logValidationResult(validation, 'Recovery - before normalization');
      
      // Normalize state to fix inconsistencies
      const normalized = normalizeSessionState(this.state, activeSchedule ?? null);
      if (normalized.changed) {
        this.state = normalized.state;
        logger.info('TimerEngine', 'Recovery: normalized state', { changes: normalized.changes });
      }
    }
    
    // Verify flow index is valid for flow-based schedules
    if (activeSchedule && isFlowBasedSchedule(activeSchedule)) {
      const flowSteps = activeSchedule.flowSteps!;
      if (!isValidFlowIndex(this.state.currentFlowStepIndex, flowSteps)) {
        logger.warn('TimerEngine', 'Recovery: invalid flow index, resyncing');
        const correctIndex = findPhaseIndex(flowSteps, this.state.currentPhase);
        this.state.currentFlowStepIndex = correctIndex !== -1 ? correctIndex : findFirstWorkPhaseIndex(flowSteps);
      }
      
      // PHASE 1.5: Initialize runtime flow snapshot on recovery
      // Use the session's flowConfigHash to determine if we need fresh snapshot
      if (!this.runtimeFlowSnapshot) {
        this.currentSchedule = activeSchedule;
        this.freezeFlowSnapshot();
        logger.info('TimerEngine', 'Recovery: initialized runtime flow snapshot');
      }
    }
    
    // If postponed, check if postpone has ended
    if (this.state.isPostponed && this.state.postponedUntil) {
      if (now >= this.state.postponedUntil) {
        logTransition(TransitionType.POSTPONE_ENDED, {
          postponedPhase: this.state.postponedPhase,
        });
        
        this.state.isPostponed = false;
        this.state.postponedUntil = null;
        if (this.state.postponedPhase) {
          this.startPostponedBreak(this.state.postponedPhase);
        }
        this.state.postponedPhase = null;
        this.state.postponedBreakType = null;
        this.state.prePostponeWorkPhase = null;
        this.state.prePostponeWorkPhaseRemainingMs = 0;
        this.state.prePostponeFlowIndex = undefined;
        return;
      }
    }
    
    // Recalculate phase remaining from phaseEndsAt
    if (this.state.phaseEndsAt > 0) {
      const remaining = this.state.phaseEndsAt - now;
      const timeSincePhaseEnded = -remaining;
      
      if (remaining <= 0) {
        // Phase ended - check how long ago
        // If it ended more than 5 minutes ago, reset session instead of advancing
        // This prevents weird state after app restart with stale state
        const STALE_THRESHOLD_MS = 5 * 60 * 1000; // 5 minutes
        
        if (timeSincePhaseEnded > STALE_THRESHOLD_MS) {
          const prevPhase = this.state.currentPhase;
          logger.info('TimerEngine', 'Phase ended long ago - resetting to idle', {
            phase: prevPhase,
            phaseEndsAt: this.state.phaseEndsAt,
            timeSinceEndedMs: timeSincePhaseEnded,
          });
          // Reset to fresh state - will be handled by checkScheduleChange in first tick
          this.state.currentPhase = 'idle';
          this.state.deferredTransition = null;
          this.state.phaseEndsAt = 0;
          this.state.phaseRemainingMs = 0;
          this.state.currentFlowStepIndex = undefined;
          this.saveState();
          // Emit phaseChange so main.ts closes the overlay
          // Without this, a stale overlay stays visible with no backing timer
          this.emit('phaseChange', { prevPhase, newPhase: 'idle' });
          this.emitTick();
        } else {
          // Phase ended recently - advance normally
          logger.info('TimerEngine', 'Phase ended during sleep/wake - advancing', {
            phase: this.state.currentPhase,
            phaseEndsAt: this.state.phaseEndsAt,
            now,
          });
          this.advancePhase();
        }
      } else {
        this.state.phaseRemainingMs = remaining;
      }
    }
  }

  /**
   * Reset daily counters (postpones and break counts) if it's a new day
   */
  private validateAndResetDailyCounters(): void {
    const today = getTodayDateString();
    let changed = false;

    // Ensure skip counters exist (migration safety)
    if (!this.state.breakSkipCountsToday) {
      this.state.breakSkipCountsToday = { ...INITIAL_BREAK_SKIP_COUNTS };
      changed = true;
    }
    if (this.state.postponeCountsToday.megaBreak === undefined) {
      this.state.postponeCountsToday.megaBreak = 0;
      changed = true;
    }
    if (this.state.breakSkipCountsToday.megaBreak === undefined) {
      this.state.breakSkipCountsToday.megaBreak = 0;
      changed = true;
    }
    
    // Reset postpone counts
    if (this.state.postponeResetDate !== today) {
      this.state.postponeCountsToday = { ...INITIAL_POSTPONE_COUNTS };
      this.state.postponeResetDate = today;
      changed = true;
    }
    
    // Reset break counts
    if ((this.state.breakCountResetDate ?? '') !== today) {
      this.state.shortBreakCountToday = 0;
      this.state.longBreakCountToday = 0;
      this.state.megaBreakCountToday = 0;
      this.state.breakSkipCountsToday = { ...INITIAL_BREAK_SKIP_COUNTS };
      this.state.breakCountResetDate = today;
      changed = true;
    }

    if ((this.state.transitionExtensionsResetDate ?? '') !== today) {
      this.state.transitionExtensionsToday = 0;
      this.state.transitionExtensionsResetDate = today;
      changed = true;
    }
    
    if (changed) {
      this.saveState();
    }
  }

  /**
   * Start the timer engine
   */
  start(): void {
    if (this.tickInterval) return;
    
    logger.info('TimerEngine', 'Starting timer engine');
    this.lastTickTime = Date.now();
    this.lastStateSaveTime = Date.now();
    // If session is restored in a paused state, reset the reminder clock
    // so the first reminder comes 5 minutes from NOW (not from epoch 0).
    if (this.state.isPaused) {
      this.pauseReminderLastShownAt = Date.now();
    }
    // Initialize water reminder timer
    this.waterReminderLastShownAt = Date.now();
    this.tickInterval = setInterval(() => this.tick(), TIMER_TICK_INTERVAL_MS);
    this.tick(); // Initial tick
  }

  /**
   * Stop the timer engine
   */
  stop(): void {
    logger.info('TimerEngine', 'Stopping timer engine');
    if (this.tickInterval) {
      clearInterval(this.tickInterval);
      this.tickInterval = null;
    }
    this.saveStateImmediately();
  }

  /**
   * Get the effective delta time, applying simulate mode speed if enabled
   */
  private getEffectiveDelta(realDeltaMs: number): number {
    const settings = configService.getGeneralSettings();
    if (settings.simulateMode) {
      return realDeltaMs * SIMULATE_MODE_SPEED;
    }
    return realDeltaMs;
  }

  /**
   * Main timer tick - called every second
   * Wrapped in try-catch to prevent interval from stopping on exception
   */
  private tick(): void {
    try {
      this.tickInternal();
    } catch (error) {
      // CRITICAL: Log but don't crash - keep the timer running
      logger.error('TimerEngine', 'Exception in tick - timer continues', {
        error: error instanceof Error ? error.message : String(error),
        stack: error instanceof Error ? error.stack : undefined,
      });
    }
  }
  
  /**
   * Internal tick implementation
   */
  private tickInternal(): void {
    const now = Date.now();
    const realDeltaMs = now - this.lastTickTime;
    this.lastTickTime = now;

    // Away sessions have priority even outside work hours. Do not resolve
    // schedules, auto-resume, accumulate work, or trigger reminders while away.
    const blocks = getRestBlockService();
    const wasDisciplineActive = blocks.isDisciplineActive();
    blocks.checkDiscipline(now);
    if (blocks.isDisciplineActive() || wasDisciplineActive) {
      this.waterReminderLastShownAt = now;
      this.emitTick();
      return;
    }

    // Detect time jump (sleep/wake or system time change)
    if (realDeltaMs > TIME_JUMP_THRESHOLD_MS) {
      logger.warn('TimerEngine', `Time jump detected: ${realDeltaMs}ms - recovering state`);
      this.recoverStateFromTimestamps();
      // CRITICAL: Return early after recovery. The stale deltaMs from the
      // time jump must NOT be applied to the already-recovered state.
      // Without this, the recovered phaseRemainingMs gets the huge delta
      // subtracted, causing double-advance or corrupt timer state (stuck at 0:00).
      this.lastTickTime = Date.now();
      this.emitTick();
      this.saveState();
      return;
    }

    // Apply simulate mode speed multiplier
    const deltaMs = this.getEffectiveDelta(realDeltaMs);

    this.validateAndResetDailyCounters();
    
    // Check for schedule changes
    this.checkScheduleChange();

    if (!this.currentSchedule) {
      this.setIdleState();
      this.emitTick();
      return;
    }

    // Water reminder check - fires every N minutes when enabled
    // Can interrupt any phase (work, break, transition) but not when already showing
    // Do NOT fire during rest blocks - their overlay conflicts and dismiss logic kills the rest block overlay
    const settings = configService.getGeneralSettings();
    if (settings.waterReminderEnabled && !this.waterReminderActive && !getRestBlockService().isActive()) {
      const intervalMs = (settings.waterReminderIntervalMinutes ?? 10) * 60 * 1000;
      if (now - this.waterReminderLastShownAt >= intervalMs) {
        this.waterReminderLastShownAt = now;
        this.waterReminderActive = true;
        logger.info('TimerEngine', 'Water reminder triggered', { 
          intervalMinutes: settings.waterReminderIntervalMinutes ?? 10 
        });
        this.emit('waterReminder', { triggeredAt: now });
      }
    }

    // CRITICAL: Handle paused state FIRST - before any other logic
    // This prevents postponed breaks from triggering during Rest Blocks
    // which caused flow state desync and renderer crashes
    if (this.state.isPaused) {
      if (this.state.pauseResumeAt && now >= this.state.pauseResumeAt) {
        this.resume();
      } else {
        // Check if it's time to show a pause reminder (every 5 minutes)
        // Show for all phases (work, transitions, breaks) since overlays now stay
        // open when paused and the pause reminder UI takes render priority.
        // IMPORTANT: Do NOT show pause reminders during rest blocks - the timer is paused
        // by design and the rest block has its own overlay already showing
        const restBlockActive = getRestBlockService().isActive();
        if (!restBlockActive && this.state.pausedAt && now - this.pauseReminderLastShownAt >= TimerEngine.PAUSE_REMINDER_INTERVAL_MS) {
          this.pauseReminderLastShownAt = now;
          const pausedForMs = now - this.state.pausedAt;
          logger.info('TimerEngine', 'Pause reminder triggered', { pausedForMs });
          this.emit('pauseReminder', { pausedForMs, pausedAt: this.state.pausedAt });
        }
        // Timer is paused - emit tick for UI updates but don't process any timers
        this.emitTick();
        return;
      }
    }

    // Handle waiting-for-next-activity state (autoStartNextActivity=false)
    // Timer holds here - emit tick for UI updates but don't advance
    if (this.state.isWaitingForNextActivity) {
      this.emitTick();
      return;
    }

    // Handle postponed break - WORK CONTINUES during postpone!
    // Check if postponed break should now trigger
    // NOTE: This MUST come after pause check to prevent breaks during Rest Blocks
    if (this.state.isPostponed && this.state.postponedUntil) {
      if (now >= this.state.postponedUntil) {
        // Postpone period ended - trigger the pending break with overlay
        const pendingBreak = this.state.postponedPhase;
        
        // Clear postpone state BEFORE starting break
        this.state.isPostponed = false;
        this.state.postponedUntil = null;
        this.state.postponedPhase = null;
        this.state.postponedBreakType = null;
        
        if (pendingBreak) {
          logger.info('TimerEngine', `Postponed break triggering: ${pendingBreak}`);
          
          // The break was counted when it first became due; replay must not count it again.
          
          // Reset water reminder timer to prevent back-to-back popups
          this.waterReminderLastShownAt = Date.now();
          // Start the break - this will trigger phaseChange event which shows overlay
          this.startPostponedBreak(pendingBreak);
          this.emitTick();
          this.saveState();
          return;
        }
      }
      // If still in postpone period, work continues normally (fall through to normal tick logic)
    }

    // Update phase remaining time
    this.state.phaseRemainingMs -= deltaMs;

    // Track cumulative work time for long break triggers
    // Includes: sit, stand, transitions, short breaks (all count toward long break threshold)
    if (this.countsToCumulativeWorkTime(this.state.currentPhase)) {
      this.state.cumulativeWorkTimeMs += deltaMs;
    }

    // Check if current phase is complete
    if (this.state.phaseRemainingMs <= 0) {
      this.advancePhase();
    } else {
      // Check for break triggers based on cumulative work time
      this.checkBreakTriggers();
    }

    this.emitTick();
    this.saveState();
  }

  /**
   * Check if we need to switch to a different schedule
   * Also refreshes schedule config if the same schedule was edited
   */
  private checkScheduleChange(): void {
    const schedules = configService.getSchedules();
    const activeSchedule = resolveActiveSchedule(schedules);

    if (activeSchedule?.id !== this.currentSchedule?.id) {
      // Schedule changed completely (different ID or became null/active)
      const prevPhase = this.state.currentPhase;
      this.currentSchedule = activeSchedule;
      
      if (activeSchedule) {
        // Starting a new schedule
        this.state.deferredTransition = null;
        this.state.activeScheduleId = activeSchedule.id;
        this.state.cumulativeWorkTimeMs = 0;
        this.state.lastShortBreakAtWorkTimeMs = 0;
        this.state.lastLongBreakAtWorkTimeMs = 0;
        this.state.lastMegaBreakAtWorkTimeMs = 0;
        
        // Initialize flow step index for flow-based schedules
        if (isFlowBasedSchedule(activeSchedule)) {
          this.state.currentFlowStepIndex = 0;
          this.state.flowConfigHash = computeFlowConfigHash(activeSchedule.flowSteps);
          // PHASE 1.5: Freeze flow snapshot for active runtime
          this.freezeFlowSnapshot();
          const firstStep = activeSchedule.flowSteps![0];
          this.startPhase(firstStep.type);
        } else {
          this.state.currentFlowStepIndex = undefined;
          this.state.flowConfigHash = undefined;
          this.runtimeFlowSnapshot = null;
          this.startPhase('sit'); // Rule-based: always start with sitting
        }
      } else {
        // CRITICAL FIX: When schedule ends (becomes null), emit phaseChange
        // so the overlay is properly closed. This prevents blank overlay freeze.
        this.setIdleState();
        this.emit('phaseChange', { prevPhase, newPhase: 'idle' });
        logger.info('TimerEngine', 'Schedule ended - emitting phaseChange to close overlay', { prevPhase });
      }
      
      this.emit('scheduleChange', this.currentSchedule);
    } else if (activeSchedule && this.currentSchedule) {
      // Same schedule ID - config might have been edited
      if (
        isFlowBasedSchedule(activeSchedule) &&
        isFlowBasedSchedule(this.currentSchedule) &&
        activeSchedule.flowSteps &&
        this.currentSchedule.flowSteps
      ) {
        // ALL config changes (duration or order) require Reset to apply.
        // We intentionally do NOT update this.currentSchedule here — keeping it frozen
        // ensures the dashboard shows consistent values (both total and countdown from state).
        // isFlowSessionStale() compares against live disk config to detect changes and show banner.
      } else if (!isFlowBasedSchedule(activeSchedule)) {
        // Rule-based: no flow snapshot is involved, safe to always apply live config
        this.currentSchedule = activeSchedule;
      }
    }
  }
  
  /**
   * Check if the current flow-based session is stale (flow config changed since session started)
   * Compares the frozen session hash against the LIVE DISK CONFIG to detect any changes.
   */
  isFlowSessionStale(): boolean {
    if (!this.currentSchedule || !isFlowBasedSchedule(this.currentSchedule)) {
      return false;
    }
    const sessionHash = this.state.flowConfigHash;
    if (sessionHash === undefined) {
      return false;
    }
    // Compare against live config from disk, not frozen this.currentSchedule
    const schedules = configService.getSchedules();
    const activeSchedule = resolveActiveSchedule(schedules);
    if (!activeSchedule || !isFlowBasedSchedule(activeSchedule) || !activeSchedule.flowSteps) {
      return false;
    }
    const diskHash = computeFlowConfigHash(activeSchedule.flowSteps);
    return sessionHash !== diskHash;
  }

  /**
   * Check if a break should be triggered based on cumulative work time
   * Priority: Mega Break > Long Break > Short Break
   * RULE: Only trigger breaks during sit/stand phases, never during transitions
   * NOTE: In flow-based mode, Long and Mega breaks are triggered as interrupts
   *       (short breaks are part of the configured flow)
   */
  private checkBreakTriggers(): void {
    if (!this.currentSchedule) return;
    // Only trigger breaks during actual work phases (sit/stand), not transitions
    if (!this.isWorkPhase(this.state.currentPhase)) return;
    // A higher-tier break may replace a postponed lower-tier break.

    const workTimeMs = this.state.cumulativeWorkTimeMs;
    const schedule = this.currentSchedule;
    const isFlowMode = isFlowBasedSchedule(schedule);

    // Mega breaks take priority when multiple thresholds are due.
    if (schedule.megaBreak?.enabled) {
      const threshold = minutesToMs(schedule.megaBreak.everyMinutes);
      const since = workTimeMs - (this.state.lastMegaBreakAtWorkTimeMs ?? 0);
      if (since >= threshold) {
        const gapMs = minutesToMs(schedule.minBreakGapMinutes ?? 0);
        const lastOtherBreak = Math.max(this.state.lastShortBreakAtWorkTimeMs, this.state.lastLongBreakAtWorkTimeMs);
        if (!isWithinBreakGap(workTimeMs, lastOtherBreak, gapMs)) {
          this.triggerBreak('mega-break');
          return;
        }
        return;
      }
    }

    // Check long break next - works in both modes
    const longBreakEnabled = schedule.longBreak?.enabled ?? schedule.longBreakEnabled ?? false;
    if (longBreakEnabled) {
      const longBreakEvery = schedule.longBreak?.everyMinutes ?? schedule.longBreakEveryMinutes ?? 150;
      const longBreakThreshold = minutesToMs(longBreakEvery);
      const timeSinceLastLongBreak = workTimeMs - this.state.lastLongBreakAtWorkTimeMs;
      
      if (timeSinceLastLongBreak >= longBreakThreshold) {
        // Break spacing: defer long break if a short break happened too recently
        const minGapMs = minutesToMs(schedule.minBreakGapMinutes ?? 0);
        const lastOtherBreak = Math.max(this.state.lastShortBreakAtWorkTimeMs, this.state.lastMegaBreakAtWorkTimeMs ?? 0);
        if (isWithinBreakGap(workTimeMs, lastOtherBreak, minGapMs)) {
          logger.info('TimerEngine', 'Deferring long break - short break happened too recently', {
            timeSinceLastBreak: workTimeMs - lastOtherBreak,
            minGapMs,
          });
          return;
        } else {
          this.triggerBreak('long-break');
          return;
        }
      }
    }

    // Check short break - only in rule-based mode
    // In flow-based mode, short breaks are part of the configured flow
    if (!isFlowMode) {
      const shortBreakEnabled = schedule.shortBreak?.enabled ?? schedule.shortBreakEnabled ?? false;
      if (shortBreakEnabled) {
        const shortBreakEvery = schedule.shortBreak?.everyMinutes ?? schedule.shortBreakEveryMinutes ?? 60;
        const shortBreakThreshold = minutesToMs(shortBreakEvery);
        const timeSinceLastShortBreak = workTimeMs - this.state.lastShortBreakAtWorkTimeMs;
        
        if (timeSinceLastShortBreak >= shortBreakThreshold) {
          const minGapMs = minutesToMs(schedule.minBreakGapMinutes ?? 0);
          if (isWithinBreakGap(workTimeMs, Math.max(this.state.lastLongBreakAtWorkTimeMs, this.state.lastMegaBreakAtWorkTimeMs ?? 0), minGapMs)) {
            logger.info('TimerEngine', 'Deferring short break - long break happened too recently', {
              timeSinceLastLongBreak: workTimeMs - this.state.lastLongBreakAtWorkTimeMs,
              minGapMs,
            });
            return;
          }
          this.triggerBreak('short-break');
          return;
        }
      }
    }
  }

  /**
   * Get current break state for conflict resolution
   */
  private getBreakState(): BreakState {
    const activeBreak = isBreakPhaseType(this.state.currentPhase) 
      ? this.state.currentPhase as BreakPhaseType 
      : null;
    const pendingBreak = this.state.isPostponed && this.state.postponedPhase
      ? (isBreakPhaseType(this.state.postponedPhase) ? this.state.postponedPhase as BreakPhaseType : null)
      : null;
    
    return {
      activeBreak,
      pendingBreak,
      pendingBreakDueAt: this.state.postponedUntil,
    };
  }

  /**
   * Trigger a break, interrupting current phase
   * Stores current phase info to resume after break completes
   * 
   * BREAK CONFLICT POLICY:
   * - Check for conflicts before triggering
   * - Higher-tier breaks supersede lower-tier breaks
   * - Don't stack duplicate breaks
   * 
   * PHASE 1.5 FIX: Also stores interrupted flow index for proper restoration
   */
  private triggerBreak(breakType: BreakPhaseType): void {
    // BREAK CONFLICT RESOLUTION: Check for conflicts before triggering
    const breakState = this.getBreakState();
    const resolution = resolveBreakConflict(breakState, breakType);
    
    logger.info('TimerEngine', 'Break conflict resolution', {
      breakType,
      resolution: resolution.action,
      reason: resolution.reason,
      activeBreak: breakState.activeBreak,
      pendingBreak: breakState.pendingBreak,
    });
    
    // Handle resolution
    switch (resolution.action) {
      case 'skip':
      case 'merge':
        // Don't trigger the break - conflict exists
        logger.info('TimerEngine', `Skipping ${breakType}: ${resolution.reason}`);
        return;
        
      case 'replace':
        // Replace pending break with higher priority break
        if (resolution.shouldClearPending) {
          logger.info('TimerEngine', `Replacing pending ${breakState.pendingBreak} with ${breakType}`);
          this.state.isPostponed = false;
          this.state.postponedPhase = null;
          this.state.postponedUntil = null;
          this.state.postponedBreakType = null;
          this.state.prePostponeWorkPhase = null;
          this.state.prePostponeWorkPhaseRemainingMs = 0;
          this.state.prePostponeFlowIndex = undefined;
        }
        break;
        
      case 'allow':
        // No conflict, proceed normally
        break;
    }
    
    // Store current phase to resume after break
    this.preBreakPhase = this.state.currentPhase;
    this.state.interruptedPhase = this.state.currentPhase;
    this.state.interruptedPhaseRemainingMs = this.state.phaseRemainingMs;
    
    // PHASE 1.5: Track interrupted flow index for flow-based schedules
    // This ensures we can restore the correct flow position after break/postpone
    if (isFlowBasedSchedule(this.currentSchedule)) {
      this.state.interruptedFlowIndex = this.state.currentFlowStepIndex;
    }
    
    // Phase 1.5: Log break start
    logSessionEvent({
      event: 'breakStart',
      phase: breakType,
      fromPhase: this.state.currentPhase,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      index: this.state.currentFlowStepIndex,
      interruptedIndex: this.state.interruptedFlowIndex,
      scheduleId: this.currentSchedule?.id,
    });
    
    // Increment break count
    if (breakType === 'short-break') {
      this.state.shortBreakCountToday = (this.state.shortBreakCountToday ?? 0) + 1;
    } else if (breakType === 'long-break') {
      this.state.longBreakCountToday = (this.state.longBreakCountToday ?? 0) + 1;
    } else {
      this.state.megaBreakCountToday = (this.state.megaBreakCountToday ?? 0) + 1;
    }
    this.stateChanged = true;
    
    // Reset water reminder timer so it doesn't fire immediately after
    // the break overlay is dismissed/postponed (prevents back-to-back popups)
    this.waterReminderLastShownAt = Date.now();
    
    this.emit('breakDue', breakType);
    this.startPhase(breakType);
  }

  /**
   * Advance to the next phase when current phase completes
   */
  private advancePhase(): void {
    const prevPhase = this.state.currentPhase;
    const prevIndex = this.state.currentFlowStepIndex;
    const deferredTransition = this.state.deferredTransition;

    if (deferredTransition && prevPhase === deferredTransition.sourcePhase) {
      this.startDeferredTransition();
    } else if (deferredTransition && isBreakPhaseType(prevPhase)) {
      this.resumeDeferredActivityAfterBreak(prevPhase, deferredTransition);
    } else if (prevPhase === 'short-break'
      && this.isWorkPhase(this.state.interruptedPhase ?? 'idle')
      && this.state.interruptedPhaseRemainingMs > 0) {
      this.resumeInterruptedWorkAfterShortBreak();
    } else if (isFlowBasedSchedule(this.currentSchedule)) {
      this.advanceFlowBasedPhase(prevPhase);
    } else {
      // Rule-based mode (existing behavior)
      this.advanceRuleBasedPhase(prevPhase);
    }
    
    // Phase 1.5: Log phase transition
    logSessionEvent({
      event: 'phaseTransition',
      fromPhase: prevPhase,
      toPhase: this.state.currentPhase,
      indexBefore: prevIndex,
      indexAfter: this.state.currentFlowStepIndex,
      next: this.getNextPhase(),
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      scheduleId: this.currentSchedule?.id,
    });
  }

  private startDeferredTransition(): void {
    const deferred = this.state.deferredTransition;
    if (!deferred) return;

    this.state.deferredTransition = null;
    if (deferred.transitionFlowIndex !== undefined) {
      this.state.currentFlowStepIndex = deferred.transitionFlowIndex;
    }
    this.state.interruptedPhase = null;
    this.state.interruptedPhaseRemainingMs = 0;
    this.state.interruptedFlowIndex = undefined;
    this.preBreakPhase = null;
    this.maybeStartPhase(deferred.transitionPhase);
  }

  private resumeDeferredActivityAfterBreak(
    breakPhase: PhaseType,
    deferred: DeferredTransitionState,
  ): void {
    if (breakPhase === 'short-break') {
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    } else if (breakPhase === 'long-break') {
      this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    } else if (breakPhase === 'mega-break') {
      this.state.lastMegaBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    }

    const remainingMs = Math.max(0, this.state.interruptedPhaseRemainingMs);
    this.state.interruptedPhase = null;
    this.state.interruptedPhaseRemainingMs = 0;
    this.state.interruptedFlowIndex = undefined;
    this.preBreakPhase = null;

    if (deferred.sourceFlowIndex !== undefined) {
      this.state.currentFlowStepIndex = deferred.sourceFlowIndex;
    }

    if (remainingMs === 0) {
      this.startDeferredTransition();
    } else {
      this.startPhase(deferred.sourcePhase, remainingMs);
    }
  }

  private resumeInterruptedWorkAfterShortBreak(): void {
    this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    const phase = this.state.interruptedPhase as 'sit' | 'stand';
    const remainingMs = this.state.interruptedPhaseRemainingMs;
    const flowIndex = this.state.interruptedFlowIndex;

    this.state.interruptedPhase = null;
    this.state.interruptedPhaseRemainingMs = 0;
    this.state.interruptedFlowIndex = undefined;
    this.preBreakPhase = null;
    if (flowIndex !== undefined) this.state.currentFlowStepIndex = flowIndex;
    this.startPhase(phase, remainingMs);
  }
  
  /**
   * Advance phase in flow-based mode
   * 
   * Uses transition model for computing next phase to ensure consistency.
   * INVARIANT: After this method, currentPhase MUST match flowSteps[currentFlowStepIndex].type
   * 
   * PHASE 1.5: Uses getRuntimeFlowSteps() to use frozen snapshot, not live config
   */
  private advanceFlowBasedPhase(prevPhase: PhaseType): void {
    // PHASE 1.5: Use runtime flow snapshot instead of live config
    const flowSteps = this.getRuntimeFlowSteps();
    if (!flowSteps || flowSteps.length === 0) {
      this.advanceRuleBasedPhase(prevPhase);
      return;
    }
    
    // Handle long break completion (long break is still rule-based interrupt)
    if (prevPhase === 'long-break' || prevPhase === 'mega-break') {
      if (prevPhase === 'mega-break') this.state.lastMegaBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      // Also reset the short-break reference point: the flow restarts from step 0
      // below, so a full fresh cycle is needed before the next short-break step is
      // reached. Without this, the dashboard's "time since last short break" math
      // (based on the pre-interruption timestamp) would immediately read as "due".
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      
      // Phase 1.5: Log break end
      logSessionEvent({
        event: 'breakEnd',
        phase: prevPhase,
        cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
        scheduleId: this.currentSchedule?.id,
      });
      
      // Use transition model: after long break, restart from first step
      const result = computeNextFlowPhase(0, flowSteps, true /* isAfterLongBreak */);
      this.state.currentFlowStepIndex = result.nextIndex;
      
      this.startPhase(result.nextPhase);
      return;
    }
    
    // Track short break completion for cumulative time tracking
    if (prevPhase === 'short-break') {
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      
      // Phase 1.5: Log break end
      logSessionEvent({
        event: 'breakEnd',
        phase: prevPhase,
        cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
        scheduleId: this.currentSchedule?.id,
      });
    }
    
    // Get current index, validating it's within bounds
    let currentIndex = this.state.currentFlowStepIndex ?? 0;
    
    // Validate and resync if needed
    if (!isValidFlowIndex(currentIndex, flowSteps)) {
      logger.warn('TimerEngine', 'advanceFlowBasedPhase: invalid index, resyncing', {
        currentIndex,
        flowLength: flowSteps.length,
      });
      // Find correct index for current phase
      const correctIndex = findPhaseIndex(flowSteps, prevPhase);
      currentIndex = correctIndex !== -1 ? correctIndex : 0;
      this.state.currentFlowStepIndex = currentIndex;
    }
    
    // Check for phase-index desync (skip for short-break which is in flow)
    const expectedPhaseAtIndex = flowSteps[currentIndex]?.type;
    if (expectedPhaseAtIndex !== prevPhase && prevPhase !== 'short-break') {
      logger.warn('TimerEngine', 'Flow index desync detected', {
        prevPhase,
        currentIndex,
        expectedPhaseAtIndex,
      });
      // Try to find correct index
      const correctIndex = findPhaseIndex(flowSteps, prevPhase);
      if (correctIndex !== -1) {
        currentIndex = correctIndex;
        this.state.currentFlowStepIndex = currentIndex;
        logger.info('TimerEngine', 'Resynced to correct index', { correctIndex });
      }
    }
    
    // Use transition model to compute next phase
    let result = computeNextFlowPhase(currentIndex, flowSteps, false);
    
    // BREAK CONFLICT RESOLUTION: Skip break steps if a pending break exists
    // This prevents stacking breaks when flow reaches a break step while
    // a postponed break is pending
    if (isBreakPhaseType(result.nextPhase)) {
      const pendingBreak = this.state.isPostponed && this.state.postponedPhase
        ? (isBreakPhaseType(this.state.postponedPhase) ? this.state.postponedPhase as BreakPhaseType : null)
        : null;
      
      if (pendingBreak) {
        const skipCheck = shouldSkipFlowBreakStep(pendingBreak, result.nextPhase as BreakPhaseType);
        
        if (skipCheck.skip) {
          logger.info('TimerEngine', 'Skipping flow break step due to pending break', {
            flowBreakStep: result.nextPhase,
            pendingBreak,
            reason: skipCheck.reason,
          });
          
          // Skip to the next non-break step
          let skipIndex = result.nextIndex;
          let attempts = 0;
          const maxAttempts = flowSteps.length;
          
          while (attempts < maxAttempts) {
            const nextResult = computeNextFlowPhase(skipIndex, flowSteps, false);
            skipIndex = nextResult.nextIndex;
            
            if (!isBreakPhaseType(nextResult.nextPhase)) {
              // Found a non-break step
              result = nextResult;
              logger.info('TimerEngine', 'Found next work step after skipping break', {
                newIndex: result.nextIndex,
                newPhase: result.nextPhase,
              });
              break;
            }
            attempts++;
          }
          
          if (attempts >= maxAttempts) {
            // All steps are breaks (shouldn't happen), just proceed
            logger.warn('TimerEngine', 'Could not find non-break step, proceeding with break');
          }
        }
      }
    }

    // BREAK SPACING: Skip the flow's short-break step if a long break happened too recently.
    // This is the reverse of the long-break-deferral above — prevents a long break being
    // immediately followed by a short break a few minutes later.
    if (result.nextPhase === 'short-break') {
      const minGapMs = minutesToMs(this.currentSchedule?.minBreakGapMinutes ?? 0);
      const timeSinceLastLongBreak = this.state.cumulativeWorkTimeMs - this.state.lastLongBreakAtWorkTimeMs;
      const workTimeMs = this.state.cumulativeWorkTimeMs;
      const schedule = this.currentSchedule;
      const longDue = (schedule?.longBreak?.enabled ?? schedule?.longBreakEnabled ?? false)
        && workTimeMs - this.state.lastLongBreakAtWorkTimeMs >= minutesToMs(schedule?.longBreak?.everyMinutes ?? schedule?.longBreakEveryMinutes ?? 150);
      const megaDue = !!schedule?.megaBreak?.enabled
        && workTimeMs - (this.state.lastMegaBreakAtWorkTimeMs ?? 0) >= minutesToMs(schedule.megaBreak.everyMinutes);

      if (isWithinBreakGap(workTimeMs, Math.max(this.state.lastLongBreakAtWorkTimeMs, this.state.lastMegaBreakAtWorkTimeMs ?? 0), minGapMs) || longDue || megaDue) {
        logger.info('TimerEngine', 'Skipping flow short-break step - long break happened too recently', {
          timeSinceLastLongBreak,
          minGapMs,
        });

        let skipIndex = result.nextIndex;
        let attempts = 0;
        const maxAttempts = flowSteps.length;

        while (attempts < maxAttempts) {
          const nextResult = computeNextFlowPhase(skipIndex, flowSteps, false);
          skipIndex = nextResult.nextIndex;

          if (nextResult.nextPhase !== 'short-break') {
            result = nextResult;
            logger.info('TimerEngine', 'Found next step after skipping short-break', {
              newIndex: result.nextIndex,
              newPhase: result.nextPhase,
            });
            break;
          }
          attempts++;
        }
      }
    }
    
    // CRITICAL FIX: When advancing TO a break phase, save the current work phase info
    // so that postpone can properly restore to the correct flow position
    if (isBreakPhaseType(result.nextPhase) && !isBreakPhaseType(prevPhase)) {
      // Save the work phase we're leaving (for postpone restoration)
      this.state.interruptedFlowIndex = currentIndex;
      this.state.interruptedPhase = prevPhase;
      this.state.interruptedPhaseRemainingMs = 0; // Work phase completed, no remaining time
      this.preBreakPhase = prevPhase;
      
      logger.info('TimerEngine', 'Saving interrupted work phase for break', {
        interruptedFlowIndex: currentIndex,
        interruptedPhase: prevPhase,
        nextBreakPhase: result.nextPhase,
      });
    }
    
    this.state.currentFlowStepIndex = result.nextIndex;
    
    logger.info('TimerEngine', 'advanceFlowBasedPhase - advancing', {
      prevPhase,
      fromIndex: currentIndex,
      toIndex: result.nextIndex,
      newPhase: result.nextPhase,
    });
    
    this.maybeStartPhase(result.nextPhase);
  }
  
  /**
   * Advance phase in rule-based mode
   * Uses transition model for computing next phase
   */
  private advanceRuleBasedPhase(prevPhase: PhaseType): void {
    // Track break completion for cumulative time tracking
    if (prevPhase === 'short-break') {
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    } else if (prevPhase === 'long-break') {
      this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    } else if (prevPhase === 'mega-break') {
      this.state.lastMegaBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
    }
    
    // Use transition model to compute next phase
    const nextPhase = computeNextRuleBasedPhase(prevPhase, this.preBreakPhase);
    
    // Clear pre-break phase after breaks
    if (isBreakPhase(prevPhase)) {
      this.preBreakPhase = null;
    }

    this.maybeStartPhase(nextPhase);
  }

  /**
   * Start a phase immediately, or enter waiting state if autoStartNextActivity=false.
   * Break phases always start immediately (user-initiated breaks should not be held).
   * Only work/transition phases are held for manual confirmation.
   */
  private maybeStartPhase(phase: PhaseType): void {
    const autoStart = this.currentSchedule?.autoStartNextActivity ?? true;
    // Always auto-start break phases — only hold work/transition phases
    if (!autoStart && !isBreakPhaseType(phase) && phase !== 'idle') {
      const prevPhase = this.state.currentPhase;
      logger.info('TimerEngine', 'Waiting for user to start next activity', { phase, prevPhase });
      this.state.isWaitingForNextActivity = true;
      this.state.waitingNextPhase = phase;
      // CRITICAL: Update currentPhase to the WAITING phase so that:
      // 1. ensureOverlayIfRequired sees the correct phase (work phase → no overlay)
      // 2. emitTick reports the correct phase to the UI
      // 3. Stale completed-phase at 0:00 doesn't cause overlay to reopen
      this.state.currentPhase = phase;
      this.state.phaseRemainingMs = 0;
      this.state.phaseEndsAt = 0;
      this.state.phaseTotalMs = this.getPhaseDurationMs(phase);
      this.emit('phaseChange', { prevPhase, newPhase: phase, waiting: true });
      this.saveStateImmediately();
      return;
    }
    this.startPhase(phase);
  }

  /**
   * Called by user when autoStartNextActivity=false and they want to start the queued phase.
   * Returns true if a queued phase was started, false if nothing was waiting.
   */
  startNextActivity(): boolean {
    if (this.blockIfFocusLocked('startNextActivity')) return false;
    if (!this.state.isWaitingForNextActivity || !this.state.waitingNextPhase) {
      logger.debug('TimerEngine', 'startNextActivity: nothing waiting');
      return false;
    }
    const phase = this.state.waitingNextPhase;
    this.state.isWaitingForNextActivity = false;
    this.state.waitingNextPhase = null;
    logger.info('TimerEngine', 'startNextActivity: starting queued phase', { phase });
    this.startPhase(phase);
    this.emitTick();
    this.saveState();
    return true;
  }

  /**
   * Start a specific phase
   * 
   * BREAK CONFLICT POLICY:
   * When entering a break phase, check if pending break should be cleared
   * to prevent conflicting break states (active + pending of same type)
   */
  private startPhase(phase: PhaseType, durationOverrideMs?: number): void {
    const prevPhase = this.state.currentPhase;
    const now = Date.now();
    const duration = durationOverrideMs ?? this.getPhaseDurationMs(phase);
    
    // BREAK CONFLICT RESOLUTION: Clear pending break when entering a break phase
    // This prevents the "active break + same-type pending break" conflict
    if (isBreakPhaseType(phase) && this.state.isPostponed && this.state.postponedPhase) {
      const pendingBreak = isBreakPhaseType(this.state.postponedPhase) 
        ? this.state.postponedPhase as BreakPhaseType 
        : null;
      
      if (pendingBreak) {
        const clearCheck = shouldClearPendingOnBreakEntry(pendingBreak, phase as BreakPhaseType);
        
        if (clearCheck.clear) {
          logger.info('TimerEngine', 'Clearing pending break on break entry', {
            enteringPhase: phase,
            pendingBreak,
            reason: clearCheck.reason,
          });
          this.state.isPostponed = false;
          this.state.postponedPhase = null;
          this.state.postponedUntil = null;
          this.state.postponedBreakType = null;
        } else {
          logger.info('TimerEngine', 'Keeping pending break on break entry', {
            enteringPhase: phase,
            pendingBreak,
            reason: clearCheck.reason,
          });
        }
      }
    }
    
    this.state.currentPhase = phase;
    this.state.phaseStartedAt = now;
    this.state.phaseEndsAt = now + duration;
    this.state.phaseRemainingMs = duration;
    this.state.phaseTotalMs = duration;
    this.state.phaseOriginalDurationMs = duration;

    logger.info('TimerEngine', `Phase started: ${phase}`, {
      duration,
      endsAt: this.state.phaseEndsAt,
    });

    this.emit('phaseChange', { prevPhase, newPhase: phase });
    this.saveStateImmediately(); // Save immediately on phase change
  }

  private startPostponedBreak(phase: PhaseType): void {
    if (this.isWorkPhase(this.state.currentPhase)) {
      this.state.interruptedPhase = this.state.currentPhase;
      this.state.interruptedPhaseRemainingMs = this.state.phaseRemainingMs;
      this.state.interruptedFlowIndex = this.state.currentFlowStepIndex;
      this.preBreakPhase = this.state.currentPhase;
    }
    if (this.currentSchedule && isFlowBasedSchedule(this.currentSchedule)) {
      const flowSteps = this.getRuntimeFlowSteps();
      if (flowSteps) {
        const breakIndex = findPhaseIndex(flowSteps, phase);
        if (breakIndex !== -1) {
          this.state.currentFlowStepIndex = breakIndex;
          this.startPhase(phase, getFlowStepDurationMs(flowSteps[breakIndex]));
          return;
        }
      }
    }
    this.startPhase(phase);
  }

  /**
   * Get duration for a phase in milliseconds
   * Uses new nested config with fallback to legacy fields
   */
  private getPhaseDurationMs(phase: PhaseType): number {
    if (!this.currentSchedule) return 0;
    const schedule = this.currentSchedule;

    // Flow-based mode: get duration from current flow step (except for long-break)
    if (isFlowBasedSchedule(schedule) && phase !== 'long-break' && phase !== 'mega-break') {
      const flowSteps = schedule.flowSteps!;
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      const currentStep = flowSteps[currentIndex];
      if (currentStep && currentStep.type === phase) {
        return getFlowStepDurationMs(currentStep);
      }
    }

    // Rule-based mode or long-break (always rule-based)
    switch (phase) {
      case 'sit':
        return minutesToMs(schedule.sitMinutes);
      case 'stand':
        return minutesToMs(schedule.standMinutes);
      case 'sit-to-stand-transition':
        return secondsToMs(
          schedule.transitions?.sitToStand?.durationSeconds ?? 
          schedule.sitToStandTransitionSeconds ?? 
          60
        );
      case 'stand-to-sit-transition':
        return secondsToMs(
          schedule.transitions?.standToSit?.durationSeconds ?? 
          schedule.standToSitTransitionSeconds ?? 
          60
        );
      case 'short-break':
        return minutesToMs(
          schedule.shortBreak?.durationMinutes ?? 
          schedule.shortBreakDurationMinutes ?? 
          5
        );
      case 'long-break':
        return minutesToMs(
          schedule.longBreak?.durationMinutes ?? 
          schedule.longBreakDurationMinutes ?? 
          15
        );
      case 'mega-break':
        return minutesToMs(schedule.megaBreak?.durationMinutes ?? 30);
      default:
        return 0;
    }
  }

  /**
   * Get duration for a specific phase (not necessarily current phase)
   * Used for tooltip display of next/then phase durations
   */
  private getPhaseDurationMsForPhase(phase: PhaseType): number {
    if (!this.currentSchedule || phase === 'idle') return 0;
    const schedule = this.currentSchedule;

    // For flow-based, we need to look ahead in flow steps
    if (isFlowBasedSchedule(schedule) && phase !== 'long-break' && phase !== 'mega-break') {
      const flowSteps = schedule.flowSteps!;
      // Find the next occurrence of this phase type in flow
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      for (let i = currentIndex; i < flowSteps.length + currentIndex; i++) {
        const step = flowSteps[i % flowSteps.length];
        if (step.type === phase) {
          return getFlowStepDurationMs(step);
        }
      }
    }

    // Rule-based mode durations
    switch (phase) {
      case 'sit':
        return minutesToMs(schedule.sitMinutes);
      case 'stand':
        return minutesToMs(schedule.standMinutes);
      case 'sit-to-stand-transition':
        return secondsToMs(
          schedule.transitions?.sitToStand?.durationSeconds ?? 
          schedule.sitToStandTransitionSeconds ?? 60
        );
      case 'stand-to-sit-transition':
        return secondsToMs(
          schedule.transitions?.standToSit?.durationSeconds ?? 
          schedule.standToSitTransitionSeconds ?? 60
        );
      case 'short-break':
        return minutesToMs(
          schedule.shortBreak?.durationMinutes ?? 
          schedule.shortBreakDurationMinutes ?? 5
        );
      case 'long-break':
        return minutesToMs(
          schedule.longBreak?.durationMinutes ?? 
          schedule.longBreakDurationMinutes ?? 15
        );
      case 'mega-break':
        return minutesToMs(schedule.megaBreak?.durationMinutes ?? 30);
      default:
        return 0;
    }
  }

  /**
   * Get the phase that comes after nextPhase (for tooltip "then" display)
   * 
   * INVARIANT 7: then is ALWAYS derived from session state, never stored
   */
  private getThenPhase(nextPhase: PhaseType): PhaseType {
    if (!this.currentSchedule || nextPhase === 'idle') return 'idle';
    const schedule = this.currentSchedule;

    // Flow-based mode: use transition model
    if (isFlowBasedSchedule(schedule)) {
      const flowSteps = schedule.flowSteps!;
      const deferred = this.state.deferredTransition;
      if (deferred && this.state.currentPhase === deferred.sourcePhase
        && deferred.transitionFlowIndex !== undefined) {
        return computeNextFlowPhase(deferred.transitionFlowIndex, flowSteps, false).nextPhase;
      }
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      const result = computeThenFlowPhase(currentIndex, flowSteps);
      return result.nextPhase;
    }

    // Rule-based mode: use transition model
    return computeThenRuleBasedPhase(nextPhase);
  }

  /**
   * Check if phase counts as active work time (sit/stand only)
   */
  private isWorkPhase(phase: PhaseType): boolean {
    return phase === 'sit' || phase === 'stand';
  }

  /**
   * Check if phase should count toward cumulative work time for long break triggers
   * Sit/Stand always count. Transitions and short breaks are configurable.
   * Long breaks never count (they reset the counter)
   */
  private countsToCumulativeWorkTime(phase: PhaseType): boolean {
    if (phase === 'long-break' || phase === 'mega-break' || phase === 'idle') return false;
    if (phase === 'sit' || phase === 'stand') return true;
    
    const schedule = this.currentSchedule;
    if (!schedule) return false;
    
    // Check if transitions count
    if (phase === 'sit-to-stand-transition' || phase === 'stand-to-sit-transition') {
      return schedule.transitionsCountAsCumulativeWork ?? true;
    }
    
    // Check if short breaks count
    if (phase === 'short-break') {
      return schedule.shortBreaksCountAsCumulativeWork ?? true;
    }
    
    // Custom phases: check the FlowStep's countsAsWork flag
    if (phase === 'custom' && isFlowBasedSchedule(schedule) && schedule.flowSteps) {
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      const step = schedule.flowSteps[currentIndex];
      if (step && step.type === 'custom') {
        return step.countsAsWork ?? false;
      }
    }
    
    return false;
  }

  /**
   * Set idle state when no schedule is active
   */
  private setIdleState(): void {
    this.state.deferredTransition = null;
    this.state.activeScheduleId = null;
    this.state.currentPhase = 'idle';
    this.state.phaseStartedAt = 0;
    this.state.phaseEndsAt = 0;
    this.state.phaseRemainingMs = 0;
    this.state.phaseTotalMs = 0;
  }

  /**
   * Get the next phase after current (for display purposes)
   * 
   * INVARIANT 7: next is ALWAYS derived from session state, never stored
   * PHASE 1.5: Uses runtime flow snapshot, not live config
   */
  getNextPhase(): PhaseType {
    if (!this.currentSchedule) return 'idle';

    const deferred = this.state.deferredTransition;
    if (deferred && this.state.currentPhase === deferred.sourcePhase) {
      return deferred.transitionPhase;
    }

    // Flow-based mode: use transition model with runtime snapshot
    if (isFlowBasedSchedule(this.currentSchedule)) {
      // PHASE 1.5: Use runtime flow snapshot instead of live config
      const flowSteps = this.getRuntimeFlowSteps();
      if (!flowSteps || flowSteps.length === 0) {
        return computeNextRuleBasedPhase(this.state.currentPhase, this.preBreakPhase);
      }
      
      // If currently in long break (rule-based interrupt), next is first work phase
      if (this.state.currentPhase === 'long-break' || this.state.currentPhase === 'mega-break') {
        const firstWorkIdx = findFirstWorkPhaseIndex(flowSteps);
        return flowSteps[firstWorkIdx]?.type ?? flowSteps[0].type;
      }
      
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      const result = computeNextFlowPhase(currentIndex, flowSteps, false);
      return result.nextPhase;
    }

    // Rule-based mode: use transition model
    return computeNextRuleBasedPhase(this.state.currentPhase, this.preBreakPhase);
  }
  
  /**
   * Pause the timer
   */
  pause(allowDuringFocus = false): void {
    if (!allowDuringFocus && getRestBlockService().isDisciplineActive()) {
      logger.warn('TimerEngine', 'pause blocked — discipline is active');
      return;
    }
    if (this.state.isPaused) return;
    this.state.isPaused = true;
    this.state.pausedAt = Date.now();
    this.state.pauseResumeAt = null;
    this.pauseReminderLastShownAt = Date.now(); // First reminder in 5 min
    this.saveState();
    this.saveStateImmediately();
  }

  /**
   * Pause for a specific duration in minutes
   */
  pauseForDuration(minutes: number): void {
    if (this.blockIfFocusLocked('pauseForDuration')) return;
    if (!Number.isFinite(minutes) || minutes <= 0) return;
    if (this.state.isPaused) return;
    this.state.isPaused = true;
    this.state.pausedAt = Date.now();
    this.state.pauseResumeAt = Date.now() + minutesToMs(minutes);
    this.pauseReminderLastShownAt = Date.now(); // First reminder in 5 min
    this.saveState();
  }

  /**
   * Dismiss the water reminder overlay
   * Called when user confirms they drank water
   */
  dismissWaterReminder(): void {
    const wasActive = this.waterReminderActive;
    this.waterReminderActive = false;
    logger.info('TimerEngine', 'Water reminder dismissed');
    if (wasActive) this.emitTick();
  }

  /**
   * Check if water reminder is currently active
   */
  isWaterReminderActive(): boolean {
    return this.waterReminderActive;
  }

  /**
   * Extend the current phase by a specified number of minutes.
   * Transition deferrals use deferTransition() so the source activity remains accurate.
   * Returns true if phase was extended, false if not in an extendable phase.
   */
  extendPhase(minutes: number): boolean {
    if (this.blockIfFocusLocked('extendPhase')) return false;
    if (!Number.isFinite(minutes) || minutes <= 0) return false;
    const extendablePhases = [
      'short-break',
      'long-break',
      'mega-break',
      'sit',
      'stand',
      'custom',
    ];
    if (!extendablePhases.includes(this.state.currentPhase)) {
      logger.debug('TimerEngine', 'extendPhase: not in an extendable phase', { 
        currentPhase: this.state.currentPhase 
      });
      return false;
    }

    const extensionMs = minutes * 60 * 1000;
    this.state.phaseRemainingMs += extensionMs;
    this.state.phaseTotalMs += extensionMs;
    this.state.phaseEndsAt = this.state.isPaused
      ? this.state.phaseEndsAt + extensionMs
      : Date.now() + this.state.phaseRemainingMs;

    logger.info('TimerEngine', 'Phase extended', {
      phase: this.state.currentPhase,
      extensionMinutes: minutes,
      newRemainingMs: this.state.phaseRemainingMs,
      newTotalMs: this.state.phaseTotalMs,
    });

    this.saveState();
    this.emitTick();
    return true;
  }

  /**
   * Alias for extendPhase - kept for backward compatibility
   */
  extendBreak(minutes: number): boolean {
    return this.extendPhase(minutes);
  }

  /** Return to the activity before a transition briefly, then replay that transition. */
  deferTransition(minutes: number): boolean {
    if (this.blockIfFocusLocked('deferTransition')) return false;
    if (!Number.isFinite(minutes) || minutes <= 0 || this.state.isPaused
      || this.state.deferredTransition || !this.currentSchedule) {
      return false;
    }
    if (!this.transitionExtensionEnabled()
      || !normalizeTransitionExtensionOptions(this.currentSchedule.transitionExtensionOptionsMinutes).includes(minutes)) return false;
    const extensionLimit = boundedDailyActionLimit(this.currentSchedule.maxTransitionExtensionsPerDay, 3, MAX_TRANSITION_EXTENSIONS_PER_DAY);
    if (!hasDailyActionCapacity(this.state.transitionExtensionsToday ?? 0, extensionLimit)) return false;

    const transitionPhase = this.state.currentPhase;
    if (transitionPhase !== 'sit-to-stand-transition' && transitionPhase !== 'stand-to-sit-transition') {
      return false;
    }

    const sourcePhase = transitionPhase === 'sit-to-stand-transition' ? 'sit' : 'stand';
    const deferred: DeferredTransitionState = { sourcePhase, transitionPhase };

    if (isFlowBasedSchedule(this.currentSchedule)) {
      const flowSteps = this.getRuntimeFlowSteps();
      const transitionIndex = this.state.currentFlowStepIndex;
      if (!flowSteps?.length || transitionIndex === undefined
        || flowSteps[transitionIndex]?.type !== transitionPhase) {
        logger.warn('TimerEngine', 'Cannot defer transition: flow position is invalid', {
          transitionPhase,
          transitionIndex,
        });
        return false;
      }

      const sourceIndex = Array.from({ length: flowSteps.length }, (_, offset) =>
        (transitionIndex - offset - 1 + flowSteps.length) % flowSteps.length,
      ).find((index) => flowSteps[index]?.type === sourcePhase);
      if (sourceIndex === undefined) {
        logger.warn('TimerEngine', 'Cannot defer transition: preceding work phase is missing', {
          transitionPhase,
          sourcePhase,
        });
        return false;
      }

      deferred.sourceFlowIndex = sourceIndex;
      deferred.transitionFlowIndex = transitionIndex;
      this.state.currentFlowStepIndex = sourceIndex;
    }

    this.state.deferredTransition = deferred;
    this.state.transitionExtensionsToday = (this.state.transitionExtensionsToday ?? 0) + 1;
    this.state.transitionExtensionsResetDate = getTodayDateString();
    this.preBreakPhase = null;
    const extensionMs = minutes * 60 * 1000;
    logger.info('TimerEngine', 'Transition deferred by continuing prior activity', {
      sourcePhase,
      transitionPhase,
      minutes,
    });
    this.startPhase(sourcePhase, extensionMs);
    return true;
  }

  private transitionExtensionEnabled(): boolean {
    return !!this.currentSchedule && (this.currentSchedule.allowPostpone ?? true)
      && !this.currentSchedule.strictTransitions;
  }

  /**
   * Reset the current phase duration back to original configured duration.
   * Calculates: newRemaining = originalDuration - elapsed
   * Undoes any +extend or -prepone modifications.
   * 
   * Returns true if reset was applied, false if not in a resettable phase or no modification exists.
   */
  resetPhaseDuration(): boolean {
    if (this.blockIfFocusLocked('resetPhaseDuration')) return false;
    const resettablePhases = ['short-break', 'long-break', 'mega-break', 'sit', 'stand', 'custom'];
    if (!resettablePhases.includes(this.state.currentPhase)) {
      logger.debug('TimerEngine', 'resetPhaseDuration: not in a resettable phase');
      return false;
    }

    if (this.state.isPaused) {
      logger.debug('TimerEngine', 'resetPhaseDuration: timer is paused');
      return false;
    }

    const originalDuration = this.state.phaseOriginalDurationMs;
    if (!originalDuration || originalDuration <= 0) {
      logger.debug('TimerEngine', 'resetPhaseDuration: no original duration stored');
      return false;
    }

    // Check if there's actually a modification to undo
    if (this.state.phaseTotalMs === originalDuration) {
      logger.debug('TimerEngine', 'resetPhaseDuration: no modification to undo (total === original)');
      return false;
    }

    const now = Date.now();
    const elapsedMs = now - this.state.phaseStartedAt;
    const newRemainingMs = Math.max(30000, originalDuration - elapsedMs); // At least 30s

    this.state.phaseRemainingMs = newRemainingMs;
    this.state.phaseTotalMs = originalDuration;
    this.state.phaseEndsAt = now + newRemainingMs;

    logger.info('TimerEngine', 'Phase duration reset to original', {
      phase: this.state.currentPhase,
      originalDuration,
      elapsedMs,
      newRemainingMs,
    });

    this.saveState();
    this.emitTick();
    return true;
  }

  /**
   * Prepone (reduce) current phase by the given number of minutes.
   * Mirror of extendPhase — subtracts time from the current phase.
   * 
   * VALIDATION: Only valid when remaining time after reduction is >= 30 seconds.
   * Does NOT work for transitions (too short) or idle.
   * Works for: sit, stand, short-break, long-break, custom.
   * 
   * Returns true if phase was preponed, false if not valid.
   */
  preponePhase(minutes: number): boolean {
    if (this.blockIfFocusLocked('preponePhase')) return false;
    logger.info('TimerEngine', 'preponePhase called', {
      minutes,
      currentPhase: this.state.currentPhase,
      phaseRemainingMs: this.state.phaseRemainingMs,
      isPaused: this.state.isPaused,
    });

    if (this.state.isPaused) {
      logger.debug('TimerEngine', 'preponePhase: timer is paused');
      return false;
    }

    const preponablePhases = ['short-break', 'long-break', 'mega-break', 'sit', 'stand', 'custom'];
    if (!preponablePhases.includes(this.state.currentPhase)) {
      logger.debug('TimerEngine', 'preponePhase: not in a preponable phase', { 
        currentPhase: this.state.currentPhase 
      });
      return false;
    }

    const reductionMs = minutes * 60 * 1000;
    const MIN_REMAINING_MS = 30 * 1000; // Must have at least 30s remaining after prepone

    if (this.state.phaseRemainingMs - reductionMs < MIN_REMAINING_MS) {
      logger.info('TimerEngine', 'preponePhase: would reduce below minimum', {
        currentRemainingMs: this.state.phaseRemainingMs,
        reductionMs,
        minRequired: MIN_REMAINING_MS,
        afterReduction: this.state.phaseRemainingMs - reductionMs,
      });
      return false;
    }

    this.state.phaseRemainingMs -= reductionMs;
    this.state.phaseTotalMs -= reductionMs;
    this.state.phaseEndsAt = Date.now() + this.state.phaseRemainingMs;

    logger.info('TimerEngine', 'Phase preponed (reduced)', {
      phase: this.state.currentPhase,
      reductionMinutes: minutes,
      newRemainingMs: this.state.phaseRemainingMs,
    });

    this.saveState();
    this.emitTick();
    return true;
  }

  /**
   * Start an ad-hoc break immediately with a custom duration.
   * Saves the current work phase state and starts a short-break.
   * When the break completes, the timer will resume the interrupted work phase.
   * 
   * This is triggered by the user pressing 'B' on the dashboard or Super+Shift+B globally.
   * 
   * @param durationMinutes - Duration of the ad-hoc break in minutes
   * @returns true if break was started, false if not in a valid state to take a break
   */
  startAdHocBreak(durationMinutes: number): boolean {
    if (this.blockIfFocusLocked('startAdHocBreak')) return false;
    // Allow ad-hoc breaks during work phases (sit/stand) and transitions
    const isTransition = this.state.currentPhase === 'sit-to-stand-transition' || this.state.currentPhase === 'stand-to-sit-transition';
    if (!this.isWorkPhase(this.state.currentPhase) && !isTransition) {
      logger.debug('TimerEngine', 'startAdHocBreak: not in work or transition phase', {
        currentPhase: this.state.currentPhase,
      });
      return false;
    }

    // Don't allow if already paused
    if (this.state.isPaused) {
      logger.debug('TimerEngine', 'startAdHocBreak: timer is paused');
      return false;
    }

    logger.info('TimerEngine', 'Starting ad-hoc break', {
      durationMinutes,
      currentPhase: this.state.currentPhase,
      remainingMs: this.state.phaseRemainingMs,
    });

    // Save current work state so we can resume after break
    this.preBreakPhase = this.state.currentPhase;
    this.state.interruptedPhase = this.state.currentPhase;
    this.state.interruptedPhaseRemainingMs = this.state.phaseRemainingMs;

    // Track interrupted flow index for flow-based schedules
    if (isFlowBasedSchedule(this.currentSchedule)) {
      this.state.interruptedFlowIndex = this.state.currentFlowStepIndex;
    }

    // Increment short break count
    this.state.shortBreakCountToday = (this.state.shortBreakCountToday ?? 0) + 1;
    this.stateChanged = true;

    // Start as short-break with custom duration
    const prevPhase = this.state.currentPhase;
    const now = Date.now();
    const durationMs = durationMinutes * 60 * 1000;
    this.state.currentPhase = 'short-break';
    this.state.phaseStartedAt = now;
    this.state.phaseEndsAt = now + durationMs;
    this.state.phaseRemainingMs = durationMs;
    this.state.phaseTotalMs = durationMs;
    this.state.phaseOriginalDurationMs = durationMs;

    // Emit phase change so overlay shows
    this.emit('phaseChange', { prevPhase, newPhase: 'short-break' });

    logSessionEvent({
      event: 'adHocBreakStart',
      phase: 'short-break',
      fromPhase: prevPhase,
      durationMinutes,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
    });

    this.saveState();
    this.emitTick();
    return true;
  }

  /**
   * Immediately trigger the pending postponed break without waiting for the
   * postpone timer to expire.
   * 
   * This allows the user to take their pending break early (e.g. when a meeting
   * ends sooner than expected).
   * 
   * Returns true if a pending break was triggered, false if nothing to trigger.
   */
  triggerPendingBreakNow(): boolean {
    if (this.blockIfFocusLocked('triggerPendingBreakNow')) return false;
    if (!this.state.isPostponed || !this.state.postponedPhase) {
      logger.debug('TimerEngine', 'triggerPendingBreakNow: no pending break to trigger');
      return false;
    }

    const pendingBreak = this.state.postponedPhase;

    logger.info('TimerEngine', 'triggerPendingBreakNow: triggering pending break immediately', {
      pendingBreak,
      originalPostponedUntil: this.state.postponedUntil,
    });

    // Clear postpone state BEFORE starting the break (same pattern as normal expiry)
    this.state.isPostponed = false;
    this.state.postponedUntil = null;
    this.state.postponedPhase = null;
    this.state.postponedBreakType = null;

    // Already counted at the original break start, before it was postponed.

    // Start the break immediately - this emits phaseChange which shows the overlay
    this.startPostponedBreak(pendingBreak);
    this.emitTick();
    this.saveState();

    logSessionEvent({
      event: 'breakStart',
      phase: pendingBreak,
      fromPhase: this.state.currentPhase,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      scheduleId: this.currentSchedule?.id,
    });

    return true;
  }

  /**
   * Resume from pause
   */
  resume(allowDuringFocus = false): void {
    // Resuming an activity never changes the focus deadline or screen lock.
    // Discipline still owns the pause until its away session finishes.
    if (!allowDuringFocus && getRestBlockService().isDisciplineActive()) {
      logger.warn('TimerEngine', 'resume blocked — discipline is active');
      return;
    }
    configStore.setEmergencyRecoveryPaused(false);
    if (!this.state.isPaused) return;
    const now = Date.now();
    const pausedDurationMs = this.state.pausedAt ? now - this.state.pausedAt : 0;

    this.state.isPaused = false;
    this.state.pausedAt = null;
    this.state.pauseResumeAt = null;

    // Deferred activity time should resume from now, not expire while paused.
    if (this.state.deferredTransition) {
      this.state.phaseEndsAt = now + this.state.phaseRemainingMs;
    }

    // Reset the wall-clock anchor after any long pause (including overnight
    // discipline). Otherwise a wake/restart can interpret the old end as overdue.
    this.state.phaseEndsAt = now + this.state.phaseRemainingMs;
    this.lastTickTime = now;

    // Extend postponedUntil by the paused duration so paused time doesn't
    // count against the pending break countdown
    if (this.state.isPostponed && this.state.postponedUntil && pausedDurationMs > 0) {
      this.state.postponedUntil += pausedDurationMs;
      logger.debug('TimerEngine', 'Resume: extended postponedUntil by paused duration', {
        pausedDurationMs,
        newPostponedUntil: this.state.postponedUntil,
      });
    }

    this.saveState();
    this.saveStateImmediately();
  }

  /**
   * Postpone current phase (break)
   * 
   * CRITICAL BEHAVIOR:
   * When a break is postponed, work CONTINUES - the break does NOT become active.
   * The break is stored as "pending" and will re-trigger after the postpone duration.
   * 
   * State changes:
   * - currentPhase -> restored to pre-break work phase
   * - postponedPhase -> the break that was postponed (pending)
   * - isPostponed -> true (indicates a pending break exists)
   * - postponedUntil -> when the pending break should trigger
   */
  postpone(minutes: number): boolean {
    if (this.blockIfFocusLocked('postpone')) return false;
    if (!this.currentSchedule) return false;
    
    // ARCHITECTURE HARDENING: Pre-transition validation
    const precondCheck = this.canPerformTransition('postpone');
    if (!precondCheck.allowed) {
      logger.debug('TimerEngine', 'Postpone blocked by precondition', { reason: precondCheck.reason });
      return false;
    }
    
    const breakType = phaseToBreakType(this.state.currentPhase);
    if (!breakType) return false; // Can only postpone breaks/transitions
    
    const postponeOptions = this.getPostponeOptionsForCurrentPhase();
    if (!Number.isFinite(minutes) || !postponeOptions.includes(minutes)) return false;
    if (!this.isPostponeAllowedForBreakType(breakType)) return false;
    const maxPostpones = getMaxPostponesForBreakType(this.currentSchedule, breakType);
    const currentCount = this.state.postponeCountsToday[breakType];
    if (currentCount >= maxPostpones) return false;

    // Store the pending break
    const postponedBreakPhase = this.state.currentPhase;
    this.state.postponedPhase = postponedBreakPhase;
    this.state.postponedBreakType = breakType;
    this.state.isPostponed = true;
    this.state.postponedUntil = Date.now() + minutesToMs(minutes);
    this.state.postponeCountsToday[breakType]++;
    
    // Reset water reminder timer to prevent back-to-back popups
    // (user just interacted with an overlay, don't show another immediately)
    this.waterReminderLastShownAt = Date.now();
    
    // CRITICAL FIX: Restore work phase - do NOT keep break as current phase
    // Use preBreakPhase (set when break was triggered) or interruptedPhase
    let workPhaseToRestore = this.preBreakPhase || this.state.interruptedPhase || 'sit';
    
    // If the "work phase" is actually a transition, find the next work phase after it
    // This happens when break follows a transition in the flow
    if (workPhaseToRestore === 'sit-to-stand-transition') {
      workPhaseToRestore = 'stand';
    } else if (workPhaseToRestore === 'stand-to-sit-transition') {
      workPhaseToRestore = 'sit';
    }
    
    let workPhaseRemainingMs = this.state.interruptedPhaseRemainingMs || this.getPhaseDurationMs(workPhaseToRestore);
    
    // CRITICAL FIX: Find the correct flow index for the work phase we're restoring to
    // Don't rely on interruptedFlowIndex which might point to a transition
    let flowIndexToRestore: number | undefined;
    if (isFlowBasedSchedule(this.currentSchedule) && this.currentSchedule.flowSteps) {
      // Flow-step break (interruptedPhaseRemainingMs === 0): the previous work phase
      // completed naturally before the break. Advance the flow FORWARD past the break
      // instead of going backward to the already-completed work phase.
      if (this.state.interruptedPhaseRemainingMs === 0) {
        const flowSteps = this.currentSchedule.flowSteps;
        const breakStepIndex = this.state.currentFlowStepIndex ?? 0;
        let result = computeNextFlowPhase(breakStepIndex, flowSteps, false);
        
        // Skip consecutive break steps
        let attempts = 0;
        while (isBreakPhaseType(result.nextPhase) && attempts < flowSteps.length) {
          result = computeNextFlowPhase(result.nextIndex, flowSteps, false);
          attempts++;
        }
        
        workPhaseToRestore = result.nextPhase;
        flowIndexToRestore = result.nextIndex;
        workPhaseRemainingMs = getFlowStepDurationMs(flowSteps[result.nextIndex]);
        
        logger.info('TimerEngine', 'Postpone: advancing flow past break step', {
          breakStepIndex,
          nextPhase: workPhaseToRestore,
          nextIndex: flowIndexToRestore,
          duration: workPhaseRemainingMs,
        });
      } else {
        // Triggered break (interrupted a work phase mid-execution) — restore it
        flowIndexToRestore = findPhaseIndex(this.currentSchedule.flowSteps, workPhaseToRestore);
        if (flowIndexToRestore === -1) {
          flowIndexToRestore = this.state.interruptedFlowIndex; // Fallback
        }
      }
    }
    
    // Save what work phase we're restoring (for after postponed break completes)
    this.state.prePostponeWorkPhase = workPhaseToRestore;
    this.state.prePostponeWorkPhaseRemainingMs = workPhaseRemainingMs;
    this.state.prePostponeFlowIndex = flowIndexToRestore;
    
    // CRITICAL FIX: Always restore flow index BEFORE phase setup
    // so getPhaseDurationMs uses the correct flow step for phaseTotalMs
    if (isFlowBasedSchedule(this.currentSchedule) && flowIndexToRestore !== undefined && flowIndexToRestore !== -1) {
      this.state.currentFlowStepIndex = flowIndexToRestore;
    }
    
    // Restore work phase as current phase
    this.state.currentPhase = workPhaseToRestore;
    this.state.phaseRemainingMs = workPhaseRemainingMs;
    
    // CRITICAL FIX: Calculate phaseTotalMs correctly for the work phase being restored
    // For flow-based schedules, we need to get the duration from the flow step itself,
    // not from getPhaseDurationMs() which uses the current flow index
    if (isFlowBasedSchedule(this.currentSchedule) && flowIndexToRestore !== undefined && flowIndexToRestore !== -1) {
      const flowSteps = this.currentSchedule.flowSteps!;
      const restoredStep = flowSteps[flowIndexToRestore];
      this.state.phaseTotalMs = restoredStep ? getFlowStepDurationMs(restoredStep) : this.getPhaseDurationMs(workPhaseToRestore);
    } else {
      // Rule-based schedule or fallback
      this.state.phaseTotalMs = this.getPhaseDurationMs(workPhaseToRestore);
    }
    this.state.phaseOriginalDurationMs = this.state.phaseTotalMs;
    
    this.state.phaseStartedAt = Date.now();
    this.state.phaseEndsAt = Date.now() + workPhaseRemainingMs;
    
    // Phase 1.5: Structured postpone logging
    logSessionEvent({
      event: 'postponeBreak',
      phase: workPhaseToRestore,
      pendingBreak: postponedBreakPhase,
      postponeUntil: this.state.postponedUntil,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      scheduleId: this.currentSchedule?.id,
      restoredFlowIndex: flowIndexToRestore,
    });
    
    // Phase 5: Trace logging
    trace.postpone(postponedBreakPhase, minutes);
    
    // ARCHITECTURE HARDENING: Post-transition invariant validation
    this.validateStateInvariants('After postpone');
    
    // Validate postpone state safety
    const nextPhase = this.getNextPhase();
    const validation = validateRuntimeState(this.state, this.currentSchedule, nextPhase);
    if (!validation.valid) {
      logSessionEvent({
        event: 'validationError',
        reason: 'Invalid state after postpone',
        phase: this.state.currentPhase,
        pendingBreak: this.state.postponedPhase,
      });
    }
    
    this.saveState();

    // Emit event so main process can close overlay
    this.emit('postponed', { minutes, phase: postponedBreakPhase, breakType });

    return true;
  }
  
  /**
   * Check if postpone is allowed for a break type
   * NOTE: Postpone is only allowed for breaks, NOT for transitions
   */
  private isPostponeAllowedForBreakType(breakType: BreakType): boolean {
    if (!this.currentSchedule) return false;
    const schedule = this.currentSchedule;
    
    switch (breakType) {
      case 'sitToStandTransition':
      case 'standToSitTransition':
        // Transitions cannot be postponed - only breaks can
        return false;
      case 'shortBreak':
        return schedule.shortBreak?.allowPostpone ?? true;
      case 'longBreak':
        return schedule.longBreak?.allowPostpone ?? true;
      case 'megaBreak':
        return schedule.megaBreak?.allowPostpone ?? false;
      default:
        return false;
    }
  }

  /**
   * Get max allowed skips for a specific break phase
   */
  private getMaxSkipsForBreakPhase(phase: PhaseType): number {
    if (!this.currentSchedule) return 0;

    if (phase === 'short-break') {
      return boundedDailyActionLimit(this.currentSchedule.shortBreak.maxSkipsPerDay
        ?? this.currentSchedule.maxSkipsPerDay, 2);
    }

    if (phase === 'long-break') {
      return boundedDailyActionLimit(this.currentSchedule.longBreak.maxSkipsPerDay
        ?? this.currentSchedule.maxSkipsPerDay, 1);
    }
    if (phase === 'mega-break') {
      return boundedDailyActionLimit(this.currentSchedule.megaBreak?.maxSkipsPerDay, 1);
    }

    return 0;
  }

  /**
   * Get current skip count for active break phase
   */
  private getCurrentBreakSkipCount(phase: PhaseType = this.state.currentPhase): number {
    if (!this.state.breakSkipCountsToday) return 0;

    if (phase === 'short-break') {
      return this.state.breakSkipCountsToday.shortBreak;
    }

    if (phase === 'long-break') {
      return this.state.breakSkipCountsToday.longBreak;
    }
    if (phase === 'mega-break') {
      return this.state.breakSkipCountsToday.megaBreak ?? 0;
    }

    return 0;
  }

  /**
   * Check whether current active break can be skipped based on configured limit
   */
  private canSkipBreak(phase: PhaseType): boolean {
    if (phase !== 'short-break' && phase !== 'long-break' && phase !== 'mega-break') {
      return true;
    }
    const config = phase === 'short-break' ? this.currentSchedule?.shortBreak
      : phase === 'long-break' ? this.currentSchedule?.longBreak : this.currentSchedule?.megaBreak;
    if (config?.allowSkip === false) return false;
    const maxSkips = this.getMaxSkipsForBreakPhase(phase);
    const currentCount = this.getCurrentBreakSkipCount(phase);
    return currentCount < maxSkips;
  }

  /**
   * Skip the current phase (if allowed)
   * 
   * SKIP SEMANTICS:
   * - Rule-based: advances to next phase in sit→trans→stand→trans cycle
   * - Flow-based: advances currentFlowStepIndex and updates currentPhase to match
   * - Breaks: advances out of break, resumes work or continues flow
   * 
   * SKIP SAFETY (Phase 1.5):
   * 1. Advance flow index by exactly one step
   * 2. Normalize index using normalizeFlowIndex
   * 3. Update currentPhase
   * 4. Recompute next and then
   * 5. Emit state update
   * 
   * INVARIANT: After skip, currentPhase MUST match flowSteps[currentFlowStepIndex] (in flow mode)
  */
  skipPhase(): boolean {
    if (this.blockIfFocusLocked('skipPhase')) return false;
    if (!this.currentSchedule) return false;
    // If waiting for user to start next activity, skip the queued phase
    // and advance to the one after it (treat it as if the queued phase completed)
    if (!this.state.isPostponed && this.state.isWaitingForNextActivity && this.state.waitingNextPhase) {
      if (!['short-break', 'long-break', 'mega-break'].includes(this.state.waitingNextPhase) && this.currentSchedule.noSkipEnabled) return false;
      if (!this.canSkipBreak(this.state.waitingNextPhase)) return false;
      if (['sit-to-stand-transition', 'stand-to-sit-transition'].includes(this.state.waitingNextPhase)
        && this.getStrictModeForPhase(this.state.waitingNextPhase)) return false;
      logger.info('TimerEngine', 'skipPhase: skipping queued waiting phase', {
        waitingNextPhase: this.state.waitingNextPhase,
      });
      const skippedPhase = this.state.waitingNextPhase;
      if (skippedPhase === 'short-break' || skippedPhase === 'long-break' || skippedPhase === 'mega-break') {
        if (!this.state.breakSkipCountsToday) this.state.breakSkipCountsToday = { ...INITIAL_BREAK_SKIP_COUNTS };
        const key = skippedPhase === 'short-break' ? 'shortBreak' : skippedPhase === 'long-break' ? 'longBreak' : 'megaBreak';
        this.state.breakSkipCountsToday[key] = (this.state.breakSkipCountsToday[key] ?? 0) + 1;
      }
      this.state.isWaitingForNextActivity = false;
      this.state.waitingNextPhase = null;
      // Temporarily set currentPhase to the skipped phase so advancePhase
      // can correctly compute what comes after it
      this.state.currentPhase = skippedPhase;
      this.advancePhase();
      this.emitTick();
      this.saveState();
      logBreakSkipped(skippedPhase, this.currentSchedule.name);
      return true;
    }

    // If a postponed break is pending, skip that pending break instead of
    // skipping the current phase. This enables "Skip waiting break" from
    // dashboard/overlay while user continues work or transitions.
    if (this.state.isPostponed && this.state.postponedPhase) {
      const pendingBreak = this.state.postponedPhase;
      if (!this.canSkipBreak(pendingBreak)) return false;
      if (!this.state.breakSkipCountsToday) this.state.breakSkipCountsToday = { ...INITIAL_BREAK_SKIP_COUNTS };
      if (pendingBreak === 'short-break') this.state.breakSkipCountsToday.shortBreak++;
      else if (pendingBreak === 'long-break') this.state.breakSkipCountsToday.longBreak++;
      else if (pendingBreak === 'mega-break') this.state.breakSkipCountsToday.megaBreak = (this.state.breakSkipCountsToday.megaBreak ?? 0) + 1;

      this.state.isPostponed = false;
      this.state.postponedPhase = null;
      this.state.postponedUntil = null;
      this.state.postponedBreakType = null;
      this.state.prePostponeWorkPhase = null;
      this.state.prePostponeWorkPhaseRemainingMs = 0;
      this.state.prePostponeFlowIndex = undefined;

      // CRITICAL: Update break threshold markers so checkBreakTriggers doesn't
      // immediately re-trigger the same break type. Treat skip as if the break
      // was taken — reset the "time since last break" counter.
      if (pendingBreak === 'short-break') {
        this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      } else if (pendingBreak === 'long-break') {
        this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      } else if (pendingBreak === 'mega-break') {
        this.state.lastMegaBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
        this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
        this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      }

      logSessionEvent({
        event: 'skipPhase',
        phase: this.state.currentPhase,
        fromPhase: this.state.currentPhase,
        pendingBreak,
        next: this.getNextPhase(),
        scheduleId: this.currentSchedule?.id,
        reason: 'Skipped pending postponed break',
      });

      this.saveState();
      this.emitTick();
      logBreakSkipped(pendingBreak, this.currentSchedule.name);
      return true;
    }

    if (!['short-break', 'long-break', 'mega-break'].includes(this.state.currentPhase) && this.currentSchedule.noSkipEnabled) return false;
    
    // ARCHITECTURE HARDENING: Pre-transition validation
    const precondCheck = this.canPerformTransition('skip');
    if (!precondCheck.allowed) {
      logger.debug('TimerEngine', 'Skip blocked by precondition', { reason: precondCheck.reason });
      return false;
    }
    
    const indexBefore = this.state.currentFlowStepIndex;
    const phaseBefore = this.state.currentPhase;

    // Enforce strict-mode skip policy for transitions at engine level.
    // Active break skip remains allowed (subject to per-break daily limits).
    const isTransitionPhase = phaseBefore === 'sit-to-stand-transition' || phaseBefore === 'stand-to-sit-transition';
    if (isTransitionPhase && this.getStrictModeForCurrentPhase()) {
      logger.info('TimerEngine', 'Skip blocked: strict mode transition', {
        phase: phaseBefore,
        scheduleId: this.currentSchedule?.id,
      });
      return false;
    }

    // Active break skip limit (short/long break only)
    if (phaseBefore === 'short-break' || phaseBefore === 'long-break' || phaseBefore === 'mega-break') {
      if (!this.canSkipBreak(phaseBefore)) {
        logger.info('TimerEngine', 'Skip blocked: reached break skip limit', {
          phase: phaseBefore,
          currentCount: this.getCurrentBreakSkipCount(),
          maxAllowed: this.getMaxSkipsForBreakPhase(phaseBefore),
          scheduleId: this.currentSchedule?.id,
        });
        return false;
      }

      // Count this active break skip
      if (!this.state.breakSkipCountsToday) {
        this.state.breakSkipCountsToday = { ...INITIAL_BREAK_SKIP_COUNTS };
      }
      if (phaseBefore === 'short-break') {
        this.state.breakSkipCountsToday.shortBreak++;
        // Reset marker so checkBreakTriggers doesn't immediately re-trigger the same break
        this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      } else if (phaseBefore === 'long-break') {
        this.state.breakSkipCountsToday.longBreak++;
        // Long break skip resets both markers (same as break completion)
        this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
        this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      } else {
        this.state.breakSkipCountsToday.megaBreak = (this.state.breakSkipCountsToday.megaBreak ?? 0) + 1;
        this.state.lastMegaBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
        this.state.lastLongBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
        this.state.lastShortBreakAtWorkTimeMs = this.state.cumulativeWorkTimeMs;
      }
    }
    
    // For flow-based mode, ensure index is synced before advancing
    if (isFlowBasedSchedule(this.currentSchedule)) {
      // PHASE 1.5: Use runtime flow snapshot instead of live config
      const flowSteps = this.getRuntimeFlowSteps();
      if (flowSteps && flowSteps.length > 0) {
        // Normalize index before skip
        const normalizedIndex = normalizeFlowIndex(indexBefore, flowSteps.length);
        if (normalizedIndex !== indexBefore) {
          this.state.currentFlowStepIndex = normalizedIndex;
        }
      }
    }
    
    // Advance phase
    this.advancePhase();
    
    // Get new state after advance
    const indexAfter = this.state.currentFlowStepIndex;
    const nextPhase = this.getNextPhase();
    
    // Log skip event with structured format
    logSessionEvent({
      event: 'skipPhase',
      phase: this.state.currentPhase,
      fromPhase: phaseBefore,
      indexBefore,
      indexAfter,
      next: nextPhase,
      scheduleId: this.currentSchedule?.id,
    });
    
    // Phase 5: Trace logging
    trace.skip(phaseBefore, this.state.currentPhase);
    
    // Validate and recover if needed (flow mode)
    if (isFlowBasedSchedule(this.currentSchedule)) {
      const validation = validateRuntimeState(this.state, this.currentSchedule, nextPhase);
      if (!validation.valid) {
        const recovery = attemptSafeRecovery(this.state, this.currentSchedule);
        if (recovery.recovered && recovery.newIndex !== undefined) {
          this.state.currentFlowStepIndex = recovery.newIndex;
        }
      }
    }
    
    // Emit tick immediately after skip to update UI
    this.emitTick();
    logBreakSkipped(phaseBefore, this.currentSchedule.name);
    return true;
  }

  /**
   * Complete current phase (user acknowledges they're done)
   */
  completePhase(): void {
    if (this.blockIfFocusLocked('completePhase')) return;
    if (this.getStrictModeForCurrentPhase()) return;
    this.advancePhase();
  }

  /**
   * Restart the current activity's timer back to its full configured duration.
   * Does NOT reset session state (cumulative work time, break counters, flow index, etc.)
   * 
   * RESTART SEMANTICS:
   * - Only restarts the timer for the current phase
   * - Does not apply to transitions (sit-to-stand, stand-to-sit)
   * - Does not apply to idle or waiting-for-next-activity states
   * - Does not apply to strict-mode breaks (would allow extending enforced breaks)
   * - Unpauses the timer if currently paused
   * - Preserves: cumulative work time, break markers, flow index, postpone state
   * 
   * Returns true if the activity was restarted, false if blocked.
   */
  restartCurrentActivity(): boolean {
    if (this.blockIfFocusLocked('restartCurrentActivity')) return false;
    if (!this.currentSchedule) {
      logger.warn('TimerEngine', 'Cannot restart activity - no active schedule');
      return false;
    }

    const phase = this.state.currentPhase;

    // Block: transitions
    if (phase === 'sit-to-stand-transition' || phase === 'stand-to-sit-transition') {
      logger.info('TimerEngine', 'Restart blocked: transitions are not restartable');
      return false;
    }

    // Block: idle
    if (phase === 'idle') {
      logger.info('TimerEngine', 'Restart blocked: idle phase');
      return false;
    }

    // Block: waiting for next activity
    if (this.state.isWaitingForNextActivity) {
      logger.info('TimerEngine', 'Restart blocked: waiting for next activity');
      return false;
    }

    // Block: strict-mode breaks (don't allow extending enforced breaks)
    if ((phase === 'short-break' || phase === 'long-break' || phase === 'mega-break') && this.getStrictModeForCurrentPhase()) {
      logger.info('TimerEngine', 'Restart blocked: strict-mode break', { phase });
      return false;
    }

    const now = Date.now();
    const duration = this.state.phaseTotalMs;

    logger.info('TimerEngine', 'Restarting current activity', {
      phase,
      previousRemainingMs: this.state.phaseRemainingMs,
      restoredDurationMs: duration,
    });

    // Reset phase timer
    this.state.phaseStartedAt = now;
    this.state.phaseEndsAt = now + duration;
    this.state.phaseRemainingMs = duration;

    // Unpause if paused
    if (this.state.isPaused) {
      configStore.setEmergencyRecoveryPaused(false);
      this.state.isPaused = false;
      this.state.pausedAt = null;
      this.state.pauseResumeAt = null;
      this.lastTickTime = now;
    }

    // Log event
    logSessionEvent({
      event: 'restartActivity',
      phase,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      scheduleId: this.currentSchedule?.id,
    });

    this.saveState();
    this.emitTick();

    return true;
  }

  /**
   * Reset the active session completely
   * Restarts from the beginning without changing schedule configuration
   * 
   * RESET SEMANTICS (Invariant 6):
   * - After reset: currentPhase is first work phase (sit or stand)
   * - After reset: all postpone/pause/interrupted state is cleared
   * - After reset: cumulative work time is 0
   * - Reset does NOT mutate saved schedule config
   * 
   * Does NOT reset:
   * - Postpone counts today (use resetTodayCounters for that)
   * - Schedule configuration
   */
  private hasProtectedBreak(): boolean {
    return isBreakPhase(this.state.currentPhase) || !!(this.state.isPostponed && this.state.postponedPhase)
      || !!(this.state.isWaitingForNextActivity && this.state.waitingNextPhase && isBreakPhase(this.state.waitingNextPhase));
  }

  resetSession(): boolean {
    if (this.blockIfFocusLocked('resetSession') || this.hasProtectedBreak()) return false;
    if (!this.currentSchedule) {
      logger.warn('TimerEngine', 'Cannot reset session - no active schedule');
      return false;
    }
    
    // ARCHITECTURE HARDENING: Pre-transition validation
    const precondCheck = this.canPerformTransition('reset');
    if (!precondCheck.allowed) {
      logger.warn('TimerEngine', 'Reset blocked by precondition', { reason: precondCheck.reason });
      return false;
    }
    
    logTransition(TransitionType.RESET_REQUESTED, {
      scheduleName: this.currentSchedule.name,
      currentPhase: this.state.currentPhase,
      scheduleMode: this.currentSchedule.mode,
    });
    
    // Phase 5: Trace logging
    trace.reset(`session reset: ${this.currentSchedule.name}`);
    
    // Reload schedule from config to restore original flow order
    // (shuffle/reverse may have modified the in-memory flowSteps)
    const schedules = configService.getSchedules();
    const originalSchedule = schedules.find(s => s.id === this.currentSchedule!.id);
    if (originalSchedule) {
      this.currentSchedule = originalSchedule;
    }
    
    const now = Date.now();
    
    // Use transition model to compute clean reset state
    const resetState = computeResetState(this.currentSchedule);
    
    // Apply reset state
    this.state.currentPhase = resetState.currentPhase;
    this.state.currentFlowStepIndex = resetState.currentFlowStepIndex;
    this.state.phaseStartedAt = now;
    this.state.phaseEndsAt = now + resetState.phaseDurationMs;
    this.state.phaseRemainingMs = resetState.phaseDurationMs;
    this.state.phaseTotalMs = resetState.phaseDurationMs;
    this.state.phaseOriginalDurationMs = resetState.phaseDurationMs;
    this.state.deferredTransition = null;
    
    // Update flow config hash for flow-based schedules
    if (isFlowBasedSchedule(this.currentSchedule)) {
      this.state.flowConfigHash = computeFlowConfigHash(this.currentSchedule.flowSteps);
      // PHASE 1.5: Re-freeze flow snapshot from fresh config
      this.freezeFlowSnapshot();
    } else {
      this.state.flowConfigHash = undefined;
      this.runtimeFlowSnapshot = null;
    }
    
    // Reset cumulative work time
    this.state.cumulativeWorkTimeMs = 0;
    
    // Reset break tracking - all breaks start fresh
    this.state.lastShortBreakAtWorkTimeMs = 0;
    this.state.lastLongBreakAtWorkTimeMs = 0;
    this.state.lastMegaBreakAtWorkTimeMs = 0;
    
    // Clear interrupted phase and flow index
    this.state.interruptedPhase = null;
    this.state.interruptedPhaseRemainingMs = 0;
    this.state.interruptedFlowIndex = undefined;
    
    // Clear postponed state (Invariant 3)
    this.state.isPostponed = false;
    this.state.postponedUntil = null;
    this.state.postponedPhase = null;
    this.state.postponedBreakType = null;
    this.state.prePostponeWorkPhase = null;
    this.state.prePostponeWorkPhaseRemainingMs = 0;
    this.state.prePostponeFlowIndex = undefined;
    
    // Clear waiting-for-next-activity state
    this.state.isWaitingForNextActivity = false;
    this.state.waitingNextPhase = null;

    // Clear paused state (Invariant 4)
    configStore.setEmergencyRecoveryPaused(false);
    this.state.isPaused = false;
    this.state.pausedAt = null;
    this.state.pauseResumeAt = null;
    
    // Clear pre-break tracking
    this.preBreakPhase = null;
    
    // Update tick time
    this.lastTickTime = now;
    
    // ARCHITECTURE HARDENING: Post-transition invariant validation
    this.validateStateInvariants('After reset');
    
    // Validate reset state
    const validation = validateSessionState(this.state, this.currentSchedule);
    if (!validation.valid) {
      logValidationResult(validation, 'Reset Session - validation failed');
    }
    
    // Save state and emit tick
    this.saveState();
    this.emitTick();
    
    // Emit session reset event for sound and other handlers
    this.emit('sessionReset');
    
    // Phase 1.5: Structured reset logging
    logSessionEvent({
      event: 'resetSession',
      phase: resetState.currentPhase,
      index: resetState.currentFlowStepIndex,
      cumulativeWorkMs: 0,
      pendingBreak: null,
      postponeUntil: null,
      scheduleId: this.currentSchedule?.id,
    });
    return true;
  }

  /**
   * Apply new flow order without resetting break progress.
   * 
   * This is a lightweight alternative to resetSession() after shuffle/reverse.
   * It applies the updated flow step order but preserves:
   * - cumulativeWorkTimeMs (break progress toward next long/short break)
   * - lastLongBreakAtWorkTimeMs (long break countdown)
   * - lastShortBreakAtWorkTimeMs (short break countdown)
   * - Today's counters (postpone counts, break counts)
   * 
   * It DOES reset:
   * - Flow step index (starts from first work phase of new order)
   * - Current phase (begins the first step of the new flow)
   * - Paused state (unpauses if paused)
   * - Postponed break state (clears pending postpones since flow changed)
   */
  applyFlowOrder(): boolean {
    if (this.blockIfFocusLocked('applyFlowOrder') || this.hasProtectedBreak()) return false;
    if (!this.currentSchedule || !isFlowBasedSchedule(this.currentSchedule)) {
      logger.warn('TimerEngine', 'Cannot apply flow order - no flow-based schedule active');
      return false;
    }

    // Reload schedule from config to get the shuffled/reversed flow
    const schedules = configService.getSchedules();
    const updatedSchedule = schedules.find(s => s.id === this.currentSchedule!.id);
    if (updatedSchedule) {
      this.currentSchedule = updatedSchedule;
    }

    const now = Date.now();

    // Compute start state from the new flow order
    const resetState = computeResetState(this.currentSchedule);

    // Apply new flow position
    this.state.currentPhase = resetState.currentPhase;
    this.state.currentFlowStepIndex = resetState.currentFlowStepIndex;
    this.state.phaseStartedAt = now;
    this.state.phaseEndsAt = now + resetState.phaseDurationMs;
    this.state.phaseRemainingMs = resetState.phaseDurationMs;
    this.state.phaseTotalMs = resetState.phaseDurationMs;
    this.state.phaseOriginalDurationMs = resetState.phaseDurationMs;
    this.state.deferredTransition = null;

    // Update flow config hash and re-freeze snapshot
    this.state.flowConfigHash = computeFlowConfigHash(this.currentSchedule.flowSteps);
    this.freezeFlowSnapshot();

    // Clear interrupted phase and flow index
    this.state.interruptedPhase = null;
    this.state.interruptedPhaseRemainingMs = 0;
    this.state.interruptedFlowIndex = undefined;

    // Clear postponed state (flow changed, pending postpones no longer valid)
    this.state.isPostponed = false;
    this.state.postponedUntil = null;
    this.state.postponedPhase = null;
    this.state.postponedBreakType = null;
    this.state.prePostponeWorkPhase = null;
    this.state.prePostponeWorkPhaseRemainingMs = 0;
    this.state.prePostponeFlowIndex = undefined;

    // Clear waiting-for-next-activity state
    this.state.isWaitingForNextActivity = false;
    this.state.waitingNextPhase = null;

    // Unpause if paused
    if (this.state.isPaused) {
      configStore.setEmergencyRecoveryPaused(false);
      this.state.isPaused = false;
      this.state.pausedAt = null;
      this.state.pauseResumeAt = null;
    }

    // Clear pre-break tracking
    this.preBreakPhase = null;

    // Update tick time
    this.lastTickTime = now;

    // Validate
    this.validateStateInvariants('After applyFlowOrder');
    const validation = validateSessionState(this.state, this.currentSchedule);
    if (!validation.valid) {
      logValidationResult(validation, 'Apply Flow Order - validation failed');
    }

    // Save state and emit tick
    this.saveState();
    this.emitTick();

    // Emit session reset event for sound
    this.emit('sessionReset');

    logger.info('TimerEngine', 'Flow order applied (breaks preserved)', {
      newPhase: resetState.currentPhase,
      newIndex: resetState.currentFlowStepIndex,
      cumulativeWorkTimeMs: this.state.cumulativeWorkTimeMs,
      lastLongBreakAtWorkTimeMs: this.state.lastLongBreakAtWorkTimeMs,
    });

    logSessionEvent({
      event: 'applyFlowOrder',
      phase: resetState.currentPhase,
      index: resetState.currentFlowStepIndex,
      cumulativeWorkMs: this.state.cumulativeWorkTimeMs,
      scheduleId: this.currentSchedule?.id,
    });
    return true;
  }

  /**
   * Reset today's counters without affecting current phase
   * 
   * Resets:
   * - Cumulative work time today
   * - Postpone counts today
   * 
   * Does NOT reset:
   * - Current phase or phase progress
   * - Work time toward breaks (those are relative to cumulative work time)
   */
  resetTodayCounters(): void {
    if (this.blockIfFocusLocked('resetTodayCounters')) return;
    logger.info('TimerEngine', 'Resetting today\'s counters');
    
    const today = getTodayDateString();
    
    // Reset cumulative work time
    this.state.cumulativeWorkTimeMs = 0;
    
    // Reset break tracking markers to 0 (since cumulative work time is now 0)
    this.state.lastShortBreakAtWorkTimeMs = 0;
    this.state.lastLongBreakAtWorkTimeMs = 0;
    this.state.lastMegaBreakAtWorkTimeMs = 0;
    
    // Reset postpone counts
    this.state.postponeCountsToday = { ...INITIAL_POSTPONE_COUNTS };
    this.state.postponeResetDate = today;
    this.state.transitionExtensionsToday = 0;
    this.state.transitionExtensionsResetDate = today;
    
    // Reset break counts
    this.state.shortBreakCountToday = 0;
    this.state.longBreakCountToday = 0;
    this.state.megaBreakCountToday = 0;
    this.state.breakSkipCountsToday = { ...INITIAL_BREAK_SKIP_COUNTS };
    this.state.breakCountResetDate = today;
    
    // Save state and emit tick
    this.saveState();
    this.emitTick();
    
    logger.info('TimerEngine', 'Today\'s counters reset complete');
  }

  /**
   * Shuffle flow steps - toggle between Sit-first and Stand-first order.
   * Break always stays at the end.
   * 
   * Normal order: Sit → sit-to-stand trans → Stand → stand-to-sit trans → Break
   * Shuffled:     Stand → stand-to-sit trans → Sit → sit-to-stand trans → Break
   * 
   * If flow is messed up (e.g., break first), restores to normal Sit-first order.
   * 
   * Saves to config file - user must click "Reset Now" to apply
   */
  shuffleFlow(): { success: boolean; message: string } {
    if (this.blockIfFocusLocked('shuffleFlow')) return { success: false, message: 'Focus mode is active' };
    if (!this.currentSchedule || !isFlowBasedSchedule(this.currentSchedule)) {
      logger.warn('TimerEngine', 'Cannot shuffle - no flow-based schedule active');
      return { success: false, message: 'No flow-based schedule active' };
    }

    const flowSteps = this.currentSchedule.flowSteps!;
    if (flowSteps.length < 4) {
      logger.warn('TimerEngine', 'Cannot shuffle - need at least 4 flow steps');
      return { success: false, message: 'Need at least 4 flow steps to shuffle' };
    }

    // Find work phases and breaks
    const sitStep = flowSteps.find(s => s.type === 'sit');
    const standStep = flowSteps.find(s => s.type === 'stand');
    const sitToStandTrans = flowSteps.find(s => s.type === 'sit-to-stand-transition');
    const standToSitTrans = flowSteps.find(s => s.type === 'stand-to-sit-transition');
    const shortBreaks = flowSteps.filter(s => s.type === 'short-break');
    const otherSteps = flowSteps.filter(s =>
      s.type !== 'sit' && s.type !== 'stand' &&
      s.type !== 'sit-to-stand-transition' && s.type !== 'stand-to-sit-transition' &&
      s.type !== 'short-break'
    );

    if (!sitStep || !standStep || !sitToStandTrans || !standToSitTrans) {
      logger.warn('TimerEngine', 'Cannot shuffle - missing required work phases');
      return { success: false, message: 'Missing required work phases (sit, stand, transitions)' };
    }

    const firstStep = flowSteps[0];
    let newSteps: FlowStep[];
    let message: string;

    if (firstStep.type === 'sit') {
      // Currently Sit-first → change to Stand-first
      newSteps = [standStep, standToSitTrans, sitStep, sitToStandTrans, ...shortBreaks, ...otherSteps];
      message = 'Flow shuffled to Stand-first! Click Reset Now to apply.';
      logger.info('TimerEngine', 'Shuffling: Sit-first → Stand-first');
    } else if (firstStep.type === 'stand') {
      // Currently Stand-first → change to Sit-first
      newSteps = [sitStep, sitToStandTrans, standStep, standToSitTrans, ...shortBreaks, ...otherSteps];
      message = 'Flow shuffled to Sit-first! Click Reset Now to apply.';
      logger.info('TimerEngine', 'Shuffling: Stand-first → Sit-first');
    } else {
      // Flow is messed up (break or transition first) → restore to normal Sit-first
      newSteps = [sitStep, sitToStandTrans, standStep, standToSitTrans, ...shortBreaks, ...otherSteps];
      message = 'Flow restored to normal (Sit-first)! Click Reset Now to apply.';
      logger.info('TimerEngine', 'Shuffling: Restoring to normal Sit-first order');
    }

    // Save to config file - this will trigger flow stale detection
    const updatedSchedule = { ...this.currentSchedule, flowSteps: newSteps };
    configService.saveSchedule(updatedSchedule);
    
    // Update in-memory schedule reference so tick shows updated state
    this.currentSchedule = updatedSchedule;
    
    // Emit schedule change event so UI updates
    this.emit('scheduleChange', updatedSchedule);
    
    // Emit tick so UI updates and shows "Flow Updated" banner
    this.emitTick();
    
    logger.info('TimerEngine', 'Flow shuffled in config', {
      newOrder: newSteps.map(s => s.type).join(' → ')
    });
    return { success: true, message };
  }

  /**
   * Reverse flow steps - true reversal, last step becomes first.
   * 
   * Example: sit → trans → stand → trans → break
   * After reverse: break → trans → stand → trans → sit
   * 
   * Saves to config file - user must click "Reset Now" to apply
   */
  reverseFlow(): { success: boolean; message: string } {
    if (this.blockIfFocusLocked('reverseFlow')) return { success: false, message: 'Focus mode is active' };
    if (!this.currentSchedule || !isFlowBasedSchedule(this.currentSchedule)) {
      logger.warn('TimerEngine', 'Cannot reverse - no flow-based schedule active');
      return { success: false, message: 'No flow-based schedule active' };
    }

    const flowSteps = this.currentSchedule.flowSteps!;
    if (flowSteps.length < 2) {
      logger.warn('TimerEngine', 'Cannot reverse - need at least 2 flow steps');
      return { success: false, message: 'Need at least 2 flow steps to reverse' };
    }

    logger.info('TimerEngine', 'Reversing flow steps - saving to config');

    // True reversal - last becomes first
    let newSteps = [...flowSteps].reverse();
    // Ensure reversed flow starts with a work/custom phase, not a break or transition.
    // Rotate so the first work phase leads the cycle (preserving relative step order).
    const firstWorkIdx = newSteps.findIndex(s =>
      s.type === 'sit' || s.type === 'stand' || s.type === 'custom'
    );
    if (firstWorkIdx > 0) {
      newSteps = [...newSteps.slice(firstWorkIdx), ...newSteps.slice(0, firstWorkIdx)];
    }

    // Save to config file - this will trigger flow stale detection
    const updatedSchedule = { ...this.currentSchedule, flowSteps: newSteps };
    configService.saveSchedule(updatedSchedule);
    
    // Update in-memory schedule reference so tick shows updated state
    this.currentSchedule = updatedSchedule;
    
    // Emit schedule change event so UI updates
    this.emit('scheduleChange', updatedSchedule);
    
    // Emit tick so UI updates and shows "Flow Updated" banner
    this.emitTick();
    
    logger.info('TimerEngine', 'Flow reversed in config - user should click Reset Now to apply', {
      newOrder: newSteps.map(s => s.type).join(' → ')
    });
    return { success: true, message: 'Flow reversed! Click Reset Now to apply.' };
  }
  
  /**
   * Called when a schedule is updated externally (e.g., via settings UI).
   * Updates the in-memory schedule reference if it's the active schedule,
   * which allows isFlowSessionStale() to detect changes.
   */
  onScheduleUpdated(schedule: Schedule): void {
    if (!this.currentSchedule) return;
    
    // Only update if this is the active schedule
    if (this.currentSchedule.id !== schedule.id) return;
    
    logger.info('TimerEngine', 'Active schedule updated externally', {
      scheduleId: schedule.id,
      scheduleName: schedule.name,
    });
    
    // Update the in-memory reference, preserving the frozen runtime flow steps so that
    // mid-session config edits don't silently alter the active cycle. The session will
    // show a 'stale' banner prompting a reset. Non-flow settings (name, durations, etc.)
    // are updated immediately since they don't affect the current flow position.
    if (isFlowBasedSchedule(schedule) && this.runtimeFlowSnapshot) {
      this.currentSchedule = { ...schedule, flowSteps: [...this.runtimeFlowSnapshot] };
    } else {
      this.currentSchedule = schedule;
    }
    
    // Emit events so UI updates
    this.emit('scheduleChange', schedule);
    this.emitTick();
  }

  /**
   * Calculate break progress information
   */
  private calculateBreakProgress(): BreakProgress {
    const schedule = this.currentSchedule;
    const workTimeMs = this.state.cumulativeWorkTimeMs;
    
    // In flow-based mode, calculate short break timing from flow cycle
    let shortBreakEveryMinutes = schedule?.shortBreak?.everyMinutes ?? schedule?.shortBreakEveryMinutes ?? 60;
    let shortBreakDurationMinutes = schedule?.shortBreak?.durationMinutes ?? schedule?.shortBreakDurationMinutes ?? 5;
    let shortBreakEnabled = schedule?.shortBreak?.enabled ?? schedule?.shortBreakEnabled ?? false;
    
    // shortBreakThresholdMs: for flow mode, compute directly in ms from the steps that
    // actually accumulate into cumulativeWorkTimeMs, so the threshold aligns with the
    // same ruler used by lastShortBreakAtWorkTimeMs.
    let shortBreakThresholdMs = minutesToMs(shortBreakEveryMinutes);

    if (schedule && isFlowBasedSchedule(schedule)) {
      const flowSteps = this.getRuntimeFlowSteps() ?? schedule.flowSteps!;
      let hasShortBreak = false;
      let workMsBetweenShortBreaks = 0; // ms that count toward cumulativeWorkTimeMs per cycle
      let shortBreakMs = 0;

      const transitionsCount = schedule.transitionsCountAsCumulativeWork ?? true;
      const shortBreaksCount = schedule.shortBreaksCountAsCumulativeWork ?? true;

      for (const step of flowSteps) {
        const stepMs = step.durationSeconds * 1000;
        if (step.type === 'short-break') {
          hasShortBreak = true;
          shortBreakDurationMinutes = Math.round(step.durationSeconds / 60);
          shortBreakMs = stepMs;
          if (shortBreaksCount) {
            workMsBetweenShortBreaks += stepMs;
          }
        } else if (
          step.type === 'sit-to-stand-transition' ||
          step.type === 'stand-to-sit-transition'
        ) {
          if (transitionsCount) {
            workMsBetweenShortBreaks += stepMs;
          }
        } else {
          // sit, stand, custom — always count
          workMsBetweenShortBreaks += stepMs;
        }
      }

      if (hasShortBreak) {
        shortBreakEnabled = true;
        // The threshold is the work-time that accumulates per cycle before the short
        // break fires. If the short break itself counts as work, subtract it so the
        // threshold is "work time between short break END and next short break START".
        shortBreakThresholdMs = shortBreaksCount
          ? workMsBetweenShortBreaks - shortBreakMs
          : workMsBetweenShortBreaks;
        // Guard against zero/negative threshold from malformed schedules (avoids division by zero)
        if (shortBreakThresholdMs <= 0) shortBreakThresholdMs = 1;
        // Keep the minutes field accurate for the UI label (minimum 1 to avoid '0 min' display)
        shortBreakEveryMinutes = Math.max(1, Math.round(shortBreakThresholdMs / 60000));
      } else {
        shortBreakEnabled = false;
      }
    }
    
    // Long break settings
    const longBreakEnabled = schedule?.longBreak?.enabled ?? schedule?.longBreakEnabled ?? false;
    const longBreakEveryMinutes = schedule?.longBreak?.everyMinutes ?? schedule?.longBreakEveryMinutes ?? 150;
    const longBreakDurationMinutes = schedule?.longBreak?.durationMinutes ?? schedule?.longBreakDurationMinutes ?? 15;
    const longBreakThresholdMs = minutesToMs(longBreakEveryMinutes);
    const megaBreakEnabled = schedule?.megaBreak?.enabled ?? false;
    const megaBreakName = schedule?.megaBreak?.name?.trim() || 'Mega Break';
    const megaBreakEveryMinutes = schedule?.megaBreak?.everyMinutes ?? 240;
    const megaBreakDurationMinutes = schedule?.megaBreak?.durationMinutes ?? 30;
    const megaBreakThresholdMs = minutesToMs(megaBreakEveryMinutes);
    
    // Calculate time since last breaks
    const workTimeSinceShortBreakMs = workTimeMs - this.state.lastShortBreakAtWorkTimeMs;
    const workTimeSinceLongBreakMs = workTimeMs - this.state.lastLongBreakAtWorkTimeMs;
    const workTimeSinceMegaBreakMs = workTimeMs - (this.state.lastMegaBreakAtWorkTimeMs ?? 0);
    
    // Calculate time until next breaks
    const msUntilNextShortBreak = shortBreakEnabled 
      ? Math.max(0, shortBreakThresholdMs - workTimeSinceShortBreakMs)
      : Infinity;
    const msUntilNextLongBreak = longBreakEnabled
      ? Math.max(0, longBreakThresholdMs - workTimeSinceLongBreakMs)
      : Infinity;
    const msUntilNextMegaBreak = megaBreakEnabled
      ? Math.max(0, megaBreakThresholdMs - workTimeSinceMegaBreakMs)
      : Infinity;
    
    // Calculate progress (0-1)
    const shortBreakProgress = shortBreakEnabled && shortBreakThresholdMs > 0
      ? Math.min(1, workTimeSinceShortBreakMs / shortBreakThresholdMs)
      : 0;
    const longBreakProgress = longBreakEnabled && longBreakThresholdMs > 0
      ? Math.min(1, workTimeSinceLongBreakMs / longBreakThresholdMs)
      : 0;
    const megaBreakProgress = megaBreakEnabled && megaBreakThresholdMs > 0
      ? Math.min(1, workTimeSinceMegaBreakMs / megaBreakThresholdMs)
      : 0;
    
    // Determine which break comes next
    const upcoming = [
      { type: 'mega-break' as const, remaining: msUntilNextMegaBreak },
      { type: 'long-break' as const, remaining: msUntilNextLongBreak },
      { type: 'short-break' as const, remaining: msUntilNextShortBreak },
    ].sort((a, b) => a.remaining - b.remaining);
    const nextBreakType = Number.isFinite(upcoming[0].remaining) ? upcoming[0].type : null;
    const nextBreakInMs = upcoming[0].remaining;
    
    // Convert Infinity to 0 for disabled breaks
    return {
      shortBreakEnabled,
      shortBreakEveryMinutes,
      shortBreakDurationMinutes,
      workTimeSinceShortBreakMs,
      msUntilNextShortBreak: msUntilNextShortBreak === Infinity ? 0 : msUntilNextShortBreak,
      shortBreakProgress,
      
      longBreakEnabled,
      longBreakEveryMinutes,
      longBreakDurationMinutes,
      workTimeSinceLongBreakMs,
      msUntilNextLongBreak: msUntilNextLongBreak === Infinity ? 0 : msUntilNextLongBreak,
      longBreakProgress,
      megaBreakEnabled,
      megaBreakName,
      megaBreakEveryMinutes,
      megaBreakDurationMinutes,
      workTimeSinceMegaBreakMs,
      msUntilNextMegaBreak: msUntilNextMegaBreak === Infinity ? 0 : msUntilNextMegaBreak,
      megaBreakProgress,
      
      nextBreakType,
      nextBreakInMs: nextBreakInMs === Infinity ? 0 : nextBreakInMs,
      
      shortBreakCountToday: this.state.shortBreakCountToday ?? 0,
      longBreakCountToday: this.state.longBreakCountToday ?? 0,
      megaBreakCountToday: this.state.megaBreakCountToday ?? 0,
    };
  }

  /**
   * Emit tick event with current state
   */
  private emitTick(): void {
    const officeFocusLockService = getOfficeFocusLockService();
    const schedule = this.currentSchedule;
    const focusSessionService = getFocusSessionService();
    const activeFocusSession = focusSessionService.getActiveSession();
    const officeFocusLock = officeFocusLockService.getState();
    const focusSessionMode = activeFocusSession?.mode
      ?? officeFocusLock.focusSessionMode
      ?? null;
    const focusSessionRemainingMs = focusSessionService.getTimeUntilEndMs()
      ?? (officeFocusLock.isActive
        ? officeFocusLock.remainingMs
        : (this.state.isFocusSessionActive && this.state.focusSessionEndsAt
          ? Math.max(0, this.state.focusSessionEndsAt - Date.now())
          : null));
    const breakType = phaseToBreakType(this.state.currentPhase);
    
    // Transition deferrals have their own counter; show only break postponements here.
    const totalPostponeCount = (this.state.postponeCountsToday.shortBreak ?? 0)
      + (this.state.postponeCountsToday.longBreak ?? 0) + (this.state.postponeCountsToday.megaBreak ?? 0);
    
    // Get max postpones for current break type (or legacy global value)
    const maxPostpones = breakType 
      ? getMaxPostponesForBreakType(schedule, breakType)
      : boundedDailyActionLimit(schedule?.maxPostponesPerDay);
    
    // Get postpone options for current break type
    const postponeOptions = this.getPostponeOptionsForCurrentPhase();
    
    // Get strict mode for current phase
    const isStrictMode = this.getStrictModeForCurrentPhase();
    
    // Get no skip setting from schedule
    const skipPhase = this.state.isWaitingForNextActivity && this.state.waitingNextPhase
      ? this.state.waitingNextPhase : this.state.currentPhase;
    const noSkipEnabled = this.state.isPostponed || ['short-break', 'long-break', 'mega-break'].includes(skipPhase)
      ? false : (schedule?.noSkipEnabled ?? false);

    // Active break skip limit info (only applies to short/long break phases)
    const isActiveBreakPhase = this.state.currentPhase === 'short-break' || this.state.currentPhase === 'long-break' || this.state.currentPhase === 'mega-break';
    const breakSkipCountToday = isActiveBreakPhase ? this.getCurrentBreakSkipCount() : 0;
    const maxBreakSkipsPerDay = isActiveBreakPhase ? this.getMaxSkipsForBreakPhase(this.state.currentPhase) : 0;
    const canSkipCurrentBreak = this.canSkipBreak(
      this.state.isWaitingForNextActivity && this.state.waitingNextPhase
        ? this.state.waitingNextPhase : this.state.currentPhase,
    );
    const canSkipPendingBreak = !!this.state.postponedPhase && !noSkipEnabled && this.canSkipBreak(this.state.postponedPhase);
    const canSkipPhase = this.state.isPostponed ? canSkipPendingBreak
      : this.state.isWaitingForNextActivity && this.state.waitingNextPhase
        ? !noSkipEnabled && canSkipCurrentBreak && (!['sit-to-stand-transition', 'stand-to-sit-transition'].includes(skipPhase) || !this.getStrictModeForPhase(skipPhase))
        : !this.state.isPaused && this.state.currentPhase !== 'idle' && !noSkipEnabled && canSkipCurrentBreak
          && (!['sit-to-stand-transition', 'stand-to-sit-transition'].includes(skipPhase) || !this.getStrictModeForPhase(skipPhase));
    const canResetSession = !this.hasProtectedBreak();
    const canPostpone = this.canPostpone();
    
    // Calculate break progress
    const breakProgress = this.calculateBreakProgress();
    
    // Get configured durations
    const configuredDurations = this.getConfiguredDurations();
    
    // Get next and then phases with durations
    const nextPhase = this.getNextPhase();
    let nextPhaseDurationMs = this.getPhaseDurationMsForPhase(nextPhase);
    const thenPhase = this.getThenPhase(nextPhase);
    let thenPhaseDurationMs = this.getPhaseDurationMsForPhase(thenPhase);
    
    // CRITICAL: Verify flow state consistency in flow-based mode
    if (schedule && isFlowBasedSchedule(schedule)) {
      const flowSteps = schedule.flowSteps!;
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      const expectedCurrentPhase = flowSteps[currentIndex]?.type;
      const currentPhase = this.state.currentPhase;
      
      // Check for desync: currentPhase should match the flow step at currentIndex
      // Exception: during breaks (long-break is not in flow, short-break might be)
      // Exception: when waiting for next activity (currentPhase is the completed phase, intentionally stale)
      const isInBreak = currentPhase === 'long-break' || currentPhase === 'mega-break';
      if (!isInBreak && !this.state.isWaitingForNextActivity && expectedCurrentPhase !== currentPhase) {
        logger.warn('TimerEngine', 'FLOW STATE DESYNC DETECTED in emitTick', {
          currentPhase,
          currentFlowStepIndex: currentIndex,
          expectedCurrentPhase,
          nextPhase,
          flowSteps: flowSteps.map((s, i) => `${i}:${s.type}`).join(', '),
        });
        
        // Attempt to resync: find the correct index for currentPhase
        const correctIndex = flowSteps.findIndex(s => s.type === currentPhase);
        if (correctIndex !== -1 && correctIndex !== currentIndex) {
          logger.info('TimerEngine', 'Resyncing flow index', {
            oldIndex: currentIndex,
            newIndex: correctIndex,
            phase: currentPhase,
          });
          this.state.currentFlowStepIndex = correctIndex;
        }
      }
      
      // Also check: if current and next are same but flow doesn't have consecutive duplicates
      if (currentPhase === nextPhase && currentPhase !== 'idle') {
        const nextIndex = (currentIndex + 1) % flowSteps.length;
        if (flowSteps[currentIndex]?.type !== flowSteps[nextIndex]?.type) {
          logger.error('TimerEngine', 'CRITICAL: current == next but flow has no consecutive duplicates', {
            currentPhase,
            nextPhase,
            currentIndex,
            nextIndex,
            flowStepAtCurrent: flowSteps[currentIndex]?.type,
            flowStepAtNext: flowSteps[nextIndex]?.type,
          });
        }
      }
    }
    
    // Phase 1.5: Runtime validation before emit
    const runtimeValidation = validateRuntimeState(this.state, schedule, nextPhase);
    if (!runtimeValidation.valid) {
      // Attempt safe recovery
      const recovery = attemptSafeRecovery(this.state, schedule);
      if (recovery.recovered && recovery.newIndex !== undefined) {
        this.state.currentFlowStepIndex = recovery.newIndex;
        // Recalculate next phase after recovery
        const recoveredNextPhase = this.getNextPhase();
        logSessionEvent({
          event: 'flowDesync',
          reason: recovery.reason,
          index: recovery.newIndex,
          phase: this.state.currentPhase,
          next: recoveredNextPhase,
        });
      }
    }
    
    // Create debug snapshot for dashboard (dev mode)
    const debugSnapshot = createDebugSnapshot(this.state, schedule, nextPhase, thenPhase);
    
    // Get custom display labels for phases
    const currentIndex = this.state.currentFlowStepIndex;
    const deferred = this.state.deferredTransition;
    const nextIndex = schedule && isFlowBasedSchedule(schedule) && schedule.flowSteps
      ? deferred && this.state.currentPhase === deferred.sourcePhase
        && deferred.transitionFlowIndex !== undefined
        ? deferred.transitionFlowIndex
        : ((currentIndex ?? 0) + 1) % schedule.flowSteps.length
      : undefined;
    const thenIndex = schedule && isFlowBasedSchedule(schedule) && schedule.flowSteps && nextIndex !== undefined
      ? (nextIndex + 1) % schedule.flowSteps.length
      : undefined;
    
    // Override durations using exact flow step indices for flows that have multiple steps
    // of the same type — getPhaseDurationMsForPhase searches from currentIndex and may
    // return the wrong step's duration when two steps share a type (e.g., two 'sit' steps).
    if (schedule && isFlowBasedSchedule(schedule) && schedule.flowSteps) {
      const fs = schedule.flowSteps;
      if (nextIndex !== undefined && nextPhase !== 'long-break' && nextPhase !== 'mega-break' && fs[nextIndex]) {
        nextPhaseDurationMs = getFlowStepDurationMs(fs[nextIndex]);
      }
      if (thenIndex !== undefined && thenPhase !== 'long-break' && thenPhase !== 'mega-break' && fs[thenIndex]) {
        thenPhaseDurationMs = getFlowStepDurationMs(fs[thenIndex]);
      }
    }
    
    const tick: TimerTick = {
      scheduleId: schedule?.id || null,
      scheduleName: schedule?.name || null,
      scheduleMode: schedule?.mode || null,
      currentPhase: this.state.currentPhase,
      currentPhaseLabel: getPhaseDisplayLabel(this.state.currentPhase, schedule, currentIndex),
      nextPhaseLabel: getPhaseDisplayLabel(nextPhase, schedule, nextIndex),
      thenPhaseLabel: getPhaseDisplayLabel(thenPhase, schedule, thenIndex),
      phaseRemainingMs: this.state.phaseRemainingMs,
      phaseTotalMs: this.state.phaseTotalMs,
      phaseOriginalDurationMs: this.state.phaseOriginalDurationMs ?? this.state.phaseTotalMs,
      isContinuingAfterTransition: !!deferred && this.state.currentPhase === deferred.sourcePhase,
      nextPhase,
      nextPhaseDurationMs,
      thenPhase,
      thenPhaseDurationMs,
      cumulativeWorkTimeMs: this.state.cumulativeWorkTimeMs,
      isPaused: this.state.isPaused,
      isWaitingForNextActivity: this.state.isWaitingForNextActivity ?? false,
      waitingNextPhase: this.state.waitingNextPhase ?? null,
      isPostponed: this.state.isPostponed,
      pendingBreakPhase: this.state.postponedPhase,
      pendingBreakInMs: this.state.postponedUntil
        ? Math.max(0, this.state.postponedUntil - (this.state.isPaused && this.state.pausedAt ? this.state.pausedAt : Date.now()))
        : 0,
      isFlowStale: this.isFlowSessionStale(),
      postponeCountToday: totalPostponeCount,
      breakPostponeCountsToday: {
        shortBreak: this.state.postponeCountsToday.shortBreak ?? 0,
        longBreak: this.state.postponeCountsToday.longBreak ?? 0,
        megaBreak: this.state.postponeCountsToday.megaBreak ?? 0,
      },
      currentBreakPostponeCountToday: breakType ? (this.state.postponeCountsToday[breakType] ?? 0) : 0,
      maxPostponesPerDay: maxPostpones,
      canPostpone,
      postponeOptions,
      isStrictMode,
      noSkipEnabled,
      breakSkipCountToday,
      maxBreakSkipsPerDay,
      canSkipCurrentBreak,
      canSkipPendingBreak,
      canSkipPhase,
      canResetSession,
      transitionExtensionsToday: this.state.transitionExtensionsToday ?? 0,
      maxTransitionExtensionsPerDay: boundedDailyActionLimit(schedule?.maxTransitionExtensionsPerDay, 3, MAX_TRANSITION_EXTENSIONS_PER_DAY),
      transitionExtensionEnabled: this.transitionExtensionEnabled(),
      transitionExtensionOptionsMinutes: normalizeTransitionExtensionOptions(schedule?.transitionExtensionOptionsMinutes),
      officeFocusLock: officeFocusLockService.getState(),
      focusSessionActive: this.state.isFocusSessionActive || !!activeFocusSession || !!officeFocusLock.focusSessionMode,
      focusSessionName: activeFocusSession?.name
        ?? (officeFocusLock.focusSessionMode ? officeFocusLock.label : null),
      focusSessionMode,
      focusSessionRemainingMs,
      restBlock: getRestBlockService().getState(),
      breakProgress,
      configuredDurations,
      // Custom flow step metadata (for overlay display of custom steps)
      ...(schedule && isFlowBasedSchedule(schedule) && currentIndex !== undefined
        && schedule.flowSteps![currentIndex]
        ? {
            currentStepShowOverlay: schedule.flowSteps![currentIndex].showOverlay,
            currentStepAllowPause: schedule.flowSteps![currentIndex].allowPause,
            currentStepColor: schedule.flowSteps![currentIndex].color,
            currentStepMessage: schedule.flowSteps![currentIndex].message,
            currentStepStrictMode: schedule.flowSteps![currentIndex].strictMode,
          }
        : {}),
      // Built-in transition allowPause from TransitionConfig (applies in both modes)
      ...(this.state.currentPhase === 'sit-to-stand-transition' && schedule?.transitions?.sitToStand
        ? { currentStepAllowPause: schedule.transitions.sitToStand.allowPause ?? true }
        : {}),
      ...(this.state.currentPhase === 'stand-to-sit-transition' && schedule?.transitions?.standToSit
        ? { currentStepAllowPause: schedule.transitions.standToSit.allowPause ?? true }
        : {}),
      // Phase 1.5: Include debug snapshot for dev mode dashboard
      debugSnapshot: {
        currentFlowStepIndex: debugSnapshot.currentFlowStepIndex,
        validationStatus: debugSnapshot.validationStatus,
        flowStepsCount: debugSnapshot.flowStepsCount,
      },
      // Water reminder state - allows overlay to restore state after recreation
      waterReminderActive: this.waterReminderActive,
    };

    this.lastEmittedTick = tick;

    this.emit('tick', tick);
  }
  
  /**
   * Get configured durations from active schedule
   * In flow-based mode, reads durations from the flow steps
   */
  private getConfiguredDurations(): ConfiguredDurations {
    const schedule = this.currentSchedule;
    
    // Flow-based mode: extract durations from flow steps
    if (schedule && isFlowBasedSchedule(schedule)) {
      const flowSteps = schedule.flowSteps!;
      
      // Find durations from flow steps (use first occurrence of each type)
      let sitMinutes = 12;
      let standMinutes = 12;
      let sitToStandTransitionSeconds = 60;
      let standToSitTransitionSeconds = 60;
      let shortBreakDurationMinutes = 5;
      
      for (const step of flowSteps) {
        switch (step.type) {
          case 'sit':
            sitMinutes = Math.round(step.durationSeconds / 60);
            break;
          case 'stand':
            standMinutes = Math.round(step.durationSeconds / 60);
            break;
          case 'sit-to-stand-transition':
            sitToStandTransitionSeconds = step.durationSeconds;
            break;
          case 'stand-to-sit-transition':
            standToSitTransitionSeconds = step.durationSeconds;
            break;
          case 'short-break':
            shortBreakDurationMinutes = Math.round(step.durationSeconds / 60);
            break;
        }
      }
      
      return {
        sitMinutes,
        standMinutes,
        sitToStandTransitionSeconds,
        standToSitTransitionSeconds,
        shortBreakDurationMinutes,
        longBreakDurationMinutes: schedule.longBreak?.durationMinutes 
          ?? schedule.longBreakDurationMinutes ?? 15,
        megaBreakDurationMinutes: schedule.megaBreak?.durationMinutes ?? 30,
      };
    }
    
    // Rule-based mode: use legacy fields
    return {
      sitMinutes: schedule?.sitMinutes ?? 12,
      standMinutes: schedule?.standMinutes ?? 8,
      sitToStandTransitionSeconds: schedule?.transitions?.sitToStand?.durationSeconds 
        ?? schedule?.sitToStandTransitionSeconds ?? 60,
      standToSitTransitionSeconds: schedule?.transitions?.standToSit?.durationSeconds 
        ?? schedule?.standToSitTransitionSeconds ?? 60,
      shortBreakDurationMinutes: schedule?.shortBreak?.durationMinutes 
        ?? schedule?.shortBreakDurationMinutes ?? 5,
      longBreakDurationMinutes: schedule?.longBreak?.durationMinutes 
        ?? schedule?.longBreakDurationMinutes ?? 15,
      megaBreakDurationMinutes: schedule?.megaBreak?.durationMinutes ?? 30,
    };
  }
  
  /**
   * Get postpone options for current phase
   */
  private getPostponeOptionsForCurrentPhase(): number[] {
    if (!this.currentSchedule) return [];
    const schedule = this.currentSchedule;
    
    // Custom phases don't support postpone (no BreakType mapping)
    if (this.state.currentPhase === 'custom') return [];
    
    const breakType = phaseToBreakType(this.state.currentPhase);
    
    if (!breakType) return normalizePostponeDurationOptions(schedule.postponeOptionsMinutes);
    
    switch (breakType) {
      case 'sitToStandTransition':
        return withTwoMinutePostpone(schedule.transitions?.sitToStand?.postponeOptionsMinutes ?? schedule.postponeOptionsMinutes);
      case 'standToSitTransition':
        return withTwoMinutePostpone(schedule.transitions?.standToSit?.postponeOptionsMinutes ?? schedule.postponeOptionsMinutes);
      case 'shortBreak':
        return withTwoMinutePostpone(schedule.shortBreak?.postponeOptionsMinutes ?? schedule.postponeOptionsMinutes);
      case 'longBreak':
        return withTwoMinutePostpone(schedule.longBreak?.postponeOptionsMinutes ?? schedule.postponeOptionsMinutes);
      case 'megaBreak':
        return withTwoMinutePostpone(schedule.megaBreak?.postponeOptionsMinutes ?? schedule.postponeOptionsMinutes);
      default:
        return normalizePostponeDurationOptions(schedule.postponeOptionsMinutes);
    }
  }
  
  /**
   * Get strict mode for current phase
   */
  private getStrictModeForPhase(phase: PhaseType): boolean {
    if (!this.currentSchedule) return false;
    const schedule = this.currentSchedule;
    
    // Custom phases: use FlowStep's strictMode flag
    if (phase === 'custom' && isFlowBasedSchedule(schedule) && schedule.flowSteps) {
      const currentIndex = this.state.currentFlowStepIndex ?? 0;
      const step = schedule.flowSteps[currentIndex];
      if (step && step.type === 'custom') {
        return step.strictMode ?? false;
      }
    }
    
    const breakType = phaseToBreakType(phase);
    
    // Work phases use global setting
    if (!breakType) return schedule.strictModeEnabled ?? false;
    
    switch (breakType) {
      case 'sitToStandTransition':
        return schedule.transitions?.sitToStand?.strictModeEnabled ?? schedule.strictModeEnabled ?? false;
      case 'standToSitTransition':
        return schedule.transitions?.standToSit?.strictModeEnabled ?? schedule.strictModeEnabled ?? false;
      case 'shortBreak':
        return schedule.shortBreak?.strictModeEnabled ?? schedule.strictModeEnabled ?? false;
      case 'longBreak':
        return schedule.longBreak?.strictModeEnabled ?? schedule.strictModeEnabled ?? false;
      case 'megaBreak':
        return schedule.megaBreak?.strictModeEnabled ?? schedule.strictModeEnabled ?? false;
      default:
        return schedule.strictModeEnabled ?? false;
    }
  }

  private getStrictModeForCurrentPhase(): boolean {
    return this.getStrictModeForPhase(this.state.currentPhase);
  }

  isStrictBreakActive(): boolean {
    return isBreakPhase(this.state.currentPhase) && this.getStrictModeForCurrentPhase();
  }

  /**
   * Check if postpone is currently allowed
   * Uses per-break-type limits
   */
  canPostpone(): boolean {
    if (!this.currentSchedule) return false;
    if (this.state.isPostponed) return false;
    
    const breakType = phaseToBreakType(this.state.currentPhase);
    if (!breakType) return false; // Can only postpone breaks/transitions
    
    // Check if postpone allowed for this break type
    if (!this.isPostponeAllowedForBreakType(breakType)) return false;
    
    // Check per-break-type limit
    const maxPostpones = getMaxPostponesForBreakType(this.currentSchedule, breakType);
    const currentCount = this.state.postponeCountsToday[breakType];
    
    return currentCount < maxPostpones;
  }

  /**
   * Get current state (for IPC)
   */
  getState(): SessionState {
    return { ...this.state };
  }

  /**
   * Get current schedule
   */
  getCurrentSchedule(): Schedule | null {
    return this.currentSchedule;
  }

  /**
   * Persist focus session lockdown state so the app can re-enter lockdown
   * immediately after a restart (e.g. after kill-9 during a focus session).
   */
  setFocusSessionState(sessionId: string, endsAtMs: number): void {
    this.state.isFocusSessionActive = true;
    this.state.activeFocusSessionId = sessionId;
    this.state.focusSessionEndsAt = endsAtMs;
    this.stateChanged = true;
    configService.saveSessionStateImmediate(this.state);
  }

  /**
   * Clear focus session lockdown state after the session ends.
   */
  clearFocusSessionState(): void {
    this.state.isFocusSessionActive = false;
    this.state.activeFocusSessionId = null;
    this.state.focusSessionEndsAt = null;
    this.stateChanged = true;
    configService.saveSessionStateImmediate(this.state);
  }

  /**
   * Get last emitted timer snapshot for renderer resync/recovery.
   * Main process remains source of truth; renderer can request this after reload.
   */
  getLastEmittedTick(): TimerTick | null {
    if (!this.lastEmittedTick) return null;

    return {
      ...this.lastEmittedTick,
      officeFocusLock: getOfficeFocusLockService().getState(),
      restBlock: getRestBlockService().getState(),
    };
  }

  /**
   * Save state to persistence (debounced)
   */
  private saveState(): void {
    this.stateChanged = true;
    const now = Date.now();
    
    // Debounce: only save if enough time has passed
    if (now - this.lastStateSaveTime >= STATE_SAVE_DEBOUNCE_MS) {
      this.saveStateImmediately();
    }
  }

  /**
   * Save state immediately (bypass debounce)
   * Uses the immediate save method for critical state changes
   */
  private saveStateImmediately(): void {
    if (this.stateChanged) {
      configService.saveSessionStateImmediate(this.state);
      this.lastStateSaveTime = Date.now();
      this.stateChanged = false;
    }
  }
}

// Singleton instance
let timerEngineInstance: TimerEngine | null = null;

export function getTimerEngine(): TimerEngine {
  if (!timerEngineInstance) {
    timerEngineInstance = new TimerEngine();
  }
  return timerEngineInstance;
}

export default getTimerEngine;
