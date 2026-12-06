'use strict';
// MPI UIP desktop. One window with two layers:
//  - the MPI website (Site) laid out at full size underneath, and
//  - the app's own screen on top (login card, LMP dashboard, menus, alarm).
// "Website view" shrinks the app's layer to its toolbar so the site shows.
const { app, BrowserWindow, BrowserView, ipcMain, Menu, Notification, dialog, powerSaveBlocker, shell } = require('electron');
const path = require('path');

const store = require('./store');
const settings = require('./settings');
const alerts = require('./alerts');
const savedLogin = require('./savedlogin');
const history = require('./history');
const { forecast, backfillTargets, parseKey, key } = require('./forecast');
const { fromProjection } = require('./projection');
const { Site, BASE } = require('./site');
const { SignIn } = require('./signin');
const { Fetcher, LMP_PATH } = require('./fetcher');

// the alarm tone must be able to start on its own, without a click
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

const TOOLBAR = 60; // height of the app's toolbar in px
const ICON = path.join(__dirname, 'assets', 'icon.png');

let win, ui, site, signIn, fetcher;
let mode = 'login';            // 'login' | 'lmp' | 'web'
let expanded = false;          // app layer temporarily full-size in website view (menus, dialogs)
let lmpFlow = false, lmpRows = [], lmpUpdatedAt = 0, lastPath = null;
let crashed = false; // debug only
let ticker = null, keepAwakeId = null, alarmOn = false, pageGoneAt = 0, lastLostAt = 0;
let sslAllowed = false, sslDialogOpen = false, certPicking = false;
const events = [];

// ------------------------------------------------------------------ helpers

function log(msg) {
  const t = new Date().toTimeString().slice(0, 8);
  events.push(t + ' ' + msg);
  while (events.length > 80) events.shift();
}

function send(ch, data) {
  if (ui && !ui.webContents.isDestroyed()) ui.webContents.send(ch, data);
}

function toast(msg) { send('toast', { msg }); }

function layout() {
  if (!win || win.isDestroyed()) return;
  const [w, h] = win.getContentSize();
  const below = { x: 0, y: TOOLBAR, width: w, height: Math.max(0, h - TOOLBAR) };
  site.setBounds(below);
  const full = mode !== 'web' || expanded || alarmOn;
  ui.setBounds(full ? { x: 0, y: 0, width: w, height: h } : { x: 0, y: 0, width: w, height: TOOLBAR });
  win.setTopBrowserView(ui); // the app's layer stays above the site windows
}

function setMode(m) {
  mode = m;
  send('mode', { mode: m, node: settings.priceNode(), webMode: settings.webMode() });
  layout();
}

function homeMode() { return settings.webMode() ? 'web' : 'lmp'; }

function menuState() {
  send('menu-state', {
    webMode: settings.webMode(),
    autoLmp: store.get('autoLmp', true),
    keepOn: store.get('keepOn', false),
    signedIn: !!(signIn && signIn.ready()),
    node: settings.priceNode(),
    nodes: settings.nodeList(),
    defaultNode: settings.DEFAULT_NODE,
    alerts: alerts.cfg(),
    columns: alerts.LMP_COLUMNS,
    fcModel: settings.fcModel()
  });
}

function applyKeepOn() {
  const on = store.get('keepOn', false);
  if (on && keepAwakeId === null) keepAwakeId = powerSaveBlocker.start('prevent-display-sleep');
  if (!on && keepAwakeId !== null) { powerSaveBlocker.stop(keepAwakeId); keepAwakeId = null; }
}

const fmtClock = (ms) => new Date(ms - (ms % 60000)).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });

// ------------------------------------------------------------------ LMP data

function openLmp() {
  lmpFlow = true;
  lastPath = LMP_PATH;
  setMode(homeMode());
  send('lmp-loading', { msg: 'Opening DIPC LMPs...' });
  fetcher.open();
  scheduleTick();
}

function scheduleTick() {
  clearTimeout(ticker);
  ticker = setTimeout(tick, settings.msToNextMinute());
}

