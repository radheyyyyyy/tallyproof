// small helpers shared by every page
// a sheet value for people: 20.6312 -> "20.63", 4539 -> "4,539"; anything else as it is
function nice(v) {
  const n = Number(v); if (v === null || v === '' || !isFinite(n)) return String(v);
  return n.toLocaleString('en-US', { maximumFractionDigits: Math.abs(n) < 1 ? 4 : 2 });
}
async function api(path, opts = {}) {
  const o = Object.assign({ credentials: 'same-origin', headers: {} }, opts);
  if (o.method && o.method !== 'GET') o.headers['X-Tallyproof'] = '1';
  if (o.json !== undefined) { o.headers['Content-Type'] = 'application/json'; o.body = JSON.stringify(o.json); delete o.json; }
  let res;
  try { res = await fetch(path, o); }
  catch (e) { const err = new Error("Couldn't reach Tallyproof. Check your connection and try again."); err.status = 0; throw err; }
  let data = null;
  try { data = await res.json(); } catch (e) { data = null; }
  if (!res.ok) {
    const plain = { 413: 'These files are too big: 30 MB in all at most.', 429: 'Too many tries in a short time. Please wait a minute and try again.', 502: 'Tallyproof is waking up or restarting. Please try again in a minute.', 503: 'Tallyproof is busy right now. Please try again in a minute.' };
    const err = new Error((data && data.error) || plain[res.status] || ('Something went wrong (' + res.status + ').')); err.status = res.status; throw err;
  }
  return data;
}
function el(tag, attrs = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === 'class') e.className = v; else if (k === 'text') e.textContent = v;
    else if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (v !== null && v !== undefined) e.setAttribute(k, v);
  }
  for (const k of kids) if (k !== null && k !== undefined) e.append(k);
  return e;
}
function $(id) { return document.getElementById(id); }
function when(iso) { try { return new Date(iso).toLocaleString(); } catch (e) { return iso; } }
const VERDICT = { MATCHED: 'Matches', WRONG: 'Wrong', NOT_CHECKED: "Couldn't check" };
// the sentence with the figure marked; built from text nodes only, never HTML
function sentenceWithFigure(sentence, figure, start, end) {
  const p = el('div', { class: 'sentence' });
  let a = start, b = end;
  if (!(a >= 0 && b > a && sentence.substring(a, b).trim() === (figure || '').trim())) { a = sentence.indexOf(figure); b = a + (figure || '').length; }
  if (a < 0) { p.append(sentence); return p; }
  p.append(sentence.substring(0, a), el('mark', { text: sentence.substring(a, b) }), sentence.substring(b));
  return p;
}
// theme toggle: your choice is remembered on this device
(function () {
  const b = document.getElementById('theme'); if (!b) return;
  const cur = () => document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light';
  const show = () => { b.textContent = cur() === 'dark' ? '☀' : '☾'; b.setAttribute('aria-label', cur() === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'); };
  b.addEventListener('click', () => { const n = cur() === 'dark' ? 'light' : 'dark'; document.documentElement.dataset.theme = n; try { localStorage.setItem('tp-theme', n); } catch (e) { } show(); });
  show();
})();
