// Fill these in and the buttons appear. Empty: they stay hidden.
const DISCORD = 'https://discord.gg/UkGnsw7CV3';
const KOFI = 'https://ko-fi.com/streliza';
const SERVER = 'https://statshandler.stat-handler.workers.dev';

const $ = (id) => document.getElementById(id);

// ---------------------------------------------------------------- links

if (DISCORD) for (const el of document.querySelectorAll('.discord, .discord-link')) {
  el.hidden = false;
  if (el.matches('.discord-link')) el.href = DISCORD;
}
if (DISCORD) document.querySelector('.invite').href = DISCORD;
if (KOFI) {
  const k = document.querySelector('.kofi');
  k.href = KOFI;
  k.hidden = false;
  document.querySelector('.kofi-soon').hidden = true;
  fetch(SERVER + '/supporters').then((r) => (r.ok ? r.json() : null)).then((d) => {
    const list = (d?.supporters ?? []).filter((n) => /^[A-Za-z0-9_]{2,16}$/.test(n));
    if (!list.length) return;
    $('names').textContent = 'Thank you: ' + list.join(', ');
    $('names').hidden = false;
  }).catch(() => {});
}

// ---------------------------------------------------------------- looks: the mod's own themes
// name, background top and bottom, edge, inset, text, grey, accent, good, warn, bad, corner radius, light, glow

const LOOKS = [
  ['Edge', '#0f1713', '#070a08', '#54e08a40', '#54e08a14', '#e6ffe9', '#a9d3b1', '#54e08a', '#54e08a', '#f4be4f', '#ff6b6b', 10],
  ['Classic', '#1c1c26', '#0e0e14', '#ffffff40', '#ffffff14', '#f2f2f5', '#b4b4c2', '#8fb8ff', '#7ce38b', '#ffc66d', '#ff6b6b', 8],
  ['Clean', '#222228', '#17171b', '#ffffff2e', '#ffffff12', '#f7f7fa', '#b9b9c4', '#6ea8fe', '#6fdc8c', '#f5c46a', '#ff7a7a', 8],
  ['Pastel', '#261d31', '#181222', '#c9a7ff50', '#ffffff16', '#fbf7ff', '#cbc2da', '#c9a7ff', '#9fe6c3', '#ffd6a5', '#ff9aa2', 8],
  ['Terminal', '#0a0d0b', '#060807', '#54e08a40', '#54e08a14', '#e6ffe9', '#9cc7a4', '#54e08a', '#54e08a', '#e8d36a', '#ff6b6b', 2],
  ['Glass', '#1b2638', '#0d1420', '#ffffff66', '#ffffff1c', '#ffffff', '#d3dbe8', '#8cc0ff', '#6cf2a8', '#ffd36a', '#ff7a8a', 16],
  ['Neon', '#0a0a14', '#05050b', '#ff3ea580', '#ff3ea51c', '#f5f0ff', '#c0b0d8', '#ff3ea5', '#3effb0', '#ffe03e', '#ff4d6a', 4],
  ['Paper', '#f6f1e6', '#ece3cf', '#80604066', '#503a2014', '#2b2620', '#5c5246', '#a5472f', '#286c33', '#7a570e', '#b23224', 6, 1],
  ['Old Money', '#123524', '#0b2217', '#d4af3780', '#f5e6b014', '#f6ebd2', '#cdbf99', '#d4af37', '#8fe39b', '#f0c674', '#ff7b72', 6],
  ['Vault', '#202328', '#131518', '#c9a22770', '#ffffff12', '#f2f2f2', '#b9bcc2', '#e0b84a', '#7ce38b', '#ffc66d', '#ff6b6b', 4],
  ['Royal', '#241336', '#170b26', '#f2c14e80', '#ffffff16', '#fbf3ff', '#d2c2e6', '#f2c14e', '#8debb0', '#ffd27a', '#ff8a8a', 12],
  ['Banknote', '#eef4e6', '#dce9d2', '#4e8a5570', '#3e6b4412', '#1e3322', '#3f5a44', '#236a2e', '#1f7034', '#80560c', '#b23224', 6, 1],
];
const KEYS = ['top', 'bottom', 'edge', 'inset', 'white', 'grey', 'accent', 'good', 'warn', 'bad'];

function wear(look, x, y) {
  const s = document.documentElement.style;
  KEYS.forEach((k, i) => s.setProperty('--' + k, look[i + 1]));
  s.setProperty('--r', look[11] + 'px');
  s.setProperty('--glow', look[12] ? 0 : 1);
  s.setProperty('--goldink', look[12] ? '#ffffff' : '#1c1402');
  s.setProperty('--ink', look[12] ? '#ffffff' : '#08120c');
  s.colorScheme = look[12] ? 'light' : 'dark';
  Wall.look({ top: look[1], bottom: look[2], accent: look[7], gold: look[12] ? '#cf9a30' : look[9], bad: look[10], day: look[12] }, x, y);
  for (const b of $('swatches').children) b.setAttribute('aria-pressed', String(b.dataset.look === look[0]));
}
for (const look of LOOKS) {
  const b = document.createElement('button');
  b.className = 'swatch';
  b.dataset.look = look[0];
  const dot = document.createElement('span');
  dot.style.background = look[2];
  dot.style.borderColor = look[7];
  b.append(dot, look[0]);
  b.onclick = () => {
    const at = dot.getBoundingClientRect();
    wear(look, at.left + 13, at.top + 13);
    try { localStorage.setItem('look', look[0]); } catch { /* private window */ }
  };
  $('swatches').append(b);
}
let saved = null;
try { saved = localStorage.getItem('look'); } catch { /* private window */ }
wear(LOOKS.find((l) => l[0] === saved) ?? LOOKS[0]);