/** Every whole minute while LMPs are showing: move Interval End forward and re-read. */
function tick() {
  if (fetcher.busy && fetcher.kind === 'backfill') fetcher.cancel(); // live data always comes first
  if (fetcher.busy && Date.now() - fetcher.busySince > 180000) {
    log('LMP update stuck for 3 minutes - starting over');
    fetcher.cancel();
  }
  if (signIn.ready() && lmpFlow && !fetcher.busy) {
    if (lmpRows.length) {
      log('auto refresh');
      send('lmp-info', { text: 'Updating…  Interval End ' + settings.targetIntervalEnd() });
      fetcher.refresh();
    } else {
      log('retrying DIPC LMPs after the last failure');
      fetcher.open(); // the first load failed: keep trying every minute
    }
  }
  scheduleTick();
}

function onRows(node, rows) {
  lmpRows = rows;
  lmpUpdatedAt = Date.now();
  history.add(node, rows);
  send('lmp-data', {
    node, rows, ...currentForecast(node),
    info: 'Interval End ' + fetcher.target + '  •  Updated ' + fmtClock(lmpUpdatedAt) + '  •  auto every minute'
  });
  setTimeout(backfillNext, 1500);
  const a = alerts.check(node, rows);
  if (a) ring(a.title, a.text);
}

// ------------------------------------------------------------------ history backfill
// After each live read, fill missing history for the forecast from past Interval Ends, one read
// at a time, while there is time left before the next minute's refresh.
const tried = new Set();
const dayFails = {}; // a day whose reads keep returning nothing (e.g. older than MPI keeps) is skipped
let backfillFails = 0;
const dayOf = (ie) => require('./forecast').key(parseKey(ie) - 60000).slice(0, 10); // 00:00 belongs to the day before

// ------------------------------------------------------------------ forecast model
// HAP / DAP / WAP: IEMOP's Market Projections, read again after this long (they change slowly).
const PROJ_EVERY = { HAP: 15 * 60000, DAP: 60 * 60000, WAP: 6 * 3600000 };
let proj = null; // latest projection read { model, node, at, map: { key: value } }
let projFailedAt = 0;

/** { forecast, fcLabel } for the chosen model; falls back to the built-in model. */
function currentForecast(node) {
  const model = settings.fcModel(), hist = history.get(node);
  if (model !== 'builtin') {
    const fresh = proj && proj.model === model && proj.node === node && Date.now() - proj.at < 3 * PROJ_EVERY[model];
    const f = fresh ? fromProjection(hist, proj.map, history.get(model + '|' + node)) : null;
    if (f) return { forecast: f, fcLabel: model + ' forecast' };
    return { forecast: forecast(hist), fcLabel: 'built-in forecast (' + model + ' not available yet)' };
  }
  return { forecast: forecast(hist), fcLabel: 'forecast' };
}

/** Reads the chosen projection when it is due. Returns true when it ran (it uses this minute's spare time). */
async function projectionDue() {
  const model = settings.fcModel(), node = settings.priceNode();
  if (model === 'builtin') return false;
  const due = !(proj && proj.model === model && proj.node === node && Date.now() - proj.at < PROJ_EVERY[model]);
  if (!due || Date.now() - projFailedAt < 10 * 60000) return false; // after a failure wait 10 minutes
  log('projection: reading ' + model + ' for ' + node);
  const rows = await fetcher.readProjection(model);
  if (rows === undefined) return true; // interrupted: try again next time
  if (!rows || !rows.length) { projFailedAt = Date.now(); log('projection: ' + model + ' not available - using the built-in forecast'); return true; }
  const map = {};
  for (const r of rows) { const t = parseKey(r.time); if (!isNaN(t) && isFinite(r.fin)) map[key(t)] = r.fin; }
  proj = { model, node, at: Date.now(), map };
  history.add(model + '|' + node, rows); // its track record, for the bias
  log('projection: saved ' + Object.keys(map).length + ' ' + model + ' intervals');
  if (lmpRows.length) send('lmp-forecast', currentForecast(node));
  return true;
}

