$('form').addEventListener('submit', async (e) => {
  e.preventDefault();
  const msg = $('msg'); msg.className = 'msg'; msg.textContent = '';
  $('go').disabled = true;
  try {
    await api('/api/auth/request', { method: 'POST', json: { email: $('email').value } });
    msg.textContent = 'Check your email for the sign-in link. It works once and expires in 15 minutes. (Running on your own laptop with no mail server? The link is printed in the window where Tallyproof runs.)';
  } catch (err) { msg.className = 'msg error'; msg.textContent = err.message; }
  finally { $('go').disabled = false; }
});
api('/api/me').then(() => { location.href = '/app.html'; }).catch(() => {});
