// The signed-in app: the dashboard (#home) and one check (#<id>).
let current = null, poll = null, listPoll = null, tick = null;
let check = null, selected = null, figFilter = 'all', listFilter = 'all';
let tablesCache = {}, rowsCache = {};

const STAGE_NAMES = [['wait', 'Waiting in line'], ['read', 'Reading your files'], ['find', 'Finding where each number comes from'], ['check', 'Checking each figure']];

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
// share of the work done, for a progress bar: waiting counts as almost nothing, then each step a third
function doneShare(p) { if (!p) return 0; if (p.stage === 'wait') return 0.04; return Math.min(0.96, (p.step - 1) / p.steps + 0.5 / p.steps); }

// ------------------------------------------------------------------ dashboard
async function loadMe() {
  try {
    const me = await api('/api/me');
    $('who').textContent = me.email;
    $('monthname').textContent = new Date().toLocaleString('en-US', { month: 'long', year: 'numeric' });
    $('usage').textContent = 'Free plan: ' + me.used + ' of ' + me.limit + ' checks used this month.' + (me.ai ? '' : ' Cells are found by built-in rules for now (no AI set up).');
    $('meterbar').style.width = Math.min(100, Math.round(100 * me.used / Math.max(1, me.limit))) + '%';
    const m = me.month || { matched: 0, wrong: 0, notChecked: 0 };
    $('k-checks').textContent = String(me.used); $('k-checks-sub').textContent = 'of ' + me.limit + ' free';
    $('k-figs').textContent = String(m.matched + m.wrong + m.notChecked);
    $('k-wrong').textContent = String(m.wrong);
    $('k-rate').textContent = (m.matched + m.wrong) ? Math.round(100 * m.matched / (m.matched + m.wrong)) + '%' : '–';
  } catch (e) { if (e.status === 401) location.href = '/'; }
}

function miniBar(c) {
  const t = Math.max(1, c.matched + c.wrong + c.notChecked);
  const b = el('span', { class: 'mini', 'aria-hidden': 'true' });
  for (const [k, n] of [['ok', c.matched], ['bad', c.wrong], ['na', c.notChecked]]) { const i = el('i', { class: k }); i.style.width = (100 * n / t) + '%'; b.append(i); }
  return b;
}

async function loadList() {
  clearTimeout(listPoll);
  const list = await api('/api/checks');
  const ul = $('checks'); ul.replaceChildren();
  const running = list.some(c => c.status === 'QUEUED' || c.status === 'RUNNING');
  // while a check is still running, look again every few seconds so it turns into a result by itself
  if (running) listPoll = setTimeout(() => { if (!current) { loadList(); loadMe(); } }, 2500);
  if (!list.length) {
    ul.append(el('li', { class: 'empty' },
      el('b', { text: 'No checks yet' }),
      el('ol', {}, el('li', { text: 'Drop a report that an AI or a person wrote.' }), el('li', { text: 'Add the spreadsheets its numbers came from.' }),
        el('li', { text: 'See every figure marked right or wrong, with the rows behind it.' }))));
    return;
  }
  const shown = list.filter(c => listFilter === 'all' || (listFilter === 'wrong' ? c.status === 'DONE' && c.wrong > 0 : c.status === 'QUEUED' || c.status === 'RUNNING'));
  if (!shown.length) ul.append(el('li', { class: 'hint center-text', text: listFilter === 'wrong' ? 'No check has wrong figures. Nice.' : 'Nothing is running right now.' }));
  for (const c of shown) {
    let state;
    if (c.status === 'DONE') state = el('span', { class: 'state' }, miniBar(c), el('span', { class: 'counts' },
      el('span', { class: 'chip ok', text: c.matched + ' match' }), el('span', { class: 'chip bad', text: c.wrong + ' wrong' }), el('span', { class: 'chip na', text: c.notChecked + ' not checked' })));
    else if (c.status === 'FAILED') state = el('span', { class: 'badline', text: 'Failed: ' + (c.error || '') });
    else {
      const bar = el('span', { class: 'bar small' }, el('i')); bar.firstChild.style.width = Math.round(100 * doneShare(c.progress)) + '%';
      const eta = el('span', { class: 'hint', 'data-left': c.progress ? String(c.progress.secondsLeft) : '' }, c.progress ? secondsWords(c.progress.secondsLeft) : '');
      state = el('span', { class: 'state running' }, el('span', { class: 'hint' }, el('span', { class: 'spinner' }), stageLine(c.progress)), bar, eta,
        c.notify ? el('span', { class: 'hint', text: 'We\'ll email you when it\'s ready.' }) : null);
    }
    ul.append(el('li', {}, el('span', { class: 'name' }, el('a', { href: '#' + c.id, text: c.report }), el('div', { class: 'hint', text: when(c.createdAt) })), state));
  }
  startCountdown();
}