async function backfillNext() {
  if (!signIn.ready() || !lmpFlow || fetcher.busy || backfillFails >= 10 || mode === 'web') return; // not while the user watches the site
  if (settings.msToNextMinute() < 20000) return; // not enough time before the live refresh
  if (await projectionDue()) return; // the projection read used this minute's spare time
  const node = settings.priceNode();
  const ie = backfillTargets(history.get(node)).find((x) => !tried.has(node + '|' + x) && (dayFails[node + '|' + dayOf(x)] || 0) < 3);
  if (!ie) return;
  tried.add(node + '|' + ie);
  log('history: reading Interval End ' + ie);
  const rows = await fetcher.backfill(ie);
  if (rows === undefined) { tried.delete(node + '|' + ie); return; } // interrupted by the live refresh: try again later
  const end = parseKey(ie);
  // the site must have answered for that time (some rows within the 30 minutes up to it)
  const ok = rows && rows.some((r) => { const t = parseKey(r.time); return t <= end && t > end - 35 * 60000; });
  if (!ok) {
    backfillFails++;
    const dk = node + '|' + dayOf(ie);
    dayFails[dk] = (dayFails[dk] || 0) + 1;
    log('history: no data for ' + ie + (backfillFails >= 10 ? ' - stopping history reads for now'
      : dayFails[dk] >= 3 ? ' - skipping ' + dayOf(ie) + ' for now' : ''));
    setTimeout(backfillNext, 500);
    return;
  }
  backfillFails = 0;
  dayFails[node + '|' + dayOf(ie)] = 0;
  history.add(node, rows);
  log('history: saved ' + rows.length + ' intervals for ' + ie);
  if (lmpRows.length && node === settings.priceNode()) send('lmp-forecast', currentForecast(node));
  setTimeout(backfillNext, 500);
}

async function onFail(msg, silent) {
  // MPI ended the session (e.g. the same account signed in on another device): sign in again
  const lost = await site.js('__mpi.sessionLost()');
  if (site.loadError || (lost && lost.netError)) {
    log('network problem on the MPI page (' + (site.loadError || (lost && lost.url)) + ') - will retry');
    silent = true;
  } else if (lost && lost.lost && signIn.ready() && Date.now() - lastLostAt > 10 * 60000) {
    // (at most once per 10 minutes, so a page that never shows the menu can't cause a sign-in loop)
    lastLostAt = Date.now();
    log('MPI session ended (' + lost.why + ') - back to sign-in');
    lmpRows = [];
    send('message', { title: 'Signed out by MPI', text: 'Your MPI session ended — maybe MPI was signed in on another device or browser. '
      + (savedLogin.on() ? 'Signing back in automatically…' : 'Please sign in again.') });
    signIn.signOut(false); // signs back in by itself if the password is remembered
    return;
  }
  if (silent && lmpRows.length) {
    log('auto refresh failed: ' + msg);
    send('lmp-info', { text: 'Update failed — showing data from ' + fmtClock(lmpUpdatedAt) + '. Retrying next minute.' });
    return;
  }
  const keep = events.filter((l) => /filter|funnel|dropdown|price|menu|interval|dipc|refresh/i.test(l)).join('\n');
  const d = await site.js('__mpi.diag(' + JSON.stringify(settings.priceNode()) + ')');
  send('lmp-error', { msg, details: keep + '\n\n' + ((d && d.text) || '(no page info)') });
}

async function goPath(p) {
  if (!signIn.ready()) { toast('Sign in first'); return; }
  lmpFlow = false;
  lastPath = p;
  setMode('web');
  toast('Opening ' + p[p.length - 1] + '...');
  const err = await fetcher.navigate(p);
  if (err) toast(err);
}

// ------------------------------------------------------------------ alarm

function ring(title, text) {
  alarmOn = true;
  layout();
  send('alarm', { title, text });
  if (win.isMinimized()) win.restore();
  win.show();
  win.setAlwaysOnTop(true, 'screen-saver');
  win.focus();
  win.flashFrame(true);
  try {
    const n = new Notification({ title: 'MPI UIP • ' + title, body: text, icon: ICON, urgency: 'critical' });
    n.on('click', () => { win.show(); win.focus(); });
    n.show();
  } catch (e) { /* notifications off */ }
}

function stopAlarm() {
  alarmOn = false;
  win.setAlwaysOnTop(false);
  win.flashFrame(false);
  layout();
}

// ------------------------------------------------------------------ certificates

