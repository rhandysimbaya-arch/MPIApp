'use strict';
// Saved settings (price node, view mode, alerts...) in a small JSON file in the user's app data.
const fs = require('fs');
const path = require('path');
const { app } = require('electron');

const file = () => path.join(app.getPath('userData'), 'settings.json');
let data = null;

function load() {
  if (data) return data;
  try { data = JSON.parse(fs.readFileSync(file(), 'utf8')); } catch (e) { data = {}; }
  return data;
}

function get(key, def) {
  const d = load();
  return d[key] === undefined ? def : d[key];
}

function set(key, value) {
  load()[key] = value;
  try {
    fs.mkdirSync(path.dirname(file()), { recursive: true });
    fs.writeFileSync(file(), JSON.stringify(data, null, 2));
  } catch (e) { /* best effort */ }
}

module.exports = { get, set };