// between server looks, count the seconds down on screen
function startCountdown() {
  clearInterval(tick);
  tick = setInterval(() => {
    for (const e of document.querySelectorAll('[data-left]')) {
      const n = Number(e.dataset.left); if (!n) continue;
      const m = Math.max(1, n - 1); e.dataset.left = String(m); e.textContent = secondsWords(m);
    }
  }, 1000);
}

for (const b of document.querySelectorAll('#listfilter .tab')) b.addEventListener('click', () => {
  listFilter = b.dataset.f;
  for (const x of document.querySelectorAll('#listfilter .tab')) x.setAttribute('aria-pressed', String(x === b));
  loadList();
});

// file pickers: show what was picked, and light up while a file is dragged over
for (const [inp, box, out] of [['report', 'dropreport', 'reportname'], ['sheets', 'dropsheets', 'sheetsname']]) {
  const i = $(inp), b = $(box);
  const show = () => { const names = [...i.files].map(f => f.name); $(out).textContent = names.join(', '); b.classList.toggle('has', names.length > 0); };
  i.addEventListener('change', show);
  i.addEventListener('dragenter', () => b.classList.add('over'));
  for (const ev of ['dragleave', 'drop']) i.addEventListener(ev, () => b.classList.remove('over'));
}

$('upload').addEventListener('submit', async (e) => {
  e.preventDefault();
  const m = $('umsg'); m.className = 'msg'; m.textContent = '';
  const all = [...$('report').files, ...$('sheets').files];
  if (all.reduce((n, f) => n + f.size, 0) > 30 * 1024 * 1024) { m.className = 'msg error'; m.textContent = 'These files are too big: 30 MB in all at most.'; return; }
  if ($('sheets').files.length > 5) { m.className = 'msg error'; m.textContent = 'Add 1 to 5 spreadsheets.'; return; }
  const fd = new FormData();
  fd.append('report', $('report').files[0]);
  for (const f of $('sheets').files) fd.append('sheets', f);
  if ($('notifyme').checked) fd.append('notify', 'true');
  fd.append('strictness', $('strictness').value);
  $('send').disabled = true;
  try {
    const r = await api('/api/checks', { method: 'POST', body: fd });
    $('upload').reset(); for (const x of ['reportname', 'sheetsname']) $(x).textContent = ''; for (const x of ['dropreport', 'dropsheets']) $(x).classList.remove('has');
    location.hash = r.id;
  } catch (err) { m.className = 'msg error'; m.textContent = err.message; }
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
  $('notifyrun').checked = !!c.notify;
  startCountdown();
}

$('notifyrun').addEventListener('change', async () => {
  const m = $('nmsg'); m.className = 'msg'; m.textContent = '';
  try { const r = await api('/api/checks/' + current + '/notify', { method: 'POST', json: { on: $('notifyrun').checked } }); m.textContent = r.notify ? 'Done. We\'ll email you once, when it\'s ready.' : 'Okay, no email.'; }
  catch (e) { m.className = 'msg error'; m.textContent = e.message; $('notifyrun').checked = !$('notifyrun').checked; }
});

function figRow(f) {
  const d = el('div', { class: 'fig ' + f.verdict + (selected === f.n ? ' on' : ''), role: 'button', tabindex: '0', 'aria-pressed': String(selected === f.n), 'data-n': String(f.n) });
  const cmp = check.compare ? (check.compare.fixed.some(x => x.n === f.n) ? 'fixed since the last version' : check.compare.newWrong.some(x => x.n === f.n) ? 'new problem' : null) : null;
  d.append(el('div', { class: 'row' }, el('span', { class: 'badge ' + f.verdict, text: VERDICT[f.verdict] }), el('b', { text: f.figure }),
    f.reviewed ? el('span', { class: 'tickmark', title: 'Reviewed', text: '✓ reviewed' }) : null,
    cmp ? el('span', { class: 'chip ' + (cmp === 'new problem' ? 'bad' : 'ok'), text: cmp }) : null,
    f.fixed ? el('span', { class: 'hint', text: 'recipe fixed by you' }) : null));
  d.append(sentenceWithFigure(f.sentenceText || '', f.figure, f.start, f.end));
  const pick = () => { selected = f.n; drawFigs(); drawPane(); if (window.innerWidth < 900) $('pane').scrollIntoView({ behavior: 'smooth', block: 'start' }); };
  d.addEventListener('click', pick);
  d.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); pick(); } });
  return d;
}

