import { useEffect, useState } from 'react';

type RemoteStatus = { running: boolean; host: string | null; devices: { id: string; name: string }[] };

export function RemoteAccessSettings() {
  const [addresses, setAddresses] = useState<string[]>([]);
  const [selected, setSelected] = useState('');
  const [status, setStatus] = useState<RemoteStatus>({ running: false, host: null, devices: [] });
  const [invite, setInvite] = useState<{ code: string; expiresAt: number } | null>(null);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const refresh = async () => {
    const [available, current] = await Promise.all([window.rhythmDesk.remoteAddresses(), window.rhythmDesk.remoteStatus()]);
    setAddresses(available); setSelected(old => available.includes(old) ? old : available[0] ?? ''); setStatus(current);
  };
  useEffect(() => {
    void refresh().catch(() => setError('Laptop remote settings are unavailable.'));
    const timer = window.setInterval(() => { void refresh().catch(() => {}); }, 5000);
    return () => window.clearInterval(timer);
  }, []);
  useEffect(() => {
    if (!invite) return;
    const timer = window.setTimeout(() => setInvite(null), Math.max(0, invite.expiresAt - Date.now()));
    return () => window.clearTimeout(timer);
  }, [invite]);
  const run = async (action: () => Promise<void>) => {
    setBusy(true); setError('');
    try { await action(); } catch (e) { setError(e instanceof Error ? e.message : 'Laptop remote action failed.'); }
    finally { setBusy(false); }
  };
  return <div className="card">
    <div className="card-header"><span className="card-title">Phone remote (experimental)</span></div>
    <p>Allow a paired phone on your private network to view the current activity and request supported controls. Strict activity rules still apply.</p>
    {!status.running ? <div>
      <label>Private network address <select value={selected} onChange={event => setSelected(event.target.value)}>{addresses.map(address => <option key={address} value={address}>{address}</option>)}</select></label>
      <button disabled={busy || !selected} onClick={() => void run(async () => setStatus(await window.rhythmDesk.remoteStart(selected)))}>Start remote access</button>
      {!addresses.length && <p>No private network address is available.</p>}
    </div> : <div>
      <p>Listening on {status.host}. Remote access stops when the app exits.</p>
      <button disabled={busy} onClick={() => void run(async () => setInvite(await window.rhythmDesk.remoteInvite()))}>Create pairing code</button>{' '}
      <button disabled={busy} onClick={() => void run(async () => { setStatus(await window.rhythmDesk.remoteStop()); setInvite(null); })}>Stop remote access</button>
      {invite && <div><p>Enter this secret code on the phone within two minutes. Share it only with your own phone.</p><textarea readOnly value={invite.code} rows={4} style={{ width: '100%' }} onFocus={event => event.currentTarget.select()} /></div>}
      {status.devices.map(device => <div key={device.id}>{device.name} <button disabled={busy} onClick={() => void run(async () => setStatus(await window.rhythmDesk.remoteRevoke(device.id)))}>Revoke</button></div>)}
    </div>}
    {error && <p role="alert">{error}</p>}
  </div>;
}
