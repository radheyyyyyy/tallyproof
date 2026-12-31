// The signed-in app: the dashboard (#home), one check (#<id>) and the sample check (#sample, no account needed).
let current = null, poll = null, listPoll = null, tick = null;
let check = null, selected = null, figFilter = 'all', listFilter = 'all', paneTab = 'result';
let tablesCache = {}, rowsCache = {}, picked = [], openEditor = false;
const isDemo = () => location.pathname === '/sample' || location.hash === '#sample';

const STAGE_NAMES = [['wait', 'Waiting in line'], ['read', 'Reading your files'], ['find', 'Finding where each number comes from'], ['check', 'Checking each figure']];
const VERDICT_APP = { MATCHED: 'Matches', WRONG: 'Wrong', NOT_CHECKED: "Can't tell yet" };
const REPORT_EXT = ['pdf', 'docx', 'txt', 'md'], SHEET_EXT = ['xlsx', 'csv'];
const ext = n => (n.split('.').pop() || '').toLowerCase();

// ------------------------------------------------------------------ the sample check, served as plain files
let sample = null;
async function sampleData() {
  if (!sample) sample = Promise.all(['check', 'columns', 'rows'].map(n => fetch('/sample/' + n + '.json').then(r => r.json())))
    .then(([c, cols, rows]) => ({ c, cols, rows }));
  return sample;
}
class DemoOnly extends Error { constructor() { super('This is the sample. Check your own report to do this: it takes about a minute and is free.'); this.demo = true; } }
// the API for the check page; in the sample it answers from the sample files and refuses changes
async function capi(path, opts = {}) {
  if (!isDemo()) return api(path, opts);
  const s = await sampleData();
  if (opts.method && opts.method !== 'GET') throw new DemoOnly();
  if (/\/columns$/.test(path)) return s.cols;
  const m = path.match(/\/figures\/(\d+)\/rows$/); if (m) return s.rows[m[1]] || [];
  if (/\/guess$/.test(path)) return {};
  return s.c;
}

// "about 25 seconds left", "about 2 minutes left"
function secondsWords(s) {
  s = Math.max(1, Math.round(s));
  if (s < 60) return 'about ' + s + (s === 1 ? ' second' : ' seconds') + ' left';
  const m = Math.round(s / 60); return 'about ' + m + (m === 1 ? ' minute' : ' minutes') + ' left';
}
function stageLine(p) {
  if (!p) return 'Starting…';
  if (p.stage === 'wait') return (p.ahead ? p.ahead + (p.ahead === 1 ? ' check' : ' checks') + ' ahead of yours' : 'Next in line');
  const name = (STAGE_NAMES.find(x => x[0] === p.stage) || [, ''])[1];
  return 'Step ' + p.step + ' of ' + p.steps + ': ' + name;
}
function doneShare(p) { if (!p) return 0; if (p.stage === 'wait') return 0.04; return Math.min(0.96, (p.step - 1) / p.steps + 0.5 / p.steps); }

// ------------------------------------------------------------------ dashboard
let me = null;
async function loadMe() {
  try {
    me = await api('/api/me');
    $('who').textContent = me.email;
    $('monthname').textContent = new Date().toLocaleString('en-US', { month: 'long', year: 'numeric', timeZone: 'UTC' }); // the free checks are counted by the UTC month, so the label follows it
    $('usage').textContent = 'Free plan: ' + me.used + ' of ' + me.limit + ' checks used this month.' + (me.ai ? '' : ' Checked by built-in rules for now, without AI.');
    $('meterbar').style.width = Math.min(100, Math.round(100 * me.used / Math.max(1, me.limit))) + '%';
    const m = me.month || { matched: 0, wrong: 0, notChecked: 0 };
    $('k-checks').textContent = String(me.used); $('k-checks-sub').textContent = 'of ' + me.limit + ' free';
    $('k-figs').textContent = String(m.matched + m.wrong + m.notChecked);
    $('k-wrong').textContent = String(m.wrong);
    $('k-rate').textContent = (m.matched + m.wrong) ? Math.round(100 * m.matched / (m.matched + m.wrong)) + '%' : '–';
    return me;
  } catch (e) { if (e.status === 401 && !isDemo()) location.replace('/#signin'); return null; }
}

function miniBar(c) {
  const t = Math.max(1, c.matched + c.wrong + c.notChecked);
  const b = el('span', { class: 'mini', 'aria-hidden': 'true' });
  for (const [k, n] of [['ok', c.matched], ['bad', c.wrong], ['na', c.notChecked]]) { const i = el('i', { class: k }); i.style.width = (100 * n / t) + '%'; b.append(i); }
  return b;
}

