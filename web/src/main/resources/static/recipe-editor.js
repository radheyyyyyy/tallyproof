// Recipes in plain words: the steps a check took, and an editor with drop-downs to change them.
// A recipe is the small JSON tree the server runs (see RecipeRunner.java). Everything here builds
// elements from text only, never HTML, so a column name or a cell can't become markup.

const LEAF_OPS = [
  ['sum', 'Add up'], ['avg', 'Take the average of'], ['median', 'Take the middle value of'], ['min', 'Take the smallest'],
  ['max', 'Take the largest'], ['value', 'Read the one value of'], ['count', 'Count the rows'], ['count_distinct', 'Count the different values of']];
const LEAF_WORDS = Object.fromEntries(LEAF_OPS);
const KINDS = [
  ['leaf', 'One number from the sheets'], ['ratio', 'Divide one number by another'], ['share', 'Share of a whole, as a percent'],
  ['pct_change', 'Percent change from one to another'], ['pp_change', 'Change in percentage points'], ['diff', 'Difference (first minus second)'],
  ['add', 'Add several numbers together'], ['cagr', 'Yearly growth over several years']];
const ROLES = { ratio: [['of', 'Top of the division'], ['to', 'Divided by']], share: [['part', 'The part'], ['whole', 'The whole']],
  pct_change: [['from', 'Before'], ['to', 'After']], pp_change: [['from', 'Before'], ['to', 'After']], diff: [['a', 'First amount'], ['b', 'Taken away']],
  cagr: [['from', 'Start'], ['to', 'End']] };
const CMP = [['eq', 'is'], ['in', 'is one of'], ['gt', 'is more than'], ['gte', 'is at least'], ['lt', 'is less than'], ['lte', 'is at most'], ['ne', 'is not']];
const CMP_WORDS = Object.fromEntries(CMP);
const isLeaf = r => r && LEAF_WORDS[r.op] !== undefined;

function findTable(tables, name) { return (tables || []).find(t => t.name.toLowerCase() === String(name || '').toLowerCase()); }
function findCol(t, name) { return t && t.columns.find(c => c.name.toLowerCase() === String(name || '').toLowerCase()); }
function colLabel(tables, table, col) { const c = findCol(findTable(tables, table), col); return c ? c.header : (col || ''); }
function tableLabel(tables, table) { const t = findTable(tables, table); return t ? t.source : (table || ''); }

// "for rows where Region is North and Units is more than 5"
function whereWords(tables, table, where) {
  if (!where || typeof where !== 'object' || !Object.keys(where).length) return '';
  const parts = [];
  for (const [k, v] of Object.entries(where)) {
    const h = colLabel(tables, table, k);
    if (Array.isArray(v)) parts.push(h + ' is one of ' + v.join(', '));
    else if (v && typeof v === 'object') for (const [c, x] of Object.entries(v)) parts.push(h + ' ' + (CMP_WORDS[c] || c) + ' ' + x);
    else parts.push(h + ' is ' + v);
  }
  return ', for rows where ' + parts.join(' and ');
}

function leafWords(tables, r) {
  const what = LEAF_WORDS[r.op] || r.op;
  const col = r.op === 'count' ? '' : ' ' + colLabel(tables, r.table, r.column);
  return what + col + ' in ' + tableLabel(tables, r.table) + whereWords(tables, r.table, r.where);
}