function drawFigs() {
  const figs = check.figures || [];
  const n = { all: figs.length, WRONG: 0, NOT_CHECKED: 0, MATCHED: 0 }; for (const f of figs) n[f.verdict]++;
  const tabs = $('figfilter'); tabs.replaceChildren();
  for (const [k, name] of [['all', 'All'], ['WRONG', 'Wrong'], ['NOT_CHECKED', "Couldn't check"], ['MATCHED', 'Match']]) {
    const b = el('button', { type: 'button', class: 'tab', 'aria-pressed': String(figFilter === k), text: name + ' ' + n[k] });
    b.addEventListener('click', () => { figFilter = k; drawFigs(); });
    tabs.append(b);
  }
  const box = $('figs'); box.replaceChildren();
  const order = { WRONG: 0, NOT_CHECKED: 1, MATCHED: 2 };
  const list = [...figs].sort((a, b) => order[a.verdict] - order[b.verdict] || a.n - b.n);
  for (const f of list) { const r = figRow(f); if (figFilter !== 'all' && f.verdict !== figFilter) r.classList.add('hidden'); box.append(r); }
  if (!figs.length) box.append(el('p', { class: 'hint', text: 'No figures were found in this report.' }));
}

async function tables() {
  if (!check.filesKept) return null;
  if (!tablesCache[check.id]) tablesCache[check.id] = api('/api/checks/' + check.id + '/columns').catch(e => { delete tablesCache[check.id]; throw e; });
  return tablesCache[check.id];
}

function verdictLine(f) {
  if (f.verdict === 'WRONG') return el('p', { class: 'say bad' }, 'The report says ', el('b', { text: f.figure }), f.sourceValue ? ', but the sheets give ' : '.', f.sourceValue ? el('b', { text: nice(f.sourceValue) }) : '', f.sourceValue ? '.' : '');
  if (f.verdict === 'MATCHED') return el('p', { class: 'say ok' }, 'The sheets give ', el('b', { text: nice(f.sourceValue) }), ', which agrees with ', el('b', { text: f.figure }), '.');
  return el('p', { class: 'say na' }, 'This figure couldn\'t be checked' + (f.note ? ': ' + f.note + '.' : '.'));
}

