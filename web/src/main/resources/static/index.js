$('form').addEventListener('submit', async (e) => {
  e.preventDefault();
  const msg = $('msg'); msg.className = 'msg'; msg.textContent = '';
  $('go').disabled = true;
  try {
    await api('/api/auth/request', { method: 'POST', json: { email: $('email').value } });
    msg.textContent = 'Check your email for the sign-in link (and your spam folder if it isn\'t there in a minute). It works once and expires in 15 minutes.'
      + (location.hostname === 'localhost' ? ' Running on your own laptop with no mail server? The link is printed in the window where Tallyproof runs.' : '');
  } catch (err) { msg.className = 'msg error'; msg.textContent = err.message; }
  finally { $('go').disabled = false; }
});
api('/api/me').then(() => { location.href = '/app.html'; }).catch(() => {});
$('ctatop').addEventListener('click', (e) => { e.preventDefault(); window.scrollTo({ top: 0 }); setTimeout(() => $('email').focus(), 300); });
