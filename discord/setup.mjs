// Builds the Bazaar Edge Discord server: roles, channels, permissions, rules, FAQ, AutoMod and onboarding.
// Run: node setup.mjs   (no installs needed)
//
// It asks for a bot token, uses it for this run only, and never saves or prints it. Running it again is safe: it finds
// what's there by name, fixes what differs and adds what's missing. It never deletes channels, roles or messages,
// except two empty leftover categories if you say yes.

import { createInterface } from 'node:readline';

const API = process.env.DISCORD_API ?? 'https://discord.com/api/v10';
const REPO = 'https://github.com/helloworldiesc/bazaar-edge';
const DOWNLOAD = REPO + '/raw/live/bazaar-edge.jar';
const WEBSITE = ''; // filled in once the website exists, then run this again
const GREEN = 0x3ce08a;

// ------------------------------------------------------------------ permissions

const P = {
  CREATE_INVITE: 1n << 0n, KICK: 1n << 1n, BAN: 1n << 2n, ADMIN: 1n << 3n, MANAGE_CHANNELS: 1n << 4n, MANAGE_GUILD: 1n << 5n,
  CONNECT: 1n << 20n, REACT: 1n << 6n, AUDIT_LOG: 1n << 7n, VIEW: 1n << 10n, SEND: 1n << 11n, MANAGE_MESSAGES: 1n << 13n, EMBED: 1n << 14n,
  ATTACH: 1n << 15n, HISTORY: 1n << 16n, MENTION_EVERYONE: 1n << 17n, MUTE: 1n << 22n, MOVE: 1n << 24n, MANAGE_NICKNAMES: 1n << 27n,
  MANAGE_ROLES: 1n << 28n, MANAGE_WEBHOOKS: 1n << 29n, MANAGE_EXPRESSIONS: 1n << 30n, MANAGE_EVENTS: 1n << 33n,
  MANAGE_THREADS: 1n << 34n, PUBLIC_THREADS: 1n << 35n, PRIVATE_THREADS: 1n << 36n, SEND_IN_THREADS: 1n << 38n,
  TIMEOUT: 1n << 40n,
};
const bits = (...names) => names.reduce((a, n) => a | P[n], 0n).toString();

/** What nobody but staff may do, whatever the server's default was. */
const NOT_FOR_EVERYONE = BigInt(bits('KICK', 'BAN', 'ADMIN', 'MANAGE_CHANNELS', 'MANAGE_GUILD', 'AUDIT_LOG', 'MANAGE_MESSAGES',
  'MENTION_EVERYONE', 'MUTE', 'MOVE', 'MANAGE_NICKNAMES', 'MANAGE_ROLES', 'MANAGE_WEBHOOKS', 'MANAGE_EXPRESSIONS',
  'MANAGE_EVENTS', 'MANAGE_THREADS', 'PRIVATE_THREADS', 'TIMEOUT'));

// ------------------------------------------------------------------ the server

// highest first
const ROLES = [
  { name: 'Owner', color: 0xf0b64a, hoist: true, permissions: '0' }, // a label: the server's owner can do everything anyway
  { name: 'Developer', color: GREEN, hoist: true, permissions: bits('MANAGE_CHANNELS', 'AUDIT_LOG', 'MANAGE_MESSAGES', 'MENTION_EVERYONE',
    'MANAGE_WEBHOOKS', 'MANAGE_THREADS', 'TIMEOUT') },
  { name: 'Moderator', color: 0x5b93f0, hoist: true, permissions: bits('KICK', 'BAN', 'AUDIT_LOG', 'MANAGE_MESSAGES', 'MENTION_EVERYONE',
    'MANAGE_NICKNAMES', 'MANAGE_THREADS', 'TIMEOUT') },
  { name: 'Tester', color: 0xb07cf0, hoist: true, permissions: '0' },
  { name: 'Update Pings', color: 0, hoist: false, permissions: '0' },
  { name: 'Wins Pings', color: 0, hoist: false, permissions: '0' },
];

