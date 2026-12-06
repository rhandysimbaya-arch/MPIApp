'use strict';
/* The app's own screen: login card, DIPC LMP dashboard (chart + table), menus, dialogs, alarm. */
const $ = (id) => document.getElementById(id);
const PALETTE = ['#0F4271', '#00897B', '#E65100', '#8E24AA', '#1E88E5', '#C0CA33'];
const money = (v) => (isNaN(v) ? '—' : Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }));
const compact = (v) => (Math.abs(v) >= 1000 ? (v / 1000).toFixed(1) + 'k' : Math.round(v).toLocaleString('en-US'));
const num = (v) => {
  if (v === null || v === undefined) return NaN;
  let t = String(v).replace(/,/g, '').replace(/'/g, '').trim();
  if (t.startsWith('(') && t.endsWith(')')) t = '-' + t.slice(1, -1);
  return t && /^[-+]?\d*\.?\d+$/.test(t) ? parseFloat(t) : NaN;
};
const clock = (t) => (t || '').split(' ').pop();
const datePart = (t) => { const i = (t || '').lastIndexOf(' '); return i > 0 ? t.slice(0, i) : ''; };
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

let mode = 'login';
let state = { webMode: false, autoLmp: true, keepOn: false, node: '14SRL_T1L1', nodes: [], alerts: {}, columns: [] };
let rows = [];            // newest first
let numericCols = [];
let selected = -1;        // index into rows
let fc = null;            // Final LMP forecast { points: [{ time, v, lo, hi }] } or null
let fcSel = -1;           // selected forecast point
let fcLabel = 'forecast'; // which model drew the dashed line
let barMode = localStorage.getItem('bars') === '1';
let formReady = false, hintTap = false;

// ------------------------------------------------------------------ toolbar, toast, expand

function setTitle(t, s) { $('title').textContent = t; $('subtitle').textContent = s || ''; }

let toastTimer = null;
function toast(msg) {
  $('toast').textContent = msg;
  $('toast').classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => $('toast').classList.remove('show'), 3200);
}

/** In website view the app only owns the toolbar; ask for the whole window while a popup is open. */
function syncExpand() {
  const open = !$('menu').classList.contains('hidden') || !$('modal').classList.contains('hidden') || !$('alarm').classList.contains('hidden');
  mpi.send('expand', { on: open });
}

mpi.on('mode', (d) => {
  mode = d.mode;
  document.body.className = 'mode-' + mode;
  if (mode === 'lmp') setTitle('DIPC LMPs', d.node);
  else if (mode === 'login') setTitle('MPI UIP', '');
  else setTitle($('title').textContent === 'DIPC LMPs' ? 'MPI UIP' : $('title').textContent, 'Website view');
});
mpi.on('title', (d) => { if (mode === 'web') setTitle(d.title, d.subtitle); });
mpi.on('toast', (d) => toast(d.msg));
mpi.on('menu-state', (d) => { state = d; if (mode === 'lmp') setTitle('DIPC LMPs', d.node); });

$('btnBack').onclick = () => mpi.send('show', { mode: 'app' });
$('btnRefresh').onclick = () => mpi.send('refresh');
$('btnLogout').onclick = () => dialog({
  title: 'Logout', icon: ICONS.logout, body: '<p>Sign out of MPI UIP?</p>',
  buttons: [{ text: 'Cancel' }, { text: 'Logout', fill: true, run: () => mpi.send('logout') }]
});
$('btnMore').onclick = (e) => showMenu(e.currentTarget, [
  { icon: ICONS.bell, text: 'Price alert', run: priceAlertDialog },
  { icon: ICONS.list, text: 'Price history', run: historyDialog },
  { icon: ICONS.chart, text: 'Forecast model', run: fcModelDialog },
  { icon: ICONS.chart, text: 'DIPC LMPs', run: () => mpi.send('open-lmp') },
  { icon: ICONS.place, text: 'Change price node', run: nodeDialog },
  { icon: ICONS.auto, text: 'Open LMPs after sign-in', check: state.autoLmp, run: () => mpi.send('set-flag', { key: 'autoLmp', on: !state.autoLmp }) },
  'sep',
  { icon: ICONS.web, text: mode === 'web' ? 'Back to app view' : 'Website view', run: () => mpi.send('show', { mode: mode === 'web' ? 'app' : 'web' }) },
  { icon: ICONS.home, text: 'Website home (Status)', run: () => mpi.send('website-home') },
  { icon: ICONS.list, text: 'Show site menu items', run: () => mpi.send('site-menus') },
  { icon: ICONS.wifi, text: 'Test connection', run: () => mpi.send('test') },
  { icon: ICONS.key, text: 'Choose certificate again', run: () => mpi.send('cert-reset') }
]);

// ------------------------------------------------------------------ login card

