// Self-check for the price alert rules: node desktop/test/alerts.test.js
const assert = require('assert');
const Module = require('module');
const mem = {};
const orig = Module._load;
Module._load = function (req, parent, ...r) {
  if (req === './store') return { get: (k, d) => (k in mem ? mem[k] : d), set: (k, v) => { mem[k] = v; } };
  return orig.call(this, req, parent, ...r);
};
const alerts = require('../src/alerts');
const row = (time, final, sec) => ({ time, cols: { 'Final LMP': final, 'SEC Flag': sec } });
mem.alerts = { priceOn: true, secOn: true, column: 'Final LMP', cap: '5000' };

// first check after switching on: only the newest interval counts
assert.strictEqual(alerts.check('N', [row('12/04/2026 10:30', '', ''), row('12/04/2026 10:00', '9000', 'Y')]), null);
// newest value is published a minute later and is above the cap -> ring
let a = alerts.check('N', [row('12/04/2026 10:30', '6000', ''), row('12/04/2026 10:00', '9000', 'Y')]);
assert.ok(a && /6,000/.test(a.text) && !/SEC/.test(a.text), JSON.stringify(a));
// same value again -> no second alarm; SEC flag now published as Y -> ring for SEC only
a = alerts.check('N', [row('12/04/2026 10:30', '6000', 'Y')]);
assert.ok(a && a.title === 'SEC Flag is Y', JSON.stringify(a));
assert.strictEqual(alerts.check('N', [row('12/04/2026 10:30', '6000', 'Y')]), null);
// a new interval below the cap, flag N -> nothing
assert.strictEqual(alerts.check('N', [row('12/04/2026 11:00', '100', 'N'), row('12/04/2026 10:30', '6000', 'Y')]), null);
console.log('alerts ok');
