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
// first visit: only the upload box and the sample, no empty totals or list
let d0 = await page('/app.html');
ok(d0.querySelector('#kpis').classList.contains('hidden') && d0.querySelector('#recent').classList.contains('hidden') && d0.querySelector('#samplelink') !== null, 'first visit shows only the upload box and the sample link');
{ // one drop area sorts the files into report and sheets
  const w = d0.defaultView, drop = d0.querySelector('#dropall');
  const ev = new w.Event('drop', { bubbles: true, cancelable: true });
  ev.dataTransfer = { files: [new w.File(['x'], 'q3 review.pdf'), new w.File(['a,b'], 'sales.xlsx'), new w.File(['a,b'], 'costs.csv')] };
  drop.dispatchEvent(ev);
  const kinds = [...d0.querySelectorAll('#picked .kind')].map(x => x.textContent).join(',');
  ok(kinds === 'Report,Sheet,Sheet' && d0.querySelector('#send').textContent === 'Check 1 report against 2 sheets', 'dropped files are sorted into report and sheets (' + kinds + ')');
  const ev2 = new w.Event('drop', { bubbles: true, cancelable: true }); ev2.dataTransfer = { files: [new w.File(['x'], 'photo.png')] }; drop.dispatchEvent(ev2);
  ok(/isn't a report or a spreadsheet/.test(d0.querySelector('#umsg').textContent), 'a file of the wrong kind is named, with how to go on');
  d0.querySelector('#picked li:last-child .x').click();
  ok(d0.querySelectorAll('#picked li').length === 3 && d0.querySelector('#umsg').textContent === '', 'the × removes a file');
  const ev3 = new w.Event('drop', { bubbles: true, cancelable: true }); ev3.dataTransfer = { files: [new w.File(['x'], 'april.docx'), new w.File(['x'], 'may.md')] }; drop.dispatchEvent(ev3);
  ok(d0.querySelector('#send').textContent === 'Check 3 reports against 2 sheets', 'several reports can go together against the same sheets (' + d0.querySelector('#send').textContent + ')');
}
const fd = new FormData();
fd.append('report', new Blob([fs.readFileSync(T + '/cases/case02/report.docx')]), 'report.docx');
fd.append('sheets', new Blob([fs.readFileSync(T + '/cases/case02/source.xlsx')]), 'source.xlsx');
fd.append('client', 'Mehta Traders');
const { id } = await api('/api/checks', { method: 'POST', body: fd });
for (let k = 0; k < 30; k++) { const c = await api('/api/checks/' + id); if (c.status === 'DONE') break; await sleep(1000); }
const { token: pt } = await api('/api/checks/' + id + '/proofs', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ showNumbers: true }) });
const check = await api('/api/checks/' + id);

let d = await page('/index.html');
ok(d.querySelector('#email') !== null && d.querySelector('#trysample').getAttribute('href') === '/sample' && d.querySelector('#codeform') !== null, 'home page draws the sample button, the email form and the code form');
d = await page('/app.html');
ok(d.querySelectorAll('#checks li').length >= 1 && /\d+ of 10 checks/.test(d.querySelector('#usage').textContent), 'my checks list and usage draw');
ok(d.querySelectorAll('#kpis .kpi').length === 4 && Number(d.querySelector('#k-figs').textContent) >= check.figures.length, 'the month totals draw at the top of the dashboard');
ok(d.querySelector('#checks .mini') !== null, 'each finished check shows its right/wrong bar');
ok(d.querySelector('#q') !== null && d.querySelector('#checks .clientchip').textContent === 'Mehta Traders' && [...d.querySelectorAll('#clientfilter option')].some(o => o.value === 'Mehta Traders'), 'search box, client filter and the client on each check');
ok(d.querySelector('#checks a.nextmonth').getAttribute('href') === '#' + id + ':next', "each finished check offers next month's report");
d = await page('/app.html#' + id);
ok(d.querySelectorAll('#figs .fig').length === check.figures.length, 'results screen draws every figure (' + check.figures.length + ')');
ok(d.querySelectorAll('#figs .fig.WRONG mark').length === check.wrong, 'wrong figures are marked in their sentence');
ok(d.querySelector('#counts').textContent.includes(check.matched + ' match'), 'counts draw');
ok(d.querySelectorAll('#links li').length === 1, 'proof link listed with copy and turn-off');
ok([...d.querySelectorAll('#links a')].some(a => a.getAttribute('href').startsWith('https://wa.me/?text=') && decodeURIComponent(a.getAttribute('href')).includes(pt)), 'a proof link can be shared on WhatsApp');
ok(check.wrong === 0 || (d.querySelector('#figs .fig .chip.bad') && /off by|too big/.test(d.querySelector('#figs .fig .chip.bad').textContent)), 'wrong figures say how far off they are');
{ const offs = [...d.querySelectorAll('#figs .fig.WRONG .chip.bad')].map(x => x.textContent); ok(offs.length === check.wrong, 'every wrong figure in the list is marked with its size (' + offs.join(', ') + ')'); }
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
ok(d.querySelectorAll('#pane .panetabs [role=tab]').length === 3 && d.querySelectorAll('#pane .tabbody.hidden').length === 2, 'the chosen figure opens in 3 tabs, one shown');
{ const before = d.querySelector('#figs .fig.on').dataset.n; d.dispatchEvent(new d.defaultView.KeyboardEvent('keydown', { key: 'j', bubbles: true })); await sleep(800);
  ok(d.querySelector('#figs .fig.on').dataset.n !== before, 'pressing J moves to the next figure'); }
