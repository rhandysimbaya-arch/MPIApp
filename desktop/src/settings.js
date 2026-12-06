'use strict';
// LMP choices and the Interval End / refresh timing rules (same rules as the Android app).
const store = require('./store');

const DEFAULT_NODE = '14SRL_T1L1';
const BUILT_IN_NODES = ['14SRL_T1L1', '14TACSUR_L02'];

function priceNode() { return store.get('priceNode', DEFAULT_NODE); }

function setPriceNode(node) {
  let v = String(node || '').trim().toUpperCase();
  if (!v) v = DEFAULT_NODE;
  if (!BUILT_IN_NODES.includes(v)) {
    const custom = store.get('customNodes', []);
    if (!custom.includes(v)) { custom.push(v); store.set('customNodes', custom); }
  }
  store.set('priceNode', v);
}

function nodeList() {
  const out = BUILT_IN_NODES.slice();
  for (const n of store.get('customNodes', [])) if (!out.includes(n)) out.push(n);
  return out;
}

function webMode() { return store.get('viewMode', 'android') === 'web'; }

const pad = (n) => String(n).padStart(2, '0');

/** :30 of this hour when the minute is 30 or less, otherwise the next hour at :00. */
function targetIntervalEnd(now = new Date()) {
  const d = new Date(now.getTime());
  d.setSeconds(0, 0);
  if (d.getMinutes() <= 30) d.setMinutes(30);
  else { d.setMinutes(0); d.setHours(d.getHours() + 1); }
  return `${pad(d.getMonth() + 1)}/${pad(d.getDate())}/${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** Time until the next whole minute (hh:mm:00), plus a moment so the clock has ticked over. */
/** Forecast model: 'builtin' (weekday-aware) or IEMOP's Market Projections 'HAP' | 'DAP' | 'WAP'. */
const FC_MODELS = ['builtin']; // HAP/DAP/WAP code is kept but off: reading projections moved the site off DIPC LMPs
function fcModel() { const m = store.get('fcModel', 'builtin'); return FC_MODELS.includes(m) ? m : 'builtin'; }
function setFcModel(m) { store.set('fcModel', FC_MODELS.includes(m) ? m : 'builtin'); }

function msToNextMinute() { return 60000 - (Date.now() % 60000) + 300; }

module.exports = { DEFAULT_NODE, BUILT_IN_NODES, priceNode, setPriceNode, nodeList, webMode, targetIntervalEnd, msToNextMinute, FC_MODELS, fcModel, setFcModel };