async function drawPane() {
  const pane = $('pane'); pane.replaceChildren();
  const f = (check.figures || []).find(x => x.n === selected);
  if (!f) { pane.append(el('p', { class: 'hint', text: 'Pick a figure on the left to see how it was checked.' })); return; }
  const id = check.id, n = f.n;
  const stale = () => selected !== n || !check || check.id !== id;
  pane.append(el('div', { class: 'row' }, el('span', { class: 'badge ' + f.verdict, text: VERDICT[f.verdict] }), el('h2', { class: 'panefig', text: f.figure })));
  pane.append(verdictLine(f));
  if (f.cause) pane.append(el('p', { class: 'cause' }, el('b', { text: 'Likely cause: ' }), f.cause + '.'));
  const sent = el('div', { class: 'quote ' + f.verdict }); sent.append(sentenceWithFigure(f.sentenceText || '', f.figure, f.start, f.end)); pane.append(sent);
  if (f.suggestedSentence || f.suggestion) {
    const fixText = f.suggestedSentence || f.suggestion;
    const btn = el('button', { type: 'button', class: 'quiet small', text: 'Copy the corrected sentence' });
    btn.addEventListener('click', async () => { try { await navigator.clipboard.writeText(fixText); btn.textContent = 'Copied ✓'; } catch (e) { btn.textContent = 'Select the text to copy it'; } setTimeout(() => { btn.textContent = 'Copy the corrected sentence'; }, 1800); });
    pane.append(el('div', { class: 'fixbox' }, el('div', { class: 'fieldlabel', text: 'Suggested fix, using the number the sheets give' }), el('p', { class: 'fixed', text: fixText }), btn));
  }
  pane.append(reviewBox(f));

  let tbl = null;
  const wait = el('p', { class: 'hint' }, el('span', { class: 'spinner' }), 'Opening your spreadsheets…');
  if (check.filesKept) pane.append(wait);
  try { tbl = await tables(); } catch (e) { tbl = null; }
  if (stale()) return;
  wait.remove();

  pane.append(el('h3', { class: 'panehead', text: 'How it was checked' }), recipeSteps(f.recipe, tbl));
  if (f.verdict === 'MATCHED' && f.sourceValue) pane.append(el('p', { class: 'hint', text: 'Exact value in the sheets: ' + f.sourceValue }));

  const rowsBox = el('div', { class: 'rowsbox' });
  pane.append(el('h3', { class: 'panehead', text: 'Rows used' }), rowsBox);
  if (!check.filesKept) {
    rowsBox.append(el('p', { class: 'hint', text: 'Your files were deleted, so only the cells listed here are left.' }));
    for (const c of (f.cells || [])) rowsBox.append(el('div', { class: 'detail mono', text: c }));
  } else if (!f.recipe) rowsBox.append(el('p', { class: 'hint', text: 'No rows were used, because the checker didn\'t find where this number comes from. You can set it below.' }));
  else {
    rowsBox.append(el('p', { class: 'hint' }, el('span', { class: 'spinner' }), 'Opening the rows…'));
    const key = id + ':' + n + ':' + JSON.stringify(f.recipe);
    try {
      rowsCache[key] = rowsCache[key] || await api('/api/checks/' + id + '/figures/' + n + '/rows');
      if (stale()) return;
      rowsBox.replaceChildren(rowsView(rowsCache[key], tbl));
    } catch (e) { rowsBox.replaceChildren(el('p', { class: 'msg error', text: e.message })); }
  }

  // change how it's checked: drop-downs, or the JSON for recipes the drop-downs can't show
  const ed = el('details', { class: 'editbox' }, el('summary', { text: f.recipe ? 'Change how it\'s checked' : 'Tell the checker where this number comes from' }));
  pane.append(ed);
  if (!check.filesKept) { ed.append(el('p', { class: 'hint', text: 'Your files were deleted, so this figure can\'t be checked again. Upload them again to change it.' })); return; }
  if (!tbl) { ed.append(el('p', { class: 'msg error', text: 'Couldn\'t open the spreadsheets to list their columns. Try again in a minute.' })); return; }
  const m = el('div', { class: 'msg' });
  const preview = el('div', { class: 'preview' });
  const ta = el('textarea', { 'aria-label': 'Recipe as JSON' });
  const jsonBox = el('details', { class: 'jsonbox' }, el('summary', { text: 'Edit as JSON (advanced)' }), ta);
  let editor = null;
  const sync = () => { try { ta.value = JSON.stringify(editor.get(), null, 2); } catch (e) { } };
  if (editable(f.recipe)) { editor = recipeEditor(f.recipe, tbl, sync); ed.append(editor); sync(); }
  else { ed.append(el('p', { class: 'hint', text: 'This recipe has steps inside steps, so it can only be changed as JSON.' })); jsonBox.open = true; ta.value = JSON.stringify(f.recipe, null, 2); }
  // closing the JSON box hands a typed recipe back to the drop-downs, when they can show it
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
      try { preview.replaceChildren(rowsView(await api('/api/checks/' + id + '/rows', { method: 'POST', json: { recipe: r } }), tbl)); }
      catch (e) { preview.replaceChildren(); m.className = 'msg error'; m.textContent = e.message; } } }),
    el('button', { type: 'button', class: 'accent small', text: 'Re-check with this recipe', onclick: async () => {
      m.className = 'msg'; m.textContent = ''; const r = read(); if (!r) return;
      try { await api('/api/checks/' + id + '/figures/' + n + '/fix', { method: 'POST', json: { recipe: r } }); await openCheck(id, true); }
      catch (e) { m.className = 'msg error'; m.textContent = e.message; } } })), m, preview);
}