const TEXT = 0, VOICE = 2, CATEGORY = 4, NEWS = 5, FORUM = 15;

// who: 'count' shows but nobody can join, 'open' everyone talks, 'read' only Developer posts, 'wins' webhook posts and members reply in threads, 'staff' hidden
const LAYOUT = [
  ['📊 Status', [
    { name: 'leaderboard', icon: '🏆', type: TEXT, who: 'read', topic: 'Top flippers, filled in by the mod' },
    // a locked voice channel whose name is the number; whoever keeps the count renames it, so its name is left alone here
    { name: 'live-flippers', icon: '🟢', type: VOICE, who: 'count', label: 'Live flippers: soon', counter: true },
  ]],
  ['📌 Start', [
    { name: 'welcome', icon: '👋', type: TEXT, who: 'read', topic: 'What Bazaar Edge is and how to get it' },
    { name: 'rules', icon: '📜', type: TEXT, who: 'read' },
    { name: 'announcements', icon: '📢', type: NEWS, who: 'read', topic: 'News from the developer' },
    { name: 'updates', icon: '📝', type: NEWS, who: 'read', topic: 'New versions, posted automatically' },
  ]],
  ['💸 Flipping', [
    { name: 'wins', icon: '💰', type: TEXT, who: 'wins', topic: 'Wins shared from the mod. React, or reply in a thread.' },
    { name: 'flip-chat', icon: '📈', type: TEXT, who: 'open', topic: 'Bazaar talk: items, prices, strategies' },
    { name: 'showcase', icon: '📸', type: TEXT, who: 'open', topic: 'Screenshots of profits and setups', slow: 30 },
  ]],
  ['🧠 Support', [
    { name: 'install-help', icon: '🔧', type: TEXT, who: 'open', topic: 'Say your launcher, modpack and Minecraft version' },
    { name: 'bug-reports', icon: '🐛', type: FORUM, who: 'open', tags: ['new', 'confirmed', 'fixed', 'cannot reproduce'],
      topic: 'One bug per post. Please include:\n- Mod version\n- Minecraft version and modpack\n- What happened\n- What you expected\n- A screenshot if you can\n\nNever post your session token or login details.' },
    { name: 'suggestions', icon: '💡', type: FORUM, who: 'open', tags: ['planned', 'done', 'not planned'],
      topic: 'One idea per post. Say what it would help with.' },
    { name: 'faq', icon: '❓', type: TEXT, who: 'read' },
  ]],
  ['🌙 Community', [
    { name: 'general', icon: '💬', type: TEXT, who: 'open' },
    { name: 'off-topic', icon: '🎲', type: TEXT, who: 'open' },
    { name: 'flipping', icon: '🎧', type: VOICE, who: 'open' },
  ]],
  ['🔒 Staff', [
    { name: 'staff-chat', icon: '🔒', type: TEXT, who: 'staff' },
    { name: 'mod-log', icon: '🚨', type: TEXT, who: 'staff', topic: 'AutoMod alerts and Discord notices' },
  ]],
];

/** How a channel's name looks: icon, bar, name. */
const shown = (spec) => (spec.icon ? `${spec.icon}│${spec.label ?? spec.name}` : spec.name);

/** The plain name under the decoration, so a channel is found however it's styled: "💰│wins" and "wins" are the same. */
const plain = (name) => name.slice(name.lastIndexOf('│') + 1).replace(/:.*$/, '').replace(/[^\p{L}\p{N} -]/gu, '').trim().toLowerCase().replace(/ /g, '-');

