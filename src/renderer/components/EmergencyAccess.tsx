import { FormEvent, useEffect, useState } from 'react';
import { EMERGENCY_QUESTION_COUNT } from '../../shared/emergencyMath';

const HISTORY_KEY = 'rhythmdesk-emergency-math-history';
const HISTORY_LIMIT = 300;

/** Require a deliberate challenge before ending a locked occurrence. */
export default function EmergencyAccess({ editable = true }: { editable?: boolean }) {
  const [open, setOpen] = useState(false);
  const [prompt, setPrompt] = useState('');
  const [index, setIndex] = useState(0);
  const [complete, setComplete] = useState(false);
  const [busy, setBusy] = useState(false);
  const [deadline, setDeadline] = useState(0);
  const [remainingMs, setRemainingMs] = useState(0);
  const [expired, setExpired] = useState(false);
  const [answer, setAnswer] = useState('');
  const [error, setError] = useState('');

  useEffect(() => {
    if (!open || complete || expired || !deadline) return;
    const update = () => {
      const remaining = Math.max(0, deadline - Date.now());
      setRemainingMs(remaining);
      if (remaining === 0) setExpired(true);
    };
    update();
    const timer = setInterval(update, 250);
    return () => clearInterval(timer);
  }, [open, complete, expired, deadline]);

  const remember = (question: string) => {
    try {
      const history: unknown = JSON.parse(localStorage.getItem(HISTORY_KEY) || '[]');
      const previous = Array.isArray(history) ? history.filter((item): item is string => typeof item === 'string') : [];
      localStorage.setItem(HISTORY_KEY, JSON.stringify([...previous, question].slice(-HISTORY_LIMIT)));
    } catch { /* Repetition avoidance is best effort. */ }
  };
  const begin = async () => {
    let previous: string[] = [];
    try {
      const saved: unknown = JSON.parse(localStorage.getItem(HISTORY_KEY) || '[]');
      if (Array.isArray(saved)) previous = saved.filter((value): value is string => typeof value === 'string').slice(-HISTORY_LIMIT);
    } catch { /* Storage can be unavailable; the challenge still works. */ }
    try {
      const challenge = await window.rhythmDesk.beginEmergencyChallenge(previous);
      setPrompt(challenge.prompt);
      remember(challenge.prompt);
      setIndex(0);
      setComplete(false);
      setExpired(false);
      setRemainingMs(challenge.timeLimitMs);
      setDeadline(Date.now() + challenge.timeLimitMs);
      setAnswer('');
      setError('');
      setOpen(true);
    } catch {
      setError('Could not create a challenge. Please try again.');
    }
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (busy || expired) return;
    const normalized = answer.trim().replace(/,/g, '');
    if (!/^\d+$/.test(normalized)) {
      setError('Enter a whole-number answer.');
    } else {
      setBusy(true);
      try {
        const result = await window.rhythmDesk.answerEmergencyChallenge(Number(normalized));
        if (result.expired) { setExpired(true); setError(''); }
        else if (!result.correct) setError('That answer is not correct. Try again.');
        else {
          setIndex(result.index); setComplete(result.complete); setAnswer(''); setError('');
          if (result.prompt) { setPrompt(result.prompt); remember(result.prompt); }
        }
      } catch { setError('Could not check the answer. Please try again.'); }
      finally { setBusy(false); }
    }
  };
  const release = async (edit: boolean) => {
    try {
      const result = await window.rhythmDesk.emergencyAccess(edit);
      if (!result.released) setError('No active locked session was found.');
    } catch {
      setError('Could not end the session. Please try again.');
    }
  };
  const close = () => { void window.rhythmDesk.cancelEmergencyChallenge().catch(() => {}); setOpen(false); setPrompt(''); setAnswer(''); setError(''); setComplete(false); setExpired(false); setDeadline(0); };
  if (!open) return <>
    <button type="button" className="emergency-access-link" onClick={() => void begin()}>Emergency access</button>
    {error && <div className="emergency-generation-error" role="alert">{error}</div>}
  </>;
  const ready = complete;
  return <div className="emergency-access" role="region" aria-label="Emergency access">
    <strong>Emergency access</strong>
    <p>Answer {EMERGENCY_QUESTION_COUNT} questions within 10 minutes to unlock. Active overlapping sessions will end; future sessions remain scheduled. The activity timer will pause.</p>
    {!ready && !expired && <div className="emergency-time-left">Time left: {Math.floor(Math.ceil(remainingMs / 1000) / 60)}:{String(Math.ceil(remainingMs / 1000) % 60).padStart(2, '0')}</div>}
    {expired ? <div className="emergency-actions"><span>Time is up. Start a fresh set of 20 questions.</span><button type="button" className="btn btn-primary" onClick={() => void begin()}>Start new challenge</button></div> : !ready ? <form onSubmit={event => void submit(event)} className="emergency-challenge">
      <div className="emergency-question-progress">Question {index + 1} of {EMERGENCY_QUESTION_COUNT}</div>
      <p className="emergency-question">{prompt}</p>
      <p>Multiply first, then add and subtract from left to right.</p>
      <div className="emergency-answer-row">
        <label htmlFor="emergency-answer" className="emergency-answer-label">Your answer</label>
        <input id="emergency-answer" type="text" inputMode="numeric" autoComplete="off" value={answer} onChange={event => { setAnswer(event.target.value); setError(''); }} autoFocus />
        <button type="submit" className="btn btn-primary" disabled={busy}>Check answer</button>
      </div>
    </form> : <div className="emergency-actions">
      <button type="button" className="btn btn-secondary" onClick={() => void release(false)}>End this occurrence</button>
      <button type="button" className="btn btn-primary" onClick={() => void release(true)}>{editable ? 'End and edit' : 'End and open dashboard'}</button>
    </div>}
    {error && <p role="alert">{error}</p>}
    <button type="button" className="emergency-cancel" onClick={close}>Cancel</button>
  </div>;
}
