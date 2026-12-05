// Verify the packaged renderer policy permits the QR image used for pairing.
const { app, BrowserWindow } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const QRCode = require('qrcode');

app.whenReady().then(async () => {
  const renderer = fs.readFileSync(path.join(__dirname, '../dist/renderer/index.html'), 'utf8');
  const policy = renderer.match(/<meta http-equiv="Content-Security-Policy" content="([^"]+)"/);
  if (!policy) throw new Error('Renderer security policy not found');
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-qr-test-'));
  try {
    const page = path.join(directory, 'index.html');
    fs.writeFileSync(page, `<meta http-equiv="Content-Security-Policy" content="${policy[1]}"><img id="qr">`);
    const win = new BrowserWindow({ show: false });
    await win.loadFile(page);
    const code = await QRCode.toDataURL('RhythmDesk pairing test');
    const loaded = await win.webContents.executeJavaScript(`new Promise(resolve => { const image = document.querySelector('#qr'); image.onload = () => resolve(image.naturalWidth > 0); image.onerror = () => resolve(false); image.src = ${JSON.stringify(code)}; })`);
    win.destroy();
    if (!loaded) throw new Error('Pairing QR image was blocked by the renderer policy');
    console.log('Pairing QR image loads under the renderer policy');
  } finally {
    fs.rmSync(directory, { recursive: true, force: true });
  }
  app.exit(0);
}).catch(error => { console.error(error); app.exit(1); });