const MESSAGES = {
  welcome: [
    '# Bazaar Edge',
    'A free Hypixel SkyBlock bazaar flip planner for Fabric, Minecraft 26.2. It shows you what to buy and sell and which slot to click next. It never clicks or types for you.',
    '',
    '## Get it',
    '1. Make a Minecraft 26.2 instance with Fabric and Fabric API. The Skyblocker Modpack already has both.',
    `2. Put [bazaar-edge.jar](${DOWNLOAD}) in the \`mods\` folder.`,
    '3. Join SkyBlock and type `/flip`. Type `/bzedge` for help.',
    '',
    'You install it once. New versions arrive while you play.',
    '',
    '## Links',
    ...(WEBSITE ? [`Website: ${WEBSITE}`] : []),
    `Source and instructions: ${REPO}`,
    'Help: {install-help}. Bugs: {bug-reports}. Questions: {faq}.',
    '',
    '-# Not affiliated with Hypixel or Mojang.',
  ],
  rules: [
    '# Rules',
    '1. Be respectful. No harassment, slurs or hate.',
    '2. No scams, real-money trading or coin selling.',
    '3. No cheats, macros or account sharing.',
    '4. Never ask for passwords, session tokens or login codes. Staff will never ask you for these.',
    '5. Only share Bazaar Edge through the official links in {welcome}.',
    '6. No spam, advertising or unasked-for DMs.',
    '7. Keep bugs in {bug-reports} and install questions in {install-help}.',
    '',
    'Staff can remove messages and members who ignore these.',
  ],
  faq: [
    '# FAQ',
    '**Does it click for me?**',
    'No, never. It shows you what to click. The only command it sends opens your bazaar, when you type `/flip` or press its key.',
    '',
    '**Is it allowed on Hypixel?**',
    'Hypixel doesn\'t approve any mod, so you use it at your own risk.',
    '',
    '**How do updates work?**',
    'The mod checks GitHub and swaps in new versions while you play. Each one must be signed by the developer, or it\'s refused. To turn this off: settings, Orders tab, Live updates.',
    '',
    '**What is shared about me?**',
    'Nothing, unless you choose to join live flippers, by name or anonymously. Then others see your session\'s profit, coins per hour, flips, pending and minutes. Never your items, orders or purse.',
    '',
    '**Which version do I need?**',
    'Minecraft 26.2 with Fabric and Fabric API.',
    '',
    '**Is it free?**',
    `Yes, all of it. The source is at ${REPO}`,
  ],
};

// ------------------------------------------------------------------ talking to Discord