// The site's security certificate isn't trusted by Windows: ask once per session (like Android).
const sslWaiting = [];
app.on('certificate-error', async (event, wc, url, error, cert, callback) => {
  let host = '';
  try { host = new URL(url).hostname; } catch (e) { /* ignore */ }
  if (!host.endsWith('iemop.ph')) { callback(false); return; }
  event.preventDefault();
  log('certificate error ' + error + ' for ' + host);
  if (sslAllowed) { callback(true); return; }
  if (sslDialogOpen) { sslWaiting.push(callback); return; } // answered together with the dialog
  if (process.env.MPI_DEBUG_SSL) { sslAllowed = true; log('debug: security warning accepted'); callback(true); return; }
  sslDialogOpen = true;
  const r = await dialog.showMessageBox(win, {
    type: 'warning', title: 'Security warning', buttons: ['Continue', 'Cancel'], defaultId: 0, cancelId: 1,
    message: host + " can't be verified",
    detail: 'Its security certificate is not trusted by this computer (' + error + ').\n\n'
      + "Only continue if you are on a trusted network and this is your organization's site."
  });
  sslDialogOpen = false;
  const ok = r.response === 0;
  if (ok) { sslAllowed = true; log('user chose Continue on security warning'); }
  // no page reload here: every reload of the sign-in page makes the site see one more "instance"
  callback(ok);
  sslWaiting.splice(0).forEach((cb) => cb(ok));
});

// The site asks for the digital certificate installed in Windows.
app.on('select-client-certificate', (event, wc, url, list, callback) => {
  event.preventDefault();
  log('client certificate requested (' + list.length + ' available)');
  const saved = store.get('certFingerprint', null);
  const match = saved && list.find((c) => c.fingerprint === saved);
  if (match) { callback(match); return; }
  if (list.length === 1) { store.set('certFingerprint', list[0].fingerprint); callback(list[0]); return; }
  if (!list.length) {
    site.loadError = 'No digital certificate was found in Windows. Install your .p12/.pfx certificate first.';
    callback();
    return;
  }
  certPicking = true;
  send('cert-pick', {
    list: list.map((c) => ({ subject: c.subjectName, issuer: c.issuerName, expires: new Date(c.validExpiry * 1000).toDateString() }))
  });
  ipcMain.once('cert-chosen', (e, d) => {
    certPicking = false;
    const c = d && d.index >= 0 ? list[d.index] : null;
    log('certificate chosen: ' + (c ? 'yes' : 'none'));
    if (c) store.set('certFingerprint', c.fingerprint);
    if (c) callback(c); else callback();
    signIn.phaseStart = Date.now();
  });
});

// ------------------------------------------------------------------ window

function createWindow() {
  Menu.setApplicationMenu(null);
  win = new BrowserWindow({
    width: 1280, height: 860, minWidth: 900, minHeight: 640,
    title: 'MPI UIP', icon: ICON, backgroundColor: '#0F4271', show: false
  });
  // closing the window signs out of MPI first, so no session is left open to clash with the next sign-in
  let closing = false;
  win.on('close', (e) => {
    if (closing || !site) return;
    closing = true;
    e.preventDefault();
    log('closing the app (signing out of MPI)');
    if (ticker) clearTimeout(ticker);
    fetcher.cancel();
    stopAlarm();
    const done = async () => {
      if (win.isDestroyed()) return;
      try { await signIn.clearSiteData(); } catch (err) { /* closing anyway */ }
      if (!win.isDestroyed()) win.destroy();
    };
    site.js('__mpi.logoff()').then(() => setTimeout(done, 1500), done);
    setTimeout(done, 5000); // in case the page never answers
  });

  site = new Site(win, {
    log,
    onPageFinished: (wc) => signIn && signIn.onPageFinished(wc),
    onWindowsChanged: (opened) => { layout(); if (opened && signIn) signIn.onWindowOpened(); },
    onTitle: (t) => { if (mode === 'web') send('title', { title: t || 'MPI UIP', subtitle: 'Website view' }); },
    // start the website over (signs back in by itself if the password is remembered)
    onPageGone: () => { if (!pageGoneAt || Date.now() - pageGoneAt > 30000) { pageGoneAt = Date.now(); signIn.signOut(false); } }
  });

  site.canFocus = () => !expanded;
  site.appFocus = () => { if (ui && !ui.webContents.isDestroyed()) ui.webContents.focus(); };
  ui = new BrowserView({
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true, backgroundThrottling: false }
  });
  ui.setBackgroundColor('#00000000');
  win.addBrowserView(ui);
  ui.webContents.loadFile(path.join(__dirname, 'ui', 'index.html'));

  signIn = new SignIn({
    site, log, toast,
    panel: (s) => send('login', s),
    busyDialog: () => sslDialogOpen || certPicking,
    showWebsite: () => setMode('web'),
    onSignedIn: (first) => {
      if (first) { tried.clear(); backfillFails = 0; for (const k of Object.keys(dayFails)) delete dayFails[k]; }
      menuState();
      if (first && store.get('autoLmp', true)) {
        log('auto-opening DIPC LMPs');
        setMode(homeMode());
        send('lmp-loading', { msg: 'Signed in. Opening DIPC LMPs...' });
        setTimeout(() => { if (signIn.ready()) openLmp(); }, 2000);
      } else setMode('web');
    },
    onSignedOut: () => { lmpFlow = false; lmpRows = []; fetcher.cancel(); setMode('login'); menuState(); },
    savedPassword: () => savedLogin.load(),
    savedUser: () => store.get('user', ''),
    forgetPassword: () => { savedLogin.clear(); send('remember', { on: false }); }
  });

  fetcher = new Fetcher({
    site, log,
    progress: (msg) => send('lmp-loading', { msg }),
    rows: onRows,
    failed: onFail
  });

  win.on('resize', layout);
  win.on('maximize', layout);
  win.on('unmaximize', layout);

  ui.webContents.once('did-finish-load', () => {
    setMode('login');
    menuState();
    send('login', { state: 'form', ready: false, pct: 5, title: 'Connecting to MPI...', hint: 'Please wait. Sign-in unlocks when the site is ready.' });
    signIn.start();
    win.maximize();
    win.show();
    debugShots();
  });
  applyKeepOn();
  layout();
}