$('inUser').value = mpi.user() || '';
mpi.on('login', (d) => {
  if (d.state === 'checking') {
    $('loginForm').classList.add('hidden');
    $('loginChecking').classList.remove('hidden');
    $('checkingText').textContent = d.text;
    return;
  }
  $('loginForm').classList.remove('hidden');
  $('loginChecking').classList.add('hidden');
  formReady = d.ready;
  hintTap = !!d.tap;
  $('readyTitle').textContent = d.title;
  $('readyTitle').style.color = d.ready ? '#2E7D32' : '';
  $('readyPct').textContent = d.ready ? '✓ Ready' : d.pct + '%';
  $('readyPct').style.color = d.ready ? '#2E7D32' : '';
  $('readyBar').style.width = d.pct + '%';
  $('readyBar').style.background = d.ready ? '#2E7D32' : '';
  $('readyHint').textContent = d.hint;
  $('readyHint').classList.toggle('tap', hintTap);
  ['inUser', 'inPass', 'btnLogin', 'cbRemember'].forEach((id) => { $(id).disabled = !d.ready; });
  if (d.ready && !$('inUser').value) $('inUser').focus();
  else if (d.ready && document.activeElement !== $('inUser')) $('inPass').focus();
});
$('readyHint').onclick = () => { if (hintTap && !formReady) mpi.send('reload-tapped'); };
const doLogin = () => {
  if (!formReady) return;
  const pass = $('inPass').value;
  mpi.send('login', { user: $('inUser').value.trim(), pass, remember: $('cbRemember').checked });
  $('inPass').value = '';
};
$('btnLogin').onclick = doLogin;
$('inPass').addEventListener('keydown', (e) => { if (e.key === 'Enter') doLogin(); });
$('inUser').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('inPass').focus(); });
$('eye').onclick = () => { $('inPass').type = $('inPass').type === 'password' ? 'text' : 'password'; };
$('btnGear').onclick = (e) => showMenu(e.currentTarget, [
  { icon: ICONS.web, text: 'Use website login instead', run: () => mpi.send('web-login') },
  { icon: ICONS.wifi, text: 'Test connection', run: () => mpi.send('test') },
  { icon: ICONS.key, text: 'How to install my digital certificate', run: certHelp }
], true);

function certHelp() {
  dialog({
    title: 'Digital certificate', icon: ICONS.key,
    body: '<p>The desktop app uses the certificate installed in Windows, the same one your browser uses for MPI.</p>'
      + '<p>To install it: double-click your <b>.p12 / .pfx</b> file, choose <b>Current User</b>, enter its password and finish the wizard. '
      + 'Then restart MPI UIP. If the site asks, choose the certificate from the list.</p>',
    buttons: [{ text: 'OK', fill: true }]
  });
}

// ------------------------------------------------------------------ LMP dashboard

function status(msg, opts) {
  opts = opts || {};
  $('lmpStatus').classList.remove('hidden');
  $('lmpStatus').querySelector('.loader').classList.toggle('hidden', !!opts.error);
  $('statusText').textContent = msg;
  $('btnTry').classList.toggle('hidden', !opts.error);
  $('statusDetails').classList.toggle('hidden', !opts.details);
  $('statusDetails').textContent = opts.details ? 'Details for support:\n' + opts.details : '';
}
mpi.on('lmp-loading', (d) => status(d.msg));
mpi.on('lmp-error', (d) => status(d.msg, { error: true, details: d.details }));
mpi.on('lmp-info', (d) => { $('info').textContent = d.text; });
mpi.on('lmp-data', (d) => {
  $('lmpStatus').classList.add('hidden');
  rows = d.rows;
  fc = d.forecast || null;
  fcLabel = d.fcLabel || 'forecast';
  fcSel = -1;
  if (selected >= rows.length) selected = -1;
  $('info').textContent = d.info;
  numericCols = [];
  if (rows.length) {
    for (const k of Object.keys(rows[0].cols)) {
      const ok = rows.filter((r) => !isNaN(num(r.cols[k]))).length;
      if (ok && ok * 2 >= rows.length) numericCols.push(k);
    }
  }
  render(d.node);
});
mpi.on('lmp-forecast', (d) => { fc = d.forecast || null; fcLabel = d.fcLabel || 'forecast'; fcSel = -1; setBars(barMode); });
$('btnTry').onclick = () => mpi.send('open-lmp');
$('btnSiteView').onclick = () => mpi.send('show', { mode: 'web' });
$('btnChange').onclick = nodeDialog;
$('segLine').onclick = () => setBars(false);
$('segBars').onclick = () => setBars(true);

function setBars(b) {
  barMode = b;
  localStorage.setItem('bars', b ? '1' : '0');
  $('segLine').classList.toggle('on', !b);
  $('segBars').classList.toggle('on', b);
  $('chartTitle').textContent = b ? 'LMPs per interval'
    : 'Final LMP per interval' + (fc ? '  •  dashed = ' + fcLabel + ', shaded = likely range' : '');
  $('legend').innerHTML = b ? numericCols.map((k, i) => '<span style="color:' + PALETTE[i % PALETTE.length] + '">■ ' + esc(k) + '</span>').join('') : '';
  drawChart();
}

function render(node) {
  $('heroNode').textContent = node;
  if (!rows.length) {
    $('heroPrice').textContent = '—';
    $('heroTime').textContent = 'No intervals found';
    $('heroRtd').textContent = '';
    $('heroChange').textContent = '';
  } else {
    const last = rows[0];
    $('heroPrice').textContent = money(last.fin);
    $('heroTime').textContent = 'Interval ending ' + last.time;
    $('heroRtd').textContent = isNaN(last.rtd) ? '' : 'RTD LMP  ' + money(last.rtd);
    if (rows.length > 1 && !isNaN(rows[1].fin) && !isNaN(last.fin)) {
      const d = last.fin - rows[1].fin;
      $('heroChange').textContent = (d > 0 ? '▲ ' : d < 0 ? '▼ ' : '● ') + money(Math.abs(d));
    } else $('heroChange').textContent = '';
  }
  const fins = rows.map((r) => r.fin).filter((v) => !isNaN(v));
  $('stMin').textContent = fins.length ? money(Math.min(...fins)) : '—';
  $('stMax').textContent = fins.length ? money(Math.max(...fins)) : '—';
  $('stAvg').textContent = fins.length ? money(fins.reduce((a, b) => a + b, 0) / fins.length) : '—';
  $('count').textContent = rows.length + ' intervals';
  setBars(barMode);
  buildTable();
}

