import Store from 'electron-store';
import { randomUUID } from 'crypto';
import { PlannedAccess } from '../shared/calendarAccess';

interface PlannedAccessStore { windows: PlannedAccess[]; promptedDate: string | null }

/** Local, user-entered commitments for the current day. */
export class PlannedAccessService {
  private readonly store = new Store<PlannedAccessStore>({ name: 'planned-access', defaults: { windows: [], promptedDate: null } });

  list(now = Date.now()): PlannedAccess[] {
    return (this.store.get('windows') ?? []).filter(window => Number.isFinite(window.end) && window.end > now);
  }

  add(reason: PlannedAccess['reason'], start: number, end: number, now = Date.now()): PlannedAccess {
    if (!['Interview', 'Important Call', 'Timed Assignment'].includes(reason) || !Number.isFinite(start) || !Number.isFinite(end) || end <= start || end <= now) {
      throw new Error('Choose a valid reason and an end time after the start.');
    }
    const dayEnd = new Date(now); dayEnd.setHours(24, 0, 0, 0);
    if (start >= dayEnd.getTime() || start < new Date(now).setHours(0, 0, 0, 0)) {
      throw new Error('Enter a commitment that starts today.');
    }
    const value = { id: randomUUID(), reason, start, end };
    this.store.set('windows', [...this.list(now), value]);
    return value;
  }

  remove(id: string): void { this.store.set('windows', this.list().filter(window => window.id !== id)); }
  promptedDate(): string | null { return this.store.get('promptedDate') ?? null; }
  markPrompted(date: string): void { this.store.set('promptedDate', date); }
}

export const plannedAccess = new PlannedAccessService();