let token = '';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function call(method, path, body, reason = 'Bazaar Edge setup') {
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

function ask(question, hidden = false) {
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

const yes = (a) => /^y(es)?$/i.test(a);
const problems = [];

async function step(name, fn) {
  try {
    const note = await fn();
    console.log(`  ok    ${name}${note ? ': ' + note : ''}`);
  } catch (e) {
    problems.push(`${name}: ${e.message}`);
    console.log(`  FAIL  ${name}: ${e.message}`);
  }
}

// ------------------------------------------------------------------ building

async function main() {
  console.log('Bazaar Edge Discord setup\n');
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
  const gid = guild.id;
  guild = await call('GET', `/guilds/${gid}`);
  const G = `/guilds/${gid}`;
  let channels = await call('GET', G + '/channels');
  let roles = await call('GET', G + '/roles');

  const wanted = new Set(LAYOUT.flatMap(([c, list]) => [c, ...list.map((x) => x.name)]).map(plain));
  const others = channels.filter((c) => !wanted.has(plain(c.name)) && !['text channels', 'voice channels', 'general'].includes(c.name.toLowerCase()));
  console.log(`\nServer: ${guild.name}`);
  console.log(`This adds or updates ${ROLES.length} roles and ${LAYOUT.reduce((n, [, l]) => n + l.length, 0)} channels, turns on Community, AutoMod and`);
  console.log('onboarding, and takes staff powers away from @everyone. Nothing is deleted without asking.');
  if (others.length) console.log(`It leaves these alone: ${others.map((c) => c.name).join(', ')}`);
  if (!yes(await ask('\nBuild it? Type yes: '))) { console.log('Nothing was changed.'); return; }
  console.log('');

  // roles
  const role = {};
  for (const r of ROLES) await step('role ' + r.name, async () => {
    const have = roles.find((x) => x.name === r.name && !x.managed);
    const body = { name: r.name, permissions: r.permissions, color: r.color, hoist: r.hoist, mentionable: false };
    if (!have) { role[r.name] = (await call('POST', G + '/roles', body)).id; return 'created'; }
    role[r.name] = have.id;
    if (have.permissions !== r.permissions || have.color !== r.color || have.hoist !== r.hoist) { await call('PATCH', `${G}/roles/${have.id}`, body); return 'updated'; }
  });
  await step('role order', async () => {
    const list = ROLES.filter((r) => role[r.name]);
    await call('PATCH', G + '/roles', list.map((r, i) => ({ id: role[r.name], position: list.length - i })));
  });
  await step('@everyone without staff powers', async () => {
    const every = roles.find((r) => r.id === gid);
    const now = BigInt(every.permissions), safe = now & ~NOT_FOR_EVERYONE;
    if (safe === now) return;
    await call('PATCH', `${G}/roles/${gid}`, { permissions: safe.toString() });
    return 'updated';
  });
  for (const r of ['Owner', 'Developer']) if (role[r])
    await step(`you get ${r}`, () => call('PUT', `${G}/members/${guild.owner_id}/roles/${role[r]}`).then(() => ''));

  // permissions per kind of channel
  const staff = [role.Developer, role.Moderator].filter(Boolean);
  const overwrites = (who) => {
    const ow = (id, allow, deny = '0', type = 0) => ({ id, type, allow, deny });
    if (who === 'read') return [ow(gid, bits('VIEW', 'HISTORY', 'REACT'), bits('SEND', 'PUBLIC_THREADS', 'PRIVATE_THREADS', 'SEND_IN_THREADS')),
      ...(role.Developer ? [ow(role.Developer, bits('SEND'))] : [])];
    if (who === 'count') return [ow(gid, bits('VIEW'), bits('CONNECT'))];
    if (who === 'wins') return [ow(gid, bits('VIEW', 'HISTORY', 'REACT', 'PUBLIC_THREADS', 'SEND_IN_THREADS'), bits('SEND', 'PRIVATE_THREADS')),
      ...(role.Developer ? [ow(role.Developer, bits('SEND'))] : [])];
    // the setup bot needs to see what it makes, so it comes first
    if (who === 'staff') return [ow(me.id, bits('VIEW', 'SEND'), '0', 1), ...staff.map((id) => ow(id, bits('VIEW', 'SEND', 'HISTORY'))), ow(gid, '0', bits('VIEW'))];
    return [];
  };

  const ch = {};
  const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  const key = (list) => (list ?? []).map((o) => `${o.id}:${o.type}:${o.allow}:${o.deny}`).sort();

  async function channel(spec, parent) {
    const isCat = spec.type === CATEGORY;
    // text and announcement channels can turn into each other; the rest can't
    const kinds = spec.type === NEWS || spec.type === TEXT ? [TEXT, NEWS] : [spec.type];
    let have = channels.find((c) => kinds.includes(c.type) && plain(c.name) === plain(spec.name));
    if (!have && spec.name === 'flipping') have = channels.find((c) => c.type === VOICE && c.name === 'General'); // the default voice channel
    const body = { name: shown(spec), permission_overwrites: overwrites(spec.who) };
    if (!isCat) {
      body.parent_id = parent ?? null;
      if (spec.type !== VOICE) { body.topic = spec.topic ?? null; body.rate_limit_per_user = spec.slow ?? 0; }
    }
    if (!have) {
      if (spec.type === FORUM) body.available_tags = spec.tags.map((name) => ({ name, moderated: name !== 'new' }));
      let made;
      try { made = await call('POST', G + '/channels', { ...body, type: spec.type }); } catch (e) {
        if (spec.type !== NEWS) throw e;
        made = await call('POST', G + '/channels', { ...body, type: TEXT }); // announcement channels need Community
      }
      channels.push(made);
      ch[spec.name] = made.id;
      return made.type === spec.type ? 'created' : 'created as a normal channel';
    }
    ch[spec.name] = have.id;
    const diff = {};
    if (have.name !== body.name && !spec.counter) diff.name = body.name;
    if (!same(key(have.permission_overwrites), key(body.permission_overwrites))) diff.permission_overwrites = body.permission_overwrites;
    if (!isCat && (have.parent_id ?? null) !== body.parent_id) diff.parent_id = body.parent_id;
    if ('topic' in body && (have.topic ?? null) !== body.topic) diff.topic = body.topic;
    if ('rate_limit_per_user' in body && (have.rate_limit_per_user ?? 0) !== body.rate_limit_per_user) diff.rate_limit_per_user = body.rate_limit_per_user;
    if (spec.type === NEWS && have.type === TEXT && guild.features.includes('NEWS')) diff.type = NEWS;
    if (spec.type === FORUM) {
      const missing = spec.tags.filter((t) => !(have.available_tags ?? []).some((x) => x.name === t));
      if (missing.length) diff.available_tags = [...(have.available_tags ?? []), ...missing.map((name) => ({ name, moderated: name !== 'new' }))];
    }
    if (!Object.keys(diff).length) return;
    Object.assign(have, await call('PATCH', `/channels/${have.id}`, diff));
    return 'updated';
  }

  // Community needs a rules channel and a notices channel first; announcement and forum channels need Community
  const cats = {};
  for (const [cat] of LAYOUT) await step(`category ${cat}`, async () => {
    const note = await channel({ name: cat, type: CATEGORY, who: cat.endsWith('Staff') ? 'staff' : 'open' });
    cats[cat] = ch[cat];
    return note;
  });
  const specs = LAYOUT.flatMap(([cat, list]) => list.map((spec) => ({ cat, spec })));
  const first = ['rules', 'mod-log'];
  for (const { cat, spec } of specs) if (first.includes(spec.name)) await step('#' + spec.name, () => channel(spec, cats[cat]));
  await step('Community', async () => {
    if (guild.features.includes('COMMUNITY')) return 'already on';
    guild = await call('PATCH', G, { features: [...guild.features, 'COMMUNITY'], verification_level: Math.max(1, guild.verification_level ?? 0),
      explicit_content_filter: 2, default_message_notifications: 1, rules_channel_id: ch.rules, public_updates_channel_id: ch['mod-log'] });
    if (!guild.features.includes('NEWS')) guild.features.push('NEWS'); // comes with Community
    return 'turned on';
  });
  for (const { cat, spec } of specs) if (!first.includes(spec.name)) await step('#' + spec.name, () => channel(spec, cats[cat]));
  await step('channel order', async () => {
    const order = [];
    LAYOUT.forEach(([cat, list], i) => {
      if (cats[cat]) order.push({ id: cats[cat], position: i });
      list.forEach((spec, j) => { if (ch[spec.name]) order.push({ id: ch[spec.name], position: j }); });
    });
    await call('PATCH', G + '/channels', order);
  });
  await step('server settings', async () => {
    await call('PATCH', G, { system_channel_id: ch.general, default_message_notifications: 1, safety_alerts_channel_id: ch['mod-log'] });
  });

  // messages: kept up to date in place when run again
  for (const [name, lines] of Object.entries(MESSAGES)) if (ch[name]) await step(`message in #${name}`, async () => {
    const content = lines.join('\n').replace(/\{([a-z-]+)\}/g, (m, n) => (ch[n] ? `<#${ch[n]}>` : '#' + n));
    if (content.length > 2000) throw new Error('too long');
    const recent = await call('GET', `/channels/${ch[name]}/messages?limit=50`);
    const mine = recent.filter((m) => m.author.id === me.id && m.type === 0).pop(); // the oldest
    const extra = { allowed_mentions: { parse: [] }, flags: 4 }; // no pings, no link previews
    if (!mine) { await call('POST', `/channels/${ch[name]}/messages`, { content, ...extra }); return 'posted'; }
    if (mine.content !== content) { await call('PATCH', `/channels/${ch[name]}/messages/${mine.id}`, { content, ...extra }); return 'updated'; }
  });

  // AutoMod
  const rules = await call('GET', G + '/auto-moderation/rules').catch(() => []);
  const block = (msg) => [{ type: 1, metadata: { custom_message: msg } }, ...(ch['mod-log'] ? [{ type: 2, metadata: { channel_id: ch['mod-log'] } }] : [])];
  const automod = [
    { name: 'Spam', trigger_type: 3, actions: block('That looked like spam.') },
    { name: 'Mass mentions', trigger_type: 5, trigger_metadata: { mention_total_limit: 6, mention_raid_protection_enabled: true }, actions: block('Too many mentions.') },
    { name: 'Slurs and sexual content', trigger_type: 4, trigger_metadata: { presets: [2, 3], allow_list: [] }, actions: block('Keep it clean, see the rules.') },
    { name: 'Invite links', trigger_type: 1, trigger_metadata: { regex_patterns: ['discord(app)?\\.(gg|com/invite)/[a-z0-9-]+'] }, actions: block('Server invites aren\'t allowed here.') },
    { name: 'Scams', trigger_type: 1, trigger_metadata: { keyword_filter: ['free nitro', 'nitro for free', 'steamcommunlty*', 'dlscord*', 'cheap coins', 'sell coins', 'selling coins', 'buy coins cheap'] },
      actions: block('That looks like a scam or coin selling, see the rules.') },
  ];
  for (const a of automod) await step(`AutoMod ${a.name}`, async () => {
    const have = rules.find((r) => r.name === a.name) ?? (a.trigger_type !== 1 ? rules.find((r) => r.trigger_type === a.trigger_type) : null);
    if (have) return 'already there';
    await call('POST', G + '/auto-moderation/rules', { ...a, event_type: 1, enabled: true, exempt_roles: staff });
    return 'created';
  });

  // onboarding: which pings you want
  await step('onboarding', async () => {
    const now = await call('GET', G + '/onboarding');
    if (now.prompts?.length) return 'already set up';
    await call('PUT', G + '/onboarding', {
      enabled: true, mode: 0,
      default_channel_ids: ['welcome', 'rules', 'announcements', 'updates', 'wins', 'flip-chat', 'showcase', 'install-help', 'bug-reports', 'suggestions', 'faq', 'general', 'off-topic']
        .map((n) => ch[n]).filter(Boolean),
      prompts: [{ id: '1', type: 0, title: 'Which pings do you want?', single_select: false, required: false, in_onboarding: true,
        options: [
          { id: '2', title: 'Updates', description: 'New versions of the mod', role_ids: [role['Update Pings']], channel_ids: [] },
          { id: '3', title: 'Wins', description: 'Big wins from the mod', role_ids: [role['Wins Pings']], channel_ids: [] },
        ] }],
    });
    return 'set up';
  });
  let invite = '';
  await step('permanent invite', async () => {
    if (!ch.welcome) throw new Error('no welcome channel');
    const list = await call('GET', `/channels/${ch.welcome}/invites`);
    const have = list.find((i) => i.inviter?.id === me.id && i.max_age === 0 && i.max_uses === 0);
    invite = 'https://discord.gg/' + (have ?? await call('POST', `/channels/${ch.welcome}/invites`, { max_age: 0, max_uses: 0 })).code;
  });

  // the two empty categories a new server starts with
  const left = channels.filter((c) => c.type === CATEGORY && ['Text Channels', 'Voice Channels'].includes(c.name) && !channels.some((x) => x.parent_id === c.id));
  if (left.length && yes(await ask(`\nRemove the empty leftover ${left.length > 1 ? 'categories' : 'category'} ${left.map((c) => c.name).join(' and ')}? Type yes: `)))
    for (const c of left) await step(`removed ${c.name}`, () => call('DELETE', `/channels/${c.id}`).then(() => ''));

  console.log('');
  if (problems.length) {
    console.log(`${problems.length} step${problems.length > 1 ? 's' : ''} failed:`);
    problems.forEach((p) => console.log('  ' + p));
    console.log('Everything else is done. Running it again only redoes what is missing.');
    process.exitCode = 1;
  } else console.log('Done. Everything worked.');
  if (invite) console.log(`Permanent invite: ${invite}`);
}

main().catch((e) => { console.error('\nStopped: ' + e.message); process.exitCode = 1; });