function buildTable() {
  const t = $('table');
  if (!rows.length) { t.innerHTML = ''; return; }
  const cols = Object.keys(rows[0].cols);
  const isFlag = (c) => /flag/i.test(c);
  let h = '<thead><tr><th>Interval</th>' + cols.map((c) => '<th class="' + (isFlag(c) ? 'flag' : '') + '">' + esc(c) + '</th>').join('') + '</tr></thead><tbody>';
  let lastDate = null;
  rows.forEach((it, i) => {
    if (datePart(it.time) !== lastDate) {
      lastDate = datePart(it.time);
      h += '<tr class="date"><td colspan="' + (cols.length + 1) + '">' + esc(lastDate) + '</td></tr>';
    }
    const prev = rows[i + 1];
    h += '<tr class="row' + (i === selected ? ' sel' : '') + '" data-i="' + i + '"><td class="time">' + esc(clock(it.time)) + '</td>';
    for (const k of cols) {
      const v = it.cols[k] || '';
      if (isFlag(k)) {
        const yes = /^(y|yes)$/i.test(v.trim());
        h += '<td class="flag' + (yes ? ' yes' : '') + '">' + esc(v) + '</td>';
        continue;
      }
      const n = num(v);
      let txt = isNaN(n) ? esc(v) : money(n), cls = '';
      if (/final/i.test(k)) {
        cls = 'fin';
        const pv = prev ? num(prev.cols[k]) : NaN;
        if (!isNaN(n) && !isNaN(pv) && n > pv) { txt = '▲ ' + txt; cls += ' up'; }
        else if (!isNaN(n) && !isNaN(pv) && n < pv) { txt = '▼ ' + txt; cls += ' down'; }
      }
      h += '<td class="' + cls + '">' + txt + '</td>';
    }
    h += '</tr>';
  });
  t.innerHTML = h + '</tbody>';
  t.querySelectorAll('tr.row').forEach((tr) => { tr.onclick = () => select(+tr.dataset.i); });
}

function select(i) {
  fcSel = -1;
  selected = selected === i ? -1 : i;
  drawChart();
  buildTable();
}

// ------------------------------------------------------------------ chart (canvas)

const canvas = $('chart');
let hitXs = [], fcHitXs = [];

