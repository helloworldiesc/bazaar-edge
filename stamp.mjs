// Puts each file's fingerprint in the page's links, so a browser can never pair the page with an old copy of one.
// Runs by itself on "npx wrangler@4 deploy -c site.toml".
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
const page = new URL('docs/index.html', import.meta.url);
const was = readFileSync(page, 'utf8');
const now = was.replace(/(href|src)="((?:style\.css)|(?:wall|app)\.js)(?:\?v=\w+)?"/g, (m, a, f) =>
  a + '="' + f + '?v=' + createHash('sha256').update(readFileSync(new URL('docs/' + f, import.meta.url))).digest('hex').slice(0, 10) + '"');
if (now !== was) writeFileSync(page, now);
console.log((now.match(/\?v=\w+/g) ?? []).length + ' files stamped');
