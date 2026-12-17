/**
 * Deterministic 1080x1920 @ 60fps video renderer for STDU Campus promo.
 * Zero npm dependencies — uses built-in Node 24 HTTP + WebSocket CDP + local Chrome + FFmpeg.
 */
import http from 'http';
import fs from 'fs';
import path from 'path';
import { spawn } from 'child_process';

const FPS = 60;
const DURATION = 16.50;
const TOTAL_FRAMES = Math.round(FPS * DURATION); // 990 frames
const WORKERS = 3;
const WIDTH = 1080;
const HEIGHT = 1920;

const PROMO_DIR = import.meta.dirname;
const workdirFile = path.join(PROMO_DIR, 'workdir.txt');
const SCRATCH_DIR = path.resolve(PROMO_DIR, fs.existsSync(workdirFile) ? fs.readFileSync(workdirFile, 'utf8').trim() : 'work');
const ASSETS_DIR = path.join(SCRATCH_DIR, 'assets');
const RENDER_FRAMES_DIR = path.join(SCRATCH_DIR, 'render_frames');
const MASTER_AUDIO = path.join(SCRATCH_DIR, 'audio', 'master_audio_norm.wav');
const OUT_MP4 = path.join(PROMO_DIR, 'stdu_update_promo.mp4');
const CHROME_EXE = 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe';

fs.mkdirSync(RENDER_FRAMES_DIR, { recursive: true });

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.css': 'text/css',
  '.js': 'application/javascript',
};

function startStaticServer() {
  return new Promise(resolve => {
    const server = http.createServer((req, res) => {
      const cleanUrl = (req.url || '/').split('?')[0];
      let filePath;
      if (cleanUrl === '/' || cleanUrl === '/scene.html') {
        filePath = path.join(PROMO_DIR, 'scene.html');
      } else if (cleanUrl.startsWith('/assets/')) {
        filePath = path.join(ASSETS_DIR, cleanUrl.slice('/assets/'.length));
      } else {
        res.writeHead(404); res.end('Not Found'); return;
      }
      if (!fs.existsSync(filePath)) {
        res.writeHead(404); res.end('Missing: ' + cleanUrl); return;
      }
      const ext = path.extname(filePath).toLowerCase();
      res.writeHead(200, { 'Content-Type': MIME[ext] || 'application/octet-stream', 'Cache-Control': 'public, max-age=3600' });
      fs.createReadStream(filePath).pipe(res);
    });
    server.listen(0, '127.0.0.1', () => resolve(server));
  });
}

function getJson(url) {
  return new Promise((resolve, reject) => {
    http.get(url, res => {
      let data = '';
      res.on('data', d => data += d);
      res.on('end', () => {
        try { resolve(JSON.parse(data)); } catch (e) { reject(e); }
      });
    }).on('error', reject);
  });
}

async function waitForChromePort(port, retries = 40) {
  for (let i = 0; i < retries; i++) {
    try {
      const tabs = await getJson(`http://127.0.0.1:${port}/json`);
      const page = tabs.find(t => t.type === 'page' && t.webSocketDebuggerUrl);
      if (page) return page.webSocketDebuggerUrl;
    } catch {}
    await new Promise(r => setTimeout(r, 200));
  }
  throw new Error(`Chrome CDP port ${port} did not become ready`);
}

function connectCdp(wsUrl) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(wsUrl);
    let nextId = 0;
    const pending = new Map();
    ws.addEventListener('message', ev => {
      const msg = JSON.parse(ev.data);
      if (msg.id && pending.has(msg.id)) {
        const { res, rej } = pending.get(msg.id);
        pending.delete(msg.id);
        if (msg.error) rej(new Error(msg.error.message));
        else res(msg.result);
      }
    });
    ws.addEventListener('error', reject);
    ws.addEventListener('open', () => {
      const send = (method, params = {}) => new Promise((res, rej) => {
        const id = ++nextId;
        pending.set(id, { res, rej });
        ws.send(JSON.stringify({ id, method, params }));
      });
      resolve({ ws, send });
    });
  });
}