// ------------------------------------------------------------------ messages from the app screen

ipcMain.on('login', (e, d) => {
  store.set('user', d.user);
  if (!d.remember) savedLogin.clear();
  else if (d.pass) savedLogin.save(d.pass);
  signIn.login(d.user, d.pass);
});
ipcMain.on('set-fc-model', (e, d) => {
  settings.setFcModel(d.model);
  projFailedAt = 0;
  menuState();
  if (lmpRows.length) send('lmp-forecast', currentForecast(settings.priceNode()));
  toast('Forecast model: ' + (d.model === 'builtin' ? 'Built-in (weekday-aware)' : d.model));
});
ipcMain.on('get-history', (e) => { e.returnValue = history.all(); });
ipcMain.on('history-export', async (e, d) => {
  const r = await dialog.showSaveDialog(win, { defaultPath: path.join(app.getPath('documents'), d.name), filters: [{ name: 'CSV', extensions: ['csv'] }] });
  if (r.canceled || !r.filePath) return;
  try { require('fs').writeFileSync(r.filePath, d.csv); toast('Saved ' + path.basename(r.filePath)); } catch (err) { toast('Couldn\'t save: ' + err.message); }
});
ipcMain.on('get-remember', (e) => { e.returnValue = savedLogin.on(); });
ipcMain.on('get-user', (e) => { e.returnValue = store.get('user', ''); });
ipcMain.on('web-login', () => signIn.useWebLogin());
ipcMain.on('reload-tapped', () => signIn.reloadTapped());
ipcMain.on('logout', () => signIn.signOut(true));
ipcMain.on('expand', (e, d) => { expanded = !!d.on; layout(); });
ipcMain.on('alarm-dismissed', () => stopAlarm());
ipcMain.on('test-alarm', () => ring('Test alarm', 'This is how a price alert looks and sounds.\nClick Dismiss to stop it.'));
ipcMain.on('open-lmp', () => { if (signIn.ready()) openLmp(); else toast('Sign in first'); });
ipcMain.on('refresh', () => {
  if (mode === 'lmp' || lmpFlow) openLmp();
  else if (lastPath) goPath(lastPath);
  else site.cur().reload();
});
ipcMain.on('website-home', () => { if (site.hasPopups()) goPath(['Status']); else { setMode('web'); site.load(BASE); } });
ipcMain.on('show', (e, d) => setMode(d.mode === 'web' ? 'web' : (signIn.ready() ? 'lmp' : 'login')));
ipcMain.on('set-node', (e, d) => { settings.setPriceNode(d.node); menuState(); if (signIn.ready()) openLmp(); });
ipcMain.on('set-view', (e, d) => {
  store.set('viewMode', d.web ? 'web' : 'android');
  toast(d.web ? 'Website view on — LMPs still update every minute' : 'App view on');
  if (signIn.ready()) {
    if (d.web) setMode('web');
    else if (!lmpRows.length && !fetcher.busy) openLmp();
    else setMode('lmp');
  }
  menuState();
});
ipcMain.on('set-flag', (e, d) => {
  store.set(d.key, !!d.on);
  if (d.key === 'keepOn') { applyKeepOn(); toast(d.on ? 'Screen will stay on while the app is open' : 'Screen can turn off normally'); }
  if (d.key === 'autoLmp') toast(d.on ? 'LMPs will open automatically after sign-in' : 'Auto-open turned off');
  menuState();
});
ipcMain.on('alerts-save', (e, d) => {
  const c = alerts.cfg();
  Object.assign(c, { priceOn: !!d.priceOn, secOn: !!d.secOn, column: d.column, cap: String(d.cap || ''), seen: [] });
  alerts.save(c);
  menuState();
  toast(alerts.anyOn() ? 'Price alert saved' : 'Price alerts are off');
});
ipcMain.on('cert-reset', () => {
  store.set('certFingerprint', null);
  toast("You'll be asked for your certificate again");
  site.load(BASE);
});
process.on('unhandledRejection', (e) => log('app error: ' + (e && e.message ? e.message : e)));
process.on('uncaughtException', (e) => log('app error: ' + (e && e.message ? e.message : e)));

