import test from 'node:test';
import assert from 'node:assert/strict';
import { Board } from './src/board.js';

const id = (n) => n.toString(16).padStart(32, '0');
const rep = (n, over = {}) => ({ id: id(n), name: 'Player' + n, profit: 1e6, perHour: n * 1e6, flips: 3, pending: 5, minutes: 10, ...over });
const make = () => { let t = 1e9; const b = new Board(() => t); return [b, (ms) => { t += ms; }]; };

test('reports show up, best per hour first, marked as you', () => {
  const [b] = make();
  b.handle('a', rep(1));
  const [s, out] = b.handle('b', rep(2));
  assert.equal(s, 200);
  assert.equal(out.live, 2);
  assert.deepEqual(out.flippers.map((f) => [f.name, f.you]), [['Player2', true], ['Player1', false]]);
});

test('ids and addresses never come back', () => {
  const [b] = make();
  const text = JSON.stringify(b.handle('203.0.113.9', rep(1))[1]);
  assert.ok(!text.includes('203.0.113') && !text.includes(id(1)));
});

test('anonymous has no name; leaving and silence both remove you', () => {
  const [b, wait] = make();
  assert.equal(b.handle('a', rep(1, { name: null }))[1].flippers[0].name, null);
  assert.equal(b.handle('a', { id: id(1), leave: true })[1].live, 0);
  b.handle('a', rep(1));
  wait(45_001);
  assert.equal(b.handle('b', null)[1].live, 0);
});

test('a live name cannot be taken', () => {
  const [b] = make();
  b.handle('a', rep(1, { name: 'Steve' }));
  assert.equal(b.handle('b', rep(2, { name: 'STEVE' }))[1].flippers.find((f) => f.you).name, null);
});

test('bad reports are refused, absurd numbers are capped', () => {
  const [b] = make();
  const bad = [{ id: 'x' }, { name: '<b>hi' }, { name: 'a'.repeat(17) }, { profit: 'lots' }, { profit: null }, { flips: undefined }, { minutes: NaN }];
  bad.forEach((over, i) => assert.equal(b.handle('ip' + i, rep(1, over))[0], 400, JSON.stringify(over)));
  assert.equal(b.handle('z', rep(1, { profit: 9e99, perHour: null }))[1].flippers[0].profit, 1e12);
});

test('one address cannot flood the list or the server', () => {
  const [b, wait] = make();
  for (let i = 1; i <= 4; i++) assert.equal(b.handle('a', rep(i))[0], 200);
  assert.equal(b.handle('a', rep(5))[0], 429);
  for (let i = 0; i < 20; i++) b.handle('a', null);
  assert.equal(b.handle('a', null)[0], 429);
  assert.equal(b.handle('c', null)[0], 200);
  wait(10_000);
  assert.equal(b.handle('a', rep(1))[0], 200);
});
