'use strict';
// Saved Final LMP per interval and price node (last 8 weeks), for the forecast.
// Kept in its own file (history.json in the app data folder) so settings stay small.
const fs = require('fs');
const path = require('path');
const { app } = require('electron');
const { key, parseKey, HIST_DAYS } = require('./forecast');

const KEEP_MS = HIST_DAYS * 24 * 3600000; // 8 weeks
const file = () => path.join(app.getPath('userData'), 'history.json');
let data = null;

function load() {
  if (data) return data;
  try { data = JSON.parse(fs.readFileSync(file(), 'utf8')); } catch (e) { data = {}; }
  return data;
}

/** { "MM/dd/yyyy HH:mm": Final LMP } for the node. */
function get(node) { return load()[node] || {}; }

/** Saves the rows' Final LMP (a value already saved is replaced); drops intervals older than 14 days. */
function add(node, rows) {
  const h = load()[node] || (data[node] = {});
  let changed = false;
  for (const r of rows || []) {
    const t = parseKey(r.time);
    if (isNaN(t) || typeof r.fin !== 'number' || !isFinite(r.fin)) continue;
    const k = key(t);
    if (h[k] !== r.fin) { h[k] = r.fin; changed = true; }
  }
  const cut = Date.now() - KEEP_MS;
  for (const k of Object.keys(h)) if (parseKey(k) < cut) { delete h[k]; changed = true; }
  if (!changed) return;
  try {
    fs.mkdirSync(path.dirname(file()), { recursive: true });
    fs.writeFileSync(file(), JSON.stringify(data));
  } catch (e) { /* best effort */ }
}

/** Saved Final LMP for every price node: { node: { key: value } } (projections, "HAP|node", left out). */
function all() {
  const out = {};
  for (const k of Object.keys(load())) if (!k.includes('|')) out[k] = data[k];
  return out;
}

module.exports = { get, add, all };
