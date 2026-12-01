import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, createSign } from 'node:crypto';
import { Hub, coins, week, newestNote, supporterName } from './src/hub.js';
import { CHALLENGE_PREFIX } from './src/identity.js';

const UUID = '069a79f444e94726a5befca90e38aaf5', NAME = 'Some_Player';
const rsa = () => generateKeyPairSync('rsa', { modulusLength: 2048 });
const spki = (k) => k.publicKey.export({ type: 'spki', format: 'der' });
const mojang = rsa(), mine = rsa();

class Store {
  constructor() { this.m = new Map(); }
  async get(k) { return structuredClone(this.m.get(k)); }
  async put(k, v) { this.m.set(k, structuredClone(v)); }
  async delete(k) { return this.m.delete(k); }
  async list({ prefix }) { return new Map([...this.m].filter(([k]) => k.startsWith(prefix)).sort()); }
}

function make(env = {}) {
  let t = Date.UTC(2026, 10, 29, 12), seen = [], reply = () => ({ status: 200, body: { id: 'msg1' } });
  const fetch = async (url, o = {}) => {
    if (url.startsWith('https://playerdb.co/')) return Response.json({ data: { player: { username: NAME, raw_id: url.split('/').pop() } } });
    seen.push({ url, method: o.method ?? 'GET', body: o.body ? JSON.parse(o.body) : null, auth: o.headers?.authorization });
    const r = reply(url, o);
    return new Response(typeof r.body === 'string' ? r.body : JSON.stringify(r.body), { status: r.status });
  };
  const storage = new Store();
  const hub = new Hub({ storage, fetch, now: () => t, mojangKeys: [spki(mojang).toString('base64')],
    env: { WINS_WEBHOOK: 'https://d/w/1/tok', LEADERBOARD_WEBHOOK: 'https://d/w/2/tok', UPDATES_WEBHOOK: 'https://d/w/3/tok', NOTES_URL: 'https://n/notes', BOT_TOKEN: 'bt', COUNTER_CHANNEL_ID: '9', ...env } });
  return { hub, storage, seen, wait: (ms) => { t += ms; }, at: () => t, reply: (f) => { reply = f; } };
}

function proof(nonce, { uuid = UUID, expires, signer = mojang, player = mine, sent = mine, prefix = CHALLENGE_PREFIX, payloadUuid = uuid } = {}) {
  const key = spki(sent), payload = Buffer.alloc(24 + key.length);
  Buffer.from(payloadUuid, 'hex').copy(payload, 0);
  payload.writeBigInt64BE(BigInt(expires), 16);
  key.copy(payload, 24);
  return { nonce, uuid, expires, key: key.toString('base64'), keySignature: createSign('RSA-SHA1').update(payload).sign(signer.privateKey).toString('base64'),
    signature: createSign('RSA-SHA256').update(prefix + nonce).sign(player.privateKey).toString('base64') };
}
async function login(x, over = {}) {
  const [, { nonce }] = await x.hub.handle('ip', '/challenge', {});
  return x.hub.handle('ip', '/login', proof(nonce, { expires: x.at() + 3600_000, ...over }));
}
const pass = async (x) => (await login(x))[1].pass;
const id = '0'.repeat(31) + '1';
const rep = (p, over = {}) => ({ id, name: NAME, profit: 0, perHour: 1e6, flips: 0, pending: 0, minutes: 0, pass: p, leaderboard: true, ...over });

test('a real proof signs you in under the name of that account', async () => {
  const [s, out] = await login(make());
  assert.equal(s, 200);
  assert.equal(out.name, NAME);
});

test('forged proofs are refused', async () => {
  for (const over of [{ signer: rsa() }, { player: rsa() }, { payloadUuid: 'f'.repeat(32) }, { expires: 5 }, { prefix: 'chat ' }, { uuid: 'x' }])
    assert.equal((await login(make(), over))[0], 401, JSON.stringify(Object.keys(over)));
});

test('a challenge works once and runs out', async () => {
  const x = make(), [, { nonce }] = await x.hub.handle('ip', '/challenge', {});
  const p = proof(nonce, { expires: x.at() + 1e6 });
  assert.equal((await x.hub.handle('ip', '/login', p))[0], 200);
  assert.equal((await x.hub.handle('ip', '/login', p))[0], 401);
  const [, two] = await x.hub.handle('ip', '/challenge', {});
  x.wait(121_000);
  assert.equal((await x.hub.handle('ip', '/login', proof(two.nonce, { expires: x.at() + 1e6 })))[0], 401);
  assert.equal((await x.hub.handle('ip', '/login', proof('made up', { expires: x.at() + 1e6 })))[0], 401);
});

