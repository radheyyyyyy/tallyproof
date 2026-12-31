// Home page: try the sample with no account, or ask for a sign-in code (the email also has a link).
let sentTo = '', resendTimer = null;
async function ask(email) {
  await api('/api/auth/request', { method: 'POST', json: { email } });
  sentTo = email;
  $('sentto').textContent = email;
  $('opengmail').classList.toggle('hidden', !/@(gmail|googlemail)\.com$/i.test(email));
  $('form').classList.add('hidden'); $('codeform').classList.remove('hidden'); $('signupnote').classList.add('hidden');
  $('code').value = ''; $('code').focus();
  // "Send again" waits 30 seconds, so a slow email isn't sent twice
  let left = 30; const b = $('resend'); b.disabled = true; clearInterval(resendTimer);
  resendTimer = setInterval(() => { left--; b.textContent = left > 0 ? 'Send again in ' + left + ' s' : 'Send again'; if (left <= 0) { b.disabled = false; clearInterval(resendTimer); } }, 1000);
}
$('form').addEventListener('submit', async (e) => {
  e.preventDefault();
  const msg = $('msg'); msg.className = 'msg'; msg.textContent = '';
  $('go').disabled = true;
  try {
    await ask($('email').value.trim());
    if (location.hostname === 'localhost') msg.textContent = 'Running on your own laptop with no mail server? The code is printed in the window where Tickfig runs.';
  } catch (err) { msg.className = 'msg error'; msg.textContent = err.message; }
  finally { $('go').disabled = false; }
});
// typing the 6th digit signs in by itself, so there's nothing more to press
$('code').addEventListener('input', () => { const d = $('code').value.replace(/\D/g, ''); if (d.length === 6) $('codeform').requestSubmit(); });
$('codeform').addEventListener('submit', async (e) => {
  e.preventDefault();
  const msg = $('msg'); msg.className = 'msg'; msg.textContent = '';
  $('codego').disabled = true;
  try { await api('/api/auth/code', { method: 'POST', json: { email: sentTo, code: $('code').value } }); location.href = '/app.html'; }
  catch (err) { msg.className = 'msg error'; msg.textContent = err.message; $('code').select(); }
  finally { $('codego').disabled = false; }
});
$('resend').addEventListener('click', async () => {
  const msg = $('msg'); msg.className = 'msg'; msg.textContent = '';
  try { await ask(sentTo); msg.textContent = 'Sent again. Use the code in the newest email.'; } catch (err) { msg.className = 'msg error'; msg.textContent = err.message; }
});
$('otheremail').addEventListener('click', () => { $('codeform').classList.add('hidden'); $('form').classList.remove('hidden'); $('signupnote').classList.remove('hidden'); $('email').focus(); });
api('/api/me').then(() => { location.href = '/app.html'; }).catch(() => {});
// "Sign in" in the header and footer, and the bottom button, all come to the email box at the top and put the cursor in it
function toSignin(e) {
  if (e) e.preventDefault();
  if (location.hash !== '#signin') history.replaceState(null, '', '/#signin');
  const box = $('codeform').classList.contains('hidden') ? $('email') : $('code');
  const still = window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches;
  if ($('signin').scrollIntoView) $('signin').scrollIntoView({ behavior: still ? 'auto' : 'smooth', block: 'center' });
  box.focus({ preventScroll: true });
  $('signin').classList.remove('flash'); void $('signin').offsetWidth; $('signin').classList.add('flash');
}
for (const id of ['ctatop', 'navsignin', 'footsignin']) $(id).addEventListener('click', toSignin);
window.addEventListener('hashchange', () => { if (location.hash === '#signin') toSignin(); });
if (location.hash === '#signin') toSignin();