// the sample check, with no account
const saved = cookie; cookie = '';
d = await page('/app.html#sample');
ok(!d.querySelector('#demobar').classList.contains('hidden') && d.querySelectorAll('#figs .fig').length === 11, 'the sample check draws without an account (11 figures)');
ok(d.querySelector('#signup') && !d.querySelector('#signup').classList.contains('hidden') && d.querySelector('#logout').classList.contains('hidden'), 'the sample offers "Check my own report" instead of Sign out');
ok(/two digits look swapped/.test(d.querySelector('#pane').textContent) || /Likely cause/.test(d.querySelector('#pane').textContent), 'the sample opens on a wrong figure with its likely cause');
{ const s2 = await page('/sample'); ok(!s2.querySelector('#demobar').classList.contains('hidden') && s2.querySelectorAll('#figs .fig').length === 11, 'the sample also opens at its own address, /sample'); }
ok(d.querySelector('#signinlink') && !d.querySelector('#signinlink').classList.contains('hidden') && d.querySelector('#brandlink').getAttribute('href') === '/', 'signed out, the sample header offers Sign in and the logo goes home');
ok(d.querySelector('#back').getAttribute('href') === '/' && /home/.test(d.querySelector('#back').textContent), 'signed out, the sample\'s back link goes home, not to an empty list');
{ // signed out, every Sign in link on the home page leads to the email box and puts the cursor in it
  const h = await page('/');
  const links = ['#navsignin', '#footsignin', '#ctatop'].map(q => h.querySelector(q));
  ok(links.every(a => a && a.getAttribute('href') === '/#signin'), 'header, footer and bottom Sign in links point at the email box, not at the app page');
  for (const a of links) { h.querySelector('#trysample').focus(); a.click(); ok(h.activeElement === h.querySelector('#email'), 'pressing ' + a.textContent.trim() + ' puts the cursor in the email box'); }
  const h2 = await page('/#signin'); ok(h2.activeElement === h2.querySelector('#email'), 'arriving at /#signin (from an ended session) puts the cursor in the email box');
}
{ // signed out, the app page sends you to the email box instead of the top of the home page
  const r = await fetch(B + '/app.html'); const html = await r.text(); ok(r.status === 200 && html.includes('id="signinlink"'), 'app page loads signed out');
  const js = await (await fetch(B + '/app.js')).text(); ok(js.includes("location.replace('/#signin')") && !/401[^;]*location.href = '\/'/.test(js), 'an ended or missing session lands on the email box');
}
const unsure = d.querySelector('#figs .fig.NOT_CHECKED'); unsure.click(); await sleep(1500);
const btns = [...d.querySelectorAll('#pane .nextsteps button')].map(b => b.textContent);
ok(btns.includes('Pick the cells myself') && btns.includes('Not a figure to check'), "a can't-tell figure offers next steps");
[...d.querySelectorAll('#pane .nextsteps button')].find(b => b.textContent === 'Not a figure to check').click(); await sleep(600);
ok(/This is the sample/.test(d.querySelector('#pane').textContent), 'changes in the sample explain themselves instead of failing');
cookie = saved;
d = await page('/p/' + pt);
ok(d.querySelector('#sig').textContent.startsWith('Signed by Tickfig'), 'public proof page shows the signature check');
ok(d.querySelector('#waShare').getAttribute('href').startsWith('https://wa.me/?text='), 'the public proof page can be passed on by WhatsApp');
ok(d.querySelectorAll('#figs .fig').length === check.figures.length, 'public proof page draws every figure');
d = await page('/p/not-a-real-token');
ok(!d.querySelector('#gone').classList.contains('hidden'), 'a bad proof link says it is not available');
ok(errors.length === 0, 'no script errors' + (errors.length ? ': ' + errors.join(' | ') : ''));
console.log(fail ? fail + ' failed' : 'all passed');
process.exit(fail ? 1 : 0);
