// Self-check: a slow InLine filter row is waited for, not toggled shut: node desktop/test/filter.test.js
const assert = require('assert');
const Module = require('module');
const orig = Module._load;
Module._load = function (req, parent, ...r) {
  if (req === 'electron') return {};
  if (req === './store') return { get: (k, d) => d, set: () => {} };
  return orig.call(this, req, parent, ...r);
};
const { Fetcher } = require('../src/fetcher');
global.setTimeout = ((st) => (fn) => st(fn, 0))(setTimeout); // no real waiting in the test

async function run(rowOpensAfterClicks, polls) {
  let funnel = 0, openPolls = 0;
  const site = {
    inject: async () => {},
    js: async (e) => {
      if (e.startsWith('__mpi.filterButtons')) return { items: ['InLine Filter'] };
      if (e.startsWith('__mpi.clickFunnel')) { funnel++; openPolls = 0; return { ok: true }; }
      if (e.startsWith('__mpi.inlineOpen')) return { ok: funnel >= rowOpensAfterClicks && ++openPolls > polls };
      if (e.startsWith('__mpi.fillColumnFilter')) return { ok: funnel >= rowOpensAfterClicks, how: 'filter row' };
      return { ok: false };
    }
  };
  const log = [];
  const f = new Fetcher({ site, log: (m) => log.push(m), progress: () => {} });
  f.token = 1;
  await f._filterNode('14SRL_T1L1', 1);
  return { funnel, log };
}

(async () => {
  // row appears 8 s after one click -> filled after a single click (old code clicked again at 4 s)
  let r = await run(1, 8);
  assert.strictEqual(r.funnel, 1, r.log.join('\n'));
  assert.ok(r.log.some((l) => /filter set/.test(l)));
  // row never opens -> 3 rounds, then the dropdown fallback
  r = await run(99, 0);
  assert.strictEqual(r.funnel, 3);
  assert.ok(r.log.some((l) => /dropdown list/.test(l)));
  console.log('filter ok');
})().catch((e) => { console.log('FAIL', e.message); process.exit(1); });