// The steps as a numbered list: each part gets a letter, then the parts are combined.
function recipeSteps(recipe, tables) {
  const ol = el('ol', { class: 'rsteps' });
  if (!recipe || typeof recipe !== 'object') { ol.append(el('li', { text: 'No recipe: the checker couldn\'t tell which cells this number comes from.' })); return ol; }
  let n = 0;
  const letter = () => String.fromCharCode(65 + (n++ % 26));
  const walk = (r) => {
    if (!r || typeof r !== 'object') { const L = letter(); ol.append(el('li', {}, el('b', { text: L + '. ' }), 'Missing part')); return L; }
    if (isLeaf(r)) { const L = letter(); ol.append(el('li', {}, el('b', { text: L + '. ' }), leafWords(tables, r))); return L; }
    let say;
    if (r.op === 'add') { const ls = (r.items || []).map(walk); say = 'Add ' + ls.join(' + '); }
    else {
      const roles = ROLES[r.op]; if (!roles) { const L = letter(); ol.append(el('li', { text: L + '. Unknown step: ' + r.op })); return L; }
      const a = walk(r[roles[0][0]]), b = walk(r[roles[1][0]]);
      say = { ratio: 'Divide ' + a + ' by ' + b + (r.percent ? ', then times 100 for a percent' : ''), share: 'Divide ' + a + ' by ' + b + ', times 100 for a percent',
        pct_change: 'Percent change from ' + a + ' to ' + b + ': (' + b + ' − ' + a + ') ÷ ' + a + ' × 100', pp_change: 'Change in points: ' + b + ' − ' + a,
        diff: a + ' minus ' + b, cagr: 'Yearly growth from ' + a + ' to ' + b + ' over ' + (r.years || '?') + ' years' }[r.op];
    }
    const L = letter(); ol.append(el('li', {}, el('b', { text: L + '. ' }), say)); return L;
  };
  walk(recipe);
  return ol;
}

let edSeq = 0;
function select(options, value, label) {
  const s = el('select', { 'aria-label': label });
  for (const [v, t] of options) { const o = el('option', { value: v, text: t }); if (v === value) o.selected = true; s.append(o); }
  return s;
}

// One part that reads the sheets: what to do, which table and column, and which rows.
function leafEditor(tables, start, onChange) {
  const r = isLeaf(start) ? start : { op: 'sum', table: (tables[0] || {}).name || '', column: '', where: {} };
  const box = el('div', { class: 'leafed' });
  const opSel = select(LEAF_OPS, r.op, 'What to do');
  const tSel = select(tables.map(t => [t.name, t.source + ' (' + t.rows + ' rows)']), (findTable(tables, r.table) || tables[0] || {}).name, 'Table');
  const cSel = el('select', { 'aria-label': 'Column' });
  const filters = el('div', { class: 'filters' });
  const colWrap = el('label', { class: 'field' }, el('span', { text: 'Column' }), cSel);
  const fillCols = (keep) => {
    const t = findTable(tables, tSel.value); cSel.replaceChildren();
    const needNum = opSel.value !== 'count_distinct';
    for (const c of (t ? t.columns : [])) if (!needNum || c.numeric) { const o = el('option', { value: c.name, text: c.header }); if (keep && c.name.toLowerCase() === String(keep).toLowerCase()) o.selected = true; cSel.append(o); }
    if (!cSel.options.length) cSel.append(el('option', { value: '', text: needNum ? 'No number columns in this table' : 'No columns' }));
    colWrap.classList.toggle('hidden', opSel.value === 'count');
  };
  const addFilter = (col, cmp, val) => {
    const t = findTable(tables, tSel.value);
    const fc = select((t ? t.columns : []).map(c => [c.name, c.header]), col ? (findCol(t, col) || {}).name : undefined, 'Filter column');
    const cs = el('select', { 'aria-label': 'Comparison' });
    const vi = el('input', { type: 'text', 'aria-label': 'Value', autocomplete: 'off', spellcheck: 'false', placeholder: 'value…' });
    const dl = el('datalist', { id: 'tpdl' + (++edSeq) }); vi.setAttribute('list', dl.id);
    const sync = (keepCmp) => {
      const c = findCol(t, fc.value); cs.replaceChildren();
      for (const [v, w] of CMP) if (c && c.numeric ? v !== 'in' : (v === 'eq' || v === 'in')) cs.append(el('option', { value: v, text: w }));
      if (keepCmp) cs.value = keepCmp; if (!cs.value) cs.selectedIndex = 0;
      dl.replaceChildren(); for (const v of (c && c.values) || []) dl.append(el('option', { value: v }));
      vi.placeholder = c && c.numeric ? 'a number, like 1200…' : (cs.value === 'in' ? 'values with commas, like North, South…' : 'pick or type a value…');
    };
    fc.addEventListener('change', () => { sync(); onChange(); });
    cs.addEventListener('change', () => { sync(cs.value); onChange(); });
    vi.addEventListener('input', onChange);
    sync(cmp); if (val !== undefined) vi.value = val;
    const row = el('div', { class: 'filter' }, fc, cs, vi, dl, el('button', { type: 'button', class: 'quiet small', text: 'Remove', 'aria-label': 'Remove this filter', onclick: () => { row.remove(); onChange(); } }));
    filters.append(row);
  };
  const loadWhere = (w) => {
    filters.replaceChildren();
    for (const [k, v] of Object.entries(w || {})) {
      if (Array.isArray(v)) addFilter(k, 'in', v.join(', '));
      else if (v && typeof v === 'object') for (const [c, x] of Object.entries(v)) addFilter(k, c, String(x));
      else addFilter(k, 'eq', String(v));
    }
  };
  opSel.addEventListener('change', () => { fillCols(cSel.value); onChange(); });
  tSel.addEventListener('change', () => { fillCols(); loadWhere({}); onChange(); });
  cSel.addEventListener('change', onChange);
  fillCols(r.column); loadWhere(r.where);
  box.append(el('div', { class: 'fields' },
    el('label', { class: 'field' }, el('span', { text: 'What to do' }), opSel),
    colWrap,
    el('label', { class: 'field' }, el('span', { text: 'In the table' }), tSel)),
    el('div', { class: 'fieldlabel', text: 'Only these rows (leave empty for every row)' }), filters,
    el('button', { type: 'button', class: 'quiet small', text: '+ Add a filter', onclick: () => { addFilter(); onChange(); } }));
  box.get = () => {
    const out = { op: opSel.value, table: tSel.value };
    if (opSel.value !== 'count') out.column = cSel.value;
    const where = {};
    for (const row of filters.querySelectorAll('.filter')) {
      const [fc, cs] = row.querySelectorAll('select'); const v = row.querySelector('input').value.trim();
      if (!fc.value || v === '') continue;
      if (cs.value === 'eq') where[fc.value] = v;
      else if (cs.value === 'in') where[fc.value] = v.split(',').map(x => x.trim()).filter(Boolean);
      else { const o = (where[fc.value] && typeof where[fc.value] === 'object' && !Array.isArray(where[fc.value])) ? where[fc.value] : {}; o[cs.value] = v; where[fc.value] = o; }
    }
    if (Object.keys(where).length) out.where = where;
    return out;
  };
  return box;
}

