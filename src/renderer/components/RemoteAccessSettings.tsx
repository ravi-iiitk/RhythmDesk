import { useEffect, useState } from 'react';
import QRCode from 'qrcode';

type RemoteStatus = { running: boolean; host: string | null; devices: { id: string; name: string }[] };

export function RemoteAccessSettings() {
  const [addresses, setAddresses] = useState<string[]>([]);
  const [selected, setSelected] = useState('');
  const [status, setStatus] = useState<RemoteStatus>({ running: false, host: null, devices: [] });
  const [invite, setInvite] = useState<{ code: string; expiresAt: number } | null>(null);
  const [error, setError] = useState('');
  const [qr, setQr] = useState('');
  const [now, setNow] = useState(Date.now());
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
  useEffect(() => {
    let active = true;
    setQr('');
    if (invite) void QRCode.toDataURL(invite.code, { errorCorrectionLevel: 'M', margin: 4, width: 360 }).then(image => { if (active) setQr(image); }).catch(() => { if (active) setError('Could not generate QR code. Use the manual code below.'); });
    return () => { active = false; };
  }, [invite]);
  useEffect(() => {
    if (!invite) return;
    setNow(Date.now());
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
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
      <div className="form-group"><label className="form-label" htmlFor="remote-address">Private network address</label><select id="remote-address" className="form-input" style={{ maxWidth: 300 }} value={selected} onChange={event => setSelected(event.target.value)}>{addresses.map(address => <option key={address} value={address}>{address}</option>)}</select></div>
      <button className="btn btn-primary" disabled={busy || !selected} onClick={() => void run(async () => setStatus(await window.rhythmDesk.remoteStart(selected)))}>Start remote access</button>
      {!addresses.length && <p>No private network address is available.</p>}
    </div> : <div>
      <p>Listening on {status.host}. Remote access stops when the app exits.</p>
      <button className="btn btn-primary" disabled={busy} onClick={() => void run(async () => setInvite(await window.rhythmDesk.remoteInvite()))}>Pair a phone</button>{' '}
      <button className="btn btn-secondary" disabled={busy} onClick={() => void run(async () => { setStatus(await window.rhythmDesk.remoteStop()); setInvite(null); })}>Stop remote access</button>
      {invite && <div className="remote-pairing-invite" style={{ marginTop: 20, padding: 20, border: "1px solid #334155", borderRadius: 12 }}>
        <h3>Scan with your phone</h3>
        <p>In RhythmDesk on your phone, open More → Laptop remote and tap Scan laptop QR code. Both devices must use the same network.</p>
        {qr && <img src={qr} alt="Pairing QR code" width={280} height={280} style={{ display: 'block', maxWidth: '100%', height: 'auto', borderRadius: 12 }} />}
        <p>Expires in {Math.max(0, Math.ceil((invite.expiresAt - now) / 1000))} seconds. This code grants access; keep it private.</p>
        <details><summary>Enter the code manually</summary><textarea aria-label="Pairing code" readOnly value={invite.code} rows={4} style={{ width: '100%' }} onFocus={event => event.currentTarget.select()} /></details>
      </div>}
      {status.devices.map(device => <div key={device.id}>{device.name} <button className="btn btn-secondary" disabled={busy} onClick={() => void run(async () => setStatus(await window.rhythmDesk.remoteRevoke(device.id)))}>Revoke</button></div>)}
    </div>}
    {error && <p role="alert">{error}</p>}
  </div>;
}