// ---------------------------------------------------------------- the wall behind it all

if (Wall.ok) Wall.start();
const pinned = $('pinned'), does = [...document.querySelectorAll('#does li')];
let chosen = false;
/** The coins draw the feature being pointed at. */
function show(li) {
  for (const x of does) x.classList.toggle('on', x === li);
  pinned.dataset.scene = li.dataset.scene;
}
for (const li of does) {
  const b = li.firstElementChild;
  for (const ev of ['pointerenter', 'focus', 'click']) b.addEventListener(ev, () => { chosen = true; show(li); });
}
show(does[0]);
// until you point at one, it goes through them by itself while it's on screen
let seen = false;
new IntersectionObserver((l) => { seen = l.at(-1).isIntersecting; }, { threshold: .35 }).observe(pinned);
if (!matchMedia('(prefers-reduced-motion: reduce)').matches) setInterval(() => {
  if (!chosen && seen && !document.hidden) show(does[(does.findIndex((x) => x.classList.contains('on')) + 1) % does.length]);
}, 4500);

// ---------------------------------------------------------------- game of bazaar

if (Wall.ok) {
  const root = document.documentElement;
  const bare = (on) => {
    root.classList.toggle('bare', on);
    $('gBare').textContent = on ? 'Show page' : 'Hide page';
    $('gBare').setAttribute('aria-pressed', String(on));
    Wall.life.bare(on);
  };
  const stop = () => {
    if (!Wall.life.on) return;
    bare(false);
    Wall.life.stop();
    root.classList.remove('playing');
    $('table').hidden = true;
    $('play').setAttribute('aria-pressed', 'false');
  };
  const start = () => {
    $('table').hidden = false;
    $('gPause').textContent = 'Pause';
    $('play').setAttribute('aria-pressed', 'true');
    root.classList.add('playing');
    Wall.life.start((g) => { $('score').textContent = `Round ${g.round}, ${g.alive.toLocaleString('en-US')} ${g.alive === 1 ? 'coin' : 'coins'}`; });
    const at = $('play').getBoundingClientRect();
    Wall.wave(at.left + at.width / 2, at.top + at.height / 2, { speed: 1300, turn: 1, push: 10 });
  };
  $('play').hidden = false;
  $('play').onclick = () => (Wall.life.on ? stop() : start());
  $('gPause').onclick = () => { $('gPause').textContent = Wall.life.pause() ? 'Go on' : 'Pause'; };
  $('gShuffle').onclick = () => Wall.life.shuffle();
  $('gClear').onclick = () => Wall.life.clear();
  $('gBare').onclick = () => bare(!root.classList.contains('bare'));
  $('gStop').onclick = () => { stop(); $('play').focus({ preventScroll: true }); };
  addEventListener('keydown', (e) => { if (e.key === 'Escape') { if (root.classList.contains('bare')) bare(false); else stop(); } });
}

// ---------------------------------------------------------------- the demo: one flip, played by clicking

const ICON = {
  gem: 'M12 2 4 9l8 13 8-13-8-7Zm0 0v20M4 9h16', buy: 'M12 4v16m0 0-6-6m6 6 6-6', sell: 'M12 20V4m0 0L6 10m6-6 6 6', coin: 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18Zm0 4v10m-3-7 3-3 3 3',
  box: 'M4 8l8-4 8 4v8l-8 4-8-4V8Zm0 0 8 4 8-4m-8 4v8', tag: 'M4 12V4h8l8 8-8 8-8-8Zm4-4h.01', check: 'M5 13l4 4L19 7', list: 'M5 6h14M5 12h14M5 18h14',
};
const ITEMS = [['Midnight Ore', 64, 41_000, 47_900], ['Sunfish Scale', 160, 9_400, 11_650], ['Frost Petal', 32, 118_000, 139_000], ['Copper Gear', 256, 5_200, 6_280]];
const TAX = 0.0125;
const short = (v) => (v >= 1e6 ? (v / 1e6).toFixed(2) + 'm' : v >= 1e3 ? (v / 1e3).toFixed(1) + 'k' : String(Math.round(v)));

let purse = 50e6, locked = 0, profit = 0, flips = 0, item = 0, step = 0, shown = 0, frame = 0;
const history = [0];

