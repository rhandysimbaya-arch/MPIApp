'use strict';
// Runs in each MPI page before the site's own scripts. The site's alert/confirm boxes would
// otherwise stop the page (and could appear behind the app), so they are answered here and
// noted for the connection test. The sign-in window is also kept from closing itself.
const { webFrame } = require('electron');
webFrame.executeJavaScript(`(function () {
  if (window.__mpiDlg) return;
  window.__mpiDlg = true;
  window.alert = function (m) { window.__mpiLastDialog = 'alert: ' + m; };
  window.confirm = function (m) { window.__mpiLastDialog = 'confirm: ' + m; return true; };
  window.prompt = function (m, d) { window.__mpiLastDialog = 'prompt: ' + m; return d || ''; };
  // The site closes its sign-in window after opening its main window. In the app that window is
  // the base of everything (and closing it took the main window down too), so keep it open.
  if (!window.opener) window.close = function () { window.__mpiLastDialog = 'site tried to close the sign-in window'; };
})();`).catch(() => {});