test('passes cannot be edited and end after a week', async () => {
  const x = make(), p = await pass(x), [body, sig] = p.split('.');
  const other = btoa(JSON.stringify({ uuid: UUID, name: 'Other', until: 9e15 })).replace(/=+$/, '');
  for (const bad of [other + '.' + sig, body + '.AAAA', '', 'x.y.z', undefined]) assert.equal((await x.hub.handle('ip' + bad, '/flex', { pass: bad }))[0], 401);
  x.wait(8 * 86_400_000);
  assert.equal((await x.hub.handle('ip', '/flex', { pass: p }))[0], 401);
});

test('a win is posted under the checked name and pings nobody', async () => {
  const x = make(), p = await pass(x);
  const [s] = await x.hub.handle('ip', '/flex', { pass: p, name: 'Faker', kind: 'sale', item: 'Looting VII', qty: 3, profit: 12_345_678 });
  assert.equal(s, 200);
  const m = x.seen.at(-1);
  assert.equal(m.url, 'https://d/w/1/tok?wait=true');
  assert.deepEqual(m.body.allowed_mentions, { parse: [] });
  const e = m.body.embeds[0];
  assert.equal(e.author.name, NAME);
  assert.equal(e.title, '+12.35m on one flip');
  assert.equal(e.description, 'Sold **3x Looting VII**');
});

test('wins are limited, and a failed post does not use one up', async () => {
  const x = make(), p = await pass(x), win = { pass: p, kind: 'session', profit: 5e6, flips: 3, minutes: 61, perHour: 4.9e6 };
  x.reply(() => ({ status: 500, body: {} }));
  assert.equal((await x.hub.handle('ip', '/flex', win))[0], 502);
  x.reply(() => ({ status: 200, body: {} }));
  for (let i = 0; i < 12; i++) {
    assert.equal((await x.hub.handle('ip', '/flex', win))[0], 200);
    if (!i) assert.equal((await x.hub.handle('ip', '/flex', win))[0], 429);
    x.wait(120_000);
  }
  assert.match((await x.hub.handle('ip', '/flex', win))[1].error, /today/);
});

test('odd wins are refused', async () => {
  const x = make(), p = await pass(x);
  const bad = [{ kind: 'sale', item: '[free](http://x)', qty: 1, profit: 5 }, { kind: 'sale', item: '@everyone', qty: 1, profit: 5 }, { kind: 'sale', item: 'A B', qty: 1.5, profit: 5 },
    { kind: 'sale', item: 'A B', qty: 1, profit: -5 }, { kind: 'sale', item: 'A B', qty: 1, profit: 1e15 }, { kind: 'session', profit: 5, flips: 0, minutes: 3 }, { kind: 'x', profit: 5 }];
  for (const [i, b] of bad.entries()) assert.equal((await x.hub.handle('ip' + i, '/flex', { pass: p, ...b }))[0], 400, JSON.stringify(b));
  assert.equal(x.seen.length, 0);
});

test('the leaderboard adds up what changes, and only when you joined it', async () => {
  const x = make(), p = await pass(x), a = async () => x.storage.m.get('a:' + UUID);
  await x.hub.handle('ip', '/live', rep(p, { leaderboard: false, profit: 9e6 }));
  await x.hub.handle('ip', '/live', rep(undefined, { profit: 9e6 }));
  assert.equal(await a(), undefined);
  await x.hub.handle('ip', '/live', rep(p, { minutes: 50, profit: 9e6, flips: 4 })); // a session from before joining
  assert.equal(await a(), undefined);
  await x.hub.handle('ip', '/live', rep(p, { minutes: 51, profit: 10e6, flips: 5 }));
  await x.hub.handle('ip', '/live', rep(p, { minutes: 52, profit: 9.5e6, flips: 6 })); // a loss
  assert.deepEqual(await a(), { name: NAME, profit: 0.5e6, flips: 2 });
  await x.hub.handle('ip', '/live', rep(p, { minutes: 0, profit: 2e6, flips: 1 })); // reset: does not wipe what was earned
  assert.deepEqual(await a(), { name: NAME, profit: 2.5e6, flips: 3 });
  await x.hub.handle('ip', '/live', rep(p, { minutes: 1, profit: 9e11, flips: 2 }));
  assert.equal((await a()).profit, 302.5e6); // one report can only add so much
});

test('leaving the leaderboard deletes everything about you', async () => {
  const x = make(), p = await pass(x);
  await x.hub.handle('ip', '/live', rep(p, { profit: 1e6, flips: 1 }));
  await x.hub.handle('ip', '/flex', { pass: p, kind: 'sale', item: 'Wheat', qty: 1, profit: 5 });
  assert.equal((await x.hub.handle('ip', '/forget', { pass: p }))[0], 200);
  assert.deepEqual([...x.storage.m.keys()].filter((k) => k.includes(UUID)), []);
});

