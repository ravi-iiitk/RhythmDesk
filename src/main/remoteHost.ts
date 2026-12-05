import os from 'os';
import path from 'path';
import { PairedDeviceStore } from './pairedDeviceStore';
import { PairedRemoteServer, RemoteServerHandler } from './pairedRemoteServer';
import { PairingRegistry } from './pairingRegistry';
import { loadOrCreateRemoteIdentity } from './remoteIdentity';
import logger from '../core/logger';

/** Explicitly enabled local listener. Secrets never appear in status or logs. */
export class RemoteHost {
  private server: PairedRemoteServer | null = null;
  private store: PairedDeviceStore | null = null;
  private readonly registry = new PairingRegistry();
  private invitationId: string | null = null;
  private binding: { host: string; port: number; fingerprint: string } | null = null;
  private starting = false;
  constructor(private readonly userData: string, private readonly handler: RemoteServerHandler) {}

  static addresses(): string[] {
    const interfaces = os.networkInterfaces();
    const addresses = Object.values(interfaces).flatMap(items => items ?? []).filter(item => item.family === 'IPv4' && !item.internal).map(item => item.address);
    return [...new Set(addresses.filter(address => /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(address)))];
  }
  async start(host: string): Promise<void> {
    if (this.server || this.starting) throw new Error('Remote access is already running.');
    if (!RemoteHost.addresses().includes(host)) throw new Error('Select an available private network address.');
    this.starting = true;
    try {
      const store = new PairedDeviceStore(path.join(this.userData, 'paired-devices.enc'));
      await store.load();
      const identity = await loadOrCreateRemoteIdentity(path.join(this.userData, 'remote-identity.enc'));
      const server = new PairedRemoteServer({ key: identity.key, cert: identity.cert }, this.handler);
      for (const device of store.list()) server.addDevice(device.id, Buffer.from(device.secret, 'hex'));
      const port = await server.start(host, 48173);
      this.store = store;
      this.server = server;
      this.binding = { host, port, fingerprint: identity.fingerprint };
      logger.info('PhoneRemote', 'Remote listener started', { host, port });
    } finally { this.starting = false; }
  }
  status(): { running: boolean; host: string | null; devices: { id: string; name: string }[] } {
    return { running: !!this.server, host: this.binding?.host ?? null, devices: this.store?.list().map(({ id, name }) => ({ id, name })) ?? [] };
  }
  invite(): { code: string; expiresAt: number } {
    if (!this.server || !this.store || !this.binding) throw new Error('Start laptop remote access first.');
    if (this.invitationId) this.server.cancelInvitation(this.invitationId);
    const invitation = this.registry.create(Date.now());
    logger.info('PhoneRemote', 'Pairing invitation created', { expiresAt: invitation.expiresAt });
    this.invitationId = invitation.deviceId;
    const store = this.store;
    this.server.inviteDevice(invitation.deviceId, invitation.secret, invitation.expiresAt, async () => {
      const accepted = this.registry.consumeAuthenticated(invitation.deviceId, Date.now());
      if (!accepted) throw new Error('Pairing invitation expired.');
      await store.add({ id: accepted.deviceId, name: 'Android phone', secret: accepted.secret.toString('hex') });
      logger.info('PhoneRemote', 'Phone paired successfully');
      if (this.invitationId === accepted.deviceId) this.invitationId = null;
    });
    const code = JSON.stringify({ version: 1, host: this.binding.host, port: this.binding.port, deviceId: invitation.deviceId, secret: invitation.secret.toString('hex'), fingerprint: this.binding.fingerprint, expiresAt: invitation.expiresAt });
    return { code, expiresAt: invitation.expiresAt };
  }
  async revoke(id: string): Promise<void> {
    if (!this.store || !this.server) throw new Error('Remote access is not running.');
    this.server.revokeDevice(id);
    await this.store.remove(id);
  }
  async stop(): Promise<void> {
    if (this.starting) throw new Error('Remote access is still starting.');
    this.registry.cancel();
    if (this.invitationId) this.server?.cancelInvitation(this.invitationId);
    this.invitationId = null;
    const server = this.server;
    this.server = null; this.store = null; this.binding = null;
    if (server) await server.stop();
    logger.info('PhoneRemote', 'Remote listener stopped');
  }
}
