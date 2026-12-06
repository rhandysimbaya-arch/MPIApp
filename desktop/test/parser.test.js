// Self-check for the grid parser: node desktop/test/parser.test.js
const assert = require('assert');
const { parse } = require('../src/parser');

// DIPC LMPs: Final LMP column, newest first
let r = parse({ heads: ['Interval End', 'Price Node', 'Final LMP', 'RTD LMP'], rows: [
  ['12/04/2026 15:35', '14SRL_T1L1', '5,000.00', '4,900.00'], ['12/04/2026 15:40', '14SRL_T1L1', '5,100.00', '5,050.00'],
  ['12/04/2026 15:40', 'OTHER', '1.00', '1.00']] }, '14SRL_T1L1');
assert.deepStrictEqual(r.map((x) => [x.time, x.fin, x.rtd]), [['12/04/2026 15:40', 5100, 5050], ['12/04/2026 15:35', 5000, 4900]]);

// Market Projections: no "Final" column -> the LMP column is the value (not a run-time or MW column)
r = parse({ heads: ['Run Time', 'Interval End', 'Price Node', 'Energy MW', 'LMP'], rows: [
  ['12/04/2026 15:00', '12/04/2026 16:00', '14SRL_T1L1', '120.5', '6,000.25']] }, '14SRL_T1L1');
assert.strictEqual(r[0].fin, 6000.25);
console.log('parser ok');