ipcMain.on('test', async () => {
  toast('Testing connection...');
  try { await runTest(); } catch (e) {
    send('message', { title: 'Connection test', text: 'Test error: ' + (e && e.message) + '\n\nEvents:\n' + events.join('\n') });
  }
});
async function runTest() {
  const cur = site.cur();
  const page = await site.js('(function(){var d=document;return JSON.stringify({title:d.title,url:location.href,'
    + 'text:(d.body?d.body.innerText:"").replace(/\\s+/g," ").trim().substring(0,500)})})()');
  const inst = await site.js('__mpi.instInfo()');
  const text = 'App page: ' + (cur.getURL() || '(nothing loaded)') + (cur.isLoading() ? ' (still loading)' : '')
    + '\nWindows open: ' + site.windowCount()
    + (inst && inst.last ? '\nSite message: ' + inst.last : '')
    + (inst && inst.ack ? '\nOK button: ' + inst.ack : '')
    + (inst && inst.fn ? '\nLogoff script: ' + inst.fn : '')
    + (inst && inst.links && inst.links.length ? '\nPage links:\n' + inst.links.join('\n') : '')
    + (site.loadError ? '\n' + site.loadError : '') + '\n\nEvents:\n' + events.join('\n')
    + '\n\nPage content:\n' + (page ? 'title: ' + page.title + '\ntext: ' + page.text : '(no page)');
  send('message', { title: 'Connection test', text });
}
ipcMain.on('site-menus', async () => {
  const o = await site.js('__mpi.menus()');
  send('message', { title: 'Site menu items', text: o && o.items && o.items.length ? o.items.map((i) => '• ' + i).join('\n') : 'No menu items visible.' });
});
ipcMain.on('open-external', (e, d) => shell.openExternal(d.url));

// ------------------------------------------------------------------ debug screenshots (developer use only)

function debugFlow() {
  const dir = process.env.MPI_DEBUG_FLOW;
  if (!dir) return;
  const fs = require('fs');
  let n = 0;
  const shot = () => ui.webContents.capturePage().then((img) => fs.writeFileSync(path.join(dir, 'flow-' + String(n++).padStart(2, '0') + '.png'), img.toPNG()));
  const iv = setInterval(shot, 3000);
  if (process.env.MPI_DEBUG_CLOSE) setTimeout(() => { fs.writeFileSync(path.join(dir, 'events.txt'), events.join('\n')); win.close(); }, +process.env.MPI_DEBUG_CLOSE * 1000);
  if (process.env.MPI_DEBUG_CRASH) {
    const c = setInterval(() => {
      if (signIn.ready() && !crashed) { crashed = true; clearInterval(c); setTimeout(() => { log('debug: crashing the page'); site.cur().forcefullyCrashRenderer(); }, +process.env.MPI_DEBUG_CRASH * 1000); }
    }, 500);
  }
  const login = setInterval(() => {
    if (process.env.MPI_DEBUG_AUTO) { clearInterval(login); return; } // expect the remembered-password sign-in
    if (signIn.formReady && signIn.phase === 'NEED_LOGIN') {
      clearInterval(login);
      if (process.env.MPI_DEBUG_REMEMBER) { store.set('user', 'tester'); savedLogin.save('secret'); log('debug: remembered=' + savedLogin.on()); }
      signIn.login('tester', 'secret');
    }
  }, 1000);
  setTimeout(() => { clearInterval(iv); clearInterval(login); fs.writeFileSync(path.join(dir, 'events.txt'), events.join('\n')); app.quit(); }, +(process.env.MPI_DEBUG_SECS || 45) * 1000);
}

