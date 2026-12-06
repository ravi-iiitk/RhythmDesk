import dgram from 'dgram';
import logger from '../core/logger';

export function discoveryReply(message: Buffer, sender: string, port: number): Buffer | null {
  if (message.toString('utf8') !== 'RHYTHMDESK_DISCOVER_V1' || !/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(sender) || !Number.isInteger(port) || port < 1 || port > 65535) return null;
  return Buffer.from(`RHYTHMDESK_REMOTE_V1:${port}`);
}

/** Discovery advertises only the listening port; pairing and control still require TLS and authentication. */
export class RemoteDiscovery {
  private socket: dgram.Socket | null = null;
  start(port: number): void {
    const socket = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    this.socket = socket;
    socket.on('error', error => { logger.warn('PhoneRemote', 'Discovery unavailable', { message: error.message }); try { socket.close(); } catch { /* Socket could not bind. */ } if (this.socket === socket) this.socket = null; });
    socket.on('message', (message, sender) => {
      const reply = discoveryReply(message, sender.address, port);
      if (reply) socket.send(reply, sender.port, sender.address, () => {});
    });
    socket.bind(48174, '0.0.0.0');
  }
  stop(): void { const socket = this.socket; this.socket = null; if (socket) try { socket.close(); } catch { /* Already closed. */ } }
}