function drawChart() {
  const dpr = window.devicePixelRatio || 1;
  const W = canvas.clientWidth, H = canvas.clientHeight;
  if (!W || !H) return;
  canvas.width = W * dpr; canvas.height = H * dpr;
  const c = canvas.getContext('2d');
  c.setTransform(dpr, 0, 0, dpr, 0, 0);
  c.clearRect(0, 0, W, H);
  c.font = '11px Segoe UI, Arial';
  const data = rows.slice().reverse(); // oldest on the left
  const n = data.length;
  const sel = selected < 0 ? -1 : n - 1 - selected;
  const left = 56, right = W - 16, top = 40, bottom = H - 28;
  hitXs = [];
  fcHitXs = [];
  const cols = barMode ? numericCols : ['__fin'];
  const val = (it, k) => (k === '__fin' ? it.fin : num(it.cols[k]));
  let mn = barMode ? 0 : Infinity, mx = -Infinity;
  data.forEach((it) => cols.forEach((k) => { const v = val(it, k); if (!isNaN(v)) { mn = Math.min(mn, v); mx = Math.max(mx, v); } }));
  if (!n || mx === -Infinity) {
    c.fillStyle = '#6B7685'; c.textAlign = 'center'; c.fillText('No data yet', W / 2, H / 2);
    return;
  }
  // forecast band is drawn at most 60% of the data's own range beyond it, so it can't flatten the chart
  const room = (mx - mn || Math.abs(mx) * 0.1 || 1) * 0.6, bLo = mn - room, bHi = mx + room;
  const fpts = (!barMode && fc ? fc.points : []).map((p) => ({ time: p.time, v: p.v, rawLo: p.lo, rawHi: p.hi,
    lo: Math.max(bLo, Math.min(p.lo, p.v)), hi: Math.min(bHi, Math.max(p.hi, p.v)) }));
  fpts.forEach((p) => { mn = Math.min(mn, p.lo, p.v); mx = Math.max(mx, p.hi, p.v); });
  if (!barMode) { let span = mx - mn; if (span < 1e-9) span = Math.max(1, Math.abs(mx) * 0.1); mn -= span * 0.12; mx += span * 0.12; }
  else { if (mx - mn < 1e-9) mx = mn + 1; mx += (mx - mn) * 0.08; }
  const y = (v) => bottom - (v - mn) / (mx - mn) * (bottom - top);

  // grid + y axis
  c.lineWidth = 1;
  for (let i = 0; i <= 4; i++) {
    const v = mn + (mx - mn) * i / 4, yy = y(v);
    c.strokeStyle = '#E8ECF1'; c.beginPath(); c.moveTo(left, yy); c.lineTo(right, yy); c.stroke();
    c.fillStyle = '#6B7685'; c.textAlign = 'right'; c.fillText(compact(v), left - 8, yy + 4);
  }
  const zeroY = y(0);
  if (mn < 0) { c.strokeStyle = '#9AA5B1'; c.beginPath(); c.moveTo(left, zeroY); c.lineTo(right, zeroY); c.stroke(); }

  const every = (slot) => (slot >= 34 ? 1 : Math.ceil(34 / slot));
  if (barMode) {
    const slot = (right - left) / n, group = slot * 0.82, bw = group / cols.length;
    if (sel >= 0) { c.fillStyle = 'rgba(15,66,113,.12)'; c.fillRect(left + slot * sel, top - 8, slot, bottom - top + 8); }
    data.forEach((it, i) => {
      const gx = left + slot * i + (slot - group) / 2;
      hitXs.push(left + slot * (i + 0.5));
      cols.forEach((k, j) => {
        const v = val(it, k); if (isNaN(v)) return;
        c.globalAlpha = sel < 0 || i === sel ? 1 : 0.4;
        c.fillStyle = PALETTE[j % PALETTE.length];
        const yy = y(v);
        c.fillRect(gx + bw * j + bw * 0.08, Math.min(yy, zeroY), bw * 0.84, Math.abs(zeroY - yy));
      });
      c.globalAlpha = 1;
    });
    const ev = every(slot);
    c.textAlign = 'center';
    data.forEach((it, i) => {
      if (i % ev && i !== n - 1 && i !== sel) return;
      c.fillStyle = i === sel ? '#0F4271' : '#6B7685';
      c.fillText(clock(it.time), left + slot * (i + 0.5), H - 8);
    });
  } else {
    const tot = n + fpts.length; // forecast points continue to the right
    const xAt = (i) => (tot <= 1 ? (left + right) / 2 : left + (right - left) * i / (tot - 1));
    const xs = data.map((_, i) => xAt(i));
    hitXs = xs;
    const ys = data.map((it) => (isNaN(it.fin) ? NaN : y(it.fin)));
    if (sel >= 0) { c.strokeStyle = 'rgba(15,66,113,.25)'; c.lineWidth = 2; c.beginPath(); c.moveTo(xs[sel], top - 8); c.lineTo(xs[sel], bottom); c.stroke(); }
    const pts = xs.map((x, i) => [x, ys[i]]).filter((p) => !isNaN(p[1]));
    if (pts.length) {
      const g = c.createLinearGradient(0, top, 0, bottom);
      g.addColorStop(0, 'rgba(15,66,113,.27)'); g.addColorStop(1, 'rgba(15,66,113,0)');
      c.beginPath(); c.moveTo(pts[0][0], bottom); pts.forEach((p) => c.lineTo(p[0], p[1])); c.lineTo(pts[pts.length - 1][0], bottom); c.closePath();
      c.fillStyle = g; c.fill();
      c.beginPath(); pts.forEach((p, i) => (i ? c.lineTo(p[0], p[1]) : c.moveTo(p[0], p[1])));
      c.strokeStyle = '#0F4271'; c.lineWidth = 2.5; c.lineJoin = 'round'; c.stroke();
    }
    // forecast: shaded likely range + dashed line from the newest real point
    if (fpts.length && pts.length) {
      const [lx, ly] = pts[pts.length - 1];
      const fx = fpts.map((_, k) => xAt(n + k));
      c.beginPath(); c.moveTo(lx, ly);
      fpts.forEach((p, k) => c.lineTo(fx[k], y(p.hi)));
      for (let k = fpts.length - 1; k >= 0; k--) c.lineTo(fx[k], y(fpts[k].lo));
      c.closePath(); c.fillStyle = 'rgba(232,119,34,.16)'; c.fill();
      c.beginPath(); c.moveTo(lx, ly); fpts.forEach((p, k) => c.lineTo(fx[k], y(p.v)));
      c.setLineDash([6, 5]); c.strokeStyle = '#E87722'; c.lineWidth = 2.2; c.stroke(); c.setLineDash([]);
      c.textAlign = 'center';
      fpts.forEach((p, k) => {
        const s = k === fcSel;
        c.fillStyle = '#fff'; c.beginPath(); c.arc(fx[k], y(p.v), s ? 6 : 4.5, 0, 7); c.fill();
        c.strokeStyle = '#E87722'; c.lineWidth = 2; c.beginPath(); c.arc(fx[k], y(p.v), s ? 6 : 4.5, 0, 7); c.stroke();
        c.fillStyle = '#B4570F'; c.font = '10px Segoe UI, Arial'; c.fillText(compact(p.v), fx[k], y(p.v) - 10);
        c.font = '11px Segoe UI, Arial'; c.fillStyle = s ? '#B4570F' : '#9AA5B1'; c.fillText(clock(p.time), fx[k], H - 8);
      });
      fcHitXs = fx;
    }
    const slot = (right - left) / Math.max(1, tot - 1), ev = every(slot);
    c.textAlign = 'center';
    data.forEach((it, i) => {
      if (isNaN(ys[i])) return;
      const s = i === sel;
      c.fillStyle = '#fff'; c.beginPath(); c.arc(xs[i], ys[i], s ? 7 : 5, 0, 7); c.fill();
      c.fillStyle = s ? '#071E36' : '#0F4271'; c.beginPath(); c.arc(xs[i], ys[i], s ? 5 : 3.5, 0, 7); c.fill();
      if (i % ev === 0 || i === n - 1 || s) {
        c.fillStyle = '#1B2330'; c.font = '10px Segoe UI, Arial'; c.fillText(compact(it.fin), xs[i], ys[i] - 10);
        c.font = '11px Segoe UI, Arial'; c.fillStyle = s ? '#0F4271' : '#6B7685'; c.fillText(clock(it.time), xs[i], H - 8);
      }
    });
  }

  // forecast tooltip
  if (!barMode && fcSel >= 0 && fpts[fcSel]) {
    const p = fpts[fcSel];
    const lines = ['Forecast ' + p.time, 'Final LMP ≈ ' + money(p.v), 'likely ' + money(p.rawLo) + ' – ' + money(p.rawHi)];
    c.font = '12px Segoe UI, Arial';
    const tw = Math.max(...lines.map((l) => c.measureText(l).width)) + 18, th = lines.length * 16 + 10;
    const cx = fcHitXs[fcSel];
    let bx = cx - 12 - tw; if (bx < left) bx = Math.min(right - tw, cx + 12);
    c.fillStyle = '#B4570F';
    c.beginPath(); c.roundRect ? c.roundRect(bx, 2, tw, th, 8) : c.rect(bx, 2, tw, th); c.fill();
    c.textAlign = 'left';
    lines.forEach((l, i) => { c.font = (i === 1 ? 'bold ' : '') + '12px Segoe UI, Arial'; c.fillStyle = i === 0 ? 'rgba(255,255,255,.85)' : '#fff'; c.fillText(l, bx + 9, 19 + i * 16); });
  }

  // tooltip
  if (sel >= 0) {
    const it = data[sel];
    const lines = [it.time].concat(cols.map((k) => (k === '__fin' ? 'Final LMP  ' : k + '  ') + money(val(it, k))));
    c.font = '12px Segoe UI, Arial';
    const tw = Math.max(...lines.map((l) => c.measureText(l).width)) + 18, th = lines.length * 16 + 10;
    const cx = hitXs[sel];
    let bx = cx + 12; if (bx + tw > right) bx = Math.max(left, cx - 12 - tw);
    const by = 2;
    c.fillStyle = barMode ? 'rgba(255,255,255,.96)' : '#0F4271';
    c.strokeStyle = '#CFD8E3';
    c.beginPath(); c.roundRect ? c.roundRect(bx, by, tw, th, 8) : c.rect(bx, by, tw, th); c.fill(); if (barMode) c.stroke();
    c.textAlign = 'left';
    lines.forEach((l, i) => {
      c.font = (i === 0 ? 'bold ' : '') + '12px Segoe UI, Arial';
      c.fillStyle = barMode ? (i === 0 ? '#1B2330' : PALETTE[(i - 1) % PALETTE.length]) : (i === 0 ? 'rgba(255,255,255,.8)' : '#fff');
      c.fillText(l, bx + 9, by + 17 + i * 16);
    });
  }
}

