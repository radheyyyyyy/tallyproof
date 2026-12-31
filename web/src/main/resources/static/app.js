let current = null, poll = null;

async function loadMe() {
  try {
    const me = await api('/api/me');
    $('who').textContent = me.email;
    $('usage').textContent = 'Free plan: ' + me.used + ' of ' + me.limit + ' checks used this month.' + (me.ai ? '' : ' Cells are found by built-in rules for now (no AI set up).');
    $('meterbar').style.width = Math.min(100, Math.round(100 * me.used / Math.max(1, me.limit))) + '%';
  } catch (e) { if (e.status === 401) location.href = '/'; }
}

let listPoll = null;
async function loadList() {
  clearTimeout(listPoll);
  const list = await api('/api/checks');
  const ul = $('checks'); ul.replaceChildren();
  // while a check is still running, look again every few seconds so it turns into a result by itself
  if (list.some(c => c.status === 'QUEUED' || c.status === 'RUNNING')) listPoll = setTimeout(() => { if (!current) { loadList(); loadMe(); } }, 3000);
  if (!list.length) { ul.append(el('li', { class: 'hint', text: 'No checks yet. Drop a report and its spreadsheets above to start.' })); return; }
  for (const c of list) {
    let state;
    if (c.status === 'DONE') state = el('span', { class: 'counts' },
      el('span', { class: 'chip ok', text: c.matched + ' match' }), el('span', { class: 'chip bad', text: c.wrong + ' wrong' }), el('span', { class: 'chip na', text: c.notChecked + ' not checked' }));
    else if (c.status === 'FAILED') state = el('span', { class: 'badline', text: 'Failed: ' + (c.error || '') });
    else state = el('span', { class: 'hint' }, el('span', { class: 'spinner' }), 'Checking…');
    ul.append(el('li', {}, el('span', {}, el('a', { href: '#' + c.id, text: c.report }), el('div', { class: 'hint', text: when(c.createdAt) })), state));
  }
}

function figureBlock(f) {
  const d = el('div', { class: 'fig ' + f.verdict });
  d.append(el('div', { class: 'row' }, el('span', { class: 'badge ' + f.verdict, text: VERDICT[f.verdict] }), el('b', { text: f.figure }),
    f.fixed ? el('span', { class: 'hint', text: '(recipe fixed by you)' }) : null));
  d.append(sentenceWithFigure(f.sentenceText || '', f.figure, f.start, f.end));
  if (f.verdict === 'WRONG' && f.sourceValue) d.append(el('div', { class: 'detail src', text: 'The sheet gives ' + nice(f.sourceValue) + '.' }));
  if (f.note) d.append(el('div', { class: 'detail', text: f.verdict === 'NOT_CHECKED' ? 'Why not: ' + f.note : 'Hint: ' + f.note + '.' }));
  const how = el('details', {}, el('summary', { text: 'How it was checked, and fix it' }));
  if (f.recipeWords) how.append(el('div', { class: 'detail', text: 'Recipe: ' + f.recipeWords }));
  if (f.verdict === 'MATCHED' && f.sourceValue) how.append(el('div', { class: 'detail', text: 'Exact value in the sheet: ' + f.sourceValue }));
  for (const c of (f.cells || [])) how.append(el('div', { class: 'detail mono', text: c }));
  const ta = el('textarea', { 'aria-label': 'Recipe' });
  ta.value = JSON.stringify(f.recipe || { op: 'sum', table: '', column: '', where: {} }, null, 2);
  const m = el('div', { class: 'msg' });
  const btn = el('button', { class: 'quiet small', text: 'Re-check with this recipe', onclick: async () => {
    m.className = 'msg'; m.textContent = '';
    let recipe; try { recipe = JSON.parse(ta.value); } catch (e) { m.className = 'msg error'; m.textContent = 'That isn\'t valid JSON.'; return; }
    try { await api('/api/checks/' + current + '/figures/' + f.n + '/fix', { method: 'POST', json: { recipe } }); openCheck(current); }
    catch (e) { m.className = 'msg error'; m.textContent = e.message; }
  }});
  how.append(el('label', { text: 'Recipe (JSON). Change it if the checker picked the wrong cells.' }), ta, btn, m);
  d.append(how);
  return d;
}

// a big-number card; the label keeps its leading space so the card's text reads "7 match the source"
function stat(kind, n, label) { return el('div', { class: 'stat ' + kind }, el('b', { text: String(n) }), el('span', { text: label })); }

// file pickers: show what was picked, and light up while a file is dragged over
for (const [inp, box, out] of [['report', 'dropreport', 'reportname'], ['sheets', 'dropsheets', 'sheetsname']]) {
  const i = $(inp), b = $(box);
  const show = () => { const names = [...i.files].map(f => f.name); $(out).textContent = names.join(', '); b.classList.toggle('has', names.length > 0); };
  i.addEventListener('change', show);
  i.addEventListener('dragenter', () => b.classList.add('over'));
  for (const ev of ['dragleave', 'drop']) i.addEventListener(ev, () => b.classList.remove('over'));
}

