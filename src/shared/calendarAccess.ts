/** Timed events marked free do not provide automatic access. */
export interface CalendarAccessEvent {
  id: string;
  status?: string;
  transparency?: string;
  summary?: string;
  hangoutLink?: string;
  conferenceData?: { entryPoints?: Array<{ entryPointType?: string; uri?: string }> };
  attendees?: Array<{ self?: boolean; responseStatus?: string }>;
  start?: { dateTime?: string; date?: string };
  end?: { dateTime?: string; date?: string };
}

export type CalendarAccessPolicy = 'busy' | 'video' | 'matching-title';

export interface CalendarAccessWindow {
  start: number;
  end: number;
  eventIds: string[];
}

export interface PlannedAccess {
  id: string;
  reason: 'Interview' | 'Important Call' | 'Timed Assignment';
  start: number;
  end: number;
}

export interface CalendarEventView {
  id: string;
  title: string;
  start: number;
  end: number;
  accessEligible: boolean;
  allDay: boolean;
}

/** Combine user-planned and calendar windows so overlaps never briefly relock. */
export function combineAccessWindows(calendar: CalendarAccessWindow[], planned: PlannedAccess[]): CalendarAccessWindow[] {
  const all = [...calendar.map(window => ({ ...window, eventIds: [...window.eventIds] })),
    ...planned.filter(window => Number.isFinite(window.start) && Number.isFinite(window.end) && window.end > window.start)
      .map(window => ({ start: window.start, end: window.end, eventIds: [`planned:${window.id}`] }))];
  all.sort((a, b) => a.start - b.start || a.end - b.end);
  const merged: CalendarAccessWindow[] = [];
  for (const window of all) {
    const last = merged[merged.length - 1];
    if (last && window.start <= last.end) { last.end = Math.max(last.end, window.end); last.eventIds.push(...window.eventIds); }
    else merged.push(window);
  }
  return merged;
}

/** End is exclusive: access stops exactly when the last overlapping event ends. */
export function activeCalendarAccessWindow(windows: CalendarAccessWindow[], now: number): CalendarAccessWindow | null {
  if (!Number.isFinite(now)) return null;
  return windows.find(window => window.start <= now && now < window.end) ?? null;
}

/** Convert confirmed, accepted timed events to merged access windows. */
export function calendarAccessWindows(events: CalendarAccessEvent[], policy: CalendarAccessPolicy): CalendarAccessWindow[] {
  const windows: CalendarAccessWindow[] = [];
  for (const event of events) {
    if (!event.id || event.status === 'cancelled' || event.transparency === 'transparent'
      || event.attendees?.some(attendee => attendee.self && attendee.responseStatus === 'declined')) continue;
    const startText = event.start?.dateTime ?? '';
    const endText = event.end?.dateTime ?? '';
    // Never interpret an offset-free calendar time in the laptop's timezone.
    if (!/(?:Z|[+-]\d{2}:\d{2})$/i.test(startText) || !/(?:Z|[+-]\d{2}:\d{2})$/i.test(endText)) continue;
    const start = Date.parse(startText);
    const end = Date.parse(endText);
    if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) continue;
    if (policy === 'video' && !event.hangoutLink && !event.conferenceData?.entryPoints?.some(entry => entry.entryPointType === 'video' && entry.uri)) continue;
    if (policy === 'matching-title' && !/\b(meeting|interview|call|assignment)\b/i.test(event.summary ?? '')) continue;
    windows.push({ start, end, eventIds: [event.id] });
  }
  windows.sort((a, b) => a.start - b.start || a.end - b.end);
  const merged: CalendarAccessWindow[] = [];
  for (const window of windows) {
    const last = merged[merged.length - 1];
    if (last && window.start <= last.end) {
      last.end = Math.max(last.end, window.end);
      last.eventIds.push(...window.eventIds);
    } else merged.push(window);
  }
  return merged;
}
