import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';

function localDay(now = new Date()): string {
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
}

/** Remind the user once per day; planning itself lives on Important Time. */
export default function DailyAccessCheckIn() {
  const navigate = useNavigate();
  const [visible, setVisible] = useState(false);
  const [error, setError] = useState('');
  const [today, setToday] = useState(localDay);

  useEffect(() => {
    let active = true;
    void window.rhythmDesk.getPlannedAccess().then(state => {
      if (active) setVisible(state.promptedDate !== today);
    }).catch(() => { if (active) setError('Could not load today’s check-in.'); });
    return () => { active = false; };
  }, [today]);
  useEffect(() => {
    const timer = setInterval(() => setToday(localDay()), 60_000);
    return () => clearInterval(timer);
  }, []);

  const dismiss = async (plan: boolean) => {
    try {
      await window.rhythmDesk.markPlannedAccessPrompted(today);
      setVisible(false);
      if (plan) navigate('/important-time');
    } catch { setError('Could not save your check-in.'); }
  };
  if (!visible) return null;
  return <div role="dialog" aria-modal="true" aria-label="Plan important commitments" className="important-dialog-backdrop">
    <div className="card important-dialog">
      <h2>Any important commitments today?</h2>
      <p>Plan an interview, important call, or timed assignment in Important Time. Connected Google Calendar events are handled automatically.</p>
      {error && <p role="alert">{error}</p>}
      <div className="important-actions"><button className="btn btn-primary" onClick={() => void dismiss(true)}>Plan important time</button><button className="btn btn-secondary" onClick={() => void dismiss(false)}>Not now</button></div>
    </div>
  </div>;
}
