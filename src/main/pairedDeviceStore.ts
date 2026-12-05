import { safeStorage } from 'electron';
import { promises as fs } from 'fs';

export interface PairedDevice { id: string; name: string; secret: string }

/** Persistent device secrets are encrypted with the user's OS credential storage. */
export class PairedDeviceStore {
  private devices: PairedDevice[] = [];
  private mutation: Promise<void> = Promise.resolve();
  constructor(private readonly vaultPath: string) {}
  private ensureSecure(): void {
    if (!safeStorage.isEncryptionAvailable() || (process.platform === 'linux' && safeStorage.getSelectedStorageBackend() === 'basic_text')) throw new Error('System credential storage is unavailable.');
  }
  async load(): Promise<void> {
    this.ensureSecure();
    try {
      const data = await fs.readFile(this.vaultPath);
      const parsed: unknown = JSON.parse(safeStorage.decryptString(data));
      if (!Array.isArray(parsed) || !parsed.every((device: PairedDevice) => this.valid(device)) || new Set(parsed.map(device => device.id)).size !== parsed.length) throw new Error('Invalid paired device data.');
      this.devices = parsed.map(device => ({ ...device }));
    } catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error; }
  }
  list(): PairedDevice[] { return this.devices.map(device => ({ ...device })); }
  private valid(device: PairedDevice): boolean {
    return !!device && typeof device.id === 'string' && /^[a-zA-Z0-9_-]{1,80}$/.test(device.id)
      && typeof device.name === 'string' && device.name.trim().length > 0 && device.name.length <= 100
      && typeof device.secret === 'string' && /^[a-f0-9]{64}$/.test(device.secret);
  }
  private async save(devices: PairedDevice[]): Promise<void> {
    this.ensureSecure();
    const data = safeStorage.encryptString(JSON.stringify(devices));
    const temp = `${this.vaultPath}.tmp`;
    await fs.writeFile(temp, data, { mode: 0o600 });
    await fs.rename(temp, this.vaultPath);
    this.devices = devices;
  }
  private change(action: () => Promise<void>): Promise<void> {
    const result = this.mutation.then(action);
    this.mutation = result.catch(() => {});
    return result;
  }
  add(device: PairedDevice): Promise<void> {
    const snapshot = { ...device };
    return this.change(async () => {
      if (!this.valid(snapshot) || this.devices.some(existing => existing.id === snapshot.id)) throw new Error('Invalid or duplicate paired device.');
      await this.save([...this.devices, { ...snapshot, name: snapshot.name.trim() }]);
    });
  }
  remove(id: string): Promise<void> { return this.change(() => this.save(this.devices.filter(device => device.id !== id))); }
}