function debugShots() {
  debugFlow();
  const dir = process.env.MPI_DEBUG;
  if (!dir) return;
  const fs = require('fs');
  const shot = (name) => ui.webContents.capturePage().then((img) => fs.writeFileSync(path.join(dir, name + '.png'), img.toPNG()));
  const mk = (t, f, ap, sec) => ({ time: '12/03/2026 ' + t, fin: f, rtd: f, cols: { 'Final LMP': String(f), 'RTD LMP': String(f), 'AP Flag': 'No', 'AP LMP': String(ap), 'SEC Flag': sec, 'SEC LMP': String(f), 'PSM Flag': 'N', 'PSM LMP': String(f) } });
  const sample = [mk('15:40', 5446.67, 26118.43, 'N'), mk('15:35', 5438.56, 35875.15, 'N'), mk('15:30', 5445.83, 35334.48, 'Y'),
    mk('15:25', 6162.21, 35169.70, 'N'), mk('15:20', 14780.02, 25802.10, 'N'), mk('15:15', 14764.87, 26149.15, 'N'),
    mk('15:10', 14775.35, 24176.13, 'N'), mk('15:05', 6114.80, 35136.66, 'N')];
  setTimeout(() => shot('1-login'), 3000);
  setTimeout(() => { send('login', { state: 'form', ready: true, pct: 100, title: 'Ready \u2014 you can sign in now', hint: 'Enter your MPI username and password, then click Login.' }); }, 3500);
  setTimeout(() => shot('2-login-ready'), 4500);
  setTimeout(() => { signIn.stop(); setMode('lmp'); send('lmp-loading', { msg: 'Filtering to 14SRL_T1L1...' }); }, 5000);
  setTimeout(() => shot('3-loading'), 6000);
  setTimeout(() => {
    const day = [];
    for (let t = new Date().setHours(0, 5, 0, 0), i = 0; t < Date.now() && i < 288; t += 5 * 60000, i++) {
      if (i % 37 > 30) continue; // leave a few gaps
      day.push({ time: require('./forecast').key(t), fin: 5000 + 1500 * Math.sin(i / 20) + (i % 7) * 40 });
    }
    history.add('14SRL_T1L1', day);
    stopAlarm();
    ui.webContents.executeJavaScript("document.getElementById('alarm').classList.add('hidden'); historyDialog()");
  }, 9500);
  setTimeout(() => shot('6-history'), 10500);
  setTimeout(() => ui.webContents.executeJavaScript('closeDialog(); fcModelDialog()'), 11000);
  setTimeout(() => shot('7-fc-model'), 11800);
  const h = {};
  sample.forEach((r) => { h[r.time] = r.fin; });
  const fcSample = forecast(h);
  setTimeout(() => send('lmp-data', { node: '14SRL_T1L1', rows: sample, forecast: fcSample, info: 'Interval End 12/03/2026 16:00  \u2022  Updated 3:41 PM  \u2022  auto every minute' }), 6500);
  setTimeout(() => shot('4-dashboard'), 7500);
  setTimeout(() => ring('Final LMP above your cap', '14SRL_T1L1\n15:40  Final LMP \u20B15,446.67  (cap \u20B15,000.00)'), 8000);
  setTimeout(() => shot('5-alarm'), 9000);
  setTimeout(() => app.quit(), 12500);
}

// ------------------------------------------------------------------ app

if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.setAppUserModelId('com.rb.mpiuip.desktop');
  app.whenReady().then(createWindow);
  app.on('window-all-closed', () => app.quit());
}
