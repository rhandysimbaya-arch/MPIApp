// Self-check for the projection-based forecast: node desktop/test/projection.test.js
const assert = require('assert');
const { fromProjection } = require('../src/projection');
const { key, STEP } = require('../src/forecast');

const T = new Date(2026, 11, 4, 15, 40).getTime(); // newest actual interval 15:40
const H = 3600000;
const actual = {};
for (let i = 0; i < 12; i++) actual[key(T - i * STEP)] = 5000;

// hourly projection (interval ending 16:00 = 6000, ending 17:00 = 7000)
let f = fromProjection(actual, { [key(T + 20 * 60000)]: 6000, [key(T + 80 * 60000)]: 7000 }, {});
assert.deepStrictEqual(f.points.map((p) => p.time.slice(11)), ['15:45', '15:50', '15:55', '16:00', '16:05']);
assert.deepStrictEqual(f.points.map((p) => p.v), [6000, 6000, 6000, 6000, 7000]);
assert.ok(f.points[0].hi > 6000 && f.points[0].lo < 6000); // no track record -> a plain ±5% band

// 5-minute projection
const p5 = {};
for (let k = 1; k <= 5; k++) p5[key(T + k * STEP)] = 5000 + 10 * k;
assert.deepStrictEqual(fromProjection(actual, p5, {}).points.map((p) => p.v), [5010, 5020, 5030, 5040, 5050]);

// projection doesn't reach far enough -> null; no actual data -> null
assert.strictEqual(fromProjection(actual, { [key(T + 20 * 60000)]: 6000 }, {}), null);
assert.strictEqual(fromProjection({}, p5, {}), null);

// track record: past projections ran 200 high -> forecast corrected down by 200, tight band
const past = {}, act2 = {};
for (let d = 1; d <= 3; d++) for (let i = 0; i < 24; i++) {
  const t = T - d * 24 * H + i * STEP;
  past[key(t)] = 5200 + i;
  act2[key(t)] = 5000 + i;
}
Object.assign(act2, actual);
f = fromProjection(act2, p5, past);
assert.ok(Math.abs(f.points[0].v - (5010 - 200)) < 1e-6, f.points[0].v);
assert.ok(f.points[0].hi - f.points[0].lo < 1, 'consistent miss -> narrow band');

// Run Time choices: HAP newest runs first; DAP / WAP today's 00:00 run
const { runTimes, coversAhead } = require('../src/projection');
const now = new Date(2026, 11, 6, 15, 42).getTime();
assert.deepStrictEqual(runTimes('HAP', now), ['12/06/2026 15:35', '12/06/2026 15:00', '12/06/2026 14:00']);
assert.deepStrictEqual(runTimes('DAP', now), ['12/06/2026 00:00']);
assert.ok(coversAhead([{ time: '12/06/2026 16:10' }], now) && !coversAhead([{ time: '12/06/2026 16:00' }], now));
console.log('projection ok');
