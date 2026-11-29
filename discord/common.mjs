// Shared by setup.mjs and connect.mjs: asking in the terminal and talking to Discord. The bot token is kept in memory for
// one run; nothing here saves or prints it.

import { createInterface } from 'node:readline';

const API = process.env.DISCORD_API ?? 'https://discord.com/api/v10';

// ------------------------------------------------------------------ talking to Discord

let token = '';
export const botToken = () => token;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function call(method, path, body, reason = 'Bazaar Edge setup') {
  for (let attempt = 0; ; attempt++) {
    const res = await fetch(API + path, {
      method,
      headers: { Authorization: 'Bot ' + token, 'Content-Type': 'application/json', 'User-Agent': 'DiscordBot (setup, 1.0)',
        ...(method === 'GET' ? {} : { 'X-Audit-Log-Reason': reason }) },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const text = await res.text();
    let json = null;
    try { json = text ? JSON.parse(text) : null; } catch { /* not json */ }
    if (res.status === 429 && attempt < 8) { await sleep(((json?.retry_after ?? 1) + 0.2) * 1000); continue; }
    if (res.status >= 500 && attempt < 3) { await sleep(1500); continue; }
    if (!res.ok) {
      const e = new Error(`${json?.message ?? 'HTTP ' + res.status}${json?.errors ? ' ' + JSON.stringify(json.errors) : ''}`);
      e.status = res.status;
      throw e;
    }
    return json;
  }
}

// ------------------------------------------------------------------ asking

const tty = process.stdin.isTTY;
let piped = null;

export function ask(question, hidden = false) {
  if (!tty) {
    piped ??= (async function* () { for await (const l of createInterface({ input: process.stdin })) yield l; })();
    process.stdout.write(question + '\n');
    return piped.next().then((r) => (r.value ?? '').trim());
  }
  if (!hidden) return new Promise((done) => {
    const rl = createInterface({ input: process.stdin, output: process.stdout });
    rl.question(question, (a) => { rl.close(); done(a.trim()); });
  });
  return new Promise((done) => {
    process.stdout.write(question);
    let text = '';
    process.stdin.setRawMode(true);
    process.stdin.resume();
    process.stdin.setEncoding('utf8');
    const on = (chunk) => {
      for (const ch of chunk) {
        if (ch === '\u0003') process.exit(1);
        if (ch === '\r' || ch === '\n') {
          process.stdin.off('data', on);
          process.stdin.setRawMode(false);
          process.stdin.pause();
          process.stdout.write('\n');
          return done(text.trim());
        }
        if (ch === '\u007f' || ch === '\b') { if (text) { text = text.slice(0, -1); process.stdout.write('\b \b'); } }
        else if (ch >= ' ') { text += ch; process.stdout.write('*'); }
      }
    };
    process.stdin.on('data', on);
  });
}

export const yes = (a) => /^y(es)?$/i.test(a);

/** The plain name under the decoration, so a channel is found however it's styled: "💰│wins" and "wins" are the same. */
export const plain = (name) => name.slice(name.lastIndexOf('│') + 1).replace(/:.*$/, '').replace(/[^\p{L}\p{N} -]/gu, '').trim().toLowerCase().replace(/ /g, '-');

/** Asks for the token and which server. Returns { me, guild }. */
export async function signIn() {
  token = (await ask('Paste your bot token (it shows as stars), then press Enter: ', true)).replace(/^Bot\s+/i, '');
  if (!token) throw new Error('No token given.');

  let me;
  try { me = await call('GET', '/users/@me'); } catch (e) {
    throw new Error(e.status === 401 ? 'Discord refused that token. Copy it again: developer portal, Bot, Reset Token.' : e.message);
  }
  let guilds = await call('GET', '/users/@me/guilds');
  while (!guilds.length) {
    const app = await call('GET', '/applications/@me');
    console.log(`\n${me.username} isn't in a server yet. Open this, pick your new server and approve:`);
    console.log(`  https://discord.com/oauth2/authorize?client_id=${app.id}&scope=bot&permissions=8\n`);
    if (!tty && process.env.DISCORD_API) throw new Error('not in a server');
    await ask('Press Enter when it has joined. ');
    guilds = await call('GET', '/users/@me/guilds');
  }
  let guild = guilds[0];
  if (guilds.length > 1) {
    guilds.forEach((g, i) => console.log(`  ${i + 1}. ${g.name}`));
    guild = guilds[Number(await ask('Which server number? ')) - 1];
    if (!guild) throw new Error('No such server.');
  }
  return { me, guild };
}