test('a checked player keeps their name on the live list', async () => {
  const x = make(), p = await pass(x);
  await x.hub.handle('other', '/live', { ...rep(undefined), id: 'a'.repeat(32) }); // someone using the name unchecked
  const [, out] = await x.hub.handle('ip', '/live', rep(p));
  assert.equal(out.flippers.find((f) => f.you).name, NAME);
  assert.equal(out.flippers.find((f) => !f.you).name, null);
  assert.equal(out.features.flex, true);
  // and nobody can show a name that isn't theirs with a pass
  const [, two] = await x.hub.handle('ip', '/live', rep(p, { name: 'Notch' }));
  assert.equal(two.flippers.find((f) => f.you).name, NAME);
});

test('anonymous stays anonymous and is never credited by name', async () => {
  const x = make(), p = await pass(x);
  const [, out] = await x.hub.handle('ip', '/live', rep(p, { name: null, leaderboard: false, profit: 5e6, flips: 1 }));
  assert.equal(out.flippers[0].name, null);
  assert.ok(![...x.storage.m.keys()].some((k) => k.includes(UUID)));
});

test('tick: counter, leaderboard and notes, each only when they change', async () => {
  const x = make(), p = await pass(x);
  let shown = 'Live flippers: soon';
  x.reply((url, o) => (url.includes('/channels/9') ? { status: 200, body: { name: (shown = o.body ? JSON.parse(o.body).name : shown) } } : url === 'https://n/notes' ? { status: 200, body: '# Notes\n\n## 29 Nov: Live flippers\n- one\n- two\n\n## Older\n- x\n' } : { status: 200, body: { id: 'm7' } }));
  await x.hub.handle('ip', '/live', rep(p, { profit: 1.5e6, flips: 1 }));
  await x.hub.tick();
  const by = (u) => x.seen.filter((s) => s.url.includes(u));
  assert.deepEqual(by('/channels/9').map((s) => [s.method, s.body?.name, s.auth]), [['GET', undefined, 'Bot bt'], ['PATCH', '🟢│Live flippers: 1', 'Bot bt']]);
  assert.equal(by('/w/2/tok')[0].method, 'POST');
  assert.match(by('/w/2/tok')[0].body.embeds[0].fields[0].value, /\*\*1\.\*\* Some\\_Player {2}\+1\.50m {2}\(1 flip\)/);
  assert.equal(by('/w/3/tok')[0].body.embeds[0].title, '29 Nov: Live flippers');
  assert.equal(by('/w/3/tok')[0].body.embeds[0].description, '- one\n- two');
  x.seen.length = 0;
  await x.hub.tick();
  assert.deepEqual(x.seen.map((s) => s.url), ['https://discord.com/api/v10/channels/9', 'https://n/notes']); // looked, changed nothing
  // the counter was renamed by hand, or a rename got lost: the next run puts it right
  shown = '🟢│Live flippers: 0';
  await x.hub.tick();
  assert.equal(shown, '🟢│Live flippers: 1');
  await x.hub.handle('ip', '/live', rep(p, { profit: 2.5e6, flips: 2 }));
  await x.hub.tick();
  assert.equal(by('/w/2/tok')[0].method, 'PATCH');
  assert.equal(by('/w/2/tok')[0].url, 'https://d/w/2/tok/messages/m7?wait=true');
  // the message was deleted by hand: a new one is posted
  x.seen.length = 0;
  x.reply((url, o) => (o.method === 'PATCH' ? { status: 404, body: {} } : { status: 200, body: { id: 'm8' } }));
  await x.hub.handle('ip', '/live', rep(p, { profit: 3.5e6, flips: 3 }));
  await x.hub.tick();
  assert.deepEqual(by('/w/2/tok').map((s) => s.method), ['PATCH', 'POST']);
});

test('only a live flipper or an open sign-in has to stay in memory', async () => {
  const x = make();
  assert.equal(x.hub.remembers(), false);
  await x.hub.handle('ip', '/live', null);
  assert.equal(x.hub.remembers(), false); // only looking
  await x.hub.handle('ip', '/live', rep(null));
  assert.equal(x.hub.remembers(), true);
  x.wait(46_000);
  await x.hub.handle('ip', '/live', null);
  assert.equal(x.hub.remembers(), false);
  await x.hub.handle('ip', '/challenge', {});
  assert.equal(x.hub.remembers(), true);
});