let everHad = false;
async function loadClients() {
  const cs = await api('/api/clients').catch(() => []);
  const dl = $('clientlist'); dl.replaceChildren(...cs.map(c => el('option', { value: c.name })));
  const sel = $('clientfilter'), keep = sel.value;
  sel.replaceChildren(el('option', { value: '', text: 'All clients' }), ...cs.map(c => el('option', { value: c.name, text: c.name + ' (' + c.checks + ')' })));
  sel.value = cs.some(c => c.name === keep) ? keep : '';
  sel.classList.toggle('hidden', !cs.length);
}
async function loadList() {
  clearTimeout(listPoll);
  const q = $('q').value.trim(), cl = $('clientfilter').value;
  const list = await api('/api/checks' + (q || cl ? '?' + new URLSearchParams({ q, client: cl }) : ''));
  if (list.length || q || cl) everHad = true;
  // first visit: only the upload box (and the sample); the totals and the list come with the first check
  const first = !list.length && !everHad;
  $('kpis').classList.toggle('hidden', first);
  $('recent').classList.toggle('hidden', first);
  $('dashgrid').classList.toggle('solo', first);
  $('hometitle').textContent = first ? 'Check your first report' : 'Your checks';
  const ul = $('checks'); ul.replaceChildren();
  const running = list.some(c => c.status === 'QUEUED' || c.status === 'RUNNING');
  if (running) listPoll = setTimeout(() => { if (!current) { loadList(); loadMe(); } }, 2500);
  if (first) return;
  const shown = list.filter(c => listFilter === 'all' || (listFilter === 'wrong' ? c.status === 'DONE' && c.wrong > 0 : c.status === 'QUEUED' || c.status === 'RUNNING'));
  if (!shown.length) ul.append(el('li', { class: 'hint center-text', text: (q || cl) && !list.length ? 'No checks match that search.' : listFilter === 'wrong' ? 'No check has wrong figures. Nice.' : 'Nothing is running right now.' }));
  for (const c of shown) {
    let state;
    if (c.status === 'DONE') state = el('span', { class: 'state' }, miniBar(c), el('span', { class: 'counts' },
      el('span', { class: 'chip ok', text: c.matched + ' match' }), el('span', { class: 'chip bad', text: c.wrong + ' wrong' }), el('span', { class: 'chip na', text: c.notChecked + " can't tell" })));
    else if (c.status === 'FAILED') state = el('span', { class: 'state' }, el('span', { class: 'badline', text: "Couldn't run: " + (c.error || '') }),
      el('a', { class: 'button quiet small', href: '#', text: 'Upload again', onclick: (e) => { e.preventDefault(); $('allfiles').click(); } }));
    else {
      const bar = el('span', { class: 'bar small' }, el('i')); bar.firstChild.style.width = Math.round(100 * doneShare(c.progress)) + '%';
      const eta = el('span', { class: 'hint', 'data-left': c.progress ? String(c.progress.secondsLeft) : '' }, c.progress ? secondsWords(c.progress.secondsLeft) : '');
      state = el('span', { class: 'state running' }, el('span', { class: 'hint' }, el('span', { class: 'spinner' }), stageLine(c.progress)), bar, eta,
        c.notify ? el('span', { class: 'hint', text: 'We\'ll email you when it\'s ready.' }) : null);
    }
    ul.append(el('li', {}, el('span', { class: 'name' }, el('a', { href: '#' + c.id, text: c.report }),
      el('div', { class: 'hint' }, when(c.createdAt), c.client ? el('span', { class: 'clientchip', text: c.client }) : null,
        c.status === 'DONE' ? el('a', { class: 'nextmonth', href: '#' + c.id + ':next', text: 'Next month\'s report' }) : null)), state));
  }
  startCountdown();
}

function startCountdown() {
  clearInterval(tick);
  tick = setInterval(() => {
    for (const e of document.querySelectorAll('[data-left]')) {
      const n = Number(e.dataset.left); if (!n) continue;
      const m = Math.max(1, n - 1); e.dataset.left = String(m); e.textContent = secondsWords(m);
    }
  }, 1000);
}

let qTimer = null;
$('q').addEventListener('input', () => { clearTimeout(qTimer); qTimer = setTimeout(loadList, 250); });
$('clientfilter').addEventListener('change', loadList);
for (const b of document.querySelectorAll('#listfilter .tab')) b.addEventListener('click', () => {
  listFilter = b.dataset.f;
  for (const x of document.querySelectorAll('#listfilter .tab')) x.setAttribute('aria-pressed', String(x === b));
  loadList();
});

// ------------------------------------------------------------------ one drop area: files are sorted into report and sheets
function addFiles(list) {
  for (const f of list) if (!picked.some(p => p.name === f.name && p.size === f.size)) picked.push(f);
  drawPicked();
}
function drawPicked() {
  const ul = $('picked'); ul.replaceChildren();
  const reports = picked.filter(f => REPORT_EXT.includes(ext(f.name))), sheets = picked.filter(f => SHEET_EXT.includes(ext(f.name)));
  const other = picked.filter(f => !REPORT_EXT.includes(ext(f.name)) && !SHEET_EXT.includes(ext(f.name)));
  for (const f of picked) {
    const kind = REPORT_EXT.includes(ext(f.name)) ? 'Report' : SHEET_EXT.includes(ext(f.name)) ? 'Sheet' : 'Not used';
    ul.append(el('li', { class: 'pick' + (kind === 'Not used' ? ' bad' : '') },
      el('span', { class: 'kind', text: kind }), el('span', { class: 'fname', text: f.name }),
      el('button', { type: 'button', class: 'x', 'aria-label': 'Remove ' + f.name, text: '×', onclick: () => { picked = picked.filter(p => p !== f); drawPicked(); } })));
  }
  $('dropall').classList.toggle('has', picked.length > 0);
  let why = '';
  if (!picked.length) why = '';
  else if (other.length) why = other[0].name + " isn't a report or a spreadsheet. Remove it to go on.";
  else if (reports.length === 0) why = 'Add the report too: a PDF, Word, text or Markdown file.';
  else if (reports.length > 5) why = 'Up to 5 reports at a time. Remove ' + (reports.length - 5) + '.';
  else if (me && reports.length > Math.max(0, me.limit - me.used)) why = 'You have ' + Math.max(0, me.limit - me.used) + ' free checks left this month, so pick at most that many reports.';
  else if (sheets.length === 0) why = 'Add the spreadsheets its numbers came from (Excel or CSV).';
  else if (sheets.length > 5) why = 'Up to 5 spreadsheets at a time.';
  else if (picked.reduce((n, f) => n + f.size, 0) > 30 * 1024 * 1024) why = 'These files are too big: 30 MB in all at most.';
  const m = $('umsg'); m.className = 'msg' + (why ? ' warn' : ''); m.textContent = why;
  $('send').textContent = !why && reports.length ? 'Check ' + reports.length + (reports.length === 1 ? ' report' : ' reports') + ' against ' + sheets.length + (sheets.length === 1 ? ' sheet' : ' sheets') : 'Check the figures';
  return why;
}
$('allfiles').addEventListener('change', () => { addFiles([...$('allfiles').files]); $('allfiles').value = ''; });
const drop = $('dropall');
for (const ev of ['dragenter', 'dragover']) drop.addEventListener(ev, (e) => { e.preventDefault(); drop.classList.add('over'); });
for (const ev of ['dragleave', 'drop']) drop.addEventListener(ev, () => drop.classList.remove('over'));
drop.addEventListener('drop', (e) => { e.preventDefault(); addFiles([...e.dataTransfer.files]); });

