import { EventEmitter } from 'events';
import { configStore } from './configService';
import { ImportantInterruption } from '../shared/types';
import { logInterruption } from './activityLogService';

class ImportantInterruptionService extends EventEmitter {
  get(): ImportantInterruption | null {
    const value = configStore.getImportantInterruption();
    return value && Number.isFinite(value.endsAt) && value.endsAt > Date.now() ? value : null;
  }

  start(reason: ImportantInterruption['reason'], minutes: number): ImportantInterruption {
    if (!['Interview', 'Important Call', 'Timed Assignment'].includes(reason)
      || !Number.isInteger(minutes) || minutes < 1 || minutes > 240) throw new Error('Choose a reason and a duration from 1 to 240 minutes.');
    if (this.get()) throw new Error('An interruption is already active.');
    const startedAt = Date.now();
    const value = { reason, startedAt, endsAt: startedAt + minutes * 60000 };
    configStore.setImportantInterruption(value);
    logInterruption(reason, minutes * 60000, true);
    this.emit('started', value);
    return value;
  }

  startWindow(endsAt: number, reason: ImportantInterruption['reason'], pausedByAccess: boolean, pausedScheduleId: string | null): ImportantInterruption {
    const startedAt = Date.now();
    if (!Number.isFinite(endsAt) || endsAt <= startedAt || this.get()) throw new Error('No active commitment window.');
    const value: ImportantInterruption = { reason, startedAt, endsAt, source: 'calendar-or-planned', pausedByAccess, pausedScheduleId };
    configStore.setImportantInterruption(value);
    logInterruption(reason, endsAt - startedAt, true);
    this.emit('started', value);
    return value;
  }

  updateWindow(endsAt: number): void {
    const saved = configStore.getImportantInterruption();
    if (saved?.source !== 'calendar-or-planned' || !Number.isFinite(endsAt) || endsAt <= Date.now() || saved.endsAt === endsAt) return;
    configStore.setImportantInterruption({ ...saved, endsAt });
  }

  claimPausedTimer(scheduleId: string | null): void {
    const saved = configStore.getImportantInterruption();
    if (saved?.source !== 'calendar-or-planned' || saved.pausedByAccess) return;
    configStore.setImportantInterruption({ ...saved, pausedByAccess: true, pausedScheduleId: scheduleId });
  }

  end(): void {
    const saved = configStore.getImportantInterruption();
    if (!saved) return;
    configStore.setImportantInterruption(null);
    logInterruption(saved.reason, Math.max(0, Date.now() - saved.startedAt), false);
    this.emit('ended', saved);
  }

  expireIfNeeded(): void {
    const saved = configStore.getImportantInterruption();
    if (saved && (!Number.isFinite(saved.endsAt) || saved.endsAt <= Date.now())) this.end();
  }
}

export const importantInterruption = new ImportantInterruptionService();
