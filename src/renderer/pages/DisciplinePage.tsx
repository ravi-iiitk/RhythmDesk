import { useEffect, useState } from 'react';
import { v4 as uuidv4 } from 'uuid';
import { DisciplineSession, TimerTick } from '../../shared/types';
import { disciplineDuration, validateDisciplineSession } from '../../shared/discipline';
import { formatDuration } from '../../shared/timeUtils';
import { useSearchParams } from 'react-router-dom';

const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const displayTime = (time: string): string => {
  const [hour, minute] = time.split(':').map(Number);
  return `${hour % 12 || 12}:${String(minute).padStart(2, '0')} ${hour < 12 ? 'AM' : 'PM'}`;
};
const freshSession = (): DisciplineSession => ({
  id: uuidv4(), name: '', startTime: '22:00', endTime: '07:00',
  daysOfWeek: [], dates: [], enabled: true, mode: 'strict',
});

export default function DisciplinePage({ tick }: { tick: TimerTick | null }) {
  const [sessions, setSessions] = useState<DisciplineSession[]>([]);
  const [dismissed, setDismissed] = useState<{ sessionId: string; endsAt: number }[]>([]);
  const [draft, setDraft] = useState<DisciplineSession | null>(null);
  const [dateMode, setDateMode] = useState(false);
  const [date, setDate] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [searchParams, setSearchParams] = useSearchParams();
  const active = tick?.restBlock?.isActive && tick.restBlock.kind === 'discipline' ? tick.restBlock : null;
  const duration = draft ? disciplineDuration(draft.startTime, draft.endTime) : null;
  const durationText = duration ? [duration.minutes >= 60 ? `${Math.floor(duration.minutes / 60)} hr` : '', duration.minutes % 60 ? `${duration.minutes % 60} min` : ''].filter(Boolean).join(' ') : '';

  useEffect(() => {
    window.rhythmDesk.getDisciplineSessions().then(setSessions).catch(e => setError(String(e)));
    const refresh = () => window.rhythmDesk.getDismissedDiscipline().then(setDismissed).catch(e => setError(String(e)));
    void refresh();
    const timer = window.setInterval(refresh, 30000);
    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    const editId = searchParams.get('edit');
    const session = sessions.find(item => item.id === editId);
    if (!session) return;
    setDraft(structuredClone(session));
    setDateMode(!!session.dates?.length);
    setSearchParams({}, { replace: true });
  }, [sessions, searchParams, setSearchParams]);

  const update = (changes: Partial<DisciplineSession>) => setDraft(d => d ? { ...d, ...changes } : d);
  const save = async (session: DisciplineSession) => {
    setError('');
    setBusy(true);
    try {
      validateDisciplineSession(session);
      setSessions(await window.rhythmDesk.saveDisciplineSession(session));
      setDismissed(await window.rhythmDesk.getDismissedDiscipline());
      setDraft(null);
    } catch (e) { setError(e instanceof Error ? e.message : String(e)); }
    finally { setBusy(false); }
  };
  const startDismissed = async (id: string) => {
    setBusy(true);
    setError('');
    try {
      await window.rhythmDesk.startDismissedDiscipline(id);
      setDismissed(await window.rhythmDesk.getDismissedDiscipline());
    } catch (e) { setError(e instanceof Error ? e.message : String(e)); }
    finally { setBusy(false); }
  };
  const remove = async (id: string) => {
    setBusy(true);
    setError('');
    try { setSessions(await window.rhythmDesk.deleteDisciplineSession(id)); }
    catch (e) { setError(String(e)); }
    finally { setBusy(false); }
  };

  return <div className="page">
    <div className="page-header"><h1>Discipline</h1>
      <button className="btn btn-primary" disabled={!!active || busy} onClick={() => {
        setDraft(freshSession()); setDateMode(false); setDate(''); setError('');
      }}>Add Session</button>
    </div>
    <p className="text-muted">Protect time for sleep, family, or anything away from your laptop. These sessions run independently of work schedules and hold all work timers and reminders.</p>
    {error && <p role="alert" style={{ color: '#f87171' }}>{error}</p>}
    {active && <div className="card">
      <h2>{active.name}</h2><p>{formatDuration(active.remainingMs)} remaining · {active.isStrictMode ? 'Strict' : 'Non-strict'}</p>
      {active.isStrictMode ? <p>Available again at {new Date(active.endsAt!).toLocaleString()}.</p>
        : <button className="btn btn-secondary" onClick={() => window.rhythmDesk.stopRestBlock()}>End This Session Early</button>}
    </div>}
    {draft && <form className="card discipline-form" onSubmit={e => {
      e.preventDefault();
      if (dateMode && !draft.dates?.length) { setError('Add at least one date.'); return; }
      void save({ ...draft, dates: dateMode ? draft.dates : [] });
    }}>
      <h2>{sessions.some(s => s.id === draft.id) ? 'Edit session' : 'New session'}</h2>
      <label className="form-label">Activity name
        <input className="form-input" required maxLength={120} placeholder="Sleep, time with my wife…" value={draft.name} onChange={e => update({ name: e.target.value })} />
      </label>
      <div className="form-row">
        <label className="form-label">Start time<input className="form-input" type="time" required value={draft.startTime} onChange={e => update({ startTime: e.target.value })} /></label>
        <label className="form-label">End time<input className="form-input" type="time" required value={draft.endTime} onChange={e => update({ endTime: e.target.value })} /></label>
        <label className="form-label">Mode<select className="form-input" value={draft.mode} onChange={e => update({ mode: e.target.value as DisciplineSession['mode'] })}>
          <option value="strict">Strict</option><option value="non-strict">Non-strict</option>
        </select></label>
      </div>
      <p className="text-muted">{draft.mode === 'strict' ? 'Strict: the blocking screen stays until the end time. Emergency access is available for mistakes or emergencies.' : 'Non-strict: the blocking screen offers an End This Session Early button. Future occurrences remain scheduled.'}</p>
      {duration?.nextDay ? <div className="discipline-duration-warning discipline-next-day-warning" role="alert">
        <strong>⚠ This session ends the next day</strong>
        <p>It runs for {durationText}, from {displayTime(draft.startTime)} until {displayTime(draft.endTime)} the following day. Check AM and PM carefully.</p>
        <p>{draft.mode === 'strict' ? 'Strict mode blocks your laptop for this entire period unless you use emergency access.' : 'The session can be ended early in non-strict mode.'} Choose the days or dates on which the session starts.</p>
      </div> : duration && duration.minutes > 60 ? <div className="discipline-duration-warning" role="alert">
        <strong>⚠ Long Discipline session: {durationText}</strong>
        <p>Check the start and end times. {draft.mode === 'strict' ? 'Strict mode blocks your laptop for the full session unless you use emergency access.' : 'The session can be ended early in non-strict mode.'}</p>
      </div> : null}
      <label className="form-label">Repeat<select className="form-input" value={dateMode ? 'dates' : 'weekly'} onChange={e => setDateMode(e.target.value === 'dates')}>
        <option value="weekly">Every week</option><option value="dates">Specific dates</option>
      </select></label>
      {dateMode ? <div>
        <label className="form-label">Add date<input type="date" className="form-input" value={date} onChange={e => setDate(e.target.value)} /></label>
        <button className="btn btn-secondary" type="button" disabled={!date} onClick={() => { update({ dates: [...new Set([...(draft.dates ?? []), date])].sort() }); setDate(''); }}>Add Date</button>
        <div className="discipline-days">{draft.dates?.map(d => <button className="btn btn-secondary" type="button" key={d} aria-label={`Remove ${d}`} onClick={() => update({ dates: draft.dates?.filter(x => x !== d) })}>{d} ×</button>)}</div>
      </div> : <div>
        <div className="discipline-days">{DAYS.map((day, index) => <button key={day} type="button" aria-pressed={draft.daysOfWeek.includes(index)} className={`day-toggle ${draft.daysOfWeek.includes(index) ? 'selected' : ''}`} onClick={() => update({ daysOfWeek: draft.daysOfWeek.includes(index) ? draft.daysOfWeek.filter(d => d !== index) : [...draft.daysOfWeek, index].sort() })}>{day}</button>)}</div>
        <p className="text-muted">No days selected means every day.</p>
      </div>}
      <label><input type="checkbox" checked={draft.enabled} onChange={e => update({ enabled: e.target.checked })} /> Enabled</label>
      <p className="text-muted">Saving during a session’s time window normally starts it immediately. A previously dismissed occurrence stays dismissed; use Start this occurrence to restart it. During overlaps, the current session finishes first; otherwise strict sessions take priority.</p>
      <div className="discipline-days"><button className="btn btn-primary" disabled={busy || !!active}>Save Session</button><button className="btn btn-secondary" type="button" onClick={() => setDraft(null)}>Cancel</button></div>
    </form>}
    {!sessions.length && !draft && <div className="card"><h2>Make room for life away from the screen</h2><p>Add “Sleep” from 22:00 to 07:00, or set aside an evening with your family.</p></div>}
    {sessions.map(session => <div className="card" key={session.id}>
      <h2>{session.name} <small className="text-muted">· {session.mode === 'strict' ? 'Strict' : 'Non-strict'}{!session.enabled && ' · Disabled'}</small></h2>
      <p>{session.startTime} – {session.endTime}{session.endTime < session.startTime && ' (next day)'}</p>
      <p className="text-muted">{session.dates?.length ? session.dates.join(', ') : session.daysOfWeek.length ? session.daysOfWeek.map(d => DAYS[d]).join(', ') : 'Every day'}</p>
      {dismissed.some(item => item.sessionId === session.id) && <div className="discipline-dismissed-notice">
        <p>This occurrence was dismissed or ended early and will not restart automatically after editing.</p>
        <p>Starting it now will block the screen until {new Date(dismissed.find(item => item.sessionId === session.id)!.endsAt).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })}.</p>
        <button type="button" className="btn btn-primary" disabled={busy || !!active || !!draft} onClick={() => void startDismissed(session.id)}>Start this occurrence</button>
      </div>}
      <div className="discipline-days">
        <button className="btn btn-secondary" disabled={busy || !!active} onClick={() => { setDraft(structuredClone(session)); setDateMode(!!session.dates?.length); setError(''); }}>Edit</button>
        <button className="btn btn-secondary" disabled={busy || !!active} onClick={() => save({ ...session, enabled: !session.enabled })}>{session.enabled ? 'Disable' : 'Enable'}</button>
        <button className="btn btn-danger" disabled={busy || !!active} onClick={() => remove(session.id)}>Delete</button>
      </div>
    </div>)}
  </div>;
}