$('upload').addEventListener('submit', async (e) => {
  e.preventDefault();
  const why = drawPicked();
  const m = $('umsg');
  if (!picked.length) { m.className = 'msg warn'; m.textContent = 'Drop the report and its spreadsheets in the box first.'; return; }
  if (why) return;
  const reports = picked.filter(f => REPORT_EXT.includes(ext(f.name))), sheets = picked.filter(f => SHEET_EXT.includes(ext(f.name)));
  const form = (report, sameAs) => {
    const fd = new FormData();
    fd.append('report', report);
    if (sameAs) fd.append('sameSheetsAs', sameAs); else for (const f of sheets) fd.append('sheets', f);
    if ($('notifyme').checked) fd.append('notify', 'true');
    fd.append('strictness', $('strictness').value);
    if ($('client').value.trim()) fd.append('client', $('client').value.trim());
    return fd;
  };
  $('send').disabled = true;
  const ids = [];
  try {
    // the first report carries the spreadsheets; the others are checked against the same stored copy
    const r = await api('/api/checks', { method: 'POST', body: form(reports[0], null) }); ids.push(r.id);
    for (let i = 1; i < reports.length; i++) {
      m.className = 'msg'; m.textContent = 'Sending report ' + (i + 1) + ' of ' + reports.length + '…';
      ids.push((await api('/api/checks', { method: 'POST', body: form(reports[i], ids[0]) })).id);
    }
    picked = []; drawPicked(); $('client').value = '';
    if (ids.length === 1) location.hash = ids[0];
    else { m.className = 'msg'; m.textContent = ids.length + ' checks started. They run one after another; each shows its own progress below.'; loadList(); loadMe(); loadClients(); }
  }
  catch (err) {
    m.className = 'msg error';
    m.textContent = (ids.length ? ids.length + ' of ' + reports.length + ' reports were sent. The next one was refused: ' : '') + err.message;
    if (ids.length) { picked = picked.filter(f => !reports.slice(0, ids.length).includes(f)); drawPicked(); m.className = 'msg error'; loadList(); loadMe(); }
  }
  finally { $('send').disabled = false; }
});

// ------------------------------------------------------------------ one check
function stat(kind, n, label) { return el('div', { class: 'stat ' + kind }, el('b', { text: String(n) }), el('span', { text: label })); }

function drawProgress(c) {
  const box = $('progress'), on = c.status === 'QUEUED' || c.status === 'RUNNING';
  box.classList.toggle('hidden', !on);
  if (!on) return;
  const p = c.progress;
  const ol = $('steps'); ol.replaceChildren();
  const at = p ? STAGE_NAMES.findIndex(x => x[0] === p.stage) : 0;
  STAGE_NAMES.forEach(([k, name], i) => {
    const state = i < at ? 'done' : i === at ? 'now' : 'next';
    const label = k === 'wait' && p && p.stage === 'wait' && p.ahead ? name + ' (' + p.ahead + ' ahead of yours)' : name;
    ol.append(el('li', { class: state }, el('span', { class: 'dot', 'aria-hidden': 'true' }), el('span', { text: label }), state === 'done' ? el('span', { class: 'sr', text: ' (done)' }) : null));
  });
  $('progbar').style.width = Math.round(100 * doneShare(p)) + '%';
  const eta = $('eta'); eta.dataset.left = p ? String(p.secondsLeft) : ''; eta.textContent = p ? secondsWords(p.secondsLeft) : '';
  $('foundsofar').textContent = c.figuresFound ? c.figuresFound + ' figures found in the report so far. Next, each is traced to its cells.' : '';
  $('notifyrun').checked = !!c.notify;
  startCountdown();
}

$('notifyrun').addEventListener('change', async () => {
  const m = $('nmsg'); m.className = 'msg'; m.textContent = '';
  try { const r = await capi('/api/checks/' + current + '/notify', { method: 'POST', json: { on: $('notifyrun').checked } }); m.textContent = r.notify ? 'Done. We\'ll email you once, when it\'s ready.' : 'Okay, no email.'; }
  catch (e) { m.className = 'msg error'; m.textContent = e.message; $('notifyrun').checked = !$('notifyrun').checked; }
});
$('failhelp').addEventListener('click', () => { const h = $('filehelp'); const open = h.classList.toggle('hidden') === false; $('failhelp').setAttribute('aria-expanded', String(open)); });

// wrong figures first, the biggest mistake at the top; then can't tell; then matches; each in report order
const ORDER = { WRONG: 0, NOT_CHECKED: 1, MATCHED: 2 };
function byImportance(a, b) {
  return ORDER[a.verdict] - ORDER[b.verdict] || (a.setAside ? 1 : 0) - (b.setAside ? 1 : 0) || (b.offBy ?? -1) - (a.offBy ?? -1) || a.n - b.n;
}
function offWords(x) { return x >= 100 ? Math.round(x / 100 + 1) + '× too big' : 'off by ' + (x >= 10 ? Math.round(x) : x) + '%'; }
function visibleFigs() {
  return [...(check.figures || [])].sort(byImportance)
    .filter(f => figFilter === 'all' || f.verdict === figFilter);
}

function pick(n, tab) {
  selected = n; paneTab = tab || 'result';
  drawFigs(); drawPane();
  if (window.innerWidth < 900) { document.body.classList.add('sheet-open'); $('pane').scrollTop = 0; $('pane').focus(); }
  else { const row = document.querySelector('#figs .fig.on'); if (row && row.scrollIntoView) row.scrollIntoView({ block: 'nearest' }); }
}
function step(by) {
  const v = visibleFigs(); if (!v.length) return;
  const i = v.findIndex(f => f.n === selected);
  const next = v[(i + by + v.length) % v.length]; pick(next.n);
}
function closeSheet() { document.body.classList.remove('sheet-open'); const row = document.querySelector('#figs .fig.on'); if (row) row.focus(); }

function figRow(f) {
  const d = el('div', { class: 'fig ' + f.verdict + (selected === f.n ? ' on' : '') + (f.setAside ? ' aside' : ''), role: 'button', tabindex: '0', 'aria-pressed': String(selected === f.n), 'data-n': String(f.n) });
  const cmp = check.compare ? (check.compare.fixed.some(x => x.n === f.n) ? 'fixed since the last version' : check.compare.newWrong.some(x => x.n === f.n) ? 'new problem' : null) : null;
  d.append(el('div', { class: 'row' }, el('span', { class: 'badge ' + f.verdict, text: f.setAside ? 'Set aside' : VERDICT_APP[f.verdict] }), el('b', { text: f.figure }),
    f.offBy != null ? el('span', { class: 'chip bad', text: offWords(f.offBy) }) : null,
    f.reviewed ? el('span', { class: 'tickmark', title: 'Reviewed', text: '✓ reviewed' }) : null,
    f.reused ? el('span', { class: 'hint', text: 'set as last time' }) : null,
    cmp ? el('span', { class: 'chip ' + (cmp === 'new problem' ? 'bad' : 'ok'), text: cmp }) : null,
    f.fixed && !f.reused ? el('span', { class: 'hint', text: 'changed by you' }) : null));
  d.append(sentenceWithFigure(f.sentenceText || '', f.figure, f.start, f.end));
  d.addEventListener('click', () => pick(f.n));
  d.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); pick(f.n); } });
  return d;
}

