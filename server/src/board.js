// Who is flipping right now. Kept in memory only: nothing is stored, and a flipper is forgotten 45 seconds after
// their last report.

const LIVE_MS = 45_000;
const MAX_FLIPPERS = 300, MAX_SHOWN = 100;
const MAX_PER_IP = 4;                     // flippers behind one address
const IP_WINDOW_MS = 10_000, IP_MAX = 12; // requests per address per window

const num = (v, min, max) => (typeof v === 'number' && Number.isFinite(v) ? Math.max(min, Math.min(max, v)) : null);

export class Board {
  constructor(now = Date.now) {
    this.now = now;
    this.flippers = new Map(); // secret id -> what they reported
    this.hits = new Map();     // address -> { from, n }
  }

  /** Returns [status, body]. `body` is the parsed report, or null to only look. `player` is set when their account is checked. */
  handle(ip, body, player = null) {
    const now = this.now();
    this.prune(now);
    if (!this.allow(ip, now)) return [429, { error: 'slow down' }];
    let id = null;
    if (body !== null) {
      id = body.id;
      if (typeof id !== 'string' || !/^[0-9a-f]{32}$/.test(id)) return [400, { error: 'bad id' }];
      if (body.leave === true) this.flippers.delete(id);
      else {
        const r = this.read(body);
        if (!r) return [400, { error: 'bad report' }];
        if (!this.flippers.has(id)) {
          let same = 0;
          for (const f of this.flippers.values()) if (f.ip === ip) same++;
          if (same >= MAX_PER_IP || this.flippers.size >= MAX_FLIPPERS) return [429, { error: 'full' }];
        }
        if (r.name && player) r.name = player.name;
        // a name someone live is already using can't be taken by anyone else, unless it's checked to be theirs
        if (r.name) for (const [k, f] of this.flippers) if (k !== id && f.name && f.name.toLowerCase() === r.name.toLowerCase()) {
          if (player) f.name = null; else { r.name = null; break; }
        }
        this.flippers.set(id, { ...r, checked: !!player, ip, at: now });
      }
    }
    return [200, this.list(id)];
  }

  read(b) {
    const named = b.name !== null && b.name !== undefined;
    if (named && !(typeof b.name === 'string' && /^[A-Za-z0-9_]{2,16}$/.test(b.name))) return null;
    const profit = num(b.profit, -1e12, 1e12), pending = num(b.pending, -1e12, 1e12);
    const flips = num(b.flips, 0, 1e6), minutes = num(b.minutes, 0, 1e5);
    if (profit === null || pending === null || flips === null || minutes === null) return null;
    return { name: named ? b.name : null, profit, pending, flips: Math.floor(flips), minutes: Math.floor(minutes),
      perHour: num(b.perHour, -1e12, 1e12) };
  }

  /** Never includes ids or addresses: only what people chose to show. */
  list(id) {
    const all = [...this.flippers].map(([k, f]) => ({ name: f.name, profit: f.profit, perHour: f.perHour, flips: f.flips,
      pending: f.pending, minutes: f.minutes, you: k === id }));
    all.sort((a, b) => (b.perHour ?? -1e13) - (a.perHour ?? -1e13) || b.profit - a.profit);
    const shown = all.slice(0, MAX_SHOWN);
    const me = all.find((f) => f.you);
    if (me && !shown.includes(me)) shown[shown.length - 1] = me;
    return { live: all.length, flippers: shown };
  }

  allow(ip, now) {
    let h = this.hits.get(ip);
    if (!h) this.hits.set(ip, (h = { from: now, n: 0 }));
    return ++h.n <= IP_MAX;
  }

  prune(now) {
    for (const [k, f] of this.flippers) if (now - f.at > LIVE_MS) this.flippers.delete(k);
    for (const [k, h] of this.hits) if (now - h.from >= IP_WINDOW_MS) this.hits.delete(k);
  }
}