// the owner's tick that a figure was looked over, with a short note
function reviewBox(f) {
  const box = el('div', { class: 'reviewbox' });
  const cb = el('input', { type: 'checkbox', id: 'rv' + f.n }); cb.checked = !!f.reviewed;
  const note = el('input', { type: 'text', 'aria-label': 'Review note', maxlength: '300', autocomplete: 'off', placeholder: 'Note for yourself or a colleague, like "asked Priya to fix"…' });
  note.value = f.reviewNote || '';
  const m = el('span', { class: 'hint' });
  const save = async () => {
    m.textContent = 'Saving…';
    try { await api('/api/checks/' + check.id + '/figures/' + f.n + '/review', { method: 'POST', json: { reviewed: cb.checked, note: note.value } }); m.textContent = cb.checked ? 'Saved' : 'Unmarked'; await openCheck(check.id, true); }
    catch (e) { m.className = 'msg error'; m.textContent = e.message; }
  };
  cb.addEventListener('change', save);
  note.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); if (!cb.checked) cb.checked = true; save(); } });
  box.append(el('label', { class: 'checkline', for: 'rv' + f.n }, cb, ' I\'ve reviewed this figure'), note);
  if (f.reviewedAt) box.append(el('div', { class: 'hint', text: 'Reviewed ' + when(f.reviewedAt) }));
  box.append(m);
  return box;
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
  $('strict').disabled = !c.filesKept; $('recheck').disabled = !c.filesKept;
  $('recheck').title = c.filesKept ? '' : 'Your files were deleted, so the figures can\'t be checked again.';
  $('nvsheetshint').textContent = c.filesKept ? 'Leave empty to use the same spreadsheets' : 'Add them again: the earlier ones were deleted';
  $('nvsheets').required = !c.filesKept;
}

