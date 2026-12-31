// Shared set-up for the 3D concepts in /lab: renderer, studio light, sizing, pointer, scroll, theme colours,
// pause when off screen, a still frame for reduced motion. Each concept passes build(ctx) -> { frame(t), resize?() }.
import { WebGLRenderer, Scene, PerspectiveCamera, PMREMGenerator, SRGBColorSpace, NeutralToneMapping, Color } from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

export const css = (n, d) => (getComputedStyle(document.documentElement).getPropertyValue(n).trim() || d);
export const ease = (x) => x <= 0 ? 0 : x >= 1 ? 1 : x * x * (3 - 2 * x);
export const span = (t, a, b) => ease((t - a) / (b - a));
export const damp = (a, b, k, dt) => a + (b - a) * (1 - Math.exp(-k * dt));
export const phone = () => matchMedia('(max-width: 760px)').matches || (navigator.hardwareConcurrency || 8) <= 4;

export function colors() {
  return {
    bg: css('--mist', '#f4f7fa'), paper: css('--paper-3d', '#ffffff'), cell: css('--cell-3d', '#eef2f6'),
    ink: css('--ink', '#0b1f3a'), slate: css('--slate', '#4a5b72'), quiet: css('--quiet', '#7b8a9e'), rule: css('--rule', '#d9e1e9'),
    ok: css('--tick', '#0e9f6e'), bad: css('--pencil', '#d92d3a'), trace: css('--trace-line', '#2b6cff'),
    dark: document.documentElement.getAttribute('data-theme') === 'dark'
  };
}

export function run(build, { fov = 30, envBlur = 0.04 } = {}) {
  const host = document.getElementById('hero3d');
  if (!host) return;
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const go = () => {
    let renderer;
    try { renderer = new WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'high-performance' }); }
    catch (e) { return; }
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, phone() ? 1.5 : 2));
    renderer.outputColorSpace = SRGBColorSpace;
    renderer.toneMapping = NeutralToneMapping;
    host.appendChild(renderer.domElement);
    const scene = new Scene();
    const pmrem = new PMREMGenerator(renderer);
    scene.environment = pmrem.fromScene(new RoomEnvironment(), envBlur).texture;
    pmrem.dispose();
    const camera = new PerspectiveCamera(fov, 1, 0.1, 200);
    const pointer = { x: 0, y: 0, sx: 0, sy: 0, inside: false };
    const onMove = (e) => {
      const r = host.getBoundingClientRect();
      pointer.x = ((e.clientX - r.left) / r.width) * 2 - 1; pointer.y = -(((e.clientY - r.top) / r.height) * 2 - 1);
      pointer.inside = true;
    };
    window.addEventListener('pointermove', onMove, { passive: true });
    host.addEventListener('pointerleave', () => { pointer.x = 0; pointer.y = 0; pointer.inside = false; });
    const ctx = { renderer, scene, camera, host, pointer, reduce, scroll: 0, c: colors(), phone: phone() };
    const api = build(ctx);
    const size = () => {
      const w = host.clientWidth, h = host.clientHeight; if (!w || !h) return;
      renderer.setSize(w, h, false); camera.aspect = w / h; camera.updateProjectionMatrix();
      api.resize && api.resize(w, h);
    };
    new ResizeObserver(size).observe(host); size();
    const retheme = () => { ctx.c = colors(); api.theme && api.theme(ctx.c); if (reduce) still(); };
    new MutationObserver(retheme).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    window.addEventListener('scroll', () => { const r = host.getBoundingClientRect(); ctx.scroll = Math.min(1, Math.max(0, -r.top / Math.max(1, r.height))); }, { passive: true });
    const still = () => { api.frame(api.stillAt || 4, 0); renderer.render(scene, camera); };
    if (document.fonts && document.fonts.ready) document.fonts.ready.then(() => { api.theme && api.theme(ctx.c); if (reduce) still(); });
    if (reduce) { still(); host.classList.add('live'); return; }
    let running = false, last = performance.now(); const t0 = last;
    const loop = (now) => {
      const dt = Math.min(0.05, (now - last) / 1000); last = now;
      pointer.sx = damp(pointer.sx, pointer.x, 4, dt); pointer.sy = damp(pointer.sy, pointer.y, 4, dt);
      api.frame((now - t0) / 1000, dt); renderer.render(scene, camera);
    };
    new IntersectionObserver(([e]) => {
      if (e.isIntersecting && !running) { running = true; last = performance.now(); renderer.setAnimationLoop(loop); }
      else if (!e.isIntersecting && running) { running = false; renderer.setAnimationLoop(null); }
    }).observe(host);
    api.frame(0, 0); renderer.render(scene, camera);
    requestAnimationFrame(() => host.classList.add('live'));
  };
  (window.requestIdleCallback || ((f) => setTimeout(f, 150)))(go);
}

// a canvas texture helper: draw(g, w, h) paints it
import { CanvasTexture } from 'three';
export function canvasTex(w, h, draw) {
  const cv = document.createElement('canvas'); cv.width = w; cv.height = h;
  const tex = new CanvasTexture(cv); tex.colorSpace = SRGBColorSpace; tex.anisotropy = 8;
  const paint = (...a) => { const g = cv.getContext('2d'); g.clearRect(0, 0, w, h); draw(g, w, h, ...a); tex.needsUpdate = true; };
  return { tex, paint, cv };
}
export const SANS = '"Mona Sans", -apple-system, "Segoe UI", Roboto, sans-serif';
export function rrect(g, x, y, w, h, r) { g.beginPath(); g.roundRect(x, y, w, h, r); }
export { Color };
