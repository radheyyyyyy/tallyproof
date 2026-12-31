// runs in <head> so the page never flashes the wrong theme: your saved choice, else your device's setting
try {
  const t = localStorage.getItem('tp-theme');
  const dark = t ? t === 'dark' : window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
  document.documentElement.dataset.theme = dark ? 'dark' : 'light';
} catch (e) { document.documentElement.dataset.theme = 'light'; }