$('recheck').addEventListener('click', async () => {
  const m = $('tmsg'); m.className = 'msg'; m.textContent = 'Checking every figure again…'; $('recheck').disabled = true;
  try { const r = await api('/api/checks/' + current + '/strictness', { method: 'POST', json: { level: $('strict').value } }); m.textContent = 'Done: ' + r.matched + ' match, ' + r.wrong + ' wrong.'; await openCheck(current, true); }
  catch (e) { m.className = 'msg error'; m.textContent = e.message; }
  finally { $('recheck').disabled = false; }
});
$('newverbtn').addEventListener('click', () => {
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

async function openCheck(id, keepSelection) {
  current = id;
  $('home').classList.add('hidden'); $('one').classList.remove('hidden');
  const c = await api('/api/checks/' + id);
  if (current !== id) return;
  const same = check && check.id === id;
  check = c;
  if (!keepSelection && !same) { selected = null; figFilter = 'all'; }
  $('title').textContent = c.report;
  $('meta').textContent = 'Checked ' + when(c.createdAt) + (c.writer ? '. Cells found by ' + c.writer : '');
  drawProgress(c);
  const counts = $('counts'); counts.replaceChildren();
  if (c.status === 'DONE') counts.append(stat('ok', c.matched, ' match the source'), stat('bad', c.wrong, ' wrong'), stat('na', c.notChecked, " couldn't check"),
    el('div', { class: 'reviewed-line hint', text: 'Reviewed ' + (c.reviewed || 0) + ' of ' + (c.figures || []).length + ' figures' + ((c.strictness && c.strictness !== 'exact') ? '. Strictness: ' + (c.strictness === 'half' ? 'within 0.5%' : 'within 2%') : '') }));
  else if (c.status === 'FAILED') counts.append(el('span', { class: 'badline', text: c.error || 'This check failed.' }));
  else { clearTimeout(poll); poll = setTimeout(() => openCheck(id, true), 2000); }
  const done = c.status === 'DONE';
  drawCompare(c); drawTools(c); drawHistory(c);
  $('workspace').classList.toggle('hidden', !done);
  $('proofs').classList.toggle('hidden', !done);
  if (done) {
    const figs = c.figures || [];
    if (selected === null || !figs.some(f => f.n === selected)) { const first = figs.find(f => f.verdict === 'WRONG') || figs.find(f => f.verdict === 'NOT_CHECKED') || figs[0]; selected = first ? first.n : null; }
    drawFigs(); drawPane();
  }
  const links = $('links'); links.replaceChildren();
  for (const l of c.proofLinks || []) {
    links.append(el('li', {},
      el('span', {}, el('a', { href: l.url, target: '_blank', rel: 'noopener', text: l.url }), el('div', { class: 'hint', text: (l.showNumbers ? 'Numbers shown' : 'Numbers hidden') + ', ' + (l.active ? 'ends ' + when(l.expires) : 'turned off or ended') })),
      l.active ? el('span', { class: 'row' },
        el('button', { class: 'quiet small', text: 'Copy', onclick: (e) => { navigator.clipboard.writeText(l.url); e.target.textContent = 'Copied ✓'; setTimeout(() => { e.target.textContent = 'Copy'; }, 1500); } }),
        el('button', { class: 'danger small', text: 'Turn off', onclick: async () => {
          if (!confirm('Turn off this proof link? Anyone who has it will no longer be able to open it.')) return;
          await api('/api/proofs/' + l.token + '/off', { method: 'POST' }); openCheck(id, true); } })) : null));
  }
  $('files').textContent = c.filesKept ? 'Kept encrypted until ' + when(c.filesDeletedBy) + ', so you can see the rows behind a figure and fix a recipe. Then deleted.' : 'Deleted. Results keep only the figures and the cells used.';
  // files are in use until the check finishes, so they can only be deleted afterwards
  $('delfiles').classList.toggle('hidden', !c.filesKept || c.status === 'QUEUED' || c.status === 'RUNNING');
}

$('mkproof').addEventListener('click', async () => {
  const m = $('pmsg'); m.className = 'msg'; m.textContent = '';
  try { await api('/api/checks/' + current + '/proofs', { method: 'POST', json: { showNumbers: $('shownums').checked } }); openCheck(current, true); }
  catch (e) { m.className = 'msg error'; m.textContent = e.message; }
});
$('delfiles').addEventListener('click', async () => {
  if (!confirm('Delete your files now? The results stay, but you won\'t be able to see the rows or fix a figure\'s recipe afterwards.')) return;
  await api('/api/checks/' + current + '/delete-files', { method: 'POST' }); delete tablesCache[current]; openCheck(current, true);
});
$('logout').addEventListener('click', async () => { await api('/api/auth/logout', { method: 'POST' }); location.href = '/'; });

function route() {
  clearTimeout(poll); clearTimeout(listPoll); clearInterval(tick);
  const id = location.hash.slice(1);
  if (id) { loadMe(); openCheck(id).catch(e => { if (e.status === 401) location.href = '/'; }); }
  else { $('one').classList.add('hidden'); $('home').classList.remove('hidden'); current = null; check = null; loadMe(); loadList(); }
}
window.addEventListener('hashchange', route);
route();
