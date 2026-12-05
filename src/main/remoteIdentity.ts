import { safeStorage } from 'electron';
import { execFile } from 'child_process';
import { createPrivateKey, createPublicKey, X509Certificate } from 'crypto';
import { promises as fs } from 'fs';
import os from 'os';
import path from 'path';
import { promisify } from 'util';

const run = promisify(execFile);
export interface RemoteIdentity { key: string; cert: string; fingerprint: string }
const pendingIdentities = new Map<string, Promise<RemoteIdentity>>();

/** A persistent HTTPS identity whose private key is encrypted using the OS credential store. */
export function loadOrCreateRemoteIdentity(vaultPath: string): Promise<RemoteIdentity> {
  const existing = pendingIdentities.get(vaultPath);
  if (existing) return existing;
  const pending = loadIdentity(vaultPath).finally(() => pendingIdentities.delete(vaultPath));
  pendingIdentities.set(vaultPath, pending);
  return pending;
}

async function loadIdentity(vaultPath: string): Promise<RemoteIdentity> {
  if (!safeStorage.isEncryptionAvailable() || (process.platform === 'linux' && safeStorage.getSelectedStorageBackend() === 'basic_text')) {
    throw new Error('System credential storage is unavailable.');
  }
  const validate = (value: { key: string; cert: string }): RemoteIdentity => {
    const certificate = new X509Certificate(value.cert);
    const privatePublicKey = createPublicKey(createPrivateKey(value.key)).export({ type: 'spki', format: 'der' });
    const certificatePublicKey = certificate.publicKey.export({ type: 'spki', format: 'der' });
    if (!privatePublicKey.equals(certificatePublicKey) || Date.parse(certificate.validTo) <= Date.now()) throw new Error('Laptop identity is invalid or expired.');
    return { ...value, fingerprint: certificate.fingerprint256.replace(/:/g, '').toLowerCase() };
  };
  try {
    const encoded = await fs.readFile(vaultPath);
    return validate(JSON.parse(safeStorage.decryptString(encoded)) as { key: string; cert: string });
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error;
  }
  const temp = await fs.mkdtemp(path.join(os.tmpdir(), 'rhythmdesk-identity-'));
  try {
    const keyPath = path.join(temp, 'key.pem');
    const certPath = path.join(temp, 'cert.pem');
    await run('openssl', ['req', '-x509', '-newkey', 'rsa:3072', '-nodes', '-keyout', keyPath, '-out', certPath, '-days', '3650', '-subj', '/CN=RhythmDesk paired laptop'], { timeout: 30000, maxBuffer: 64 * 1024 });
    const identity = validate({ key: await fs.readFile(keyPath, 'utf8'), cert: await fs.readFile(certPath, 'utf8') });
    const encrypted = safeStorage.encryptString(JSON.stringify({ key: identity.key, cert: identity.cert }));
    const destination = `${vaultPath}.tmp`;
    await fs.writeFile(destination, encrypted, { mode: 0o600 });
    await fs.rename(destination, vaultPath);
    return identity;
  } finally { await fs.rm(temp, { recursive: true, force: true }); }
}
