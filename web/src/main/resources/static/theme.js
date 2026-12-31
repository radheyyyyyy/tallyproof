// runs in <head> so the page never flashes the wrong theme; the choice stays on this device only
try { const t = localStorage.getItem('tp-theme'); if (t === 'light' || t === 'dark') document.documentElement.dataset.theme = t; } catch (e) { }
