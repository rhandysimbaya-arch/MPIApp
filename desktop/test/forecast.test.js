// Self-check for the forecast math: node desktop/test/forecast.test.js
const assert = require('assert');
const { forecast, backfillTargets, intervalEndFor, key, STEP } = require('../src/forecast');

const T = new Date(2026, 11, 4, 15, 40).getTime(); // 12/04/2026 15:40
const DAY = 24 * 3600000;
const series = (n, f) => { const h = {}; for (let i = 0; i < n; i++) h[key(T - (n - 1 - i) * STEP)] = f(i); return h; };

// not enough data -> no forecast
assert.strictEqual(forecast(series(5, () => 5000)), null);
assert.strictEqual(forecast({}), null);

// flat price -> flat forecast, times continue every 5 minutes
let f = forecast(series(24, () => 5000));
assert.strictEqual(f.points.length, 5);
assert.deepStrictEqual(f.points.map((p) => p.time), ['12/04/2026 15:45', '12/04/2026 15:50', '12/04/2026 15:55', '12/04/2026 16:00', '12/04/2026 16:05']);
f.points.forEach((p) => { assert.ok(Math.abs(p.v - 5000) < 1, p.v); assert.ok(p.lo <= p.v && p.v <= p.hi); });

// rising price -> forecast keeps rising, but damped (less than a straight-line extension)
f = forecast(series(24, (i) => 4000 + 50 * i)); // last = 5150
assert.ok(f.points[0].v > 5150 && f.points[4].v > f.points[0].v, JSON.stringify(f.points));
assert.ok(f.points[4].v < 5150 + 50 * 5, 'damped: ' + f.points[4].v);

// one spike at the end -> forecast moves toward it but not all the way; range widens ahead
f = forecast(series(24, (i) => (i === 23 ? 9000 : 5000)));
assert.ok(f.points[0].v > 5000 && f.points[0].v < 9000, f.points[0].v);
assert.ok(f.points[4].hi - f.points[4].lo > f.points[0].hi - f.points[0].lo);

// history: on 5 earlier days the price always rose 300 per interval after this time of day
const flat = series(24, () => 5000);
const withHist = Object.assign({}, flat);
for (let d = 1; d <= 5; d++) for (let k = 0; k <= 5; k++) withHist[key(T - d * DAY + k * STEP)] = 4000 + 300 * k;
const a = forecast(flat), b = forecast(withHist);
assert.ok(b.points[4].v > a.points[4].v + 500, 'history pulls the forecast up: ' + b.points[4].v);
assert.ok(b.points[4].v > 5500 && b.points[4].v <= 5750 + 1e-6, b.points[4].v); // at most a 50/50 blend

// one earlier day only -> history ignored
const oneDay = Object.assign({}, flat);
for (let k = 0; k <= 5; k++) oneDay[key(T - DAY + k * STEP)] = 4000 + 300 * k;
assert.ok(Math.abs(forecast(oneDay).points[4].v - a.points[4].v) < 1e-6);

// weekday-aware: same weekday rose on past Fridays, every other day fell -> the forecast rises
// (12/04/2026 is a Friday; with equal weights the many falling days would win)
const wk = Object.assign({}, flat);
for (let d = 1; d <= 14; d++) for (let k = 0; k <= 5; k++) wk[key(T - d * DAY + k * STEP)] = 4000 + (d % 7 === 0 ? 300 : -100) * k;
assert.ok(forecast(wk).points[4].v > 5000 + 50, 'same weekday dominates: ' + forecast(wk).points[4].v);
// history up to 8 weeks back counts (only Fridays 3-8 weeks ago known here)
const old = Object.assign({}, flat);
for (const d of [21, 28, 35, 42, 49, 56]) for (let k = 0; k <= 5; k++) old[key(T - d * DAY + k * STEP)] = 4000 + 300 * k;
assert.ok(forecast(old).points[4].v > a.points[4].v + 300, '8-week history used: ' + forecast(old).points[4].v);

// Interval End rule for backfill reads (same as the live rule)
assert.strictEqual(intervalEndFor(new Date(2026, 11, 3, 15, 5).getTime()), '12/03/2026 15:30');
assert.strictEqual(intervalEndFor(new Date(2026, 11, 3, 15, 30).getTime()), '12/03/2026 15:30');
assert.strictEqual(intervalEndFor(new Date(2026, 11, 3, 15, 35).getTime()), '12/03/2026 16:00');
assert.strictEqual(intervalEndFor(new Date(2026, 11, 3, 23, 55).getTime()), '12/04/2026 00:00');
assert.strictEqual(intervalEndFor(new Date(2026, 11, 3, 16, 0).getTime()), '12/03/2026 16:00');

// backfill targets: today's gaps first, then earlier days' windows; nothing once all is saved
const now = T + 2 * 60000; // 15:42 -> newest published interval 15:40
let tg = backfillTargets({}, now);
assert.strictEqual(tg[0], '12/04/2026 14:00'); // today, 13:45 is the first missing interval
assert.ok(tg.includes('12/03/2026 16:00') && tg.includes('11/27/2026 16:00'), tg.join(' | '));
assert.ok(!tg.some((x) => x > '12/04/2026 16:00' && x.startsWith('12/04')), 'no future reads');
// forecast windows come first, then whole days: today since 00:05, then earlier days newest first
const iOld = tg.indexOf('12/03/2026 01:00');
assert.ok(iOld > tg.indexOf('11/27/2026 16:00') && tg.indexOf('12/04/2026 00:30') < iOld, 'order');
assert.ok(tg.includes('11/21/2026 12:00') && !tg.includes('11/20/2026 12:00'), '13 days back, not 14');
assert.strictEqual(new Set(tg).size, tg.length, 'no duplicate reads');
// everything saved for the last 14 days -> nothing to read
const full = {};
for (let t = new Date(2026, 10, 21).getTime(); t <= now; t += STEP) full[key(t)] = 1;
assert.deepStrictEqual(backfillTargets(full, now), []);

console.log('forecast ok');