function drawFigs() {
  const figs = check.figures || [];
  const n = { all: figs.length, WRONG: 0, NOT_CHECKED: 0, MATCHED: 0 }; for (const f of figs) n[f.verdict]++;
  const tabs = $('figfilter'); tabs.replaceChildren();
  for (const [k, name] of [['all', 'All'], ['WRONG', 'Wrong'], ['NOT_CHECKED', "Can't tell yet"], ['MATCHED', 'Match']]) {
    const b = el('button', { type: 'button', class: 'tab', 'aria-pressed': String(figFilter === k), text: name + ' ' + n[k] });
    b.addEventListener('click', () => {
      figFilter = k;
      const v = visibleFigs();
      if (v.length && !v.some(x => x.n === selected)) { selected = v[0].n; paneTab = 'result'; drawFigs(); if (window.innerWidth >= 900) drawPane(); }
      else drawFigs();
    });
    tabs.append(b);
  }
  const box = $('figs'); box.replaceChildren();
  const list = [...figs].sort(byImportance);
  for (const f of list) { const r = figRow(f); if (figFilter !== 'all' && f.verdict !== figFilter) r.classList.add('hidden'); box.append(r); }
  if (!figs.length) box.append(el('p', { class: 'hint', text: 'No figures were found in this report.' }));
}

async function tables() {
  if (!check.filesKept) return null;
  if (!tablesCache[check.id]) tablesCache[check.id] = capi('/api/checks/' + check.id + '/columns').catch(e => { delete tablesCache[check.id]; throw e; });
  return tablesCache[check.id];
}

// the sheets' number written like the report's figure: $22.92, 16.15%, ₹1,240
function inStyle(f, v) {
  const t = f.figure || '', pre = (t.match(/^[^0-9\-−(]*/) || [''])[0].trim(), pct = /%/.test(t);
  return (pre && !/[a-z]/i.test(pre) ? pre : '') + nice(v) + (pct ? '%' : '');
}
function verdictLine(f) {
  if (f.setAside) return el('p', { class: 'say na' }, 'You set this number aside: it isn\'t a figure to check, so it isn\'t counted.');
  if (f.verdict === 'WRONG') return el('p', { class: 'say bad' }, 'The report says ', el('b', { text: f.figure }), f.sourceValue ? ', but the sheets give ' : '.', f.sourceValue ? el('b', { text: inStyle(f, f.sourceValue) }) : '', f.sourceValue ? '.' : '');
  if (f.verdict === 'MATCHED') return el('p', { class: 'say ok' }, 'The sheets give ', el('b', { text: inStyle(f, f.sourceValue) }), ', which agrees with ', el('b', { text: f.figure }), '.');
  return el('p', { class: 'say na' }, 'Tickfig can\'t tell yet where this number comes from' + (f.note ? ' (' + f.note + ')' : '') + '.');
}

function toast(where, text, error) { const m = el('p', { class: 'msg' + (error ? ' error' : ''), text }); where.append(m); setTimeout(() => m.remove(), 6000); return m; }

// the owner's tick that a figure was looked over, with a short note
function reviewBox(f) {
  const box = el('div', { class: 'reviewbox' });
  const cb = el('input', { type: 'checkbox', id: 'rv' + f.n }); cb.checked = !!f.reviewed;
  const note = el('input', { type: 'text', 'aria-label': 'Review note', maxlength: '300', autocomplete: 'off', placeholder: 'Note for yourself or a colleague, like "asked Priya to fix"…' });
  note.value = f.reviewNote || '';
  const m = el('span', { class: 'hint' });
  const save = async () => {
    m.className = 'hint'; m.textContent = 'Saving…';
    try { await capi('/api/checks/' + check.id + '/figures/' + f.n + '/review', { method: 'POST', json: { reviewed: cb.checked, note: note.value } }); m.textContent = cb.checked ? 'Saved' : 'Unmarked'; await openCheck(check.id, true); }
    catch (e) { cb.checked = !cb.checked; m.className = 'msg ' + (e.demo ? 'warn' : 'error'); m.textContent = e.message; }
  };
  cb.addEventListener('change', save);
  note.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); if (!cb.checked) cb.checked = true; save(); } });
  box.append(el('label', { class: 'checkline', for: 'rv' + f.n }, cb, ' I\'ve reviewed this figure'), note);
  if (f.reviewedAt) box.append(el('div', { class: 'hint', text: 'Reviewed ' + when(f.reviewedAt) }));
  box.append(m);
  return box;
}

