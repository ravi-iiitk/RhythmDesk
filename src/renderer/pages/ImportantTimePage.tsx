import { useCallback, useEffect, useState } from 'react';
import type { CalendarEventView, PlannedAccess } from '../../shared/calendarAccess';

type CalendarStatus = Awaited<ReturnType<typeof window.rhythmDesk.googleCalendarStatus>>;
type AccountEvents = { email: string; events: CalendarEventView[] }[];

function timeRange(start: number, end: number): string {
  const date = new Date(start);
  const finish = new Date(end);
  const day = date.toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric' });
  const time = (value: Date) => value.toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' });
  const endDay = date.toDateString() === finish.toDateString() ? '' : `${finish.toLocaleDateString(undefined, { month: 'short', day: 'numeric' })} `;
  return `${day} · ${time(date)} – ${endDay}${time(finish)}`;
}

export default function ImportantTimePage() {
  const [status, setStatus] = useState<CalendarStatus>({ configured: false, accounts: [] });
  const [accounts, setAccounts] = useState<AccountEvents>([]);
  const [planned, setPlanned] = useState<PlannedAccess[]>([]);
  const [reason, setReason] = useState<PlannedAccess['reason']>('Interview');
  const [start, setStart] = useState('');
  const [end, setEnd] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [loading, setLoading] = useState(true);

  const load = useCallback(async () => {
    const [calendar, events, commitments] = await Promise.all([
      window.rhythmDesk.googleCalendarStatus(), window.rhythmDesk.googleCalendarEvents(), window.rhythmDesk.getPlannedAccess(),
    ]);
    setStatus(calendar); setAccounts(events); setPlanned(commitments.windows);
  }, []);
  useEffect(() => {
    void load().catch(() => setMessage('Could not load Important Time.')).finally(() => setLoading(false));
    const timer = setInterval(() => { void load().catch(() => setMessage('Could not refresh Important Time.')); }, 15000);
    return () => clearInterval(timer);
  }, [load]);

  const action = async (work: () => Promise<unknown>) => {
    setBusy(true); setMessage('');
    try { await work(); await load(); }
    catch (error) { setMessage(error instanceof Error ? error.message : 'Could not complete the action.'); }
    finally { setBusy(false); }
  };

  return <div className="page important-page">
    <header className="important-heading"><div><h1>Important Time</h1><p className="text-muted">Plan commitments and see synced calendar events by account.</p></div></header>
    {message && <div className="important-alert" role="alert">{message}</div>}
    <section className="card important-card" aria-labelledby="planned-heading">
      <div className="important-section-heading"><div><h2 id="planned-heading">Plan today</h2><p className="text-muted">Add a commitment before a strict session starts. Access is available only for its scheduled time.</p></div></div>
      <div className="important-form">
        <label>Commitment<select className="form-input" value={reason} onChange={event => setReason(event.target.value as PlannedAccess['reason'])}><option>Interview</option><option>Important Call</option><option>Timed Assignment</option></select></label>
        <label>Start<input className="form-input" type="datetime-local" value={start} onChange={event => setStart(event.target.value)} /></label>
        <label>End<input className="form-input" type="datetime-local" value={end} onChange={event => setEnd(event.target.value)} /></label>
        <button className="btn btn-primary" disabled={busy || !start || !end} onClick={() => void action(async () => { await window.rhythmDesk.addPlannedAccess(reason, new Date(start).getTime(), new Date(end).getTime()); setStart(''); setEnd(''); })}>Add commitment</button>
      </div>
      {planned.length ? <div className="important-list">{planned.map(item => <div className="important-row" key={item.id}><div><strong>{item.reason}</strong><span>{timeRange(item.start, item.end)}</span></div><button className="btn btn-secondary" disabled={busy} onClick={() => void action(() => window.rhythmDesk.removePlannedAccess(item.id))}>Remove</button></div>)}</div> : <p className="important-empty">No upcoming commitments planned for today.</p>}
    </section>
    <section className="card important-card" aria-labelledby="calendar-heading">
      <div className="important-section-heading"><div><h2 id="calendar-heading">Google Calendar</h2><p className="text-muted">Timed Busy events from selected calendars provide access during the event. Sync runs every five minutes.</p></div><div className="important-actions"><button className="btn btn-secondary" disabled={busy || !status.accounts.length} onClick={() => void action(() => window.rhythmDesk.googleCalendarRefresh())}>Sync now</button><button className="btn btn-primary" disabled={busy || !status.configured} onClick={() => void action(() => window.rhythmDesk.googleCalendarConnect())}>Connect account</button></div></div>
      <div className="important-client"><span>{status.configured ? 'OAuth client saved securely on this computer.' : 'Choose a Desktop OAuth client JSON once to connect your accounts.'}</span><button className="btn btn-secondary" disabled={busy} onClick={() => void action(() => window.rhythmDesk.googleCalendarChooseClient())}>{status.configured ? 'Change client' : 'Choose client JSON'}</button></div>
      {busy && <p className="text-muted">If signing in, finish Google consent in your browser within 15 minutes.</p>}
      {!loading && !status.accounts.length && <p className="important-empty">No Google accounts connected yet.</p>}
      {status.accounts.map((account, index) => {
        const events = accounts.find(item => item.email === account.email)?.events ?? [];
        return <div className={`important-account important-account-color-${index % 6}`} key={account.email}>
          <div className="important-account-heading"><div><h3>{account.email}</h3><p className={account.error ? 'important-error' : 'text-muted'}>{account.error ? `Sync error: ${account.error}${account.lastSyncedAt ? ' · Showing last successful sync.' : ''}` : account.lastSyncedAt ? `Synced ${new Date(account.lastSyncedAt).toLocaleString()}` : 'Not synced yet'}</p></div><button className="btn btn-secondary" disabled={busy} onClick={() => void action(() => window.rhythmDesk.googleCalendarDisconnect(account.email))}>Disconnect</button></div>
          {events.length ? <div className="important-list important-events">{events.map(event => <div className="important-row" key={event.id}><div><strong>{event.title}</strong><span>{event.allDay ? `All day · ${new Date(event.start).toLocaleDateString(undefined, { timeZone: 'UTC', weekday: 'short', month: 'short', day: 'numeric' })}` : timeRange(event.start, event.end)}</span></div><span className="important-badge">{event.accessEligible ? 'Access' : 'No access'}</span></div>)}</div> : <p className="important-empty">{account.lastSyncedAt ? 'No upcoming events in the synced window.' : 'Events will appear here after a successful sync.'}</p>}
        </div>;
      })}
      <p className="important-footnote">Shows ongoing and upcoming events in the current sync window (about the next two days). Free, declined, cancelled and all-day events do not provide access.</p>
    </section>
  </div>;
}
