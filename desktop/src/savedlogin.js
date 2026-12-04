'use strict';
// "Remember password": the MPI password encrypted with Windows' own per-user protection
// (Electron safeStorage / DPAPI), so only this Windows account on this PC can read it back.
const { safeStorage } = require('electron');
const store = require('./store');
// test runs on Linux have no keyring; never set outside local testing
const plain = !!process.env.MPI_DEBUG_PLAINSTORE;

function on() { return !!store.get('savedPass', ''); }

function save(pass) {
  try {
    if (plain) return store.set('savedPass', 'p:' + Buffer.from(pass).toString('base64'));
    if (!safeStorage.isEncryptionAvailable()) return clear();
    store.set('savedPass', safeStorage.encryptString(pass).toString('base64'));
  } catch (e) { clear(); }
}

/** The saved password, or null. */
function load() {
  const b = store.get('savedPass', '');
  if (!b) return null;
  try {
    if (plain && b.startsWith('p:')) return Buffer.from(b.slice(2), 'base64').toString();
    return safeStorage.decryptString(Buffer.from(b, 'base64'));
  } catch (e) { clear(); return null; }
}

function clear() { store.set('savedPass', ''); }

module.exports = { on, save, load, clear };