// what to do with a figure Tickfig can't tell about: confirm a guess, pick the cells, or set it aside
function nextSteps(f, tbl) {
  const box = el('div', { class: 'nextsteps' });
  const fail = (e) => toast(box, e.message, !e.demo);
  if (f.setAside) {
    box.append(el('button', { type: 'button', class: 'quiet small', text: 'Put it back', onclick: async () => {
      try { await capi('/api/checks/' + check.id + '/figures/' + f.n + '/set-aside', { method: 'POST', json: { aside: false } }); await openCheck(check.id, true); } catch (e) { fail(e); } } }));
    return box;
  }
  const guess = el('div', { class: 'guess' }, el('p', { class: 'hint' }, el('span', { class: 'spinner' }), 'Looking for a likely source…'));
  box.append(guess,
    el('div', { class: 'row' },
      el('button', { type: 'button', class: 'quiet small', text: 'Pick the cells myself', onclick: () => { openEditor = true; paneTab = 'how'; drawPane(); } }),
      el('button', { type: 'button', class: 'quiet small', text: 'Not a figure to check', title: 'For page numbers, phone numbers and the like', onclick: async () => {
        try { await capi('/api/checks/' + check.id + '/figures/' + f.n + '/set-aside', { method: 'POST', json: { aside: true } }); await openCheck(check.id, true); } catch (e) { fail(e); } } })));
  if (!check.filesKept || !tbl) { guess.replaceChildren(el('p', { class: 'hint', text: check.filesKept ? '' : 'Your files were deleted, so only "Not a figure to check" works now.' })); return box; }
  capi('/api/checks/' + check.id + '/figures/' + f.n + '/guess').then(g => {
    if (!g || !g.recipe) { guess.replaceChildren(el('p', { class: 'hint', text: 'No likely source found. Pick the cells yourself, or set it aside if it isn\'t a figure.' })); return; }
    guess.replaceChildren(el('p', {}, el('b', { text: 'Best guess: ' }), leafOrWords(g, tbl) + (g.value !== undefined ? ', which gives ' + nice(g.value) : '') + '. Is that right?'),
      el('button', { type: 'button', class: 'accent small', text: 'Yes, check it', onclick: async () => {
        try { await capi('/api/checks/' + check.id + '/figures/' + f.n + '/fix', { method: 'POST', json: { recipe: g.recipe } }); await openCheck(check.id, true); } catch (e) { fail(e); } } }));
  }).catch(() => guess.replaceChildren());
  return box;
}
function leafOrWords(g, tbl) { try { return [...recipeSteps(g.recipe, tbl).querySelectorAll('li')].map(li => li.textContent.replace(/^[A-Z]\. /, '')).join('; then '); } catch (e) { return g.words || ''; } }

