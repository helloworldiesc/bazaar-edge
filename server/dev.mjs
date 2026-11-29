// The same board on this computer, for trying things out: node dev.mjs [port]
import { createServer } from 'node:http';
import { Board } from './src/board.js';

const board = new Board();
createServer(async (req, res) => {
  const send = (s, b) => { res.writeHead(s, { 'content-type': 'application/json' }); res.end(JSON.stringify(b)); };
  if (req.url !== '/live') return send(404, {});
  let text = '';
  for await (const c of req) text += c;
  let body = null;
  if (req.method === 'POST') try { body = JSON.parse(text); } catch { return send(400, {}); }
  const [s, b] = board.handle(req.socket.remoteAddress, body);
  send(s, b);
}).listen(Number(process.argv[2] ?? 8799), '127.0.0.1', () => console.log('ready'));