test('all-time stats: posted with the best flip and top earner, nothing odd gets in', async () => {
  const x = make(), p = await pass(x);
  const flex = (o) => x.hub.handle('ip', '/flex', { pass: p, kind: 'alltime', profit: 4.79e8, flips: 525, ...o });
  assert.equal((await flex({ bestItem: '@everyone', best: 5 }))[0], 400);
  assert.equal((await flex({ bestItem: 'Looting VII' }))[0], 400); // a name without its coins
  assert.equal((await flex({ flips: 0 }))[0], 400);
  assert.equal((await flex({ bestItem: 'Looting VII', best: 2.26e7, topItem: "Bobbin' Time III", top: 6.1e7 }))[0], 200);
  const e = x.seen.find((s) => s.url.includes('/w/1/tok')).body.embeds[0];
  assert.equal(e.title, '+479.0m all time');
  assert.deepEqual(e.fields.map((f) => f.value), ['525', '+22.60m (Looting VII)', "+61.00m (Bobbin' Time III)"]);
  x.wait(120_000);
  assert.equal((await flex({}))[0], 200); // without either
});

test('nothing configured: nothing is sent', async () => {
  const x = make({ WINS_WEBHOOK: undefined, LEADERBOARD_WEBHOOK: undefined, UPDATES_WEBHOOK: undefined, BOT_TOKEN: undefined });
  await x.hub.tick();
  assert.equal(x.seen.length, 0);
  assert.equal((await x.hub.handle('ip', '/flex', {}))[0], 503);
  assert.deepEqual((await x.hub.handle('ip', '/live', null))[1].features, { flex: false, leaderboard: false });
});

test('old weeks are cleared, small things', async () => {
  const x = make();
  await x.storage.put('w:1:' + UUID, {});
  await x.storage.put('f:' + UUID, { day: 3 });
  await x.hub.tick();
  assert.ok(!x.storage.m.has('w:1:' + UUID) && !x.storage.m.has('f:' + UUID));
  assert.equal(coins(123_456_789), '+123.5m');
  assert.equal(coins(-950), '-950');
  const mon = Date.UTC(2026, 10, 30);
  assert.equal(week(mon), week(mon - 1) + 1);
  assert.equal(newestNote('nothing here'), null);
  assert.equal(newestNote('## Only\ntext').text, 'text');
});

test('tips: only with the right token, only the name is kept, the star follows the account', async () => {
  const x = make({ KOFI_TOKEN: 'kt' }), p = await pass(x);
  const tip = (over = {}) => ({ verification_token: 'kt', type: 'Donation', is_public: true, from_name: 'Real Person', message: `love it! MC: ${NAME}`, email: 'someone@example.com', amount: '3.00', ...over });
  for (const bad of [null, {}, tip({ verification_token: 'x' }), tip({ verification_token: undefined })]) assert.equal((await x.hub.handle('ip', '/kofi', bad))[0], 401);
  assert.equal((await make().hub.handle('ip', '/kofi', tip({ verification_token: undefined })))[0], 401); // no token set
  assert.equal((await x.hub.handle('ip', '/kofi', tip({ message: 'thanks' })))[0], 200);
  assert.equal((await x.hub.handle('ip', '/kofi', tip({ type: 'Shop Order' })))[0], 200);
  assert.equal((await x.hub.handle('ip', '/kofi', tip({ message: null })))[0], 200);
  assert.deepEqual((await x.hub.handle('ip', '/supporters', null))[1], { supporters: [] });
  assert.equal((await x.hub.handle('ip', '/kofi', tip({ is_public: false })))[0], 200);
  assert.deepEqual((await x.hub.handle('ip', '/supporters', null))[1], { supporters: [] }); // private: star, but not on the website
  await x.hub.handle('ip', '/flex', { pass: p, kind: 'sale', item: 'Wheat', qty: 1, profit: 5 });
  assert.equal(x.seen.at(-1).body.embeds[0].author.name, NAME + '  ★ Supporter');
  await x.hub.handle('ip', '/kofi', tip());
  assert.deepEqual((await x.hub.handle('ip', '/supporters', null))[1], { supporters: [NAME] });
  assert.ok(!JSON.stringify([...x.storage.m]).match(/example\.com|Real Person|3\.00|love/));
  await x.hub.handle('ip', '/live', rep(p, { profit: 1e6, flips: 1 }));
  await x.hub.tick();
  assert.match(x.seen.find((q) => q.url.includes('/w/2/tok')).body.embeds[0].fields[0].value, /Some\\_Player ★ {2}\+1\.00m/);
  await x.hub.handle('ip', '/forget', { pass: p });
  assert.equal(await x.hub.isSupporter(NAME), true); // leaving the leaderboard keeps the star
});

test('names in tip messages', () => {
  for (const [m, want] of [['MC: Steve_1', 'Steve_1'], ['hi mc:steve thanks', 'steve'], ['MC = @Alex', 'Alex'], ['MC: ' + 'a'.repeat(17), null], ['EMC: x1', null], ['MC: <b>', null], ['', null], [undefined, null]])
    assert.equal(supporterName(m), want, String(m));
});
