/**
 * RhythmDesk Rest Block Service
 * Manual rest/break blocks for non-working time
 * 
 * Rest Blocks: User-triggered breaks with customizable duration and strict mode
 * Shows fullscreen overlay with timer countdown
 * Presets can be saved for quick access (e.g., "Quick Rest", "Lunch", "Meditation")
 */

import { EventEmitter } from 'events';
import { 
  RestBlockState, 
  RestBlockPreset,
  DisciplineSession,
  INITIAL_REST_BLOCK_STATE,
} from '../shared/types';
import { minutesToMs } from '../shared/timeUtils';
import logger from './logger';
import configService, { configStore } from './configService';
import { findDisciplineOccurrence, getDisciplineOccurrence } from '../shared/discipline';

export class RestBlockService extends EventEmitter {
  private disciplineRestored = false;
  private state: RestBlockState;
  private tickInterval: NodeJS.Timeout | null = null;

  constructor() {
    super();
    this.state = { ...INITIAL_REST_BLOCK_STATE };
  }

  isDisciplineActive(): boolean {
    return this.state.isActive && this.state.kind === 'discipline';
  }

  isStrictDisciplineActive(): boolean {
    return this.isDisciplineActive() && this.state.isStrictMode;
  }

  // Called before schedule resolution, and on wake. Persist only transitions,
  // never each one-second countdown update.
  checkDiscipline(now: number = Date.now()): void {
    if (!this.disciplineRestored) {
      this.disciplineRestored = true;
      const runtime = configStore.getDisciplineRuntime();
      const saved = runtime.active;
      const dismissed = saved?.occurrenceKey && runtime.dismissed[saved.occurrenceKey] > now;
      if (saved?.endsAt && saved.endsAt > now && !dismissed) {
        this.state = { ...saved, remainingMs: Math.min(saved.durationMs, saved.endsAt - now) };
        this.startTicking();
        this.emit('started', this.getState());
        this.emit('changed', this.getState());
      } else if (saved) {
        this.emit('disciplineRecoveredExpired', saved);
        configStore.saveDisciplineRuntime({ ...configStore.getDisciplineRuntime(), active: null });
      }
    }
    if (this.isDisciplineActive()) {
      this.state.remainingMs = Math.min(this.state.durationMs, Math.max(0, this.state.endsAt! - now));
      if (this.state.remainingMs > 0) return;
      this.forceStop('expired');
    }
    const runtime = configStore.getDisciplineRuntime();
    const occurrence = findDisciplineOccurrence(configStore.getDisciplineSessions(), now, runtime.dismissed);
    if (!occurrence) return;
    // Discipline has priority over manual rest and all work schedules.
    if (this.state.isActive) this.forceStop('superseded');
    const { session, key, startsAt, endsAt } = occurrence;
    this.state = {
      kind: 'discipline', isActive: true, presetId: session.id,
      occurrenceKey: key, name: session.name, startedAt: startsAt,
      endsAt, durationMs: endsAt - startsAt, remainingMs: endsAt - now,
      isStrictMode: session.mode === 'strict',
    };
    this.persistDiscipline();
    this.startTicking();
    this.emit('started', this.getState());
    this.emit('changed', this.getState());
  }

  setDisciplineResumeTimer(resume: boolean): void {
    if (!this.isDisciplineActive()) return;
    this.state.resumeTimerOnEnd = resume;
    this.persistDiscipline();
  }

  private persistDiscipline(): void {
    const runtime = configStore.getDisciplineRuntime();
    const dismissed = Object.fromEntries(Object.entries(runtime.dismissed).filter(([, end]) => end > Date.now()));
    configStore.saveDisciplineRuntime({ active: this.getState(), dismissed });
  }

  /**
   * Start a rest block with specified parameters
   * @param name Display name for the rest block
   * @param durationMinutes Duration in minutes
   * @param isStrictMode If true, cannot stop early
   * @param presetId Optional preset ID if using a saved preset
   */
  start(name: string, durationMinutes: number, isStrictMode: boolean = false, presetId: string | null = null): boolean {
    // Do not replace an active block from a stale tray/menu action.
    if (this.state.isActive) {
      return false;
    }

    const durationMs = minutesToMs(durationMinutes);
    if (!Number.isFinite(durationMs) || durationMs <= 0) return false;
    
    logger.info('RestBlockService', 'Starting rest block', {
      name,
      durationMinutes,
      durationMs,
      isStrictMode,
      presetId,
    });
    
    this.state = {
      isActive: true,
      presetId,
      name,
      startedAt: Date.now(),
      durationMs,
      remainingMs: durationMs,
      isStrictMode,
    };

    this.startTicking();
    this.emit('started', this.state);
    this.emit('changed', this.state);
    return true;
  }

