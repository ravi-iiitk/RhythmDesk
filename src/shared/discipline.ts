import { DisciplineSession } from './types';

const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
/** Clock-time duration for the editor; actual durations can vary across DST changes. */
export function disciplineDuration(start: string, end: string): { minutes: number; nextDay: boolean } | null {
  if (!TIME.test(start) || !TIME.test(end) || start === end) return null;
  const [startHour, startMinute] = start.split(':').map(Number);
  const [endHour, endMinute] = end.split(':').map(Number);
  const nextDay = end < start;
  return { minutes: endHour * 60 + endMinute - startHour * 60 - startMinute + (nextDay ? 1440 : 0), nextDay };
}
export function validateDisciplineSession(session: DisciplineSession): void {
  if (!session || typeof session.id !== 'string' || !session.id.trim()
    || typeof session.name !== 'string' || !session.name.trim() || session.name.length > 120
    || !TIME.test(session.startTime) || !TIME.test(session.endTime)
    || session.startTime === session.endTime
    || !['strict', 'non-strict'].includes(session.mode)
    || typeof session.enabled !== 'boolean'
    || !Array.isArray(session.daysOfWeek)
    || session.daysOfWeek.some(day => !Number.isInteger(day) || day < 0 || day > 6)
    || (session.dates !== undefined && (!Array.isArray(session.dates)
      || session.dates.some(date => typeof date !== 'string' || !DATE.test(date)
        || localDateKey(new Date(`${date}T12:00:00`)) !== date)))) {
    throw new Error('Enter an activity name, valid start/end times, days or dates, and a mode. Start and end must differ.');
  }
}

export function localDateKey(date: Date): string {
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

export interface DisciplineOccurrence {
  session: DisciplineSession;
  key: string;
  startsAt: number;
  endsAt: number;
}

// Construct local calendar boundaries instead of adding 24 hours: overnight
// occurrences continue to use the correct local clock across DST changes.
export function getDisciplineOccurrence(session: DisciplineSession, now: number): DisciplineOccurrence | null {
  if (!session.enabled) return null;
  try { validateDisciplineSession(session); } catch { return null; }
  for (const offset of [0, -1]) {
    const start = new Date(now);
    start.setDate(start.getDate() + offset);
    const dayKey = localDateKey(start);
    if (session.dates?.length ? !session.dates.includes(dayKey)
      : session.daysOfWeek.length > 0 && !session.daysOfWeek.includes(start.getDay())) continue;
    const [sh, sm] = session.startTime.split(':').map(Number);
    const [eh, em] = session.endTime.split(':').map(Number);
    start.setHours(sh, sm, 0, 0);
    const end = new Date(start);
    if (session.endTime < session.startTime) end.setDate(end.getDate() + 1);
    end.setHours(eh, em, 0, 0);
    if (start.getTime() <= now && now < end.getTime()) {
      return { session, key: `${session.id}:${dayKey}`, startsAt: start.getTime(), endsAt: end.getTime() };
    }
  }
  return null;
}

export function findDisciplineOccurrence(sessions: DisciplineSession[], now: number, dismissed: Record<string, number>): DisciplineOccurrence | null {
  const active = sessions.flatMap(session => {
    const occurrence = getDisciplineOccurrence(session, now);
    return occurrence && !(dismissed[occurrence.key] > now) ? [occurrence] : [];
  });
  // Deterministic overlap handling: strict first, then earliest start, then id.
  active.sort((a, b) => Number(b.session.mode === 'strict') - Number(a.session.mode === 'strict')
    || a.startsAt - b.startsAt || a.session.id.localeCompare(b.session.id));
  return active[0] ?? null;
}
