// visual.html을 실제로 그려 보고 폰 기준(SPEC 8-2절)을 잰다.
// layoutlint.py는 소스를 읽고, 이 도구는 브라우저가 그린 결과를 읽는다.
//
// 쓰는 법:
//   node docs/visual-kit/rendercheck.mjs docs/notes/cache/visual.html [더 많은 파일 …]
//   node docs/visual-kit/rendercheck.mjs --all            # docs/notes/*/visual.html 전부
//   옵션: --width 375 (기본) · --dark (다크 모드도 함께) · --shots <폴더> (폰 화면 조각 PNG) · --json
//
// 필요한 것: Node 22 이상(내장 WebSocket), 설치된 Chrome 또는 Chromium. 새로 받는 패키지는 없다.
// Chrome 위치가 다르면 CHROME=/경로 로 알려 준다.
// 하나라도 [오류]가 있으면 종료 코드 1이다. [참고]는 종료 코드에 영향이 없다.

import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const args = process.argv.slice(2);
const opt = { width: 375, dark: false, shots: null, json: false, files: [] };
for (let i = 0; i < args.length; i++) {
  const a = args[i];
  if (a === '--width') opt.width = +args[++i];
  else if (a === '--dark') opt.dark = true;
  else if (a === '--shots') opt.shots = args[++i];
  else if (a === '--json') opt.json = true;
  else if (a === '--all') {
    const root = path.join(path.dirname(new URL(import.meta.url).pathname), '..', 'notes');
    for (const d of fs.readdirSync(root).sort()) {
      const f = path.join(root, d, 'visual.html');
      if (fs.existsSync(f)) opt.files.push(f);
    }
  } else opt.files.push(a);
}
if (!opt.files.length) {
  console.error('사용: node docs/visual-kit/rendercheck.mjs <visual.html …> | --all  [--dark] [--width 375] [--shots 폴더] [--json]');
  process.exit(2);
}

const CHROME = process.env.CHROME || [
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  '/Applications/Chromium.app/Contents/MacOS/Chromium',
  '/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
].find((p) => fs.existsSync(p));
if (!CHROME) { console.error('Chrome을 찾지 못했다. CHROME=/경로 로 알려 준다.'); process.exit(2); }