async function drawPane() {
  const pane = $('pane'); pane.replaceChildren();
  pane.setAttribute('tabindex', '-1');
  const f = (check.figures || []).find(x => x.n === selected);
  if (!f) { pane.append(el('p', { class: 'hint', text: 'Pick a figure on the left to see how it was checked.' })); return; }
  const id = check.id, n = f.n;
  const stale = () => selected !== n || !check || check.id !== id;
  // on a phone the pane is a full screen with Back and next/previous
  pane.append(el('div', { class: 'sheetbar' },
    el('button', { type: 'button', class: 'quiet small', text: '← Back to the list', onclick: closeSheet }),
    el('span', { class: 'row' }, el('button', { type: 'button', class: 'quiet small', 'aria-label': 'Previous figure', text: '↑', onclick: () => step(-1) }),
      el('button', { type: 'button', class: 'quiet small', 'aria-label': 'Next figure', text: '↓', onclick: () => step(1) }))));
  pane.append(el('div', { class: 'row panetop' }, el('span', { class: 'badge ' + f.verdict, text: f.setAside ? 'Set aside' : VERDICT_APP[f.verdict] }), el('h2', { class: 'panefig', text: f.figure })));

  const tabs = el('div', { class: 'tabs panetabs', role: 'tablist', 'aria-label': 'About this figure' });
  const bodies = {};
  const tabNames = [['result', f.verdict === 'WRONG' ? "What's wrong" : f.verdict === 'MATCHED' ? 'Result' : 'What to do'], ['how', "How it's worked out"], ['rows', 'Rows used']];
  for (const [k, name] of tabNames) {
    const b = el('button', { type: 'button', role: 'tab', class: 'tab', id: 'tab-' + k, 'aria-selected': String(paneTab === k), 'aria-pressed': String(paneTab === k), 'aria-controls': 'tp-' + k, text: name });
    b.addEventListener('click', () => { paneTab = k; for (const [kk] of tabNames) { const on = kk === k; $('tab-' + kk).setAttribute('aria-selected', String(on)); $('tab-' + kk).setAttribute('aria-pressed', String(on)); bodies[kk].classList.toggle('hidden', !on); } });
    tabs.append(b);
    bodies[k] = el('div', { class: 'tabbody' + (paneTab === k ? '' : ' hidden'), role: 'tabpanel', id: 'tp-' + k, 'aria-labelledby': 'tab-' + k });
  }
  pane.append(tabs, bodies.result, bodies.how, bodies.rows);

  // ---- result: what it says, the fix, the next step and the review
  const R = bodies.result;
  R.append(verdictLine(f));
  if (f.cause) R.append(el('p', { class: 'cause' }, el('b', { text: 'Likely cause: ' }), f.cause + '.'));
  const sent = el('div', { class: 'quote ' + f.verdict }); sent.append(sentenceWithFigure(f.sentenceText || '', f.figure, f.start, f.end)); R.append(sent);
  const stepsSlot = el('div'); R.append(stepsSlot);
  const actions = el('div', { class: 'row actions' });
  if (f.suggestedSentence || f.suggestion) {
    const fixText = f.suggestedSentence || f.suggestion;
    const btn = el('button', { type: 'button', class: 'accent small', text: 'Copy the fix' });
    btn.addEventListener('click', async () => { try { await navigator.clipboard.writeText(fixText); btn.textContent = 'Copied ✓'; } catch (e) { btn.textContent = 'Select the text to copy it'; } setTimeout(() => { btn.textContent = 'Copy the fix'; }, 1800); });
    R.append(el('div', { class: 'fixbox' }, el('div', { class: 'fieldlabel', text: 'Suggested fix, using the number the sheets give' }), el('p', { class: 'fixed', text: fixText })));
    actions.append(btn);
  }
  // the closer-match rule found a wider reading: one press makes it this figure's working-out
  if (f.widerRecipe && f.verdict === 'WRONG') {
    actions.append(el('button', { type: 'button', class: 'quiet small', text: 'Use the wider reading', title: f.widerWords || '', onclick: async (e) => {
      e.target.disabled = true;
      try { await capi('/api/checks/' + check.id + '/figures/' + f.n + '/fix', { method: 'POST', json: { recipe: f.widerRecipe } }); await openCheck(check.id, true); }
      catch (err) { e.target.disabled = false; toast(R, err.message, true); } } }));
  }
  const needs = (check.figures || []).filter(x => x.verdict !== 'MATCHED' && !x.setAside && x.n !== f.n);
  if (needs.length) actions.append(el('button', { type: 'button', class: 'quiet small', text: 'Next figure to look at', onclick: () => { const order = visibleFigs().map(x => x.n); const after = needs.find(x => order.indexOf(x.n) > order.indexOf(f.n)) || needs[0]; pick(after.n); } }));
  if (actions.children.length) R.append(actions);

  let tbl = null;
  const wait = el('p', { class: 'hint' }, el('span', { class: 'spinner' }), 'Opening your spreadsheets…');
  if (check.filesKept) bodies.how.append(wait);
  try { tbl = await tables(); } catch (e) { tbl = null; }
  if (stale()) return;
  wait.remove();
  if (f.verdict === 'NOT_CHECKED') stepsSlot.replaceWith(nextSteps(f, tbl));
  R.append(reviewBox(f));

  // ---- how it's worked out, and changing it
  const H = bodies.how;
  H.append(recipeSteps(f.recipe, tbl));
  if (f.verdict === 'MATCHED' && f.sourceValue) H.append(el('p', { class: 'hint', text: 'Exact value in the sheets: ' + f.sourceValue }));
  const ed = el('details', { class: 'editbox' }, el('summary', { text: f.recipe ? 'Change how it\'s worked out' : 'Tell Tickfig where this number comes from' }));
  if (openEditor) { ed.open = true; openEditor = false; }
  H.append(ed);

  // ---- rows used
  const rowsBox = bodies.rows;
  if (!check.filesKept) {
    rowsBox.append(el('p', { class: 'hint', text: 'Your files were deleted, so only the cells listed here are left.' }));
    for (const c of (f.cells || [])) rowsBox.append(el('div', { class: 'detail mono', text: c }));
  } else if (!f.recipe) rowsBox.append(el('p', { class: 'hint', text: 'No rows yet, because Tickfig doesn\'t know where this number comes from. Use "What to do" to pick the cells.' }));
  else {
    rowsBox.append(el('p', { class: 'hint' }, el('span', { class: 'spinner' }), 'Opening the rows…'));
    const key = id + ':' + n + ':' + JSON.stringify(f.recipe);
    const show = r => { rowsCache[key] = r; if (!stale()) rowsBox.replaceChildren(rowsView(r, tbl)); };
    if (rowsCache[key]) show(rowsCache[key]);
    else capi('/api/checks/' + id + '/figures/' + n + '/rows').then(show).catch(e => { if (!stale()) rowsBox.replaceChildren(el('p', { class: 'msg error', text: e.message })); });
  }

  if (!check.filesKept) { ed.append(el('p', { class: 'hint', text: 'Your files were deleted, so this figure can\'t be checked again. Upload them again to change it.' })); return; }
  if (!tbl) { ed.append(el('p', { class: 'msg error', text: 'Couldn\'t open the spreadsheets to list their columns. Try again in a minute.' })); return; }
  const m = el('div', { class: 'msg' });
  const preview = el('div', { class: 'preview' });
  const ta = el('textarea', { 'aria-label': 'How it is worked out, as JSON' });
  const jsonBox = el('details', { class: 'jsonbox' }, el('summary', { text: 'Edit as JSON (advanced)' }), ta);
  let editor = null;
  const sync = () => { try { ta.value = JSON.stringify(editor.get(), null, 2); } catch (e) { } };
  if (editable(f.recipe)) { editor = recipeEditor(f.recipe, tbl, sync); ed.append(editor); sync(); }
  else { ed.append(el('p', { class: 'hint', text: 'This one has steps inside steps, so it can only be changed as JSON.' })); jsonBox.open = true; ta.value = JSON.stringify(f.recipe, null, 2); }
  jsonBox.addEventListener('toggle', () => {
    if (jsonBox.open || !editor) return;
    try { const r = JSON.parse(ta.value); if (editable(r)) { const ne = recipeEditor(r, tbl, () => { editor = ne; sync(); }); editor.replaceWith(ne); editor = ne; } } catch (e) { }
  });
  const read = () => {
    try { return (editor && !jsonBox.open) ? editor.get() : JSON.parse(ta.value); }
    catch (e) { m.className = 'msg error'; m.textContent = 'That isn\'t valid JSON.'; return null; }
  };
  ed.append(jsonBox, el('div', { class: 'row' },
    el('button', { type: 'button', class: 'quiet small', text: 'Show the rows it would use', onclick: async () => {
      m.className = 'msg'; m.textContent = ''; const r = read(); if (!r) return;
      preview.replaceChildren(el('p', { class: 'hint' }, el('span', { class: 'spinner' }), 'Opening the rows…'));
      try { preview.replaceChildren(rowsView(await capi('/api/checks/' + id + '/rows', { method: 'POST', json: { recipe: r } }), tbl)); }
      catch (e) { preview.replaceChildren(); m.className = 'msg ' + (e.demo ? 'warn' : 'error'); m.textContent = e.message; } } }),
    el('button', { type: 'button', class: 'accent small', text: 'Check it this way', onclick: async () => {
      m.className = 'msg'; m.textContent = ''; const r = read(); if (!r) return;
      try { await capi('/api/checks/' + id + '/figures/' + n + '/fix', { method: 'POST', json: { recipe: r } }); await openCheck(id, true); }
      catch (e) { m.className = 'msg ' + (e.demo ? 'warn' : 'error'); m.textContent = e.message; } } })), m, preview);
}

function drawCompare(c) {
  const box = $('compare'); box.replaceChildren();
  const k = c.compare; box.classList.toggle('hidden', !k);
  if (!k) return;
  const p = k.previous;
  box.append(el('div', { class: 'cardhead' }, el('h2', { text: 'Compared with the earlier version' }),
    el('a', { href: '#' + p.id, class: 'hint', text: p.report + ', ' + when(p.createdAt) })));
  box.append(el('div', { class: 'counts' },
    el('span', { class: 'chip ok', text: k.fixed.length + ' fixed' }), el('span', { class: 'chip bad', text: k.stillWrong.length + ' still wrong' }),
    el('span', { class: 'chip bad', text: k.newWrong.length + ' new problems' }), el('span', { class: 'chip na', text: k.unchanged + ' unchanged' })));
  const ul = el('ul', { class: 'cmplist' });
  for (const x of k.fixed) ul.append(el('li', {}, el('b', { class: 'okline', text: 'Fixed: ' }), x.before + ' is now ' + x.figure));
  for (const x of k.stillWrong) ul.append(el('li', {}, el('b', { class: 'badline', text: 'Still wrong: ' }), x.figure));
  for (const x of k.newWrong) ul.append(el('li', {}, el('b', { class: 'badline', text: 'New problem: ' }), x.figure + ' (' + x.why + ')'));
  if (ul.children.length) box.append(ul);
}

