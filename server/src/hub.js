// Everything the server does, apart from the web plumbing in index.js.
//   /live       who is flipping now (board.js, in memory only)
//   /challenge, /login   proving your Minecraft account (identity.js)
//   /flex       posts a win to Discord, when you press the button
//   /forget     deletes your leaderboard totals
//   /kofi       Ko-fi says someone tipped; /supporters lists who asked to be shown on the website
// tick() runs every few minutes: the leaderboard message, the live counter, and new version posts.
//
// Kept on disk: the Minecraft names supporters wrote in their tip (nothing else from Ko-fi), the leaderboard totals of players who joined it, when somebody last posted a win (for a day), and which
// Discord message is the leaderboard.

import { Board } from './board.js';
import { provenPlayer, Passes } from './identity.js';

const DAY = 86_400_000;
const PASS_MS = 7 * DAY, NONCE_MS = 120_000, MAX_NONCES = 500;
const FLEX_EVERY_MS = 120_000, FLEX_PER_DAY = 12;
const MAX_STEP = 3e8; // the most profit one report can add
const GREEN = 0x3ce08a, AMBER = 0xf0b64a;

const fin = (v) => typeof v === 'number' && Number.isFinite(v);
const hex = (bytes) => [...bytes].map((b) => b.toString(16).padStart(2, '0')).join('');
const unhex = (s) => Uint8Array.from(s.match(/../g), (x) => parseInt(x, 16));

export function coins(v) {
  const a = Math.abs(v), sign = v < 0 ? '-' : '+';
  for (const [n, s] of [[1e9, 'b'], [1e6, 'm'], [1e3, 'k']]) if (a >= n) return sign + (a / n).toFixed(a / n >= 100 ? 1 : 2) + s;
  return sign + Math.round(a);
}