canvas.addEventListener('click', (e) => {
  if (!hitXs.length) return;
  const x = e.offsetX;
  // a forecast point nearer than any real one?
  let fb = -1;
  fcHitXs.forEach((fx, k) => { if (fb < 0 || Math.abs(fx - x) < Math.abs(fcHitXs[fb] - x)) fb = k; });
  if (fb >= 0 && Math.abs(fcHitXs[fb] - x) < Math.min(...hitXs.map((hx) => Math.abs(hx - x)))) {
    selected = -1; fcSel = fcSel === fb ? -1 : fb; drawChart(); buildTable(); return;
  }
  let best = 0;
  hitXs.forEach((hx, i) => { if (Math.abs(hx - x) < Math.abs(hitXs[best] - x)) best = i; });
  select(rows.length - 1 - best);
});
window.addEventListener('resize', drawChart);

// ------------------------------------------------------------------ menus and dialogs

const ICONS = {
  bell: 'M12 22c1.1 0 2-.9 2-2h-4a2 2 0 0 0 2 2zm6-6v-5c0-3.07-1.64-5.64-4.5-6.32V4a1.5 1.5 0 0 0-3 0v.68C7.63 5.36 6 7.92 6 11v5l-2 2v1h16v-1l-2-2z',
  swap: 'M6.99 11 3 15l3.99 4v-3H14v-2H6.99v-3zM21 9l-3.99-4v3H10v2h7.01v3L21 9z',
  chart: 'M3.5 18.49l6-6.01 4 4L22 6.92l-1.41-1.41-7.09 7.97-4-4L2 16.99z',
  place: 'M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5a2.5 2.5 0 1 1 0-5 2.5 2.5 0 0 1 0 5z',
  auto: 'M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46A7.93 7.93 0 0 0 20 12c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74A7.93 7.93 0 0 0 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z',
  screen: 'M20 8.69V4h-4.69L12 .69 8.69 4H4v4.69L.69 12 4 15.31V20h4.69L12 23.31 15.31 20H20v-4.69L23.31 12 20 8.69zM12 18a6 6 0 1 1 0-12 6 6 0 0 1 0 12zm0-10a4 4 0 1 0 0 8 4 4 0 0 0 0-8z',
  web: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm6.93 6h-2.95a15.65 15.65 0 0 0-1.38-3.56A8.03 8.03 0 0 1 18.93 8zM12 4.04c.83 1.2 1.48 2.53 1.91 3.96h-3.82c.43-1.43 1.08-2.76 1.91-3.96zM4.26 14a8.2 8.2 0 0 1 0-4h3.38a16.5 16.5 0 0 0 0 4H4.26zm.81 2h2.95c.32 1.25.78 2.45 1.38 3.56A7.99 7.99 0 0 1 5.07 16zm2.95-8H5.07a7.99 7.99 0 0 1 4.33-3.56A15.65 15.65 0 0 0 8.02 8zM12 19.96c-.83-1.2-1.48-2.53-1.91-3.96h3.82c-.43 1.43-1.08 2.76-1.91 3.96zM14.34 14H9.66a14.7 14.7 0 0 1 0-4h4.68a14.7 14.7 0 0 1 0 4zm.25 5.56c.6-1.11 1.06-2.31 1.38-3.56h2.95a8.03 8.03 0 0 1-4.33 3.56zM16.36 14a16.5 16.5 0 0 0 0-4h3.38a8.2 8.2 0 0 1 0 4h-3.38z',
  home: 'M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z',
  list: 'M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z',
  wifi: 'M1 9l2 2c4.97-4.97 13.03-4.97 18 0l2-2C16.93 2.93 7.08 2.93 1 9zm8 8 3 3 3-3a4.24 4.24 0 0 0-6 0zm-4-4 2 2a7.07 7.07 0 0 1 10 0l2-2C15.14 9.14 8.87 9.14 5 13z',
  key: 'M12.65 10A5.99 5.99 0 0 0 7 6c-3.31 0-6 2.69-6 6s2.69 6 6 6a5.99 5.99 0 0 0 5.65-4H17v4h4v-4h2v-4H12.65zM7 14c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2z',
  logout: 'M10.09 15.59 11.5 17l5-5-5-5-1.41 1.41L12.67 11H3v2h9.67l-2.58 2.59zM19 3H5a2 2 0 0 0-2 2v4h2V5h14v14H5v-4H3v4a2 2 0 0 0 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z'
};
const svg = (p) => '<svg viewBox="0 0 24 24"><path d="' + p + '"/></svg>';

