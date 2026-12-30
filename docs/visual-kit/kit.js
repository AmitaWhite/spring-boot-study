/* visual-kit · kit.js — 공통 도우미. 전역 이름은 window.Kit 하나. 사용법은 README.md */
(function () {
'use strict';
const K = (window.Kit = {});
const $ = (s, r = document) => (typeof s === 'string' ? r.querySelector(s) : s);
const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
K.$ = $; K.$$ = $$; K.clamp = clamp;

/* ── 색: CSS 변수를 읽어 Kit.C 에 담습니다. 다크 모드로 바뀌면 다시 읽습니다 ── */
const NAMES = ['bg', 'surface', 'surface-2', 'line', 'text', 'muted', 'hl',
  'c1', 'c2', 'ok', 'bad', 'wait', 'quiet', 'accent', 'on-accent'];
const camel = (n) => n.replace(/-(\w)/g, (_, c) => c.toUpperCase());
const schemeFns = [];
K.C = {};
function readColors() {
  const s = getComputedStyle(document.documentElement);
  for (const n of NAMES) K.C[camel(n)] = s.getPropertyValue('--' + n).trim();
}
readColors();
K.onScheme = (fn) => schemeFns.push(fn);
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => {
  readColors();
  schemeFns.forEach((f) => f());
});
// '#2563d6' + 투명도 → 'rgb(37 99 214 / .3)'
K.alpha = (hex, a) => {
  const n = parseInt(hex.replace('#', ''), 16);
  return `rgb(${n >> 16} ${(n >> 8) & 255} ${n & 255} / ${a})`;
};
K.font = (px = 12, weight = 400) =>
  `${weight} ${px}px -apple-system, "Apple SD Gothic Neo", "Noto Sans KR", sans-serif`;
K.reduced = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
/* 캔버스 글자를 칸 폭(maxW)에 맞춰 그리기: 글자를 10px까지 줄이고, 그래도 넘치면 … 로 자릅니다.
   캔버스 안 글자는 모두 이걸로 그려요(좁은 칸 · 휴대폰에서 잘림 방지) */
K.text = (g, str, x, y, maxW, px = 12, weight = 400) => {
  str = String(str);
  let size = px;
  g.font = K.font(size, weight);
  while (maxW && g.measureText(str).width > maxW && size > 10) g.font = K.font(--size, weight);
  if (maxW && g.measureText(str).width > maxW) {
    while (str.length > 1 && g.measureText(str + '…').width > maxW) str = str.slice(0, -1);
    str += '…';
  }
  g.fillText(str, x, y);
  g.font = K.font(px, weight);
};

/* ── 숫자 · 글자 ── */
K.num = (n, d = 0) => Number(n).toLocaleString('ko-KR',
  { minimumFractionDigits: d, maximumFractionDigits: d });
K.dur = (ms) => (ms >= 1000 ? +(ms / 1000).toFixed(2) + '초' : +(+ms).toFixed(2) + 'ms');
// 받침에 따라 조사 고르기: Kit.josa('스레드', '이에요', '예요') → '예요'
K.josa = (word, withB, withoutB) => {
  const ch = String(word).replace(/[^가-힣0-9a-zA-Z]+$/, '').slice(-1);
  const code = ch.charCodeAt(0) - 0xac00;
  const has = code >= 0 && code <= 11171 ? code % 28 !== 0 : /[013678lmnr]$/i.test(ch);
  return has ? withB : withoutB;
};

/* ── 화면에 보이면 한 번 실행 ── */
K.whenVisible = (el, fn, threshold = 0.6) => {
  const io = new IntersectionObserver((es) => {
    if (es.some((e) => e.isIntersecting)) { io.disconnect(); fn(); }
  }, { threshold });
  io.observe($(el));
};

/* ── 캔버스: HiDPI로 맞추고 폭 · 다크 모드가 바뀌면 다시 그림 (README 9) ── */
K.canvas = (el, draw, opts = {}) => {
  const cv = $(el);
  const view = {
    el: cv,
    redraw() {
      const W = cv.clientWidth || 300, dpr = window.devicePixelRatio || 1;
      const h = opts.height ?? 240, H = Math.round(typeof h === 'function' ? h(W) : h);
      if (cv.width !== Math.round(W * dpr) || cv.height !== Math.round(H * dpr)) {
        cv.width = Math.round(W * dpr); cv.height = Math.round(H * dpr);
        cv.style.height = H + 'px';
      }
      const g = cv.getContext('2d');
      g.setTransform(dpr, 0, 0, dpr, 0, 0);
      g.clearRect(0, 0, W, H);
      g.font = K.font(12); g.textBaseline = 'middle';
      draw(g, W, H);
    },
  };
  let lastW = -1;
  new ResizeObserver(() => {
    if (cv.clientWidth !== lastW) { lastW = cv.clientWidth; view.redraw(); }
  }).observe(cv);
  K.onScheme(view.redraw);
  view.redraw();
  return view;
};

/* ── 재생 화면: 재생 · 배속 · 처음으로 · 끝 알림 (README 9). this.t = 흐른 모형 시간 ── */
K.stages = {};
class Stage {
  constructor(el, opts = {}) {
    this.el = $(el); this.id = this.el.id; this.opts = opts;
    this.dt = opts.dt ?? 0.01;     // 한 걸음의 모형 시간(초)
    this.rate = opts.rate ?? 1;    // 실제 1초에 흐르는 모형 시간
    this.speed = 1; this.playing = false; this.t = 0;
    this.readout = $(opts.readout || '#' + this.id + '-r');
    ['onStart', 'onEnd'].forEach((k) => { if (opts[k]) this[k] = opts[k]; });
    K.stages[this.id] = this;
    this.init();
    this.view = K.canvas(this.el, (g, W, H) => this.draw(g, W, H),
      { height: (W) => this.height(W) });
    if (opts.autoplay) K.whenVisible(this.el, () => this.play());
  }
  // 덮어쓸 수 있는 다섯 가지
  init() { this.opts.init?.call(this); }
  step(dt) { this.opts.step?.call(this, dt); }
  done() { return this.opts.done ? this.opts.done.call(this) : true; }
  draw(g, W, H) { this.opts.draw?.call(this, g, W, H); }
  height(W) {
    const h = this.opts.height ?? 240;
    return typeof h === 'function' ? h.call(this, W) : h;
  }
  redraw() { this.view?.redraw(); }
  say(text) { if (this.readout) this.readout.textContent = text; }
  reset() {
    this.playing = false; cancelAnimationFrame(this.raf);
    this.t = 0; this.init(); this.redraw();
  }
  advance() { this.t += this.dt; this.step(this.dt); }
  play() {
    this.reset(); this.playing = true; this.onStart?.(this);
    if (K.reduced()) return this.finish();   // 움직임 줄이기 → 마지막 상태로 바로
    let last = performance.now();
    const tick = (now) => {
      if (!this.playing) return;
      let left = Math.min(0.1, (now - last) / 1000) * this.rate * this.speed;
      last = now;
      while (left > 1e-9 && !this.done()) { this.advance(); left -= this.dt; }
      this.redraw();
      if (this.done()) this.end(); else this.raf = requestAnimationFrame(tick);
    };
    this.raf = requestAnimationFrame(tick);
  }
  finish() {
    for (let n = 0; !this.done() && n < 2e6; n++) this.advance();
    this.redraw(); this.end();
  }
  end() {
    this.playing = false; this.onEnd?.(this);
    this.el.dispatchEvent(new CustomEvent('kit:end', { detail: this }));
  }
  toggleSpeed() { this.speed = this.speed === 1 ? 2 : 1; return this.speed; }
}
K.Stage = Stage;

// data-play="id1 id2" · data-speed="id" · data-reset="id" 버튼을 알아서 연결
document.addEventListener('click', (e) => {
  const b = e.target.closest('[data-play],[data-speed],[data-reset]');
  if (!b) return;
  const act = b.dataset.play != null ? 'play' : b.dataset.speed != null ? 'speed' : 'reset';
  const ids = (b.dataset.play ?? b.dataset.speed ?? b.dataset.reset).split(/\s+/);
  for (const id of ids) {
    const st = K.stages[id];
    if (!st) { console.warn('Kit: 재생 화면 없음', id); continue; }
    if (act === 'play') st.play();
    else if (act === 'reset') st.reset();
    else {
      const fast = st.toggleSpeed() === 2;
      b.textContent = fast ? '보통 속도' : '2배속';
      b.setAttribute('aria-pressed', fast);
    }
  }
});

/* ── 끌 수 있는 숫자 (README 8). values 가 있으면 그 값들만 ── */
let firstKnob = true;
K.knob = (el, opts = {}) => {
  const k = $(el), d = k.dataset;
  const list = opts.values || (d.values ? d.values.split(',').map(Number) : null);
  const min = list ? 0 : opts.min ?? +d.min, step = list ? 1 : opts.step ?? (+d.step || 1);
  const n = list ? list.length - 1 : Math.round(((opts.max ?? +d.max) - min) / step); // 마지막 칸 번호
  const digits = opts.digits ?? (list ? 0 : (String(step).split('.')[1] || '').length);
  const val = (i) => (list ? list[i] : +(min + i * step).toFixed(digits));
  const fmt = opts.format || ((v) => (list ? String(v) : v.toFixed(digits)));
  const start = opts.value ?? parseFloat(d.value ?? k.textContent);
  let i = list ? Math.max(0, list.indexOf(start)) : Math.round((start - min) / step);
  const api = {
    el: k,
    get value() { return val(i); },
    get index() { return i; },
    setIndex(j, quiet) {
      j = clamp(Math.round(j), 0, n);
      const changed = j !== i;
      i = j; const v = val(i);
      k.textContent = fmt(v);
      k.setAttribute('aria-valuenow', v); k.setAttribute('aria-valuetext', fmt(v));
      if (changed && !quiet) opts.onChange?.(v, api);
    },
    set(v, quiet) {
      const j = list ? list.reduce((b, x, q) => (Math.abs(x - v) < Math.abs(list[b] - v) ? q : b), 0)
        : (v - min) / step;
      api.setIndex(j, quiet);
    },
  };
  k.tabIndex = 0;
  k.setAttribute('role', 'slider');
  k.setAttribute('aria-valuemin', val(0)); k.setAttribute('aria-valuemax', val(n));
  k.setAttribute('aria-label', opts.label || d.label || '끌어서 바꾸는 숫자');
  api.setIndex(i, true);
  if (firstKnob && opts.hint !== false) { k.classList.add('hint'); firstKnob = false; }
  const px = clamp(240 / n, 3, list ? 40 : 14);   // 한 칸 넘어가려면 몇 px 끌어야 하나
  let x0 = 0, i0 = 0;
  const unhint = () => k.classList.remove('hint');
  k.addEventListener('pointerdown', (e) => {
    x0 = e.clientX; i0 = i; k.setPointerCapture(e.pointerId);
    k.classList.add('drag'); unhint(); e.preventDefault();
  });
  k.addEventListener('pointermove', (e) => {
    if (k.hasPointerCapture(e.pointerId)) api.setIndex(i0 + Math.round((e.clientX - x0) / px));
  });
  const up = () => k.classList.remove('drag');
  k.addEventListener('pointerup', up); k.addEventListener('pointercancel', up);
  k.addEventListener('keydown', (e) => {
    const m = { ArrowRight: 1, ArrowUp: 1, ArrowLeft: -1, ArrowDown: -1, PageUp: 10, PageDown: -10 }[e.key];
    if (m) api.setIndex(i + m);
    else if (e.key === 'Home') api.setIndex(0);
    else if (e.key === 'End') api.setIndex(n);
    else return;
    unhint(); e.preventDefault();
  });
  return api;
};

/* ── 여러 줄 로그: n 줄까지만 보이기 (README 14) ── */
K.log = (el, opts = {}) => {
  const lines = $$('li', $(el));
  const all = opts.reducedAll !== false && K.reduced();  // 움직임 줄이기 → 줄은 다 보이고 강조만 이동
  const api = {
    n: lines.length,
    show(n, hl) {
      lines.forEach((li, k) => {
        li.classList.toggle('later', !all && k >= n);
        if (hl !== undefined) li.classList.toggle('hl', k === hl);
      });
    },
  };
  return api;
};

/* ── 예측 → 공개 (README 6) ── */
K.predict = (el, opts = {}) => {
  const box = $(el), note = $(opts.note);
  const btns = $$('button', box);
  const q = { value: null, label: '' };
  box.setAttribute('role', 'group');
  btns.forEach((b) => {
    b.setAttribute('aria-pressed', 'false');
    b.addEventListener('click', () => {
      q.value = b.dataset.v;
      q.label = b.dataset.label || b.textContent.split(' — ')[0].trim();
      btns.forEach((x) => x.setAttribute('aria-pressed', x === b));
      if (note) note.textContent = opts.picked || '좋아요. 뒤에서 실제 결과와 비교해 볼게요.';
      opts.onPick?.(q);
    });
  });
  q.verdict = () => {
    if (!q.value) return '';
    const l = `“${q.label}”`;
    if (q.value === opts.answer) {
      return typeof opts.right === 'function' ? opts.right(q)
        : opts.right ?? `예측한 ${l}${K.josa(q.label, '이', '가')} 맞았어요.`;
    }
    return typeof opts.wrong === 'function' ? opts.wrong(q)
      : opts.wrong ?? `예측은 ${l}${K.josa(q.label, '이었어요', '였어요')}.`;
  };
  q.reveal = (target, html = '') => {
    const r = $(target);
    let v = $('[data-verdict]', r);
    if (!v) { v = document.createElement('p'); v.dataset.verdict = ''; r.append(v); }
    v.innerHTML = [q.verdict(), html].filter(Boolean).join(' ');
    K.reveal(r);
  };
  return q;
};
K.reveal = (el) => {
  const r = $(el);
  r.setAttribute('aria-live', 'polite');
  r.classList.add('show');
};

/* ── 단계 넘기기: ⏮ ◀ n/N ▶ + 재생 (README 10). 바뀌면 onStep(i) + 'kit:step' ── */
class Stepper {
  constructor(el, opts) {
    this.root = $(el); this.opts = opts;
    const labels = Array.isArray(opts.steps) ? opts.steps : null;
    this.labels = labels; this.n = labels ? labels.length : opts.steps; this.i = -1;
    const bar = (this.bar = document.createElement('div'));
    bar.className = 'stepper';
    bar.setAttribute('role', 'group');
    bar.setAttribute('aria-label', opts.label || '단계 넘기기 (← → 키)');
    bar.innerHTML = '<button class="sp-btn" data-a="first" aria-label="처음 단계로">⏮</button>'
      + '<button class="sp-btn" data-a="prev" aria-label="이전 단계">◀</button>'
      + '<span class="sp-count" aria-live="polite"></span>'
      + '<button class="sp-btn" data-a="next" aria-label="다음 단계">▶</button>'
      + (opts.auto === false ? '' : '<button class="primary" data-a="auto">▶ 재생</button>')
      + (labels && !opts.list ? '<span class="sp-label"></span>' : '');
    [this.firstB, this.prevB, this.nextB, this.autoB] = $$('button', bar);
    this.count = $('.sp-count', bar); this.labelEl = $('.sp-label', bar);
    bar.addEventListener('click', (e) => {
      const a = e.target.closest('button')?.dataset.a;
      if (!a) return;
      if (a === 'auto') return this.toggle();
      this.stop();
      this.go(a === 'first' ? 0 : this.i + (a === 'next' ? 1 : -1));
    });
    const ctl = $(opts.controls);
    if (ctl) ctl.append(bar); else this.root.prepend(bar);
    if (labels && opts.list) {               // 단계 목록 (지난 것 · 지금 표시, 누르면 이동)
      this.ol = document.createElement('ol');
      this.ol.className = 'steps';
      this.ol.innerHTML = labels.map((s) => `<li>${s}</li>`).join('');
      this.ol.addEventListener('click', (e) => {
        const li = e.target.closest('li');
        if (li) { this.stop(); this.go([...this.ol.children].indexOf(li)); }
      });
      ($(opts.list === true ? null : opts.list) || this.root).append(this.ol);
    }
    // 장면 안 어디에 포커스가 있든 ← → 로 넘기기
    this.root.addEventListener('keydown', (e) => {
      if (e.target.closest('input,select,textarea,.knob')) return;
      const to = { ArrowRight: this.i + 1, ArrowLeft: this.i - 1, Home: 0, End: this.n - 1 }[e.key];
      if (to == null) return;
      this.stop(); this.go(to); e.preventDefault();
    });
    this.go(opts.start ?? 0);
  }
  go(i) {
    i = clamp(i, 0, this.n - 1);
    const changed = i !== this.i;
    this.i = i;
    this.firstB.disabled = this.prevB.disabled = i === 0;
    this.nextB.disabled = i === this.n - 1;
    this.count.textContent = `${i + 1} / ${this.n}`;
    if (this.labelEl) this.labelEl.innerHTML = this.labels[i];
    if (this.ol) [...this.ol.children].forEach((li, k) => {
      li.className = k < i ? 'done' : k === i ? 'now' : '';
      if (k === i) li.setAttribute('aria-current', 'step'); else li.removeAttribute('aria-current');
    });
    if (!changed) return;
    (this.opts.onStep || this.opts.render)?.(i, this);
    this.root.dispatchEvent(new CustomEvent('kit:step', { detail: { i, n: this.n } }));
  }
  next() { this.go(this.i + 1); }
  prev() { this.go(this.i - 1); }
  reset() { this.stop(); this.go(0); }
  toggle() {
    if (this.timer) return this.stop();
    if (K.reduced()) return this.go(this.n - 1);   // 움직임 줄이기 → 마지막 단계로
    if (this.i >= this.n - 1) this.go(0);
    this.autoB.textContent = '❚❚ 멈춤';
    this.timer = setInterval(() => {
      this.go(this.i + 1);
      if (this.i >= this.n - 1) this.stop();
    }, this.opts.auto || 1500);
  }
  stop() {
    clearInterval(this.timer); this.timer = null;
    if (this.autoB) this.autoB.textContent = '▶ 재생';
  }
}
K.Stepper = Stepper;

/* ── 눈금: 보기 좋은 간격 (0, 20, 40 …) ── */
K.ticks = (min, max, count = 5) => {
  const raw = (max - min) / count, p = 10 ** Math.floor(Math.log10(raw || 1));
  const st = [1, 2, 2.5, 5, 10].map((m) => m * p).find((s) => s >= raw) || p * 10;
  const out = [];
  for (let v = Math.ceil(min / st) * st; v <= max + st * 1e-9; v += st) out.push(+v.toFixed(10));
  return out;
};
const scaler = (min, max, log) => log
  ? (v) => (Math.log10(v) - Math.log10(min)) / (Math.log10(max) - Math.log10(min))
  : (v) => (v - min) / (max - min || 1);

/* ── 가로 막대 (HTML, README 12) ── */
K.bars = (el, rows, opts = {}) => {
  const box = $(el);
  box.classList.add('hbars');
  const api = {
    update(rs) {
      rows = rs;
      const tot = (r) => (r.parts ? r.parts.reduce((a, p) => a + p.value, 0) : r.value || 0);
      const max = opts.max ?? Math.max(...rows.map((r) => Math.max(tot(r), r.ghost || 0, r.hi || 0)));
      const min = opts.min ?? (opts.log ? Math.min(...rows.filter((r) => !r.fail).map(tot)) / 2 : 0);
      const sc = scaler(min, max, opts.log);
      const pos = (v) => clamp(sc(Math.max(v, opts.log ? min : -Infinity)), 0, 1) * 100;
      const pct = (v) => pos(v).toFixed(2) + '%';
      const fmt = opts.format || ((v) => K.num(v, v < 10 && v % 1 ? 1 : 0));
      const ref = opts.ref;   // { value, label } 세로 기준선
      const refLine = ref ? `<i class="hbar-ref" style="left:${pct(ref.value)}"></i>` : '';
      let html = ref && ref.label
        ? `<i class="hbar-pad"></i><div class="hbar-reflab"><span style="left:${pct(ref.value)}">${ref.label}</span></div><i class="hbar-pad"></i>` : '';
      html += rows.map((r) => {
        const c = r.color || 'c1', hl = r.hl ? ' hl' : '';
        const txt = r.text ?? (r.fail ? '실패' : fmt(tot(r)));
        let fill = '';
        if (r.fail) fill = '<b class="hbar-x" aria-hidden="true">×</b>';      // 시간 없음(실패 · OOM)
        else if (r.parts) {                                                   // 쌓은 막대 (user + sys)
          let acc = 0;
          fill = r.parts.map((p) => {
            const a = pct(acc); acc += p.value;
            return `<i class="hbar-fill ${p.color || c}${p.ghost ? ' ghost' : ''}" style="left:${a}" data-w="calc(${pct(acc)} - ${a})"></i>`;
          }).join('');
        } else fill = `<i class="hbar-fill ${c}" data-w="${pct(r.value)}"></i>`;
        if (r.lo != null) {                                                   // 최소–최대 수염
          const a = pos(r.lo), b = pos(r.hi);
          fill += `<i class="hbar-range" style="left:${a}%;width:${b - a}%"></i>`;
        }
        return `<div class="hbar-label${hl}">${r.label}${r.sub ? `<small>${r.sub}</small>` : ''}</div>`
          + `<div class="hbar-track" role="img" aria-label="${String(r.label).replace(/<[^>]+>|"/g, '')} ${txt}">`
          + (r.ghost ? `<i class="hbar-fill ghost ${c}" style="width:${pct(r.ghost)}"></i>` : '')
          + fill + refLine + '</div>'
          + `<div class="hbar-val${hl}${r.fail ? ' bad' : ''}">${txt}</div>`;
      }).join('');
      box.innerHTML = html;
      requestAnimationFrame(() => $$('[data-w]', box).forEach((f) => { f.style.width = f.dataset.w; }));
      return api;
    },
  };
  return api.update(rows);
};

/* ── 캔버스 부품: 칸 + 대기열 (README 11). g=null 이면 높이만 잼. 색은 'c1' 또는 값 ── */
const col = (c) => K.C[c] || c;
const ball = (g, x, y, r, c, hollow) => {
  g.beginPath(); g.arc(x, y, r, 0, Math.PI * 2);
  if (hollow) {
    g.setLineDash([2, 2]); g.strokeStyle = c; g.lineWidth = 1.3; g.stroke(); g.setLineDash([]);
  } else { g.fillStyle = c; g.fill(); }
};
K.ball = ball;
// × : 실패 · 포기 · 타임아웃 (기호 사전, SPEC 7-1). 색 기본은 bad
const cross = (g, x, y, r, c = K.C.bad) => {
  g.strokeStyle = c; g.lineWidth = 1.6; g.beginPath();
  g.moveTo(x - r, y - r); g.lineTo(x + r, y + r); g.moveTo(x + r, y - r); g.lineTo(x - r, y + r); g.stroke();
};
K.cross = cross;
// 빗금: (x, y, w, h) 상자 안에 간격 gap 으로 사선
const hatch = (g, x, y, w, h, c, gap) => {
  g.save(); g.beginPath(); g.rect(x, y, w, h); g.clip();
  g.strokeStyle = c; g.lineWidth = 1.5;
  for (let d = -h; d < w; d += gap) { g.beginPath(); g.moveTo(x + d, y + h); g.lineTo(x + d + h, y); g.stroke(); }
  g.restore();
};
K.slots = (g, o) => {
  const x = o.x || 0, w = o.w, compact = w < 420;
  const gap = o.gap ?? 4, base = compact ? 16 : 22;
  // 칸이 많으면(100개 이상 등) 넓이 w×70px 안에 들어가도록 칸을 줄입니다 (최소 7px)
  const cell = o.cell || Math.max(7, Math.min(base, Math.floor(Math.sqrt((w * 70) / o.n)) - gap));
  const per = Math.max(1, Math.floor((w + gap) / (cell + gap)));
  const rows = Math.ceil(o.n / per);
  let y = o.y || 0;
  const text = (t, tx, ty, c = K.C.muted, align = 'left') => {
    g.fillStyle = c; g.textAlign = align; g.textBaseline = 'middle';
    g.font = K.font(12); g.fillText(t, tx, ty);
  };
  if (o.queue) {                                   // 대기열: 공 한 줄 + 넘치면 +N
    const q = o.queue, max = Math.floor((w - 40) / 10);
    if (g) {
      text(`${o.queueLabel ?? '대기열'}  ${q.length}`, x, y + 8, q.length ? K.C.wait : K.C.muted);
      q.slice(0, max).forEach((b, i) => {
        const s = typeof b === 'string' ? { color: b } : b;
        if (s.x) cross(g, x + 4 + i * 10, y + 26, 3.5, col(s.color || 'bad'));   // × = 이미 실패한 요청
        else ball(g, x + 4 + i * 10, y + 26, 4, s.gone ? K.C.quiet : col(s.color), s.hollow);
      });
      if (q.length > max) text(`+${q.length - max}`, x + w, y + 26, K.C.muted, 'right');
      if (!q.length) text('비어 있음', x, y + 26, K.C.quiet);
    }
    y += 40;
  }
  if (o.label) { if (g) text(o.label, x, y + 8, K.C.text); y += 20; }
  if (g) {
    for (let i = 0; i < o.n; i++) {
      const cx = x + (i % per) * (cell + gap), cy = y + Math.floor(i / per) * (cell + gap);
      const c = o.cells?.[i];
      g.strokeStyle = K.C.quiet; g.lineWidth = 1.5;
      g.beginPath(); g.roundRect(cx + 0.75, cy + 0.75, cell - 1.5, cell - 1.5, 3); g.stroke();
      if (!c) continue;
      const k = col(c.color || 'c1'), s = cell - 4;
      if (c.hollow) {                              // 점선 = 잠든 · 대기 중(파킹)
        g.setLineDash([3, 2]); g.strokeStyle = k; g.lineWidth = 1.5;
        g.strokeRect(cx + 3, cy + 3, s - 2, s - 2); g.setLineDash([]); continue;
      }
      g.fillStyle = K.alpha(k, 0.25); g.fillRect(cx + 2, cy + 2, s, s);
      const h = s * clamp(c.progress ?? 1, 0, 1);  // 아래에서 위로 차오르는 진행도
      g.fillStyle = k; g.fillRect(cx + 2, cy + 2 + s - h, s, h);
      if (c.locked) {                              // 빗금 = 자리를 쥔 채 기다림(락 · I/O 블로킹 · 핀)
        hatch(g, cx + 2, cy + 2, s, s, K.C.surface, 5);
      }
    }
  }
  y += rows * (cell + gap);
  return { h: y - (o.y || 0), per, rows, cell };
};

/* ── 캔버스 부품: 시간 줄 · 간트 (README 11) ── */
K.lanes = (g, o) => {
  // 좁은 칸(약 300px 미만)이면 저절로 줄임 모드: 부제 숨김 · 이름 칸 좁게 · 눈금 3개 · 글자는 Kit.text
  const x = o.x || 0, w = o.w, gap = 6, compact = o.compact ?? w < 300;
  const hasSub = !compact && o.rows.some((r) => r.sub);
  const rh = o.rowH || (hasSub ? 34 : 24), vh = o.values ? 30 : 0;   // vh = 값 칸 줄 높이
  const pt = 'now' in o ? 10 : 0, y0 = (o.y || 0) + vh + pt;   // pt = '지금' 화살표 자리
  const lw = o.labelW ?? (compact ? 44 : w < 420 ? 64 : 88), t0 = o.tMin || 0, t1 = o.tMax;
  const X = (t) => x + lw + ((t - t0) / (t1 - t0 || 1)) * (w - lw - 4);
  const body = o.rows.length * (rh + gap);
  const bandLab = (o.bands || []).some((b) => b[3]);
  const h = pt + vh + body + 20 + (bandLab ? 18 : 0);
  if (!g) return { h, X };
  g.textBaseline = 'middle'; g.font = K.font(12);
  if (o.values) {                                  // 값 칸 줄: [[t, '100'], [t2, '90'] …]
    g.fillStyle = K.C.muted; g.textAlign = 'left';
    K.text(g, compact ? '값' : o.valuesLabel || '값', x, y0 - vh / 2 - 2, lw - 6);
    o.values.forEach(([t, txt], k) => {
      const end = k + 1 < o.values.length ? o.values[k + 1][0] : t1;
      const bx = X(t) + 1, bw = Math.max(16, X(end) - X(t) - 2);
      g.fillStyle = K.C.surface; g.strokeStyle = K.C.line; g.lineWidth = 1;
      g.beginPath(); g.roundRect(bx, y0 - vh, bw, vh - 8, 4); g.fill(); g.stroke();
      g.fillStyle = K.C.text; g.textAlign = 'center';
      K.text(g, txt, bx + bw / 2, y0 - vh / 2 - 4, bw - 4, 12, 600);
    });
  }
  o.rows.forEach((r, i) => {
    const y = y0 + i * (rh + gap);
    g.fillStyle = K.C.text; g.textAlign = 'left';
    K.text(g, r.label, x, y + rh / 2 - (hasSub && r.sub ? 7 : 0), lw - 6);
    if (hasSub && r.sub) { g.fillStyle = K.C.muted; g.font = K.font(11); g.fillText(r.sub, x, y + rh / 2 + 8, lw - 6); g.font = K.font(12); }
    g.fillStyle = K.alpha(K.C.surface2, 0.85);
    g.beginPath(); g.roundRect(X(t0), y, X(t1) - X(t0), rh, 5); g.fill();
    for (const [a, b, c = 'c1', label, kind] of r.segs || []) {
      const k = col(c), sx = X(a), sw = Math.max(3, X(b) - sx);
      g.save(); g.beginPath(); g.roundRect(sx, y + 3, sw, rh - 6, 4); g.clip();
      if (kind === 'hatch') {                      // 빗금 = 기다리는 구간
        g.fillStyle = K.alpha(k, 0.15); g.fillRect(sx, y, sw, rh);
        hatch(g, sx, y, sw, rh, k, 6);
      } else { g.fillStyle = kind === 'ghost' ? K.alpha(k, 0.3) : k; g.fillRect(sx, y, sw, rh); }
      if (label && sw >= 22) {
        g.textAlign = 'left';
        if (kind === 'hatch') {                  // 빗금 위 글자는 바탕 칸을 깔아 읽히게
          g.fillStyle = K.C.surface;
          g.fillRect(sx + 3, y + rh / 2 - 8, Math.min(g.measureText(label).width + 6, sw - 6), 16);
        }
        g.fillStyle = kind ? K.C.text : K.C.onAccent;
        K.text(g, label, sx + 6, y + rh / 2, sw - 10);   // 좁으면 줄이고 … 로 자름(가로로 누르지 않음)
      }
      g.restore();
    }
    for (const [t, c = 'text'] of r.marks || []) {   // 마름모 = 한순간의 사건
      const mx = X(t), my = y + rh / 2;
      g.fillStyle = col(c); g.beginPath();
      g.moveTo(mx, my - 7); g.lineTo(mx + 7, my); g.lineTo(mx, my + 7); g.lineTo(mx - 7, my); g.fill();
    }
  });
  for (const [a, b, c = 'wait', label] of o.bands || []) {  // 옅은 띠 (장애 구간 등) — 줄 위에 덧칠
    g.fillStyle = K.alpha(col(c), 0.16);
    g.fillRect(X(a), y0 - 4, X(b) - X(a), body);
    g.fillStyle = col(c);
    g.fillRect(X(a), y0 - 4, 1, body); g.fillRect(X(b) - 1, y0 - 4, 1, body);
    if (label) { g.textAlign = 'left'; g.fillText('▲ ' + label, X(a), y0 + body + 24); }
  }
  const ay = y0 + body + 6;
  g.fillStyle = K.C.muted; g.textAlign = 'center';
  for (const t of o.ticks || K.ticks(t0, t1, compact ? 3 : 5)) {
    g.textAlign = X(t) > x + w - 16 ? 'right' : 'center';
    g.fillText(K.num(t, t % 1 ? 1 : 0) + (o.unit || ''), Math.min(X(t), x + w), ay);
  }
  if (o.now != null) {                             // 세로 선 = 지금
    const nx = X(o.now);
    g.fillStyle = K.C.text;
    g.fillRect(nx - 1, y0 - 4, 2, body + 2);
    g.beginPath(); g.moveTo(nx - 5, y0 - 10); g.lineTo(nx + 5, y0 - 10); g.lineTo(nx, y0 - 4); g.fill();
  }
  return { h, X };
};

/* ── 조건 바꾸기 단추 묶음 (.seg, README 5) ── */
K.seg = (el, opts = {}) => {
  const box = $(el), btns = $$('button', box);
  box.setAttribute('role', 'group');
  const api = {
    value: null,
    set(v, quiet) {
      const b = btns.find((x) => x.dataset.v === String(v)) || btns[0];
      btns.forEach((x) => { x.setAttribute('aria-pressed', x === b); x.tabIndex = x === b ? 0 : -1; });
      const changed = api.value !== b.dataset.v;
      api.value = b.dataset.v;
      if (changed && !quiet) {
        opts.onChange?.(api.value, api);
        box.dispatchEvent(new CustomEvent('kit:change', { detail: api.value }));
      }
      return b;
    },
  };
  btns.forEach((b) => b.addEventListener('click', () => api.set(b.dataset.v)));
  box.addEventListener('keydown', (e) => {
    const d = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[e.key];
    if (!d) return;
    const i = btns.findIndex((x) => x.dataset.v === api.value);
    api.set(btns[(i + d + btns.length) % btns.length].dataset.v).focus();
    e.preventDefault();
  });
  const on = btns.find((b) => b.getAttribute('aria-pressed') === 'true');
  api.set(opts.value ?? (on || btns[0]).dataset.v, true);
  return api;
};

/* ── 선 그래프 (SVG, README 12) ── */
K.line = (el, series, opts = {}) => {
  const box = $(el);
  const api = {
    update(s) { series = s; api.redraw(); return api; },
    redraw() {
      const W = box.clientWidth || 300, H = opts.height || 220;
      const narrow = W < 420, pl = 44, pr = narrow ? 12 : 96, pt = opts.yLabel ? 26 : 14, pb = 34;
      const pts = series.flatMap((s) => s.points);
      const xs = pts.map((p) => p[0]), ys = pts.map((p) => p[1]);
      const x0 = opts.xMin ?? Math.min(...xs), x1 = opts.xMax ?? Math.max(...xs);
      const y0 = opts.yMin ?? (opts.ylog ? Math.min(...ys) : Math.min(0, ...ys));
      const y1 = opts.yMax ?? Math.max(...ys);
      const sx = scaler(x0, x1, opts.xlog), sy = scaler(y0, y1, opts.ylog);
      const X = (v) => pl + sx(v) * (W - pl - pr), Y = (v) => pt + (1 - sy(v)) * (H - pt - pb);
      const logT = (a, b) => { const o = []; for (let e = Math.ceil(Math.log10(a)); e <= Math.log10(b); e++) o.push(10 ** e); return o; };
      const fx = opts.fmtX || ((v) => K.num(v, v % 1 ? 1 : 0)), fy = opts.fmtY || fx;
      const xt = opts.xTicks || (opts.xlog ? logT(x0, x1) : K.ticks(x0, x1, narrow ? 4 : 6));
      const yt = opts.yTicks || (opts.ylog ? logT(y0, y1) : K.ticks(y0, y1, 4));
      let g = `<g class="axis">`;
      g += yt.map((v) => `<line class="grid" x1="${pl}" x2="${W - pr}" y1="${Y(v)}" y2="${Y(v)}"/>`
        + `<text x="${pl - 6}" y="${Y(v) + 4}" text-anchor="end">${fy(v)}</text>`).join('');
      g += xt.map((v) => `<text x="${X(v)}" y="${H - pb + 18}" text-anchor="middle">${fx(v)}</text>`).join('');
      if (opts.xLabel) g += `<text x="${W - pr}" y="${H - 2}" text-anchor="end">${opts.xLabel}</text>`;
      if (opts.yLabel) g += `<text x="${pl - 38}" y="12">${opts.yLabel}</text>`;
      g += '</g>';
      // 끝 이름표가 겹치지 않게 세로로 벌리기(최소 15px)
      const labs = series.map((s, i) => ({ i, y: Y(s.points[s.points.length - 1][1]) + 4, n: s.name })).filter((l) => l.n)
        .sort((a, b) => a.y - b.y);
      for (let k = 1; k < labs.length; k++) labs[k].y = Math.max(labs[k].y, labs[k - 1].y + 15);
      const over = labs.length ? labs[labs.length - 1].y - (H - pb + 4) : 0;
      if (over > 0) labs.forEach((l) => { l.y -= over; });
      for (let k = labs.length - 2; k >= 0; k--) labs[k].y = Math.min(labs[k].y, labs[k + 1].y - 15);
      const labY = new Map(labs.map((l) => [l.i, l.y]));
      for (const [si, s] of series.entries()) {
        const c = s.color || 'c1';
        const d = s.points.map((p, i) => (i ? 'L' : 'M') + X(p[0]).toFixed(1) + ' ' + Y(p[1]).toFixed(1)).join('');
        g += `<path class="l s-${c}" d="${d}"${s.dash ? ' stroke-dasharray="5 4"' : ''}/>`;
        if (opts.dots !== false) g += s.points.map((p) => `<circle class="f-${c}" cx="${X(p[0])}" cy="${Y(p[1])}" r="3.2"><title>${s.name ?? ''} ${fx(p[0])}, ${fy(p[1])}</title></circle>`).join('');
        const last = s.points[s.points.length - 1];
        if (s.name && !narrow) g += `<text class="lab f-${c}" x="${X(last[0]) + 8}" y="${labY.get(si)}">${s.name}</text>`;
      }
      box.innerHTML = `<svg class="kit-line" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}" role="img" aria-label="${opts.label || '선 그래프'}">${g}</svg>`
        + (narrow && series.some((s) => s.name)
          ? `<div class="legend row">${series.map((s) => `<span><i class="sw line ${s.color || 'c1'}"></i>${s.name}</span>`).join('')}</div>` : '');
    },
  };
  let lastW = -1;
  new ResizeObserver(() => { if (box.clientWidth !== lastW) { lastW = box.clientWidth; api.redraw(); } }).observe(box);
  return api;
};

/* ── 페이지: 장 칩 · 읽는 시간 · 상단 막대 · 표 감싸기 (저절로 실행, README 4) ── */
K.page = () => {
  const heads = $$('main h2[id]').filter((h) => h.dataset.toc !== 'no');
  const parts = (h) => {
    const st = $('.step', h)?.textContent.trim() || '';
    const title = h.dataset.short || [...h.childNodes].filter((n) => !n.classList?.contains('step'))
      .map((n) => n.textContent).join('').trim();
    return { st, title };
  };
  const item = (h) => { const p = parts(h); return `<small>${p.st}</small>${p.title}`; };
  // 장 칩
  $$('.chips[data-auto]').forEach((nav) => {
    nav.innerHTML = heads.map((h) => `<a class="chip" href="#${h.id}">${item(h)}</a>`).join('');
    if (!nav.getAttribute('aria-label')) nav.setAttribute('aria-label', '이 글에서 볼 것');
  });
  // 읽는 시간: 글자 500자에 1분 + 그림 하나에 30초
  const main = $('main');
  if (main) {
    // 펼침(details) 속 글은 빼고, 작은 그림 묶음(.multiples)은 그림 하나로 셉니다
    const c = main.cloneNode(true);
    c.querySelectorAll('details, script, style').forEach((e) => e.remove());
    const chars = c.textContent.replace(/\s+/g, '').length;
    const figs = $$('figure', c).filter((f) => !f.parentElement.closest('.multiples')).length
      + $$('.multiples', c).length;
    const min = Math.max(1, Math.round(chars / 500 + figs * 0.5));
    $$('[data-readtime]').forEach((e) => { e.textContent = `읽는 데 약 ${min}분`; });
  }
  // 코드 블록: 들여쓴 줄이 있으면 코드로 보고 줄을 지켜 옆으로 밀어 봐요.
  // 들여쓰기가 없는 블록(로그 · 한 줄 JSON · 안내 글)은 .flow 를 붙여 띄어쓰기 자리에서 감싸요
  $$('main pre:not(.nowrap)').forEach((p) => { if (!/^[ \t]{2,}\S/m.test(p.textContent)) p.classList.add('flow'); });
  // 상단 막대
  if (heads.length && document.body.dataset.topbar !== 'off') {
    const bar = document.createElement('nav');
    bar.className = 'topbar glass';
    bar.setAttribute('aria-label', '목차');
    bar.innerHTML = '<a class="tb-now" href="#"></a><details><summary>목차</summary><ol>'
      + heads.map((h) => `<li><a href="#${h.id}">${item(h)}</a></li>`).join('')
      + '</ol></details><i class="tb-progress"></i>';
    document.body.prepend(bar);
    const now = $('.tb-now', bar), prog = $('.tb-progress', bar), det = $('details', bar);
    const links = $$('ol a', bar), h1 = $('main h1');
    det.addEventListener('click', (e) => { if (e.target.closest('a')) det.open = false; });
    document.addEventListener('keydown', (e) => { if (e.key === 'Escape') det.open = false; });
    let ticking = false, curI = -2;
    const update = () => {
      ticking = false;
      const y = window.scrollY, max = document.documentElement.scrollHeight - innerHeight;
      prog.style.transform = `scaleX(${max > 0 ? clamp(y / max, 0, 1) : 0})`;
      bar.classList.toggle('show', (h1 || heads[0]).getBoundingClientRect().bottom < 0);
      let i = -1;
      heads.forEach((h, k) => { if (h.getBoundingClientRect().top < 90) i = k; });
      if (i !== curI) {
        curI = i;
        now.innerHTML = i < 0 ? (h1?.innerText.replace(/\s+/g, ' ') || '') : item(heads[i]);
        links.forEach((a, k) => (k === i ? a.setAttribute('aria-current', 'true') : a.removeAttribute('aria-current')));
      }
    };
    addEventListener('scroll', () => { if (!ticking) { ticking = true; requestAnimationFrame(update); } }, { passive: true });
    addEventListener('resize', update); addEventListener('load', update);
    update();
  }
  // 표는 좁은 화면에서 가로로 밀리도록 감싸기
  $$('main table').forEach((t) => {
    if (t.parentElement.classList.contains('table-wrap')) return;
    const w = document.createElement('div');
    w.className = 'table-wrap';
    t.before(w); w.append(t);
  });
  K.align();
};

/* 작은 그림 묶음의 칸 머리(제목 · 설명) 높이를 같은 줄끼리 맞춰서,
   그림 · 결과 줄이 칸마다 같은 높이에서 시작하게 합니다 */
K.align = () => {
  const run = () => $$('.multiples').forEach((m) => {
    const figs = [...m.children].filter((f) => f.tagName === 'FIGURE');
    const heads = figs.map((f) => [...f.children].filter((c) => c.matches('h3, h4, .sub, .kicker')));
    heads.flat().forEach((h) => { h.style.minHeight = ''; });
    figs.forEach((f) => { const r = f.querySelector(':scope > .result'); if (r) r.style.marginTop = ''; });
    const rows = new Map();
    figs.forEach((f, i) => { const y = f.offsetTop; (rows.get(y) || rows.set(y, []).get(y)).push(i); });
    rows.forEach((idx) => {
      if (idx.length < 2) return;
      const n = Math.max(...idx.map((i) => heads[i].length));
      for (let k = 0; k < n; k++) {
        const els = idx.map((i) => heads[i][k]).filter(Boolean);
        const h = Math.max(...els.map((e) => e.getBoundingClientRect().height));
        els.forEach((e) => { e.style.minHeight = `${h}px`; });
      }
      // 결과 줄(.result)의 윗선도 같은 높이로
      const res = idx.map((i) => figs[i].querySelector(':scope > .result'));
      if (res.every(Boolean)) {
        res.forEach((r) => { r.style.marginTop = '0px'; });
        const tops = res.map((r, j) => r.getBoundingClientRect().top - figs[idx[j]].getBoundingClientRect().top);
        const top = Math.max(...tops);
        res.forEach((r, j) => { r.style.marginTop = `${top - tops[j]}px`; });
      }
    });
  });
  let t; const later = () => { clearTimeout(t); t = setTimeout(run, 60); };
  addEventListener('resize', later); addEventListener('load', run);
  document.fonts?.ready.then(run); run();
  if (window.ResizeObserver) { const ro = new ResizeObserver(later); $$('.multiples').forEach((m) => ro.observe(m)); }
};

/* 유리 굴절: backdrop-filter 의 SVG 필터는 크롬 계열만 그림. 사파리 · 파이어폭스는
   @supports 에 "된다"고 답하고 안 그려서 UA 로 구분 (README 16) */
K.glass = () => {
  const ua = navigator.userAgent;
  if (!/\bChrom(e|ium)\//.test(ua)) return false;
  if (matchMedia('(prefers-reduced-transparency: reduce)').matches) return false;
  if (!document.getElementById('kit-lg')) {
    document.body.insertAdjacentHTML('beforeend', '<svg width="0" height="0" aria-hidden="true" style="position:absolute">'
      + '<filter id="kit-lg" x="0" y="0" width="100%" height="100%" color-interpolation-filters="sRGB">'
      + '<feTurbulence type="fractalNoise" baseFrequency="0.006 0.02" numOctaves="2" seed="4" result="n"/>'
      + '<feGaussianBlur in="n" stdDeviation="3" result="m"/>'
      + '<feDisplacementMap in="SourceGraphic" in2="m" scale="22" xChannelSelector="R" yChannelSelector="G"/>'
      + '</filter></svg>');
  }
  document.documentElement.classList.add('lg');
  return true;
};

const boot = () => { if (document.body.dataset.kit !== 'manual') { K.page(); K.glass(); } };
if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
else boot();
})();
