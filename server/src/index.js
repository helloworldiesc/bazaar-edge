import { DurableObject } from 'cloudflare:workers';
import { Hub } from './hub.js';
import { MOJANG_KEYS } from './mojang-keys.js';

// One hub for everyone, in one Durable Object, so every player sees the same list.
export class LiveBoard extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.hub = new Hub({ storage: ctx.storage, env, mojangKeys: MOJANG_KEYS });
  }

  async handle(ip, path, body) { return this.hub.handle(ip, path, body); }

  async tick() { await this.hub.tick(); }
}

const json = (status, body) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });
const PATHS = new Set(['/live', '/challenge', '/login', '/flex', '/forget']);
const hub = (env) => env.BOARD.get(env.BOARD.idFromName('all'));

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (!PATHS.has(path)) return json(404, { error: 'not found' });
    let body = null;
    if (request.method === 'POST') {
      if (Number(request.headers.get('content-length') ?? 0) > 4000) return json(413, { error: 'too big' });
      const text = await request.text();
      if (text.length > 4000) return json(413, { error: 'too big' });
      try { body = JSON.parse(text); } catch { return json(400, { error: 'bad json' }); }
      if (body === null || typeof body !== 'object') return json(400, { error: 'bad json' });
    } else if (request.method !== 'GET') return json(405, { error: 'GET or POST' });
    const [status, out] = await hub(env).handle(request.headers.get('cf-connecting-ip') ?? 'unknown', path, body);
    return json(status, out);
  },

  async scheduled(event, env) { await hub(env).tick(); },
};