function showMenu(anchor, items, alignRight) {
  const m = $('menu');
  m.innerHTML = '';
  items.forEach((it) => {
    if (it === 'sep') { const s = document.createElement('div'); s.className = 'sep'; m.appendChild(s); return; }
    const d = document.createElement('div');
    d.className = 'item';
    d.innerHTML = svg(it.icon) + '<span>' + esc(it.text) + '</span>' + (it.check !== undefined ? '<span class="check">' + (it.check ? '✓' : '') + '</span>' : '');
    d.onclick = () => { hideMenu(); it.run(); };
    m.appendChild(d);
  });
  m.classList.remove('hidden');
  const r = anchor.getBoundingClientRect();
  m.style.top = (r.bottom + 6) + 'px';
  m.style.left = Math.max(8, Math.min(window.innerWidth - m.offsetWidth - 8, alignRight ? r.right - m.offsetWidth : r.right - m.offsetWidth)) + 'px';
  syncExpand();
}
function hideMenu() { $('menu').classList.add('hidden'); syncExpand(); }
document.addEventListener('mousedown', (e) => { if (!$('menu').contains(e.target) && !$('menu').classList.contains('hidden')) hideMenu(); });

/** opts: { title, icon, body (html), buttons: [{text, fill, left, run (return false to keep open)}], onOpen } */
function dialog(opts) {
  $('dlgTitle').textContent = opts.title;
  $('dlgIcon').innerHTML = opts.icon ? svg(opts.icon) : '';
  $('dlgBody').innerHTML = opts.body;
  const bb = $('dlgButtons');
  bb.innerHTML = '';
  (opts.buttons || [{ text: 'OK', fill: true }]).forEach((b) => {
    const el = document.createElement('button');
    el.textContent = b.text;
    if (b.fill) el.className = 'fill';
    if (b.left) el.classList.add('left');
    el.onclick = () => { if (b.run && b.run() === false) return; closeDialog(); };
    bb.appendChild(el);
  });
  $('modal').classList.remove('hidden');
  syncExpand();
  if (opts.onOpen) opts.onOpen();
}
function closeDialog() { $('modal').classList.add('hidden'); syncExpand(); }
mpi.on('message', (d) => dialog({ title: d.title, body: '<pre>' + esc(d.text) + '</pre>', buttons: [{ text: 'OK', fill: true }] }));

function nodeDialog() {
  const opts = state.nodes.map((n) => '<option value="' + esc(n) + '">' + esc(n) + (n === state.defaultNode ? '   (default)' : '') + '</option>').join('');
  dialog({
    title: 'Price node', icon: ICONS.place,
    body: '<p>Choose the price node to show in DIPC LMPs. You can also type another node.</p>'
      + '<label class="out"><span>Price node</span><input id="nodeIn" list="nodeList" value="' + esc(state.node) + '"></label>'
      + '<datalist id="nodeList">' + opts + '</datalist>',
    buttons: [
      { text: 'Default', left: true, run: () => mpi.send('set-node', { node: state.defaultNode }) },
      { text: 'Cancel' },
      { text: 'Save', fill: true, run: () => mpi.send('set-node', { node: $('nodeIn').value }) }
    ],
    onOpen: () => { const i = $('nodeIn'); i.focus(); i.select(); i.addEventListener('input', () => { i.value = i.value.toUpperCase(); }); }
  });
}

