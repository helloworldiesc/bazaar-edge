import { DurableObject } from 'cloudflare:workers';
import { Board } from './board.js';

// One board for everyone, in one Durable Object, so every player sees the same list.
export class LiveBoard extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.board = new Board();
  }

  async handle(ip, body) {
    return this.board.handle(ip, body);
  }
}

const json = (status, body) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });

export default {
  async fetch(request, env) {
    if (new URL(request.url).pathname !== '/live') return json(404, { error: 'not found' });
    let body = null;
    if (request.method === 'POST') {
      const text = await request.text();
      if (text.length > 600) return json(413, { error: 'too big' });
      try { body = JSON.parse(text); } catch { return json(400, { error: 'bad json' }); }
      if (body === null || typeof body !== 'object') return json(400, { error: 'bad json' });
    } else if (request.method !== 'GET') return json(405, { error: 'GET or POST' });
    const board = env.BOARD.get(env.BOARD.idFromName('all'));
    const [status, out] = await board.handle(request.headers.get('cf-connecting-ip') ?? 'unknown', body);
    return json(status, out);
  },
};
