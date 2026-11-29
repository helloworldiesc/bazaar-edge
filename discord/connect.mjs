// Connects the Discord to the Bazaar Edge server on Cloudflare. Run setup.mjs first, then: node connect.mjs
//
// It makes the three webhooks (wins, updates, leaderboard) and hands them, the counter channel and the bot token straight
// to Cloudflare as secrets. They aren't saved on this computer or printed. Safe to run again.

import { spawn, spawnSync } from 'node:child_process';
import { call, ask, yes, signIn, plain, botToken } from './common.mjs';

const WORKER = 'statshandler', HOOK_NAME = 'Bazaar Edge';

async function main() {
  console.log('Connects your Discord to the Bazaar Edge server\n');
  if (!process.env.CONNECT_TEST) {
    console.log('Checking the Cloudflare sign-in...');
    const who = spawnSync('npx --yes wrangler@4 whoami', { shell: true, encoding: 'utf8', env: { ...process.env, WRANGLER_SEND_METRICS: 'false' } });
    if (!/You are logged in/.test(who.stdout + who.stderr)) throw new Error('not signed in to Cloudflare. Run this, approve it in the browser, then start again:\n  npx --yes wrangler@4 login');
  }
  const { me, guild } = await signIn();
  const channels = await call('GET', `/guilds/${guild.id}/channels`);
  const find = (name, types) => channels.find((c) => types.includes(c.type) && plain(c.name) === name);
  const want = { WINS_WEBHOOK: find('wins', [0, 5]), UPDATES_WEBHOOK: find('updates', [0, 5]), LEADERBOARD_WEBHOOK: find('leaderboard', [0, 5]) };
  const counter = find('live-flippers', [2]);
  const missing = Object.entries(want).filter(([, c]) => !c).map(([k]) => k.split('_')[0].toLowerCase());
  if (!counter) missing.push('live-flippers');
  if (missing.length) throw new Error(`These channels are missing: ${missing.join(', ')}. Run setup.mjs first.`);
  console.log(`\nServer: ${guild.name}`);
  console.log(`Wins go to ${want.WINS_WEBHOOK.name}, versions to ${want.UPDATES_WEBHOOK.name}, the leaderboard to ${want.LEADERBOARD_WEBHOOK.name}.`);
  console.log(`The counter is ${counter.name}. The webhooks and the bot token are stored as secrets on your Cloudflare Worker "${WORKER}".`);
  if (!yes(await ask('\nConnect it? Type yes: '))) { console.log('Nothing was changed.'); return; }

  const secrets = { COUNTER_CHANNEL_ID: counter.id, BOT_TOKEN: botToken() };
  for (const [key, c] of Object.entries(want)) {
    const hooks = await call('GET', `/channels/${c.id}/webhooks`);
    const hook = hooks.find((h) => h.name === HOOK_NAME && h.application_id === me.id && h.token)
      ?? await call('POST', `/channels/${c.id}/webhooks`, { name: HOOK_NAME });
    secrets[key] = `https://discord.com/api/webhooks/${hook.id}/${hook.token}`;
    console.log(`  ok    webhook in ${c.name}`);
  }
  console.log('  ...   storing them on Cloudflare');
  await store(secrets);
  console.log('\nDone. The leaderboard and the counter appear within about 6 minutes.');
  console.log('You can now remove every permission from the bot\'s role (Server Settings, Roles): it only needs the counter channel.');
  console.log('Keep the bot in the server, and don\'t reset its token unless you run this again.');
}

/** Through Wrangler's own input, so nothing is written to a file or shown in a command line. */
function store(secrets) {
  const cmd = process.env.CONNECT_TEST ?? `npx --yes wrangler@4 secret bulk --name ${WORKER}`;
  return new Promise((ok, fail) => {
    const p = spawn(cmd, { shell: true, stdio: ['pipe', 'pipe', 'pipe'], env: { ...process.env, WRANGLER_SEND_METRICS: 'false' } });
    let out = '';
    p.stdout.on('data', (d) => { out += d; });
    p.stderr.on('data', (d) => { out += d; });
    p.on('error', fail);
    p.on('close', (code) => {
      for (const v of Object.values(secrets)) out = out.replaceAll(v, '(hidden)');
      code === 0 ? ok() : fail(new Error('Cloudflare didn\'t take them:\n' + out.trim().split('\n').slice(-8).join('\n')));
    });
    p.stdin.end(JSON.stringify(secrets));
  });
}

main().catch((e) => { console.error('\nStopped: ' + e.message); process.exitCode = 1; });