const STEPS = [
  (it) => ['Bazaar', 7, 'gem', 'BUY', 'accent', `Click ${it[0]}`, `${it[1]}x, best flip for your coins now`],
  (it) => [it[0], 5, 'buy', 'BUY', 'accent', 'Click Create Buy Order', `${it[1]}x at ${it[2].toLocaleString('en-US')}.1 each`],
  () => ['Your Bazaar Orders', 11, 'box', 'CLAIM', 'good', 'Claim your items', 'Your buy order filled'],
  (it) => [it[0], 8, 'sell', 'SELL', 'accent', 'Click Create Sell Offer', `0.1 under the best offer: ${(it[3] - 1).toLocaleString('en-US')}.9`],
  () => ['Your Bazaar Orders', 12, 'tag', 'FIX', 'warn', 'Undercut: relist it', 'Someone went lower. Cancel, then list again'],
  () => ['Your Bazaar Orders', 10, 'coin', 'CLAIM', 'good', 'Claim your coins', 'Sold. Profit counts now, after tax'],
];
const FILL = ['gem', 'box', 'tag', 'list', 'check', 'gem', 'box', 'coin', 'tag', 'list', 'gem', 'check', 'box', 'tag', 'coin', 'list', 'gem', 'tag', 'box', 'check'];

const icon = (n) => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${ICON[n]}"/></svg>`;

const slots = [];
for (let i = 0; i < 20; i++) {
  const b = document.createElement('button');
  b.className = 'slot';
  b.type = 'button';
  b.onclick = () => click(i);
  $('slots').append(b);
  slots.push(b);
}
const callout = document.createElement('p');
callout.className = 'callout';
$('chest').append(callout);

function draw() {
  const [title, at, ic, chip, tone, head, text] = STEPS[step](ITEMS[item]);
  $('chestTitle').textContent = title;
  slots.forEach((b, i) => {
    const on = i === at;
    b.className = on ? 'slot on' : 'slot';
    b.innerHTML = icon(on ? ic : FILL[(i * 7 + Math.floor(i / 5) * 3 + step * 3 + item) % FILL.length]);
    b.tabIndex = on ? 0 : -1;
    b.setAttribute('aria-label', on ? head : 'Empty slot in the demo');
    b.setAttribute('aria-hidden', String(!on));
  });
  callout.textContent = head;
  $('stepHead').textContent = head;
  $('stepText').textContent = text;
  $('chip').textContent = chip;
  $('next').style.setProperty('--tone', `var(--${tone})`);
  $('flips').textContent = flips + (flips === 1 ? ' flip' : ' flips');
  $('coins').textContent = (locked ? short(locked) + ' in orders, ' : '') + short(purse) + ' free';
  $('coinBar').style.transform = `scaleX(${Math.max(0.02, purse / (purse + locked))})`;
  const max = Math.max(1, ...history), n = Math.max(1, history.length - 1);
  const pts = history.map((v, i) => [(i / n) * 300, 58 - (v / max) * 50]);
  const d = pts.map((p, i) => (i ? 'L' : 'M') + p[0].toFixed(1) + ' ' + p[1].toFixed(1)).join('');
  $('curve').setAttribute('d', history.length > 1 ? d : 'M0 58L300 58');
  $('area').setAttribute('d', history.length > 1 ? d + 'L300 64L0 64Z' : '');
}

function count() {
  cancelAnimationFrame(frame);
  const go = () => {
    shown += (profit - shown) * 0.16;
    if (Math.abs(profit - shown) < 500 || matchMedia('(prefers-reduced-motion: reduce)').matches) shown = profit;
    $('profit').textContent = '+' + short(shown);
    if (shown !== profit) frame = requestAnimationFrame(go);
  };
  go();
}

function click(i) {
  const at = STEPS[step](ITEMS[item])[1];
  if (i !== at) { $('hint').textContent = 'Not that one. The glowing slot is next.'; return; }
  const it = ITEMS[item], focused = document.activeElement === slots[i], at0 = slots[i].getBoundingClientRect();
  // every click rolls out through the coins; a finished flip turns them all gold for a moment
  Wall.wave(at0.left + at0.width / 2, at0.top + at0.height / 2, step === 5 ? { speed: 1300, turn: 1, push: 16, gold: 1 } : { speed: 900, turn: 1, push: 9, reach: 620, gold: .45 });
  if (step === 1) { locked = it[1] * it[2]; purse -= locked; }
  if (step === 5) {
    const got = it[1] * it[3] * (1 - TAX), made = got - it[1] * it[2];
    purse += got;
    locked = 0;
    profit += made;
    flips++;
    history.push(profit);
    document.querySelector('.hero-num').classList.remove('hit');
    void document.querySelector('.hero-num').offsetWidth;
    document.querySelector('.hero-num').classList.add('hit');
    $('hint').textContent = flips === 1 ? `That's a flip: +${short(made)}. In the real game it's this, with real prices.` : `+${short(made)}. Made-up items, same idea.`;
    item = (item + 1) % ITEMS.length;
    count();
  } else $('hint').textContent = ['Now place the order.', 'Ordered. It fills while you do something else.', 'Got them. Now list them.', 'Listed. Then somebody undercuts you.', 'Back on top.'][step];
  step = (step + 1) % STEPS.length;
  draw();
  Wall.relayout();
  if (focused) slots[STEPS[step](ITEMS[item])[1]].focus({ preventScroll: true });
}
draw();