  /**
   * Start a rest block using a saved preset
   * @param presetId ID of the preset to use
   */
  startFromPreset(presetId: string): boolean {
    const presets = configService.getRestBlockPresets();
    const preset = presets.find((p: RestBlockPreset) => p.id === presetId);
    if (!preset) {
      return false;
    }
    return this.start(preset.name, preset.durationMinutes, preset.strictMode, preset.id);
  }

  /**
   * Stop rest block manually (only if not in strict mode)
   */
  stop(): boolean {
    return this.stopManually(false);
  }

  // Only the existing OS emergency-recovery shortcut uses this escape hatch.
  // It must remain available if an overlay or compositor becomes unresponsive.
  stopForEmergency(): boolean {
    return this.stopManually(true);
  }

  /** Skip overlapping occurrences that would immediately re-lock recovery. */
  dismissCurrentOccurrences(now: number = Date.now()): void {
    const runtime = configStore.getDisciplineRuntime();
    for (const session of configStore.getDisciplineSessions()) {
      const occurrence = getDisciplineOccurrence(session, now);
      if (occurrence) {
        const expiry = new Date(occurrence.endsAt);
        expiry.setHours(24, 0, 0, 0);
        runtime.dismissed[occurrence.key] = expiry.getTime();
      }
    }
    configStore.saveDisciplineRuntime(runtime);
  }

  /** Editing a just-dismissed ritual must not create a new immediate lock. */
  preserveDismissalAfterEdit(session: DisciplineSession, now: number = Date.now()): void {
    const runtime = configStore.getDisciplineRuntime();
    const wasDismissed = Object.entries(runtime.dismissed).some(([key, end]) => key.startsWith(`${session.id}:`) && end > now);
    const occurrence = wasDismissed ? getDisciplineOccurrence(session, now) : null;
    if (!occurrence) return;
    const expiry = new Date(occurrence.endsAt);
    expiry.setHours(24, 0, 0, 0);
    runtime.dismissed[occurrence.key] = Math.max(runtime.dismissed[occurrence.key] ?? 0, expiry.getTime());
    configStore.saveDisciplineRuntime(runtime);
  }

  /** Return only dismissed occurrences whose scheduled window is still open. */
  getDismissedOccurrences(now: number = Date.now()): { sessionId: string; endsAt: number }[] {
    const { dismissed } = configStore.getDisciplineRuntime();
    return configStore.getDisciplineSessions().flatMap(session => {
      const occurrence = getDisciplineOccurrence(session, now);
      return occurrence && dismissed[occurrence.key] > now
        ? [{ sessionId: session.id, endsAt: occurrence.endsAt }] : [];
    });
  }

  /** Explicit user action: re-arm this occurrence without changing future ones. */
  startDismissedOccurrence(sessionId: string, now: number = Date.now()): void {
    if (this.isDisciplineActive()) throw new Error('Another Discipline session is already active.');
    const sessions = configStore.getDisciplineSessions();
    const session = sessions.find(item => item.id === sessionId);
    const occurrence = session && getDisciplineOccurrence(session, now);
    const runtime = configStore.getDisciplineRuntime();
    if (!occurrence || !(runtime.dismissed[occurrence.key] > now)) {
      throw new Error('This dismissed occurrence is no longer within its scheduled time.');
    }
    const dismissed = { ...runtime.dismissed };
    delete dismissed[occurrence.key];
    if (findDisciplineOccurrence(sessions, now, dismissed)?.session.id !== sessionId) {
      throw new Error('Another Discipline session has priority right now.');
    }
    configStore.saveDisciplineRuntime({ ...runtime, dismissed });
    this.checkDiscipline(now);
  }