function drawHistory(c) {
  const ol = $('history'); ol.replaceChildren();
  const h = [...(c.history || [])].reverse();
  if (!h.length) ol.append(el('li', { class: 'hint', text: 'Nothing yet.' }));
  for (const e of h) ol.append(el('li', {}, el('span', { class: 'when', text: when(e.at) }), el('span', { text: e.what })));
}

function drawTools(c) {
  const done = c.status === 'DONE';
  $('tools').classList.toggle('hidden', !done);
  if (!done) { $('newver').classList.add('hidden'); return; }
  const base = '/api/checks/' + c.id;
  $('dlpdf').href = base + '/report.pdf'; $('dlxlsx').href = base + '/export.xlsx'; $('dlcsv').href = base + '/export.csv'; $('dlfixed').href = base + '/corrected.txt';
  for (const a of ['dlpdf', 'dlxlsx', 'dlcsv', 'dlfixed']) $(a).setAttribute('download', '');
  $('dlfixed').classList.toggle('hidden', !c.filesKept || !c.wrong);
  $('strict').value = c.strictness || 'exact';
  $('clientedit').value = c.client || '';
  $('nvsheetshint').textContent = c.filesKept ? 'Leave empty to use the same spreadsheets' : 'Add them again: the earlier ones were deleted';
  $('nvsheets').required = !c.filesKept;
}
// in the sample, downloads and changes explain themselves instead of failing
function demoNote() { const m = $('tmsg'); m.className = 'msg warn'; m.textContent = new DemoOnly().message; }
for (const a of ['dlpdf', 'dlxlsx', 'dlcsv', 'dlfixed']) $(a).addEventListener('click', (e) => { $('dlmenu').open = false; if (isDemo()) { e.preventDefault(); demoNote(); } });

$('recheck').addEventListener('click', async () => {
  const m = $('tmsg'); m.className = 'msg'; m.textContent = 'Checking every figure again…'; $('recheck').disabled = true;
  try { const r = await capi('/api/checks/' + current + '/strictness', { method: 'POST', json: { level: $('strict').value } }); m.textContent = 'Done: ' + r.matched + ' match, ' + r.wrong + ' wrong.'; $('setmenu').open = false; await openCheck(current, true); }
  catch (e) { m.className = 'msg ' + (e.demo ? 'warn' : 'error'); m.textContent = e.status === 410 ? 'Your files were deleted, so the figures can\'t be checked again.' : e.message; }
  finally { $('recheck').disabled = false; }
});
$('clientsave').addEventListener('click', async () => {
  const m = $('tmsg'); m.className = 'msg'; m.textContent = '';
  try { const r = await capi('/api/checks/' + current + '/client', { method: 'POST', json: { client: $('clientedit').value } }); m.textContent = r.client ? 'Filed under ' + r.client + '.' : 'No client now.'; $('setmenu').open = false; await openCheck(current, true); }
  catch (e) { m.className = 'msg ' + (e.demo ? 'warn' : 'error'); m.textContent = e.message; }
});
$('sharebtn').addEventListener('click', () => { if (isDemo()) { demoNote(); return; } $('proofs').scrollIntoView({ behavior: 'smooth', block: 'center' }); $('mkproof').focus({ preventScroll: true }); });
$('newverbtn').addEventListener('click', () => {
  if (isDemo()) { demoNote(); return; }
  const open = $('newver').classList.toggle('hidden') === false; $('newverbtn').setAttribute('aria-expanded', String(open));
  if (open) $('newver').scrollIntoView({ behavior: 'smooth', block: 'start' });
});
for (const [inp, box, out] of [['nvreport', 'dropnv', 'nvreportname'], ['nvsheets', 'dropnvs', 'nvsheetsname']]) {
  const i = $(inp), b = $(box);
  i.addEventListener('change', () => { const n = [...i.files].map(f => f.name); $(out).textContent = n.join(', '); b.classList.toggle('has', n.length > 0); });
}
$('newverform').addEventListener('submit', async (e) => {
  e.preventDefault();
  const m = $('nvmsg'); m.className = 'msg'; m.textContent = '';
  const fd = new FormData();
  fd.append('report', $('nvreport').files[0]);
  for (const f of $('nvsheets').files) fd.append('sheets', f);
  fd.append('previous', current);
  $('nvsend').disabled = true;
  try { const r = await api('/api/checks', { method: 'POST', body: fd }); $('newverform').reset(); $('newver').classList.add('hidden'); location.hash = r.id; }
  catch (err) { m.className = 'msg error'; m.textContent = err.message; }
  finally { $('nvsend').disabled = false; }
});

function shareText(c, url) {
  const t = c.matched + c.wrong;
  return c.report + ': ' + c.matched + ' of ' + t + ' figures checked against the spreadsheets agree.' + (c.wrong ? ' ' + c.wrong + ' need a fix.' : '') + ' See how each was checked' + (url ? ': ' + url : '.');
}