// Can the drop-downs show this recipe? One part, or one combining step over parts that each read the sheets.
function editable(r) {
  if (!r || typeof r !== 'object') return true;
  if (isLeaf(r)) return true;
  if (r.op === 'add') return Array.isArray(r.items) && r.items.length > 0 && r.items.length <= 8 && r.items.every(isLeaf);
  const roles = ROLES[r.op]; return !!roles && roles.every(([k]) => isLeaf(r[k]));
}

// The whole editor. get() returns the recipe as it stands; onChange runs after every edit.
function recipeEditor(recipe, tables, onChange) {
  const box = el('div', { class: 'recipeed' });
  const kind = isLeaf(recipe) || !recipe ? 'leaf' : recipe.op;
  const kSel = select(KINDS, kind, 'Kind of number');
  const parts = el('div', { class: 'parts' });
  const extra = el('div', { class: 'extra' });
  let get = () => null;
  const draw = (k, from) => {
    parts.replaceChildren(); extra.replaceChildren();
    const leaves = from ? (isLeaf(from) ? [from] : from.op === 'add' ? from.items : (ROLES[from.op] || []).map(([key]) => from[key])) : [];
    if (k === 'leaf') { const e = leafEditor(tables, leaves[0], onChange); parts.append(e); get = () => e.get(); }
    else if (k === 'add') {
      const list = el('div', { class: 'addlist' });
      const addItem = (start) => {
        const e = leafEditor(tables, start, onChange);
        const wrap = el('div', { class: 'part' }, el('div', { class: 'partname', text: 'Number to add' }), e,
          el('button', { type: 'button', class: 'quiet small', text: 'Remove this number', onclick: () => { if (list.children.length > 1) { wrap.remove(); onChange(); } } }));
        wrap.ed = e; list.append(wrap);
      };
      (leaves.length ? leaves : [undefined, undefined]).forEach(addItem);
      parts.append(list, el('button', { type: 'button', class: 'quiet small', text: '+ Add another number', onclick: () => { addItem(); onChange(); } }));
      get = () => ({ op: 'add', items: [...list.children].map(w => w.ed.get()) });
    } else {
      const eds = ROLES[k].map(([key, name], i) => { const e = leafEditor(tables, leaves[i], onChange); parts.append(el('div', { class: 'part' }, el('div', { class: 'partname', text: name }), e)); return [key, e]; });
      let pct = null, yrs = null;
      if (k === 'ratio') { pct = el('input', { type: 'checkbox' }); pct.checked = !!(from && from.percent); pct.addEventListener('change', onChange); extra.append(el('label', { class: 'checkline' }, pct, ' Show it as a percent (times 100)')); }
      if (k === 'cagr') { yrs = el('input', { type: 'number', min: '1', max: '100', step: '1', 'aria-label': 'Years' }); yrs.value = (from && from.years) || 1; yrs.addEventListener('input', onChange); extra.append(el('label', { class: 'field' }, el('span', { text: 'Over how many years' }), yrs)); }
      get = () => { const o = { op: k }; for (const [key, e] of eds) o[key] = e.get(); if (pct && pct.checked) o.percent = true; if (yrs) o.years = Number(yrs.value) || 1; return o; };
    }
  };
  kSel.addEventListener('change', () => { const cur = get(); draw(kSel.value, cur); onChange(); });
  draw(kind, recipe);
  box.append(el('label', { class: 'field' }, el('span', { text: 'Kind of number' }), kSel), parts, extra);
  box.get = () => get();
  return box;
}