  private stopManually(emergency: boolean): boolean {
    if (!this.state.isActive) return false;
    if (!emergency && this.state.isStrictMode && this.state.remainingMs > 0) {
      return false; // Cannot stop in strict mode
    }
    if (this.isDisciplineActive() && this.state.occurrenceKey) {
      const runtime = configStore.getDisciplineRuntime();
      runtime.dismissed[this.state.occurrenceKey] = Math.max(runtime.dismissed[this.state.occurrenceKey] ?? 0, this.state.endsAt!);
      configStore.saveDisciplineRuntime(runtime);
    }
    this.forceStop(emergency ? 'emergency' : 'manual');
    return true;
  }

  /**
   * Force stop (used when timer expires)
   */
  private forceStop(reason: string = 'manual'): void {
    const endedState = this.getState();
    const wasDiscipline = this.isDisciplineActive();
    logger.info('RestBlockService', 'Force stopping rest block');
    this.stopTicking();
    this.state = { ...INITIAL_REST_BLOCK_STATE };
    this.emit('stopped', endedState, reason);
    // Acknowledge completion only after the listener has durably resumed the
    // timer. A crash before this write can safely replay recovery on restart.
    if (wasDiscipline) {
      const runtime = configStore.getDisciplineRuntime();
      if (runtime.active?.occurrenceKey === endedState.occurrenceKey) {
        configStore.saveDisciplineRuntime({ ...runtime, active: null });
      }
    }
    this.emit('changed', this.state);
  }

  /**
   * Get current rest block state
   */
  getState(): RestBlockState {
    return { ...this.state };
  }

  /**
   * Check if rest block is currently active
   */
  isActive(): boolean {
    return this.state.isActive;
  }

  /**
   * Get remaining time in milliseconds
   */
  getRemainingMs(): number {
    return this.state.remainingMs;
  }

  /**
   * Get all saved presets (from ConfigStore)
   */
  getPresets(): RestBlockPreset[] {
    return configService.getRestBlockPresets();
  }

  /**
   * Save or update a preset (to ConfigStore)
   */
  savePreset(preset: RestBlockPreset): void {
    configService.saveRestBlockPreset(preset);
    this.emit('presetsChanged', this.getPresets());
  }

  /**
   * Delete a preset (from ConfigStore)
   */
  deletePreset(presetId: string): boolean {
    const deleted = configService.deleteRestBlockPreset(presetId);
    if (deleted) {
      this.emit('presetsChanged', this.getPresets());
    }
    return deleted;
  }

  /**
   * Internal tick to update remaining time
   * Emits 'tick' event on every update for overlay sync
   */
  private tick(): void {
    if (!this.state.isActive || !this.state.startedAt) {
      return;
    }

    if (this.isDisciplineActive()) {
      this.checkDiscipline();
      if (!this.isDisciplineActive()) return;
    }
    const elapsed = Date.now() - this.state.startedAt!;
    const remaining = Math.min(this.state.durationMs, Math.max(0, this.state.durationMs - elapsed));
    const prevRemaining = this.state.remainingMs;

    this.state.remainingMs = remaining;
    
    // Emit tick event for overlay sync - this is critical for long rest blocks
    this.emit('tick', this.state);
    
    // Log progress every minute for debugging
    const prevMinutes = Math.floor(prevRemaining / 60000);
    const currentMinutes = Math.floor(remaining / 60000);
    if (prevMinutes !== currentMinutes) {
      logger.debug('RestBlockService', 'Rest block progress', {
        name: this.state.name,
        remainingMinutes: currentMinutes,
        elapsedMs: elapsed,
      });
    }

    if (remaining <= 0) {
      // Rest block duration expired
      logger.info('RestBlockService', 'Rest block expired', { name: this.state.name });
      this.forceStop('expired');
      this.emit('expired');
    }
  }

  /**
   * Start the internal tick interval
   */
  private startTicking(): void {
    this.stopTicking();
    this.tickInterval = setInterval(() => this.tick(), 1000);
  }

  /**
   * Stop the internal tick interval
   */
  private stopTicking(): void {
    if (this.tickInterval) {
      clearInterval(this.tickInterval);
      this.tickInterval = null;
    }
  }
}

// Singleton instance
let restBlockServiceInstance: RestBlockService | null = null;

export function getRestBlockService(): RestBlockService {
  if (!restBlockServiceInstance) {
    restBlockServiceInstance = new RestBlockService();
  }
  return restBlockServiceInstance;
}

export default getRestBlockService;