async function runWorker(workerIdx, startFrame, endFrame, httpPort) {
  const cdpPort = 9310 + workerIdx;
  const userDataDir = path.join(SCRATCH_DIR, `chrome_w${workerIdx}`);
  fs.mkdirSync(userDataDir, { recursive: true });

  const chrome = spawn(CHROME_EXE, [
    '--headless=new',
    '--no-sandbox',
    '--enable-gpu',
    '--use-gl=angle',
    '--use-angle=d3d11',
    '--ignore-gpu-blocklist',
    '--disable-background-timer-throttling',
    '--disable-renderer-backgrounding',
    '--force-color-profile=srgb',
    `--remote-debugging-port=${cdpPort}`,
    `--user-data-dir=${userDataDir}`,
    `--window-size=${WIDTH},${HEIGHT}`,
    'about:blank',
  ], { stdio: 'ignore' });

  try {
    const wsUrl = await waitForChromePort(cdpPort);
    const { ws, send } = await connectCdp(wsUrl);

    await send('Page.enable');
    await send('Runtime.enable');
    await send('Emulation.setDeviceMetricsOverride', {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    await send('Page.navigate', { url: `http://127.0.0.1:${httpPort}/scene.html` });
    // Wait until document ready + fonts + static images decoded
    for (let i = 0; i < 60; i++) {
      const r = await send('Runtime.evaluate', {
        expression: `document.readyState === 'complete' && typeof window.renderFrame === 'function'`,
        returnByValue: true,
      });
      if (r.result?.value === true) break;
      await new Promise(r => setTimeout(r, 100));
    }
    await send('Runtime.evaluate', {
      expression: `(async () => { await document.fonts.ready; await window.preloadStatic(); return true; })()`,
      awaitPromise: true,
      returnByValue: true,
    });

    const t0 = Date.now();
    for (let f = startFrame; f < endFrame; f++) {
      const tSec = f / FPS;
      await send('Runtime.evaluate', {
        expression: `(async () => { await window.renderFrame(${tSec.toFixed(6)}); await new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))); return true; })()`,
        awaitPromise: true,
        returnByValue: true,
      });
      const shot = await send('Page.captureScreenshot', {
        format: 'jpeg',
        quality: 94,
        fromSurface: true,
      });
      const outFile = path.join(RENDER_FRAMES_DIR, `frame_${String(f).padStart(5, '0')}.jpg`);
      fs.writeFileSync(outFile, Buffer.from(shot.data, 'base64'));
      if ((f - startFrame + 1) % 60 === 0 || f === endFrame - 1) {
        const done = f - startFrame + 1;
        const tot = endFrame - startFrame;
        console.log(`[W${workerIdx}] ${done}/${tot} (${((Date.now() - t0) / done).toFixed(0)} ms/f)`);
      }
    }
    ws.close();
  } finally {
    try { chrome.kill(); } catch {}
  }
}

function encodeMp4() {
  return new Promise((resolve, reject) => {
    const args = [
      '-y',
      '-framerate', String(FPS),
      '-i', path.join(RENDER_FRAMES_DIR, 'frame_%05d.jpg'),
      '-i', MASTER_AUDIO,
      '-c:v', 'libx264',
      '-preset', 'medium',
      '-crf', '17',
      '-vf', 'scale=in_range=full:out_range=tv,format=yuv420p',
      '-color_range', 'tv',
      '-colorspace', 'bt709',
      '-color_primaries', 'bt709',
      '-color_trc', 'bt709',
      '-c:a', 'aac',
      '-b:a', '192k',
      '-ar', '48000',
      '-movflags', '+faststart',
      '-shortest',
      OUT_MP4,
    ];
    const ff = spawn('ffmpeg', args, { stdio: ['ignore', 'pipe', 'pipe'] });
    let err = '';
    ff.stderr.on('data', d => { err += d.toString(); });
    ff.on('close', code => {
      if (code === 0) resolve();
      else reject(new Error(`ffmpeg exited ${code}:\n${err.slice(-1000)}`));
    });
  });
}

async function main() {
  const mode = process.argv[2] || 'full'; // 'preview' renders 12 keyframes only for fast visual QC
  const server = await startStaticServer();
  const httpPort = server.address().port;
  console.log(`Static server on :${httpPort}, mode=${mode}`);

  const tStart = Date.now();
  try {
    if (mode === 'preview') {
      // Render 12 representative keyframes directly into scratch/qc_keyframes/
      const qcDir = path.join(SCRATCH_DIR, 'qc_keyframes');
      fs.mkdirSync(qcDir, { recursive: true });
      const times = [0.6, 2.5, 4.6, 5.6, 6.5, 7.6, 9.15, 9.75, 11.2, 12.75, 14.2, 15.95];
      const cdpPort = 9325;
      const udir = path.join(SCRATCH_DIR, 'chrome_qc');
      fs.mkdirSync(udir, { recursive: true });
      const chrome = spawn(CHROME_EXE, [
        '--headless=new', '--no-sandbox', '--enable-gpu', '--use-gl=angle', '--use-angle=d3d11',
        '--ignore-gpu-blocklist', `--remote-debugging-port=${cdpPort}`, `--user-data-dir=${udir}`,
        `--window-size=${WIDTH},${HEIGHT}`, 'about:blank',
      ], { stdio: 'ignore' });
      try {
        const wsUrl = await waitForChromePort(cdpPort);
        const { ws, send } = await connectCdp(wsUrl);
        await send('Page.enable');
        await send('Runtime.enable');
        await send('Emulation.setDeviceMetricsOverride', { width: WIDTH, height: HEIGHT, deviceScaleFactor: 1, mobile: false });
        await send('Page.navigate', { url: `http://127.0.0.1:${httpPort}/scene.html` });
        for (let i = 0; i < 60; i++) {
          const r = await send('Runtime.evaluate', { expression: `document.readyState === 'complete' && typeof window.renderFrame === 'function'`, returnByValue: true });
          if (r.result?.value === true) break;
          await new Promise(r => setTimeout(r, 100));
        }
        await send('Runtime.evaluate', { expression: `(async () => { await document.fonts.ready; await window.preloadStatic(); return true; })()`, awaitPromise: true });
        for (let i = 0; i < times.length; i++) {
          const t = times[i];
          await send('Runtime.evaluate', {
            expression: `(async () => { await window.renderFrame(${t}); await new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r))); return true; })()`,
            awaitPromise: true,
          });
          const shot = await send('Page.captureScreenshot', { format: 'jpeg', quality: 90, fromSurface: true });
          fs.writeFileSync(path.join(qcDir, `kf_${String(i).padStart(2, '0')}_t${t.toFixed(2)}.jpg`), Buffer.from(shot.data, 'base64'));
        }
        ws.close();
        console.log(`Rendered ${times.length} QC keyframes in ${((Date.now() - tStart)/1000).toFixed(1)}s`);
      } finally {
        try { chrome.kill(); } catch {}
      }
      return;
    }

    // Full 990-frame parallel render
    const chunk = Math.ceil(TOTAL_FRAMES / WORKERS);
    const jobs = [];
    for (let w = 0; w < WORKERS; w++) {
      const s = w * chunk;
      const e = Math.min(TOTAL_FRAMES, s + chunk);
      if (s < e) jobs.push(runWorker(w, s, e, httpPort));
    }
    await Promise.all(jobs);
    console.log(`All ${TOTAL_FRAMES} frames rendered in ${((Date.now() - tStart)/1000).toFixed(1)}s. Encoding MP4...`);
    await encodeMp4();
    const sizeMb = (fs.statSync(OUT_MP4).size / 1024 / 1024).toFixed(2);
    console.log(`DONE: ${OUT_MP4} (${sizeMb} MB, total ${((Date.now() - tStart)/1000).toFixed(1)}s)`);
  } finally {
    server.close();
  }
}

main().catch(err => {
  console.error(err);
  process.exit(1);
});