async function openCheck(id, keepSelection) {
  current = id;
  $('home').classList.add('hidden'); $('one').classList.remove('hidden');
  const c = await capi('/api/checks/' + id);
  if (current !== id) return;
  const same = check && check.id === c.id;
  check = c;
  if (!keepSelection && !same) { selected = null; figFilter = 'all'; paneTab = 'result'; }
  const demo = isDemo();
  $('demobar').classList.toggle('hidden', !demo);
  $('title').textContent = c.report;
  $('meta').textContent = (c.client ? c.client + '. ' : '') + (demo ? 'Sample check' : 'Checked ' + when(c.createdAt)) + (c.writer ? '. Checked by ' + (/^rules/.test(c.writer) ? 'built-in rules' : 'AI that points to the cells, with the sums done in code') : '');
  drawProgress(c);
  $('failbox').classList.toggle('hidden', c.status !== 'FAILED');
  if (c.status === 'FAILED') $('failmsg').textContent = c.error || 'This check couldn\'t run.';
  const counts = $('counts'); counts.replaceChildren();
  const asideN = (c.figures || []).filter(f => f.setAside).length;
  if (c.status === 'DONE') counts.append(stat('ok', c.matched, ' match the sheets'), stat('bad', c.wrong, ' wrong'), stat('na', c.notChecked, " can't tell yet"),
    el('div', { class: 'reviewed-line hint', text: 'Reviewed ' + (c.reviewed || 0) + ' of ' + (c.figures || []).length + ' figures' + (asideN ? '. ' + asideN + ' set aside as not figures' : '') + (c.reused ? '. ' + c.reused + ' set the way you had them last time' : '') + ((c.strictness && c.strictness !== 'exact') ? '. Close enough: ' + (c.strictness === 'half' ? 'within 0.5%' : 'within 2%') : '') }));
  else if (c.status !== 'FAILED') { clearTimeout(poll); poll = setTimeout(() => openCheck(id, true), 2000); }
  const done = c.status === 'DONE';
  drawCompare(c); drawTools(c); drawHistory(c);
  $('workspace').classList.toggle('hidden', !done);
  $('proofs').classList.toggle('hidden', !done || demo);
  $('filesbox').classList.toggle('hidden', demo);
  $('historybox').classList.toggle('hidden', demo);
  if (done) {
    const figs = c.figures || [];
    if (selected === null || !figs.some(f => f.n === selected)) { const first = [...figs].sort(byImportance)[0]; selected = first ? first.n : null; }
    drawFigs(); drawPane();
  }
  const links = $('links'); links.replaceChildren();
  for (const l of c.proofLinks || []) {
    links.append(el('li', {},
      el('span', {}, el('a', { href: l.url, target: '_blank', rel: 'noopener', text: l.url }), el('div', { class: 'hint', text: (l.showNumbers ? 'Numbers shown' : 'Numbers hidden') + ', ' + (l.active ? 'ends ' + when(l.expires) : 'turned off or ended') })),
      l.active ? el('span', { class: 'row' },
        el('a', { class: 'button quiet small', href: 'https://wa.me/?text=' + encodeURIComponent(shareText(c, l.url)), target: '_blank', rel: 'noopener', text: 'WhatsApp' }),
        navigator.share ? el('button', { class: 'quiet small', text: 'Share…', onclick: () => navigator.share({ title: c.report, text: shareText(c, ''), url: l.url }).catch(() => {}) }) : null,
        el('button', { class: 'quiet small', text: 'Copy', onclick: (e) => { navigator.clipboard.writeText(l.url); e.target.textContent = 'Copied ✓'; setTimeout(() => { e.target.textContent = 'Copy'; }, 1500); } }),
        el('button', { class: 'danger small', text: 'Turn off', onclick: async () => {
          if (!confirm('Turn off this proof link? Anyone who has it will no longer be able to open it.')) return;
          await api('/api/proofs/' + l.token + '/off', { method: 'POST' }); openCheck(id, true); } })) : null));
  }
  $('files').textContent = c.filesKept ? 'Kept encrypted until ' + when(c.filesDeletedBy) + ', so you can see the rows behind a figure and change how it\'s worked out. Then deleted.' : 'Deleted. Results keep only the figures and the cells used.';
  $('delfiles').classList.toggle('hidden', !c.filesKept || c.status === 'QUEUED' || c.status === 'RUNNING');
}

$('mkproof').addEventListener('click', async () => {
  const m = $('pmsg'); m.className = 'msg'; m.textContent = '';
  try { await api('/api/checks/' + current + '/proofs', { method: 'POST', json: { showNumbers: $('shownums').checked } }); openCheck(current, true); }
  catch (e) { m.className = 'msg error'; m.textContent = e.message; }
});
$('delfiles').addEventListener('click', async () => {
  if (!confirm('Delete your files now? The results stay, but you won\'t be able to see the rows or change how a figure is worked out afterwards.')) return;
  await api('/api/checks/' + current + '/delete-files', { method: 'POST' }); delete tablesCache[current]; openCheck(current, true);
});
$('logout').addEventListener('click', async () => { await api('/api/auth/logout', { method: 'POST' }); location.href = '/'; });

// J and K move between figures, Escape closes the phone sheet (never while typing)
document.addEventListener('keydown', (e) => {
  if (!check || $('one').classList.contains('hidden') || e.metaKey || e.ctrlKey || e.altKey) return;
  const t = e.target; if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable)) return;
  if (e.key === 'j') { e.preventDefault(); step(1); } else if (e.key === 'k') { e.preventDefault(); step(-1); }
  else if (e.key === 'Escape' && document.body.classList.contains('sheet-open')) closeSheet();
});
// close a menu when you click elsewhere
document.addEventListener('click', (e) => { for (const d of document.querySelectorAll('details.menu[open]')) if (!d.contains(e.target)) d.open = false; });

async function route() {
  clearTimeout(poll); clearTimeout(listPoll); clearInterval(tick);
  document.body.classList.remove('sheet-open');
  const id = location.hash.slice(1);
  if (isDemo()) {
    const signedIn = await loadMe();
    $('logout').classList.toggle('hidden', !signedIn); $('signup').classList.toggle('hidden', !!signedIn); $('signinlink').classList.toggle('hidden', !!signedIn);
    $('brandlink').href = signedIn ? '/app.html' : '/';
    $('back').href = signedIn ? '/app.html' : '/'; $('back').textContent = signedIn ? '← All checks' : '← Tickfig home';
    const cta = document.querySelector('#demobar a'); cta.href = signedIn ? '/app.html' : '/#signin'; cta.textContent = signedIn ? 'Check one of my reports' : 'Check my own report';
    openCheck('sample');
    return;
  }
  $('logout').classList.remove('hidden'); $('signup').classList.add('hidden'); $('signinlink').classList.add('hidden');
  $('brandlink').href = '/app.html'; $('back').href = '/app.html'; $('back').textContent = '← All checks';
  if (id) {
    const [cid, extra] = id.split(':');
    loadMe(); loadClients();
    openCheck(cid).then(() => { if (extra === 'next' && check && check.status === 'DONE') { $('newver').classList.remove('hidden'); $('newverbtn').setAttribute('aria-expanded', 'true'); $('newver').scrollIntoView({ block: 'start' }); } })
      .catch(e => { if (e.status === 401) location.replace('/#signin'); });
  }
  else { $('one').classList.add('hidden'); $('home').classList.remove('hidden'); current = null; check = null; loadMe(); loadClients(); loadList(); }
}
window.addEventListener('hashchange', route);
route();
