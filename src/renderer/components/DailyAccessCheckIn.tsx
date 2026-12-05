import { useEffect, useState } from 'react';
import type { PlannedAccess } from '../../shared/calendarAccess';

function localDay(now = new Date()): string {
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
}

/** Daily planning only; it cannot be opened from a locked overlay. */
export default function DailyAccessCheckIn() {
  const [visible, setVisible] = useState(false);
  const [windows, setWindows] = useState<PlannedAccess[]>([]);
  const [reason, setReason] = useState<PlannedAccess['reason']>('Interview');
  const [start, setStart] = useState('');
  const [end, setEnd] = useState('');
  const [error, setError] = useState('');
  const [today, setToday] = useState(localDay);

  useEffect(() => {
    let active = true;
    void window.rhythmDesk.getPlannedAccess().then(state => {
      if (!active) return;
      setWindows(state.windows);
      setVisible(state.promptedDate !== today);
    }).catch(() => { if (active) setError('Could not load today’s commitments.'); });
    return () => { active = false; };
  }, [today]);

  useEffect(() => {
    const timer = setInterval(() => setToday(localDay()), 60_000);
    return () => clearInterval(timer);
  }, []);

  const refresh = async () => setWindows((await window.rhythmDesk.getPlannedAccess()).windows);
  const add = async () => {
    try {
      setError('');
      await window.rhythmDesk.addPlannedAccess(reason, new Date(start).getTime(), new Date(end).getTime());
      await refresh();
      setStart(''); setEnd('');
    } catch (e) { setError(e instanceof Error ? e.message : 'Could not save the commitment.'); }
  };
  const close = async () => {
    try { await window.rhythmDesk.markPlannedAccessPrompted(today); setVisible(false); }
    catch { setError('Could not save your check-in.'); }
  };
  if (!visible) return <button className="btn btn-secondary" style={{ marginBottom: '0.75rem' }} onClick={() => { setError(''); setVisible(true); }}>Plan important time</button>;
  return <div role="dialog" aria-modal="true" aria-label="Plan important commitments" style={{ position: 'fixed', inset: 0, zIndex: 9000, background: 'rgba(0,0,0,.65)', display: 'flex', alignItems: 'center', justifyContent: 'center', padding: '1rem' }}>
    <div className="card" style={{ width: 'min(620px, 100%)', maxHeight: '90vh', overflow: 'auto' }}>
      <h2>Any important commitments today?</h2>
      <p>Plan an interview, important call, or timed assignment. Access is available only during the time you enter. Connected Google Calendar events are handled separately.</p>
      <div className="form-group"><label className="form-label">Commitment</label><select className="form-input" value={reason} onChange={event => setReason(event.target.value as PlannedAccess['reason'])}><option>Interview</option><option>Important Call</option><option>Timed Assignment</option></select></div>
      <div className="form-group"><label className="form-label">Start</label><input className="form-input" type="datetime-local" value={start} onChange={event => setStart(event.target.value)} /></div>
      <div className="form-group"><label className="form-label">End</label><input className="form-input" type="datetime-local" value={end} onChange={event => setEnd(event.target.value)} /></div>
      <button className="btn btn-secondary" onClick={() => void add()}>Add commitment</button>
      {windows.map(item => <div key={item.id} style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', alignItems: 'center', marginTop: '0.75rem' }}><span>{item.reason}: {new Date(item.start).toLocaleString()} – {new Date(item.end).toLocaleString()}</span><button className="btn btn-secondary" onClick={() => void window.rhythmDesk.removePlannedAccess(item.id).then(refresh).catch(() => setError('Could not remove the commitment.'))}>Remove</button></div>)}
      {error && <p role="alert">{error}</p>}
      <div style={{ marginTop: '1rem' }}><button className="btn btn-primary" onClick={() => void close()}>Done</button></div>
    </div>
  </div>;
}