function priceAlertDialog() {
  const a = state.alerts || {};
  const radios = state.columns.map((k) => '<label><input type="radio" name="col" value="' + esc(k) + '"' + ((a.column || 'Final LMP') === k ? ' checked' : '') + '> ' + esc(k) + '</label>').join('');
  dialog({
    title: 'Price alert', icon: ICONS.bell,
    body: '<label class="switch"><span>Alert when an LMP is above my price cap</span><input type="checkbox" id="alPrice"' + (a.priceOn ? ' checked' : '') + '></label>'
      + '<div id="alPriceBox"><p style="margin:8px 0 4px">LMP to monitor</p><div class="radios">' + radios + '</div>'
      + '<label class="out" style="margin-top:14px"><span>Price cap (PHP/MWh)</span><input id="alCap" type="number" step="0.01" placeholder="₱" value="' + esc(a.cap || '') + '"></label></div>'
      + '<label class="switch"><span>Alert when the SEC Flag is Y</span><input type="checkbox" id="alSec"' + (a.secOn ? ' checked' : '') + '></label>'
      + '<p style="font-size:12px">Checked once for every new interval while you are signed in, even when MPI UIP is minimised. '
      + 'The alarm sound loops and the window comes to the front until you dismiss it.</p>',
    buttons: [
      { text: 'Test alarm', left: true, run: () => { mpi.send('test-alarm'); return false; } },
      { text: 'Cancel' },
      {
        text: 'Save', fill: true, run: () => {
          const on = $('alPrice').checked, cap = $('alCap').value.trim();
          if (on && (cap === '' || isNaN(parseFloat(cap)))) { $('alCap').focus(); $('alCap').style.borderColor = '#C62828'; return false; }
          const col = (document.querySelector('input[name=col]:checked') || {}).value || 'Final LMP';
          mpi.send('alerts-save', { priceOn: on, secOn: $('alSec').checked, column: col, cap });
          return true;
        }
      }
    ],
    onOpen: () => {
      const sync = () => { $('alPriceBox').style.opacity = $('alPrice').checked ? 1 : 0.4; };
      $('alPrice').addEventListener('change', sync); sync();
    }
  });
}

mpi.on('cert-pick', (d) => {
  dialog({
    title: 'Choose your digital certificate', icon: ICONS.key,
    body: '<p>MPI is asking for your digital certificate. Choose the one for MPI.</p><div class="certs">'
      + d.list.map((c, i) => '<label><input type="radio" name="cert" value="' + i + '"' + (i === 0 ? ' checked' : '') + '> <b>' + esc(c.subject) + '</b><br><span class="muted">Issued by ' + esc(c.issuer) + ' • expires ' + esc(c.expires) + '</span></label>').join('') + '</div>',
    buttons: [
      { text: 'Cancel', run: () => mpi.send('cert-chosen', { index: -1 }) },
      { text: 'Use certificate', fill: true, run: () => mpi.send('cert-chosen', { index: +((document.querySelector('input[name=cert]:checked') || {}).value || 0) }) }
    ]
  });
});

// ------------------------------------------------------------------ alarm

mpi.on('alarm', (d) => {
  $('alarmTitle').textContent = d.title;
  $('alarmText').textContent = d.text;
  $('alarmClock').textContent = new Date().toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' }).replace(/\s?[AP]M/, '');
  $('alarm').classList.remove('hidden');
  const tone = $('tone');
  tone.currentTime = 0;
  tone.play().catch(() => {});
  syncExpand();
});
$('btnDismiss').onclick = () => {
  $('tone').pause();
  $('alarm').classList.add('hidden');
  mpi.send('alarm-dismissed');
  syncExpand();
};
document.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape') return;
  if (!$('alarm').classList.contains('hidden')) $('btnDismiss').click();
  else if (!$('modal').classList.contains('hidden')) closeDialog();
  else hideMenu();
});

setBars(barMode);

$('cbRemember').checked = !!mpi.remember();
mpi.on('remember', (d) => { $('cbRemember').checked = !!d.on; });


