import { DurableObject } from 'cloudflare:workers';
import { Hub } from './hub.js';
import { MOJANG_KEYS } from './mojang-keys.js';

// One hub for everyone, in one Durable Object, so every player sees the same list.
export class LiveBoard extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.hub = new Hub({ storage: ctx.storage, env, mojangKeys: MOJANG_KEYS });
  }

  async handle(ip, path, body) {
    const out = await this.hub.handle(ip, path, body);
    this.stay();
    return out;
  }

  /**
   * Cloudflare drops an idle object's memory after 10 seconds, and the live list is only in memory while reports come
   * every 15. A pending timer keeps it, so there's one for as long as someone's entry or sign-in could still count.
   */
  stay() {
    clearTimeout(this.awake);
    if (this.hub.remembers()) this.awake = setTimeout(() => {}, 60_000);
  }

  async tick() { await this.hub.tick(); }
}

const json = (status, body) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });
const PATHS = new Set(['/live', '/challenge', '/login', '/flex', '/forget', '/kofi', '/supporters']);
const hub = (env) => env.BOARD.get(env.BOARD.idFromName('all'));

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (!PATHS.has(path)) return json(404, { error: 'not found' });
    let body = null;
    if (request.method === 'POST') {
      const MAX = path === '/kofi' ? 12_000 : 4_000;
      if (Number(request.headers.get('content-length') ?? 0) > MAX) return json(413, { error: 'too big' });
      const text = await request.text();
      if (text.length > MAX) return json(413, { error: 'too big' });
      // Ko-fi sends a form with the tip as JSON in "data"
      try { body = JSON.parse(path === '/kofi' ? new URLSearchParams(text).get('data') : text); } catch { return json(400, { error: 'bad json' }); }
      if (body === null || typeof body !== 'object') return json(400, { error: 'bad json' });
    } else if (request.method !== 'GET') return json(405, { error: 'GET or POST' });
    const [status, out] = await hub(env).handle(request.headers.get('cf-connecting-ip') ?? 'unknown', path, body);
    const res = json(status, out);
    // the website reads this one
    if (path === '/supporters') { res.headers.set('access-control-allow-origin', '*'); res.headers.set('cache-control', 'public, max-age=300'); }
    return res;
  },

  async scheduled(event, env) { await hub(env).tick(); },
};