// The rows a recipe read, one small table per part, with the column it used picked out.
function rowsView(parts, tables) {
  const wrap = el('div', { class: 'rowsview' });
  if (!parts.length) { wrap.append(el('p', { class: 'hint', text: 'This recipe reads no rows.' })); return wrap; }
  for (const p of parts) {
    const head = el('div', { class: 'rowshead' });
    if (p.role) head.append(el('b', { text: p.role + ': ' }));
    head.append(p.total + (p.total === 1 ? ' row' : ' rows') + ' in ' + tableLabel(tables, p.table));
    if (p.leftOutTotals) head.append(el('span', { class: 'hint', text: ' (' + p.leftOutTotals + (p.leftOutTotals === 1 ? ' row' : ' rows') + ' labelled Total left out, so nothing is counted twice)' }));
    wrap.append(head);
    if (!p.rows.length) { wrap.append(el('p', { class: 'hint', text: 'No rows match these filters, which is why this part can\'t give a number.' })); continue; }
    const used = (p.columnNames || []).findIndex(n => p.column && n.toLowerCase() === p.column.toLowerCase());
    const tbl = el('table', { class: 'rows' });
    const tr = el('tr'); p.headers.forEach((h, i) => tr.append(el('th', { class: i === used ? 'used' : null, text: h }))); tbl.append(el('thead', {}, tr));
    const tb = el('tbody');
    // plain numbers get thousands separators, every digit kept
    const show = v => /^-?\d+(\.\d+)?$/.test(v) ? Number(v).toLocaleString('en-US', { maximumFractionDigits: 10 }) : v;
    for (const r of p.rows) { const row = el('tr'); r.forEach((v, i) => row.append(el('td', { class: i === used ? 'used' : null, text: show(v) }))); tb.append(row); }
    tbl.append(tb);
    wrap.append(el('div', { class: 'tablewrap' }, tbl));
    if (p.total > p.rows.length) wrap.append(el('p', { class: 'hint', text: 'Showing the first ' + p.rows.length + ' of ' + p.total + ' rows.' }));
    if (p.hiddenColumns) wrap.append(el('p', { class: 'hint', text: p.hiddenColumns + ' more columns aren\'t shown, because this sheet is very wide.' }));
  }
  return wrap;
}