/** Names and items as plain text: nothing in them can format, link or ping. */
export const plain = (s) => s.replace(/[\\`*_~|<>@#[\]()]/g, (c) => '\\' + c);

/** Weeks start on Monday, 00:00 UTC. */
export const week = (ms) => Math.floor((ms / DAY + 3) / 7);

export class Hub {
  constructor({ storage, env, mojangKeys, fetch = (...a) => globalThis.fetch(...a), now = Date.now }) {
    Object.assign(this, { storage, env, mojangKeys, fetch, now });
    this.board = new Board(now);
    this.nonces = new Map();  // one-time challenge -> when it ends
    this.sessions = new Map(); // live id -> { uuid, profit, flips, at }, to know what a report adds
    this.names = new Map();   // uuid -> { name, until }
  }

  async passes() {
    if (!this.passBook) {
      let secret = await this.storage.get('secret');
      if (!secret) await this.storage.put('secret', (secret = hex(crypto.getRandomValues(new Uint8Array(32)))));
      this.passBook = new Passes(unhex(secret));
    }
    return this.passBook;
  }

  /** Something that's only in memory and still needed. */
  remembers() { return this.board.flippers.size > 0 || [...this.nonces.values()].some((until) => until > this.now()); }

  features() { return { flex: !!this.env.WINS_WEBHOOK, leaderboard: !!this.env.LEADERBOARD_WEBHOOK }; }

  async handle(ip, path, body) {
    const now = this.now();
    if (path === '/live') return this.live(ip, body, now);
    if (path === '/kofi') return this.kofi(body);
    this.board.prune(now);
    if (!this.board.allow(ip, now)) return [429, { error: 'Too many requests. Wait a few seconds.' }];
    if (path === '/supporters') return [200, { supporters: await this.supporters() }];
    if (body === null) return [405, { error: 'POST only' }];
    switch (path) {
      case '/challenge': return this.challenge(now);
      case '/login': return this.login(body, now);
      case '/flex': return this.flex(body, now);
      case '/forget': return this.forget(body, now);
      default: return [404, { error: 'not found' }];
    }
  }

  // ---------------------------------------------------------------- live flippers and the leaderboard

  async live(ip, body, now) {
    let player = null;
    if (body && typeof body.pass === 'string') player = await (await this.passes()).read(body.pass, now);
    const [status, out] = this.board.handle(ip, body, player);
    if (status === 200 && player && body.leaderboard === true && body.leave !== true) await this.credit(player, body, now);
    if (status === 200) out.features = this.features();
    if (status === 200 && body && typeof body.pass === 'string' && !player) out.passExpired = true;
    return [status, out];
  }

  /** Adds what changed since this session's last report to the player's week and all-time totals. */
  async credit(player, r, now) {
    for (const [k, s] of this.sessions) if (now - s.at > 10 * 60_000) this.sessions.delete(k);
    const last = this.sessions.get(r.id);
    this.sessions.set(r.id, { uuid: player.uuid, profit: r.profit, flips: r.flips, at: now });
    // first report: the session may have started before joining, so only a fresh one counts from zero
    let from = null;
    if (last && last.uuid === player.uuid) from = r.flips < last.flips ? { profit: 0, flips: 0 } : last; // fewer flips: the session was reset
    else if (r.minutes <= 1) from = { profit: 0, flips: 0 };
    if (!from) return;
    const profit = Math.max(-MAX_STEP, Math.min(MAX_STEP, r.profit - from.profit));
    const flips = Math.max(0, Math.min(200, Math.floor(r.flips) - from.flips));
    if (!profit && !flips) return;
    for (const key of [`w:${week(now)}:${player.uuid}`, `a:${player.uuid}`]) {
      const t = (await this.storage.get(key)) ?? { profit: 0, flips: 0 };
      await this.storage.put(key, { name: player.name, profit: t.profit + profit, flips: t.flips + flips });
    }
  }

  async forget(body, now) {
    const player = await (await this.passes()).read(String(body.pass), now);
    if (!player) return [401, { error: 'Sign in again.' }];
    const gone = [`a:${player.uuid}`, `f:${player.uuid}`]; // a supporter's star stays
    for (const key of (await this.storage.list({ prefix: 'w:' })).keys()) if (key.endsWith(':' + player.uuid)) gone.push(key);
    for (const key of gone) await this.storage.delete(key);
    for (const [k, s] of this.sessions) if (s.uuid === player.uuid) this.sessions.delete(k);
    return [200, { ok: true }];
  }

  // ---------------------------------------------------------------- signing in

  challenge(now) {
    for (const [k, until] of this.nonces) if (until < now) this.nonces.delete(k);
    if (this.nonces.size >= MAX_NONCES) return [503, { error: 'Busy, try again in a minute.' }];
    const nonce = hex(crypto.getRandomValues(new Uint8Array(24)));
    this.nonces.set(nonce, now + NONCE_MS);
    return [200, { nonce }];
  }

  async login(body, now) {
    const until = this.nonces.get(body.nonce);
    this.nonces.delete(body.nonce); // each challenge works once
    if (!until || until < now) return [401, { error: 'That sign-in took too long. Try again.' }];
    if (!(await provenPlayer(body, body.nonce, this.mojangKeys, now))) return [401, { error: 'Mojang\'s signature didn\'t match.' }];
    const name = await this.nameOf(body.uuid, now);
    if (!name) return [502, { error: 'Couldn\'t look up your name. Try again later.' }];
    return [200, { pass: await (await this.passes()).issue({ uuid: body.uuid, name, until: now + PASS_MS }), name }];
  }

  /** The name that belongs to an account right now. Mojang refuses Cloudflare, so this asks playerdb.co. */
  async nameOf(uuid, now) {
    const known = this.names.get(uuid);
    if (known && known.until > now) return known.name;
    try {
      const res = await this.fetch('https://playerdb.co/api/player/minecraft/' + uuid, { headers: { 'user-agent': 'BazaarEdge' } });
      const p = (await res.json())?.data?.player;
      if (!res.ok || p?.raw_id !== uuid || !/^[A-Za-z0-9_]{2,16}$/.test(p.username)) return null;
      if (this.names.size > 2000) this.names.clear();
      this.names.set(uuid, { name: p.username, until: now + DAY });
      return p.username;
    } catch {
      return null;
    }
  }

  // ---------------------------------------------------------------- wins

  async flex(body, now) {
    if (!this.env.WINS_WEBHOOK) return [503, { error: 'The Discord isn\'t connected yet.' }];
    const player = await (await this.passes()).read(String(body.pass), now);
    if (!player) return [401, { error: 'Sign in again.' }];
    const embed = flexEmbed(player, body, await this.isSupporter(player.name));
    if (!embed) return [400, { error: 'That win can\'t be posted.' }];
    const key = 'f:' + player.uuid, day = Math.floor(now / DAY);
    let used = await this.storage.get(key);
    if (!used || used.day !== day) used = { day, n: 0, last: used?.last ?? 0 };
    const wait = used.last + FLEX_EVERY_MS - now;
    if (wait > 0) return [429, { error: `Wait ${Math.ceil(wait / 1000)} seconds before the next one.` }];
    if (used.n >= FLEX_PER_DAY) return [429, { error: 'That\'s all for today.' }];
    await this.storage.put(key, { day, n: used.n + 1, last: now }); // before posting, so a burst can't get through
    const res = await this.send(this.env.WINS_WEBHOOK, { embeds: [embed] });
    if (!res?.ok) {
      await this.storage.put(key, used);
      return [502, { error: 'Discord didn\'t take it. Try again later.' }];
    }
    return [200, { ok: true }];
  }

  // ---------------------------------------------------------------- supporters

  /** A Ko-fi tip. Only a Minecraft name written as "MC: Name" in the message is kept, and whether the tip was public. */
  async kofi(tip) {
    const token = this.env.KOFI_TOKEN;
    if (!token || !tip || tip.verification_token !== token) return [401, { error: 'no' }];
    if (tip.type !== 'Donation' && tip.type !== 'Subscription') return [200, { ok: true }];
    const name = supporterName(tip.message);
    if (!name) return [200, { ok: true }];
    const key = 's:' + name.toLowerCase(), was = await this.storage.get(key);
    await this.storage.put(key, { name, shown: tip.is_public === true || was?.shown === true });
    return [200, { ok: true }];
  }

  async supporters() {
    return [...(await this.storage.list({ prefix: 's:' })).values()].filter((x) => x.shown).map((x) => x.name);
  }

  async isSupporter(name) { return !!(await this.storage.get('s:' + name.toLowerCase())); }

  async send(hook, message, method = 'POST', path = '') {
    try {
      const res = await this.fetch(`${hook}${path}?wait=true`, { method, headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ ...message, allowed_mentions: { parse: [] } }) });
      return { ok: res.ok, status: res.status, body: res.ok ? await res.json().catch(() => null) : null };
    } catch {
      return null;
    }
  }

  // ---------------------------------------------------------------- every few minutes

  async tick() {
    const now = this.now();
    this.board.prune(now);
    for (const job of ['counter', 'leaderboard', 'updates', 'tidy']) try { await this[job](now); } catch (e) { console.error(job, String(e)); }
  }

  async counter() {
    const { BOT_TOKEN, COUNTER_CHANNEL_ID } = this.env;
    if (!BOT_TOKEN || !COUNTER_CHANNEL_ID) return;
    const name = `🟢│Live flippers: ${this.board.flippers.size}`;
    const url = 'https://discord.com/api/v10/channels/' + COUNTER_CHANNEL_ID;
    const headers = { authorization: 'Bot ' + BOT_TOKEN, 'content-type': 'application/json' };
    const said = async (what, res) => console.error(`counter: ${what}: ${res.status} ${(await res.text()).slice(0, 200)}`);
    // what Discord shows now, not what was sent last: a name changed by hand or lost on the way gets put right
    const now = await this.fetch(url, { headers });
    if (!now.ok) await said('read', now);
    else {
      const shown = (await now.json()).name;
      if (shown === name) return;
      console.log(`counter: "${shown}" -> "${name}"`);
    }
    const res = await this.fetch(url, { method: 'PATCH', headers, body: JSON.stringify({ name }) });
    if (!res.ok) await said('rename', res);
  }

  async leaderboard(now) {
    const hook = this.env.LEADERBOARD_WEBHOOK;
    if (!hook) return;
    const stars = new Set([...(await this.storage.list({ prefix: 's:' })).keys()].map((k) => k.slice(2)));
    const star = (name) => (stars.has(name.toLowerCase()) ? ' ★' : '');
    const top = async (prefix) => [...(await this.storage.list({ prefix })).values()].sort((a, b) => b.profit - a.profit).slice(0, 10)
      .map((t, i) => `**${i + 1}.** ${plain(t.name)}${star(t.name)}  ${coins(t.profit)}  (${t.flips} flip${t.flips === 1 ? '' : 's'})`).join('\n') || 'Nobody yet';
    const embed = { title: 'Leaderboard', color: AMBER,
      fields: [{ name: 'This week', value: await top(`w:${week(now)}:`) }, { name: 'All time', value: await top('a:') }],
      footer: { text: 'Join in the mod: settings, Orders tab. Weeks start on Monday, UTC. Profit is what the mod reports.' } };
    const text = JSON.stringify(embed), was = await this.storage.get('leaderboard');
    if (was?.text === text && was.hook === hookId(hook)) return;
    const known = was?.hook === hookId(hook) ? was.id : null;
    let res = known ? await this.send(hook, { embeds: [embed] }, 'PATCH', '/messages/' + known) : null;
    let id = known;
    if (!known || res?.status === 404) { res = await this.send(hook, { embeds: [embed] }); id = res?.body?.id; }
    if (res?.ok && id) await this.storage.put('leaderboard', { id, text, hook: hookId(hook) });
  }

  /** Posts the newest entry of the notes that are published with each version, once. */
  async updates() {
    const { UPDATES_WEBHOOK: hook, NOTES_URL: url } = this.env;
    if (!hook || !url) return;
    const res = await this.fetch(url, { cf: { cacheTtl: 60 } });
    if (!res.ok) return;
    const note = newestNote(await res.text());
    if (!note || (await this.storage.get('note')) === note.title) return;
    const sent = await this.send(hook, { embeds: [{ title: note.title, description: note.text, color: GREEN,
      footer: { text: 'Players with live updates on already have it.' } }] });
    if (sent?.ok) await this.storage.put('note', note.title);
  }

  async tidy(now) {
    const keep = week(now) - 1, today = Math.floor(now / DAY);
    for (const key of (await this.storage.list({ prefix: 'w:' })).keys()) if (Number(key.split(':')[1]) < keep) await this.storage.delete(key);
    for (const [key, f] of await this.storage.list({ prefix: 'f:' })) if (f.day < today - 1) await this.storage.delete(key);
  }
}

const hookId = (hook) => hook.split('/').slice(-2)[0];

/** The first "## title" section of the notes, or null. */
export function newestNote(md) {
  const m = md.replace(/\r/g, '').match(/^## (.+)\n([\s\S]*?)(?=^## |$(?![\s\S]))/m);
  if (!m) return null;
  const text = m[2].trim();
  return text ? { title: m[1].trim().slice(0, 200), text: text.slice(0, 3500) } : null;
}

/** The name in "MC: Name" anywhere in a tip's message, or null. */
export function supporterName(message) {
  const m = typeof message === 'string' ? message.match(/\bMC\s*[:=]\s*@?([A-Za-z0-9_]{2,16})(?![A-Za-z0-9_])/i) : null;
  return m ? m[1] : null;
}

/** What a win looks like on Discord, or null when it doesn't make sense. */
export function flexEmbed(player, b, supporter = false) {
  const author = { name: player.name + (supporter ? '  ★ Supporter' : ''), icon_url: `https://mc-heads.net/avatar/${player.uuid}/64` };
  const footer = { text: 'Shared from Bazaar Edge. Account checked, profit as reported by the mod.' };
  if (!fin(b.profit) || b.profit < 1 || b.profit > 1e11) return null;
  if (b.kind === 'sale') {
    if (typeof b.item !== 'string' || !/^[A-Za-z0-9 '+.:\-]{2,48}$/.test(b.item) || !Number.isSafeInteger(b.qty) || b.qty < 1 || b.qty > 1e6) return null;
    return { author, footer, color: GREEN, title: `${coins(b.profit)} on one flip`, description: `Sold **${b.qty.toLocaleString('en-US')}x ${plain(b.item)}**` };
  }
  if (b.kind === 'alltime') {
    if (!Number.isSafeInteger(b.flips) || b.flips < 1 || b.flips > 1e7) return null;
    const fields = [{ name: 'Flips', value: b.flips.toLocaleString('en-US'), inline: true }];
    const item = (name, label, value) => {
      if (name === undefined && value === undefined) return true;
      if (typeof name !== 'string' || !/^[A-Za-z0-9 '+.:\-]{2,48}$/.test(name) || !fin(value) || value < 1 || value > 1e11) return false;
      fields.push({ name: label, value: `${coins(value)} (${plain(name)})`, inline: true });
      return true;
    };
    if (!item(b.bestItem, 'Best flip', b.best) || !item(b.topItem, 'Top earner', b.top)) return null;
    return { author, footer, color: AMBER, title: `${coins(b.profit)} all time`, fields };
  }
  if (b.kind === 'session') {
    if (!Number.isSafeInteger(b.flips) || b.flips < 1 || b.flips > 1e5 || !Number.isSafeInteger(b.minutes) || b.minutes < 1 || b.minutes > 1e5) return null;
    const time = b.minutes < 60 ? `${b.minutes}m` : `${Math.floor(b.minutes / 60)}h ${b.minutes % 60}m`;
    const fields = [{ name: 'Flips', value: String(b.flips), inline: true }, { name: 'Time', value: time, inline: true }];
    if (fin(b.perHour) && Math.abs(b.perHour) <= 1e11) fields.push({ name: 'Per hour', value: coins(b.perHour), inline: true });
    return { author, footer, color: AMBER, title: `${coins(b.profit)} this session`, fields };
  }
  return null;
}
