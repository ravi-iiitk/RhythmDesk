const assert = require('node:assert/strict');
const { calendarAccessWindows, activeCalendarAccessWindow, combineAccessWindows } = require('../dist/main/shared/calendarAccess');

const event = (id, start, end, extra = {}) => ({
  id, start: { dateTime: `2026-12-07T${start}:00Z` }, end: { dateTime: `2026-12-07T${end}:00Z` }, ...extra,
});
const events = [
  event('a', '09:00', '10:00', { summary: 'Interview' }),
  event('b', '09:30', '11:00', { hangoutLink: 'https://meet.google.com/example' }),
  event('c', '12:00', '13:00', { transparency: 'transparent' }),
  event('d', '12:00', '13:00', { status: 'cancelled' }),
  event('e', '12:00', '13:00', { attendees: [{ self: true, responseStatus: 'declined' }] }),
  { id: 'all-day', start: { date: '2026-12-07' }, end: { date: '2026-12-08' } },
  { id: 'missing-zone', start: { dateTime: '2026-12-07T12:00:00' }, end: { dateTime: '2026-12-07T13:00:00' } },
];
const windows = calendarAccessWindows(events, 'busy');
assert.equal(windows.length, 1);
assert.equal(windows[0].end - windows[0].start, 2 * 60 * 60 * 1000);
assert.deepEqual(windows[0].eventIds, ['a', 'b']);
assert.equal(activeCalendarAccessWindow(windows, windows[0].start - 1), null);
assert.equal(activeCalendarAccessWindow(windows, windows[0].start), windows[0]);
assert.equal(activeCalendarAccessWindow(windows, windows[0].end - 1), windows[0]);
assert.equal(activeCalendarAccessWindow(windows, windows[0].end), null);
assert.equal(activeCalendarAccessWindow(windows, NaN), null);
const combined = combineAccessWindows(windows, [{ id: 'assignment', reason: 'Timed Assignment', start: windows[0].end - 60_000, end: windows[0].end + 600_000 }]);
assert.equal(combined.length, 1);
assert.equal(combined[0].end, windows[0].end + 600_000);
assert.equal(activeCalendarAccessWindow(combined, windows[0].end).eventIds.includes('planned:assignment'), true);
assert.deepEqual(calendarAccessWindows(events, 'video').map(w => w.eventIds), [['b']]);
assert.deepEqual(calendarAccessWindows(events, 'matching-title').map(w => w.eventIds), [['a']]);
assert.deepEqual(calendarAccessWindows([], 'busy'), []);
console.log('Calendar event selection and overlapping windows passed');
