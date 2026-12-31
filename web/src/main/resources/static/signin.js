// The token sits after # so it never reaches the server's logs or other sites. Pressing the button uses it once.
const token = location.hash.slice(1);
history.replaceState(null, '', '/signin.html');
$('go').addEventListener('click', async () => {
  $('go').disabled = true;
  try { await api('/api/auth/verify', { method: 'POST', json: { token } }); location.href = '/app.html'; }
  catch (err) { const m = $('msg'); m.className = 'msg error'; m.append(err.message + ' ', el('a', { href: '/', text: 'Get a new link' })); }
});
if (!token) { $('go').disabled = true; $('msg').textContent = 'This page needs the link from your email.'; }
