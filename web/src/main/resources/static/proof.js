const token = location.pathname.split('/').pop();
let proof = null, rec = null;

function hex(buf) { return [...new Uint8Array(buf)].map(b => b.toString(16).padStart(2, '0')).join(''); }

async function load() {
  try { proof = await api('/api/proof/' + encodeURIComponent(token)); }
  catch (e) { $('gone').classList.remove('hidden'); $('gonemsg').textContent = e.message; return; }
  rec = JSON.parse(proof.record);
  $('page').classList.remove('hidden');
  $('title').textContent = rec.report;
  const c = rec.counts;
  $('summary').textContent = c.matched + ' of ' + c.total + ' figures match the source spreadsheet' + (c.wrong ? ', and ' + c.wrong + ' do not' : '') + '. Checked ' + when(rec.checkedAt) + '.' + (rec.numbersShown ? '' : ' The owner chose to hide the numbers.');
  $('counts').append(el('span', { class: 'chip ok', text: c.matched + ' match' }), el('span', { class: 'chip bad', text: c.wrong + ' wrong' }), el('span', { class: 'chip na', text: c.notChecked + " couldn't check" }));
  const checked = c.matched + c.wrong, pct = checked ? Math.round(100 * c.matched / checked) : 0;
  $('ring').style.setProperty('--p', String(pct));
  $('ringnum').replaceChildren(String(c.matched) + '/' + String(checked), el('small', { text: 'match' }));
  $('sig').replaceChildren(proof.signatureValid ? el('span', { class: 'okline', text: 'Signed by Tallyproof. The record has not been changed since the link was made.' }) : el('span', { class: 'badline', text: 'Warning: the signature does not match this record.' }));
  for (const f of rec.figures) {
    const d = el('div', { class: 'fig ' + f.verdict });
    d.append(el('div', { class: 'row' }, el('span', { class: 'badge ' + f.verdict, text: VERDICT[f.verdict] }), el('b', { text: f.figure }), f.recipeFixedByOwner ? el('span', { class: 'hint', text: '(recipe set by the owner)' }) : null));
    d.append(sentenceWithFigure(f.sentence, f.figure, -1, -1));
    if (f.verdict === 'WRONG' && f.sourceValue) d.append(el('div', { class: 'detail src', text: 'The sheet gives ' + nice(f.sourceValue) + '.' }));
    if (f.howChecked) d.append(el('div', { class: 'detail', text: 'Checked as: ' + f.howChecked }));
    if (f.note && f.verdict !== 'MATCHED') d.append(el('div', { class: 'detail', text: f.note }));
    $('figs').append(d);
  }
  const share = $('waShare');
  if (share) share.href = 'https://wa.me/?text=' + encodeURIComponent(rec.report + ': ' + c.matched + ' of ' + checked + ' figures checked against the spreadsheets agree. See how each was checked: ' + location.href);
  const prints = $('prints');
  prints.append(el('div', { class: 'mono', text: 'Report ' + rec.report + ': ' + rec.reportSha256 }));
  for (const s of rec.sheets) prints.append(el('div', { class: 'mono', text: 'Sheet ' + s.name + ': ' + s.sha256 }));
}

$('mine').addEventListener('change', async () => {
  const f = $('mine').files[0]; if (!f || !rec) return;
  const h = hex(await crypto.subtle.digest('SHA-256', await f.arrayBuffer()));
  const all = [{ name: rec.report, sha256: rec.reportSha256 }, ...rec.sheets];
  const hit = all.find(x => x.sha256 === h);
  const m = $('hashmsg');
  m.replaceChildren(hit ? el('span', { class: 'okline', text: 'Same file: it matches ' + hit.name + ' exactly.' }) : el('span', { class: 'badline', text: 'This file is not one of the files that were checked (fingerprint ' + h.slice(0, 16) + '…).' }));
});

$('dl').addEventListener('click', () => {
  const blob = new Blob([JSON.stringify({ record: proof.record, signature: proof.signature, algorithm: proof.algorithm, publicKey: proof.publicKey }, null, 2)], { type: 'application/json' });
  const a = el('a', { href: URL.createObjectURL(blob), download: 'tallyproof-proof.json' });
  document.body.append(a); a.click(); a.remove();
});

load();