// ------------------------------------------------------------------ ⋮ → Price history
// Saved Final LMP per day and price node (history.json), with a chart, a table and CSV export.
function historyDialog() {
  const all = mpi.history(); // { node: { "MM/dd/yyyy HH:mm": value } }
  const nodes = [...new Set([state.node, ...state.nodes, ...Object.keys(all)])].filter(Boolean);
  const pad = (n) => String(n).padStart(2, '0');
  const days = [];
  for (let d = 0; d < 14; d++) { const t = new Date(Date.now() - d * 864e5); days.push(pad(t.getMonth() + 1) + '/' + pad(t.getDate()) + '/' + t.getFullYear()); }
  const dayRows = (node, day) => Object.keys(all[node] || {}).filter((k) => k.startsWith(day)).sort().map((k) => [k, all[node][k]]);
  const sel = (id, items) => '<select id="' + id + '">' + items.map((x) => '<option>' + esc(x) + '</option>').join('') + '</select>';
  dialog({
    title: 'Price history (Final LMP)', icon: ICONS.list,
    body: '<div class="hist-pick"><label class="out"><span>Day</span>' + sel('hDay', days) + '</label>'
      + '<label class="out"><span>Price node</span>' + sel('hNode', nodes) + '</label></div>'
      + '<p id="hCount"></p><canvas id="hChart" class="hist-chart"></canvas><div id="hTable" class="hist-table"></div>',
    buttons: [
      { text: 'Export 14 days', left: true, run: () => { exportCsv(days); return false; } },
      { text: 'Close' },
      { text: 'Export day', fill: true, run: () => { exportCsv([$('hDay').value]); return false; } }
    ],
    onOpen: () => { $('hDay').onchange = show; $('hNode').onchange = show; show(); }
  });

  function show() {
    const rows = dayRows($('hNode').value, $('hDay').value);
    $('hCount').textContent = rows.length + ' of 288 intervals saved for ' + $('hDay').value + (rows.length ? '' : ' — nothing saved for this day yet.');
    $('hTable').innerHTML = rows.slice().reverse().map(([k, v]) => '<div><span>' + esc(k.slice(11)) + '</span><b>' + money(v) + '</b></div>').join('');
    const cv = $('hChart'), dpr = window.devicePixelRatio || 1, W = cv.clientWidth, H = cv.clientHeight;
    cv.width = W * dpr; cv.height = H * dpr;
    const c = cv.getContext('2d');
    c.scale(dpr, dpr);
    c.font = '11px Segoe UI, Arial'; c.fillStyle = '#9AA5B1';
    if (rows.length < 2) { c.textAlign = 'center'; c.fillText(rows.length ? 'Only one interval' : 'No data', W / 2, H / 2); return; }
    let mn = Math.min(...rows.map((r) => r[1])), mx = Math.max(...rows.map((r) => r[1]));
    if (mx - mn < 1e-9) { mx += 1; mn -= 1; }
    const L = 46, R = W - 10, T = 10, B = H - 20;
    const x = (k) => { const m = +k.slice(11, 13) * 60 + +k.slice(14, 16); return L + (R - L) * m / 1440; };
    const y = (v) => B - (v - mn) / (mx - mn) * (B - T);
    c.textAlign = 'right'; c.fillText(compact(mx), L - 6, T + 8); c.fillText(compact(mn), L - 6, B);
    c.textAlign = 'center';
    ['00:00', '06:00', '12:00', '18:00', '24:00'].forEach((l, i) => { c.textAlign = i === 4 ? 'right' : 'center'; c.fillText(l, L + (R - L) * i / 4, H - 4); });
    c.strokeStyle = '#0F4271'; c.lineWidth = 2; c.beginPath();
    let prev = null;
    rows.forEach(([k, v]) => {
      const t = new Date(k.slice(6, 10), +k.slice(0, 2) - 1, +k.slice(3, 5), +k.slice(11, 13), +k.slice(14, 16)).getTime();
      if (prev === null || t - prev > 5 * 60000) c.moveTo(x(k), y(v)); else c.lineTo(x(k), y(v)); // a missing interval breaks the line
      prev = t;
    });
    c.stroke();
  }

  function exportCsv(list) {
    const node = $('hNode').value;
    const lines = list.slice().sort((a, b) => a.slice(6) + a.slice(0, 5) < b.slice(6) + b.slice(0, 5) ? -1 : 1)
      .flatMap((d) => dayRows(node, d)).map(([k, v]) => node + ',' + k + ',' + v);
    if (!lines.length) { toast('Nothing saved for that yet.'); return; }
    mpi.send('history-export', {
      name: 'MPI ' + node + ' Final LMP ' + (list.length === 1 ? list[0].replace(/\//g, '-') : '14 days') + '.csv',
      csv: 'Price Node,Interval End,Final LMP\n' + lines.join('\n') + '\n'
    });
  }
}


// ------------------------------------------------------------------ ⋮ → Forecast model
function fcModelDialog() {
  const models = [
    ['builtin', 'Built-in (weekday-aware)', 'Recent trend plus how prices moved at this time on past days — the same weekday counts most. Uses only data already read.'],
    ['HAP', 'HAP — Hour-Ahead Projection', "IEMOP's projection, read from Market Projections Displays about every 15 minutes."],
    ['DAP', 'DAP — Day-Ahead Projection', "IEMOP's projection, read about every hour."],
    ['WAP', 'WAP — Week-Ahead Projection', "IEMOP's projection, read about every 6 hours."]
  ];
  const cur = state.fcModel || 'builtin';
  dialog({
    title: 'Forecast model', icon: ICONS.chart,
    body: '<p>Choose what draws the dashed forecast line. If a projection can\'t be read, the built-in model is used and the chart says so.</p>'
      + models.map(([v, t, d]) => '<label class="model"><input type="radio" name="fcm" value="' + v + '"' + (v === cur ? ' checked' : '') + '>'
        + '<span><b>' + esc(t) + '</b><br><small>' + esc(d) + '</small></span></label>').join(''),
    buttons: [{ text: 'Cancel' }, { text: 'Save', fill: true, run: () => {
      const r = document.querySelector('input[name=fcm]:checked');
      if (r) mpi.send('set-fc-model', { model: r.value });
    } }]
  });
}