async function openCheck(id) {
  current = id;
  $('home').classList.add('hidden'); $('one').classList.remove('hidden');
  const c = await api('/api/checks/' + id);
  $('title').textContent = c.report;
  $('meta').textContent = 'Checked ' + when(c.createdAt) + (c.writer ? '. Cells found by ' + c.writer : '');
  const counts = $('counts'); counts.replaceChildren();
  if (c.status === 'DONE') {
    counts.append(stat('ok', c.matched, ' match the source'), stat('bad', c.wrong, ' wrong'), stat('na', c.notChecked, " couldn't check"));
  } else if (c.status === 'FAILED') counts.append(el('span', { class: 'badline', text: c.error || 'This check failed.' }));
  else { counts.append(el('span', { class: 'hint' }, el('span', { class: 'spinner' }), 'Checking… this page updates by itself.')); clearTimeout(poll); poll = setTimeout(() => openCheck(id), 1500); }
  $('proofs').classList.toggle('hidden', c.status !== 'DONE');
  const figs = $('figs'); figs.replaceChildren();
  const order = { WRONG: 0, NOT_CHECKED: 1, MATCHED: 2 };
  for (const f of [...(c.figures || [])].sort((a, b) => order[a.verdict] - order[b.verdict] || a.n - b.n)) figs.append(figureBlock(f));
  if (!(c.figures || []).length && c.status === 'DONE') figs.append(el('p', { class: 'hint', text: 'No figures were found in this report.' }));
  const links = $('links'); links.replaceChildren();
  for (const l of c.proofLinks) {
    links.append(el('li', {},
      el('span', {}, el('a', { href: l.url, target: '_blank', rel: 'noopener', text: l.url }), el('div', { class: 'hint', text: (l.showNumbers ? 'Numbers shown' : 'Numbers hidden') + ', ' + (l.active ? 'ends ' + when(l.expires) : 'turned off or ended') })),
      l.active ? el('span', { class: 'row' },
        el('button', { class: 'quiet small', text: 'Copy', onclick: (e) => { navigator.clipboard.writeText(l.url); e.target.textContent = 'Copied ✓'; setTimeout(() => { e.target.textContent = 'Copy'; }, 1500); } }),
        el('button', { class: 'danger small', text: 'Turn off', onclick: async () => {
          if (!confirm('Turn off this proof link? Anyone who has it will no longer be able to open it.')) return;
          await api('/api/proofs/' + l.token + '/off', { method: 'POST' }); openCheck(id); } })) : null));
  }
  $('files').textContent = c.filesKept ? 'Kept encrypted until ' + when(c.filesDeletedBy) + ', so you can fix a recipe. Then deleted.' : 'Deleted. Results keep only the figures and the cells used.';
  // files are in use until the check finishes, so they can only be deleted afterwards
  $('delfiles').classList.toggle('hidden', !c.filesKept || c.status === 'QUEUED' || c.status === 'RUNNING');
}

$('mkproof').addEventListener('click', async () => {
  const m = $('pmsg'); m.className = 'msg'; m.textContent = '';
  try { await api('/api/checks/' + current + '/proofs', { method: 'POST', json: { showNumbers: $('shownums').checked } }); openCheck(current); }
  catch (e) { m.className = 'msg error'; m.textContent = e.message; }
});
$('delfiles').addEventListener('click', async () => {
  if (!confirm('Delete your files now? The results stay, but you won\'t be able to fix a figure\'s recipe afterwards.')) return;
  await api('/api/checks/' + current + '/delete-files', { method: 'POST' }); openCheck(current);
});
$('logout').addEventListener('click', async () => { await api('/api/auth/logout', { method: 'POST' }); location.href = '/'; });

$('upload').addEventListener('submit', async (e) => {
  e.preventDefault();
  const m = $('umsg'); m.className = 'msg'; m.textContent = '';
  const all = [...$('report').files, ...$('sheets').files];
  if (all.reduce((n, f) => n + f.size, 0) > 30 * 1024 * 1024) { m.className = 'msg error'; m.textContent = 'These files are too big: 30 MB in all at most.'; return; }
  if ($('sheets').files.length > 5) { m.className = 'msg error'; m.textContent = 'Add 1 to 5 spreadsheets.'; return; }
  const fd = new FormData();
  fd.append('report', $('report').files[0]);
  for (const f of $('sheets').files) fd.append('sheets', f);
  $('send').disabled = true;
  try { const r = await api('/api/checks', { method: 'POST', body: fd }); $('upload').reset(); for (const x of ['reportname', 'sheetsname']) $(x).textContent = ''; for (const x of ['dropreport', 'dropsheets']) $(x).classList.remove('has'); location.hash = r.id; }
  catch (err) { m.className = 'msg error'; m.textContent = err.message; }
  finally { $('send').disabled = false; }
});

function route() {
  clearTimeout(poll); clearTimeout(listPoll);
  const id = location.hash.slice(1);
  if (id) openCheck(id).catch(e => { if (e.status === 401) location.href = '/'; });
  else { $('one').classList.add('hidden'); $('home').classList.remove('hidden'); current = null; loadMe(); loadList(); }
}
window.addEventListener('hashchange', route);
route();