// ---- 브라우저 띄우기 (임시 프로필, 원격 디버깅 포트는 OS가 고른다) ----
const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'rendercheck-'));
const chrome = spawn(CHROME, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`,
  '--no-first-run', '--no-default-browser-check', '--allow-file-access-from-files', 'about:blank'],
  { stdio: ['ignore', 'ignore', 'pipe'] });
const wsUrl = await new Promise((res, rej) => {
  let buf = '';
  const t = setTimeout(() => rej(new Error('Chrome이 10초 안에 뜨지 않았다')), 10000);
  chrome.stderr.on('data', (d) => {
    buf += d; const m = buf.match(/DevTools listening on (ws:\/\/\S+)/);
    if (m) { clearTimeout(t); res(m[1]); }
  });
});
const ws = new WebSocket(wsUrl);
await new Promise((r) => (ws.onopen = r));
let seq = 0; const pend = new Map(); const errsBySession = new Map();
ws.onmessage = (m) => {
  const d = JSON.parse(m.data);
  if (d.id && pend.has(d.id)) { pend.get(d.id)(d); pend.delete(d.id); return; }
  if (d.method === 'Runtime.exceptionThrown' && d.sessionId) {
    const e = d.params.exceptionDetails; (errsBySession.get(d.sessionId) || []).push(e.exception?.description?.split('\n')[0] || e.text);
  }
  if (d.method === 'Network.requestWillBeSent' && d.sessionId) {
    const u = d.params.request.url;
    if (!/^(file|data|blob|about):/.test(u)) (errsBySession.get(d.sessionId) || []).push(`네트워크 요청 ${u}`);
  }
};
const send = (method, params = {}, sessionId) => new Promise((r) => {
  const i = ++seq; pend.set(i, r); ws.send(JSON.stringify({ id: i, method, params, sessionId }));
});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---- 페이지 안에서 재는 것 ----
const MEASURE = String.raw`(() => {
  const vw = innerWidth;
  const desc = (el) => { let s = el.tagName.toLowerCase(); if (el.id) s += '#' + el.id;
    const c = typeof el.className === 'string' ? el.className.trim().split(/\s+/).slice(0, 2).join('.') : '';
    if (c) s += '.' + c; const t = (el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 30); return s + (t ? ' "' + t + '"' : ''); };
  const visible = (el) => { const r = el.getBoundingClientRect(); const cs = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && cs.visibility !== 'hidden' && cs.display !== 'none'; };
  const inScroller = (el) => { for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) {
    const o = getComputedStyle(p).overflowX; if (o === 'auto' || o === 'scroll' || o === 'hidden') return true; } return false; };
  const hasText = (el) => [...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim());
  const main = document.querySelector('main');
  if (!main) return { fatal: 'main 요소가 없다' };
  const all = [...main.querySelectorAll('*')].filter(visible);
  const out = { err: [], note: [] };
  const add = (lvl, kind, items, limit = 4) => { if (items.length) out[lvl].push(kind + ' ' + items.length + '건: ' + items.slice(0, limit).join(' · ')); };

  // 1. 가로 넘침 — 문서 전체와, 스크롤 상자 밖으로 삐져나간 요소
  const docOverflow = document.documentElement.scrollWidth - vw;
  if (docOverflow > 0) out.err.push('문서 가로 넘침 ' + docOverflow + 'px');
  add('err', '가로 넘침', all.filter((el) => el.getBoundingClientRect().right > vw + 1 && !inScroller(el) && !el.closest('.topbar')).map(desc));

  // 2. 글자 크기 — HTML 글자는 12px, 그림(SVG) 글자는 화면에 그려진 크기로 11px
  const small = all.filter((el) => hasText(el) && !(el instanceof SVGElement) && parseFloat(getComputedStyle(el).fontSize) < 12)
    .map((el) => parseFloat(getComputedStyle(el).fontSize) + 'px ' + desc(el));
  add('err', '12px 미만 글자', small);
  const svgSmall = [];
  for (const t of main.querySelectorAll('svg text')) { if (!visible(t)) continue; const m = t.getScreenCTM();
    const px = parseFloat(getComputedStyle(t).fontSize) * (m ? Math.hypot(m.a, m.b) : 1);
    if (px < 11) svgSmall.push(px.toFixed(1) + 'px "' + t.textContent.trim().slice(0, 20) + '"'); }
  add('err', '그림 글자 11px 미만(SVG, 화면 크기)', svgSmall);
  const wideSvg = [...main.querySelectorAll('svg[viewBox]')].filter(visible).map((s) => s.viewBox.baseVal.width).filter((w) => w > 340);
  add('note', 'viewBox 폭 340 초과 SVG', wideSvg.map((w) => String(w)), 6);

  // 3. 누르는 영역 32px — ::before로 넓힌 영역 포함, 문장 속 링크는 제외
  const taps = [];
  for (const el of main.querySelectorAll('button, a, summary, input, select, .knob')) {
    if (!visible(el)) continue; if (el.tagName === 'A' && getComputedStyle(el).display === 'inline') continue;
    const r = el.getBoundingClientRect(); let w = r.width, h = r.height;
    for (const pe of ['::before', '::after']) { // 킷은 누르는 영역을 가상 요소로 넓힌다(.knob::after · a.tag::before)
      const b = getComputedStyle(el, pe); if (b.position !== 'absolute' || b.content === 'none') continue;
      w = Math.max(w, r.width - (parseFloat(b.left) || 0) - (parseFloat(b.right) || 0)); h = Math.max(h, r.height - (parseFloat(b.top) || 0) - (parseFloat(b.bottom) || 0)); }
    if (w < 32 || h < 32) taps.push(Math.round(w) + 'x' + Math.round(h) + ' ' + desc(el)); }
  add('err', '누르는 영역 32px 미만', taps);

  // 4. 글자 대비 (WCAG AA: 4.5, 큰 글자 3)
  const parse = (c) => { const m = c.match(/rgba?\(([^)]+)\)/); if (!m) return null; const p = m[1].split(/[ ,/]+/).filter(Boolean).map(Number);
    return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
  const lum = (c) => { const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b); };
  const bgOf = (el) => { for (let p = el; p; p = p.parentElement) { const c = parse(getComputedStyle(p).backgroundColor); if (c && c.a > 0.5) return c; }
    return parse(getComputedStyle(document.body).backgroundColor); };
  const low = new Set();
  for (const el of all) { if (!hasText(el) || el instanceof SVGElement) continue; const cs = getComputedStyle(el); const fg = parse(cs.color), bg = bgOf(el);
    if (!fg || !bg || fg.a < 0.5) continue; const a = lum(fg), b = lum(bg); const ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    const fs = parseFloat(cs.fontSize); const need = fs >= 18.66 || (fs >= 14 && +cs.fontWeight >= 700) ? 3 : 4.5;
    if (ratio < need) low.add(ratio.toFixed(2) + ':1 ' + desc(el)); }
  add('err', '대비 부족', [...low]);

  // 5. 본문 열 가장자리 (SPEC 8-1 한 열 원칙)
  const ps = getComputedStyle(main); const mr = main.getBoundingClientRect();
  const L = mr.left + parseFloat(ps.paddingLeft), R = mr.right - parseFloat(ps.paddingRight);
  add('err', '본문 열 가장자리 어긋남', [...main.querySelectorAll(':scope > *, :scope > section > *')].filter(visible)
    .filter((el) => { const r = el.getBoundingClientRect(); return Math.abs(r.left - L) > 1.5 || r.right - R > 1.5; }).map(desc));

  // 6. 참고 — 역할(SPEC 1-1절)과 폰 읽기에 관한 숫자. 실패로 치지 않는다.
  const scrollers = all.filter((el) => { const o = getComputedStyle(el).overflowX; return (o === 'auto' || o === 'scroll') && el.scrollWidth > el.clientWidth + 2; });
  add('note', '가로로 밀어 봐야 하는 상자', scrollers.map((el) => el.tagName.toLowerCase() + ' ' + el.clientWidth + '/' + el.scrollWidth), 3);
  const chapters = [...main.querySelectorAll('h2')];
  const noFig = chapters.filter((h) => !/^\s*정리/.test(h.textContent)).filter((h) => { let n = h.nextElementSibling; while (n && n.tagName !== 'H2') {
    if (n.matches('figure, .multiples, .cols-2, .cols-4') || n.querySelector('canvas, svg, figure')) return false; n = n.nextElementSibling; } return true; })
    .map((h) => '"' + h.textContent.trim().slice(0, 24) + '"');
  add('note', '그림이 없는 장', noFig, 6);
  // 기호 사전(SPEC 7-1절): 실패 글자는 × 하나, 점선 모양은 '아무것도 차지하지 않음'(속이 빈 것)에만
  const odd = (main.textContent.match(/[✗✕]/g) || []).length;
  if (odd) out.note.push('기호 사전: ✗ · ✕ ' + odd + '개 (× 하나만 써요)');
  const bgs = ['--surface', '--bg', '--surface-2'].map((v) => { const d = document.createElement('i'); d.style.color = 'var(' + v + ')'; document.body.append(d); const c = getComputedStyle(d).color; d.remove(); return c; });
  const dashedFilled = [...main.querySelectorAll('svg rect, svg circle, svg ellipse')].filter((el) => {
    const cs = getComputedStyle(el); const da = cs.strokeDasharray;   // 바탕색으로 채운 것은 '빈 것'으로 본다
    return da && da !== 'none' && cs.fill !== 'none' && parseFloat(cs.fillOpacity) > 0 && !/^rgba\(.*,\s*0\)$/.test(cs.fill) && !bgs.includes(cs.fill);
  });
  add('note', '기호 사전: 속이 찬 점선 모양(점선은 빈 것 · 잠듦에만)', dashedFilled.map((el) => el.tagName + (el.getAttribute('class') ? '.' + el.getAttribute('class').split(' ')[0] : '')), 4);
  const predicts = main.querySelectorAll('.choices').length;
  out.stats = { column: Math.round(R - L), chapters: chapters.length, predicts, canvas: main.querySelectorAll('canvas').length,
    svg: main.querySelectorAll('svg').length, height: document.documentElement.scrollHeight };
  if (chapters.length && predicts > chapters.length) out.note.push('예측 ' + predicts + '개 > 장 ' + chapters.length + '개 (장마다 하나까지)');
  return out;
})()`;

async function check(file, dark) {
  const url = pathToFileURL(path.resolve(file)).href;
  const { result: { targetId } } = await send('Target.createTarget', { url: 'about:blank' });
  const { result: { sessionId: s } } = await send('Target.attachToTarget', { targetId, flatten: true });
  errsBySession.set(s, []);
  await send('Runtime.enable', {}, s); await send('Network.enable', {}, s); await send('Page.enable', {}, s);
  await send('Emulation.setDeviceMetricsOverride', { width: opt.width, height: 812, deviceScaleFactor: 2, mobile: true }, s);
  await send('Emulation.setEmulatedMedia', { features: [
    { name: 'prefers-color-scheme', value: dark ? 'dark' : 'light' }, { name: 'prefers-reduced-motion', value: 'reduce' }] }, s);
  await send('Page.navigate', { url }, s);
  await sleep(2000);
  const r = await send('Runtime.evaluate', { expression: MEASURE, returnByValue: true }, s);
  const res = r.result?.result?.value || { fatal: JSON.stringify(r.result?.exceptionDetails?.exception?.description || r.result) };
  const js = errsBySession.get(s);
  if (js.length) (res.err ||= []).push('콘솔 오류 · 네트워크 ' + js.length + '건: ' + js.slice(0, 3).join(' · '));
  if (opt.shots && !res.fatal) {
    fs.mkdirSync(opt.shots, { recursive: true });
    const name = path.basename(path.dirname(file)) + (dark ? '-dark' : '');
    const H = Math.min(res.stats.height, 1600 * 12);
    for (let y = 0, n = 1; y < H; y += 1600, n++) {
      const shot = await send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: true,
        clip: { x: 0, y, width: opt.width, height: Math.min(1600, H - y), scale: 1 } }, s);
      fs.writeFileSync(path.join(opt.shots, name + '-' + String(n).padStart(2, '0') + '.png'), Buffer.from(shot.result.data, 'base64'));
    }
  }
  await send('Target.closeTarget', { targetId });
  return res;
}

const report = {}; let failed = 0;
try {
  for (const f of opt.files) {
    for (const dark of opt.dark ? [false, true] : [false]) {
      const key = path.relative(process.cwd(), f) + (dark ? ' (다크)' : '');
      const r = await check(f, dark); report[key] = r;
      if (r.fatal || r.err.length) failed++;
      if (opt.json) continue;
      const st = r.stats ? `  [본문 열 ${r.stats.column}px · 장 ${r.stats.chapters} · 예측 ${r.stats.predicts} · 캔버스 ${r.stats.canvas} · SVG ${r.stats.svg}]` : '';
      console.log((r.fatal || r.err.length ? '✗ ' : '✓ ') + key + st);
      if (r.fatal) console.log('  [오류] ' + r.fatal);
      for (const e of r.err || []) console.log('  [오류] ' + e);
      for (const n of r.note || []) console.log('  [참고] ' + n);
    }
  }
} finally {
  ws.close(); chrome.kill();
  await sleep(300); fs.rmSync(profile, { recursive: true, force: true });
}
if (opt.json) console.log(JSON.stringify(report, null, 1));
else console.log(`\n${Object.keys(report).length}개 확인 · 오류 있는 페이지 ${failed}개 (폭 ${opt.width}px)`);
process.exit(failed ? 1 : 0);
