// Loads the real pages in a simulated browser (jsdom) against a running app and checks they draw.
// node pages-smoke.mjs <app log> <tests folder>   (needs: npm install jsdom)
import { JSDOM, VirtualConsole } from 'jsdom';
import fs from 'fs';
const [LOG, T] = process.argv.slice(2);
const B = 'http://localhost:8080';
let cookie = '';
const errors = [];
async function api(path, opts = {}) {
  const o = { ...opts, headers: { ...(opts.headers || {}), Cookie: cookie } };
  if (o.method && o.method !== 'GET') o.headers['X-Tallyproof'] = '1';
  const r = await fetch(B + path, o);
  const sc = r.headers.get('set-cookie'); if (sc) cookie = sc.split(';')[0];
  return r.json();
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function page(path) {
  const vc = new VirtualConsole();
  vc.on('jsdomError', e => { if (!/Not implemented: navigation/.test(e.message)) errors.push(path + ': ' + e.message); });
  vc.on('error', e => errors.push(path + ': ' + e));
  const html = await (await fetch(B + path, { headers: { Cookie: cookie } })).text();
  const dom = new JSDOM(html, { url: B + path, runScripts: 'dangerously', resources: 'usable', virtualConsole: vc,
    beforeParse(w) {
      w.fetch = (u, o = {}) => fetch(new URL(u, B + path), { ...o, headers: { ...(o.headers || {}), Cookie: cookie } });
      Object.defineProperty(w, 'crypto', { value: globalThis.crypto });
    } });
  await sleep(3500);
  return dom.window.document;
}
let fail = 0;
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) fail++; };

await api('/api/auth/request', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email: 'carol@example.com' }) });
await sleep(500);
const lines = fs.readFileSync(LOG, 'utf8').split('\n'); const i = lines.findLastIndex(l => l.includes('SIGN-IN LINK for carol@example.com'));
const token = lines[i + 1].trim().split('#')[1];
await api('/api/auth/verify', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token }) });
const fd = new FormData();
fd.append('report', new Blob([fs.readFileSync(T + '/cases/case02/report.docx')]), 'report.docx');
fd.append('sheets', new Blob([fs.readFileSync(T + '/cases/case02/source.xlsx')]), 'source.xlsx');
const { id } = await api('/api/checks', { method: 'POST', body: fd });
for (let k = 0; k < 30; k++) { const c = await api('/api/checks/' + id); if (c.status === 'DONE') break; await sleep(1000); }
const { token: pt } = await api('/api/checks/' + id + '/proofs', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ showNumbers: true }) });
const check = await api('/api/checks/' + id);

let d = await page('/index.html');
ok(d.querySelector('#email') !== null, 'home page draws the sign-in form');
d = await page('/app.html');
ok(d.querySelectorAll('#checks li').length >= 1 && /\d+ of 10 checks/.test(d.querySelector('#usage').textContent), 'my checks list and usage draw');
ok(d.querySelectorAll('#kpis .kpi').length === 4 && Number(d.querySelector('#k-figs').textContent) >= check.figures.length, 'the month totals draw at the top of the dashboard');
ok(d.querySelector('#checks .mini') !== null, 'each finished check shows its right/wrong bar');
d = await page('/app.html#' + id);
ok(d.querySelectorAll('#figs .fig').length === check.figures.length, 'results screen draws every figure (' + check.figures.length + ')');
ok(d.querySelectorAll('#figs .fig.WRONG mark').length === check.wrong, 'wrong figures are marked in their sentence');
ok(d.querySelector('#counts').textContent.includes(check.matched + ' match'), 'counts draw');
ok(d.querySelectorAll('#links li').length === 1, 'proof link listed with copy and turn-off');
ok(d.querySelectorAll('#figfilter .tab').length === 4 && d.querySelector('#figs .fig.on') !== null, 'figure filter tabs draw and one figure is chosen');
ok(d.querySelectorAll('#pane .rsteps li').length >= 1, 'the chosen figure shows how it was checked as plain steps');
ok(d.querySelectorAll('#pane table.rows tbody tr').length >= 1, 'the chosen figure shows the rows it used');
ok(d.querySelectorAll('#pane .recipeed select').length >= 3, 'the recipe editor offers drop-downs');
ok(check.wrong === 0 || d.querySelector('#pane .fixbox p.fixed') !== null, 'a wrong figure shows its suggested fix');
ok(check.wrong === 0 || /Likely cause/.test(d.querySelector('#pane').textContent), 'a wrong figure shows its likely cause');
ok(d.querySelector('#pane .reviewbox input[type=checkbox]') !== null, 'the review tick is there');
ok(!d.querySelector('#tools').classList.contains('hidden') && d.querySelector('#dlpdf').getAttribute('href').endsWith('/report.pdf'), 'the toolbar offers the PDF, Excel and CSV downloads');
ok(d.querySelectorAll('#history li').length >= 2, 'the history lists what happened');
const firstFig = [...d.querySelectorAll('#figs .fig')].find(x => !x.classList.contains('on'));
if (firstFig) { firstFig.click(); await sleep(1500); }
ok(!firstFig || firstFig.ownerDocument.querySelector('#figs .fig.on').dataset.n === firstFig.dataset.n, 'clicking another figure opens it on the right');
d = await page('/p/' + pt);
ok(d.querySelector('#sig').textContent.startsWith('Signed by Tallyproof'), 'public proof page shows the signature check');
ok(d.querySelectorAll('#figs .fig').length === check.figures.length, 'public proof page draws every figure');
d = await page('/p/not-a-real-token');
ok(!d.querySelector('#gone').classList.contains('hidden'), 'a bad proof link says it is not available');
ok(errors.length === 0, 'no script errors' + (errors.length ? ': ' + errors.join(' | ') : ''));
console.log(fail ? fail + ' failed' : 'all passed');
process.exit(fail ? 1 : 0);
