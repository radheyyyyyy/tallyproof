// The 3D ledger in the landing page's first screen. A sheet of cells is traced one by one: each cell lifts,
// gets an auditor's tick (or a red cross), and a proof seal turns above it. Built with three.js, bundled and
// minified into static/hero3d.js by web/frontend/build.sh. Stays still for reduced motion; falls back to an image.
import {
  WebGLRenderer, Scene, PerspectiveCamera, Group, BoxGeometry, MeshStandardMaterial, InstancedMesh, Object3D, Color,
  HemisphereLight, DirectionalLight, Shape, ExtrudeGeometry, Mesh, LatheGeometry, Vector2, PlaneGeometry,
  MeshBasicMaterial, CanvasTexture, SRGBColorSpace, CylinderGeometry
} from 'three';

const host = document.getElementById('hero3d');
const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;

function css(name) { return getComputedStyle(document.documentElement).getPropertyValue(name).trim(); }

function start() {
  let renderer;
  try { renderer = new WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'low-power' }); }
  catch (e) { return; }                         // no WebGL: the picture underneath stays
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.75));
  renderer.outputColorSpace = SRGBColorSpace;
  host.appendChild(renderer.domElement);
  host.classList.add('live');

  const scene = new Scene();
  const camera = new PerspectiveCamera(32, 1, 0.1, 100);
  camera.position.set(0, 0.6, 15.5);

  scene.add(new HemisphereLight(0xffffff, 0x8899aa, 1.6));
  const sun = new DirectionalLight(0xffffff, 2.2); sun.position.set(-4, 7, 9); scene.add(sun);
  const rim = new DirectionalLight(0xbfd4ff, 0.9); rim.position.set(6, -2, 4); scene.add(rim);

  const world = new Group(); scene.add(world);
  const sheet = new Group(); world.add(sheet);
  sheet.rotation.set(-0.62, 0.42, 0.12);

  const COLS = 9, ROWS = 7, CW = 0.78, CH = 0.56, GAP = 0.1;
  const W = COLS * (CW + GAP) + 0.5, H = ROWS * (CH + GAP) + 0.9;

  // the paper
  const paperMat = new MeshStandardMaterial({ roughness: 0.9, metalness: 0 });
  const paper = new Mesh(new BoxGeometry(W, H, 0.09), paperMat);
  sheet.add(paper);
  // header band (the column titles of a sheet)
  const bandMat = new MeshStandardMaterial({ roughness: 0.8 });
  const band = new Mesh(new BoxGeometry(W - 0.5, 0.36, 0.03), bandMat);
  band.position.set(0, H / 2 - 0.42, 0.06); sheet.add(band);

  // the cells
  const cellGeo = new BoxGeometry(CW, CH, 0.07);
  const cellMat = new MeshStandardMaterial({ roughness: 0.55, metalness: 0.02 });
  const cells = new InstancedMesh(cellGeo, cellMat, COLS * ROWS);
  sheet.add(cells);
  const dummy = new Object3D();
  const base = [], lift = new Float32Array(COLS * ROWS), state = new Int8Array(COLS * ROWS), tintAt = new Float32Array(COLS * ROWS);
  for (let r = 0; r < ROWS; r++) for (let c = 0; c < COLS; c++) {
    const i = r * COLS + c;
    base[i] = new Vector2(-W / 2 + 0.25 + CW / 2 + c * (CW + GAP), H / 2 - 0.85 - CH / 2 - r * (CH + GAP));
  }
  const WRONG = new Set([2 * COLS + 5, 4 * COLS + 2, 6 * COLS + 7]);

  // tick and cross marks, a small pool reused as cells are traced
  const tick = new Shape();
  tick.moveTo(-0.2, 0.02); tick.lineTo(-0.06, -0.14); tick.lineTo(0.22, 0.17); tick.lineTo(0.16, 0.22);
  tick.lineTo(-0.06, -0.02); tick.lineTo(-0.14, 0.08); tick.closePath();
  const ex = { depth: 0.05, bevelEnabled: true, bevelThickness: 0.015, bevelSize: 0.012, bevelSegments: 2 };
  const tickGeo = new ExtrudeGeometry(tick, ex);
  const crossGeo = new BoxGeometry(0.42, 0.075, 0.06);
  const okMat = new MeshStandardMaterial({ roughness: 0.35, metalness: 0.1 });
  const badMat = new MeshStandardMaterial({ roughness: 0.35, metalness: 0.1 });
  const marks = [];
  for (let i = 0; i < COLS * ROWS; i++) {
    let m;
    if (WRONG.has(i)) { m = new Group(); const a = new Mesh(crossGeo, badMat), b = new Mesh(crossGeo, badMat); a.rotation.z = 0.785; b.rotation.z = -0.785; m.add(a, b); }
    else m = new Mesh(tickGeo, okMat);
    m.visible = false; m.position.set(base[i].x, base[i].y, 0.12); sheet.add(m); marks.push(m);
  }

  // the proof seal: a coin with a raised tick, floating above the sheet
  const seal = new Group();
  const profile = [];
  const R = 1.05, T = 0.16;
  profile.push(new Vector2(0, -T));
  for (let k = 0; k <= 8; k++) { const a = -Math.PI / 2 + (k / 8) * Math.PI; profile.push(new Vector2(R + Math.cos(a) * T * 0.9, Math.sin(a) * T)); }
  profile.push(new Vector2(0, T));
  const sealMat = new MeshStandardMaterial({ roughness: 0.28, metalness: 0.75 });
  const coin = new Mesh(new LatheGeometry(profile, 64), sealMat);
  coin.rotation.x = Math.PI / 2; seal.add(coin);
  const ring = new Mesh(new CylinderGeometry(R * 0.8, R * 0.8, 0.02, 64, 1, true), new MeshStandardMaterial({ roughness: 0.4, metalness: 0.6 }));
  ring.rotation.x = Math.PI / 2; ring.position.z = T * 0.9; seal.add(ring);
  const sealTick = new Mesh(new ExtrudeGeometry(tick, { depth: 0.12, bevelEnabled: true, bevelThickness: 0.03, bevelSize: 0.02, bevelSegments: 3 }), okMat);
  sealTick.scale.set(2.6, 2.6, 1); sealTick.position.z = T * 0.6; seal.add(sealTick);
  const sealBack = sealTick.clone(); sealBack.rotation.y = Math.PI; sealBack.position.z = -T * 0.6; seal.add(sealBack);
  seal.position.set(W / 2 - 0.4, H / 2 + 0.1, 1.9);
  sheet.add(seal);

  // a soft shadow under the sheet (a painted texture, cheaper than real shadows)
  const cv = document.createElement('canvas'); cv.width = cv.height = 128;
  const g = cv.getContext('2d'); const grd = g.createRadialGradient(64, 64, 4, 64, 64, 64);
  grd.addColorStop(0, 'rgba(10,25,50,0.35)'); grd.addColorStop(1, 'rgba(10,25,50,0)'); g.fillStyle = grd; g.fillRect(0, 0, 128, 128);
  const shadow = new Mesh(new PlaneGeometry(W * 1.5, H * 1.1), new MeshBasicMaterial({ map: new CanvasTexture(cv), transparent: true, depthWrite: false }));
  shadow.position.set(0.4, -0.25, -0.9); sheet.add(shadow);

  const cOk = new Color(), cBad = new Color(), cCell = new Color(), cTrace = new Color(), tmp = new Color();
  function palette() {
    paperMat.color.set(css('--paper-3d') || '#ffffff');
    bandMat.color.set(css('--band-3d') || '#dfe6ee');
    cCell.set(css('--cell-3d') || '#eef2f6'); cTrace.set(css('--trace-3d') || '#cfe0ff');
    cOk.set(css('--ok') || '#0e9f6e'); cBad.set(css('--bad') || '#d92d3a');
    okMat.color.copy(cOk); badMat.color.copy(cBad);
    sealMat.color.set(css('--seal-3d') || '#14325e');
    ring.material.color.set(css('--seal-ring-3d') || '#c9d6e8');
  }
  palette();
  new MutationObserver(palette).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
  matchMedia('(prefers-color-scheme: light)').addEventListener?.('change', palette);

  function size() {
    const w = host.clientWidth, h = host.clientHeight;
    renderer.setSize(w, h, false); camera.aspect = w / h;
    camera.position.z = w < 560 ? 19 : 15.5;
    camera.updateProjectionMatrix();
  }
  size(); new ResizeObserver(size).observe(host);

  const target = new Vector2(), now = new Vector2();
  window.addEventListener('pointermove', (e) => { target.set(e.clientX / innerWidth - 0.5, e.clientY / innerHeight - 0.5); }, { passive: true });

  const N = COLS * ROWS, STEP = 0.09;       // seconds between traced cells
  let t0 = performance.now(), visible = true, raf = 0;

  function frame(ms) {
    const t = reduce ? N * STEP + 1 : ((ms - t0) / 1000) % (N * STEP + 3.2);
    const traced = Math.min(N, Math.floor(t / STEP));
    for (let i = 0; i < N; i++) {
      const age = t - i * STEP;
      const on = i < traced;
      const up = on ? Math.max(0, 1 - Math.abs(age - 0.18) / 0.35) : 0;   // a quick lift as it is traced
      lift[i] = up;
      dummy.position.set(base[i].x, base[i].y, 0.08 + up * 0.28);
      dummy.updateMatrix(); cells.setMatrixAt(i, dummy.matrix);
      if (!on) tmp.copy(cCell);
      else if (up > 0.05) tmp.copy(cTrace);
      else tmp.copy(cCell).lerp(WRONG.has(i) ? cBad : cOk, 0.16);
      cells.setColorAt(i, tmp);
      const m = marks[i];
      m.visible = on && age > 0.12;
      if (m.visible) { const s = Math.min(1, (age - 0.12) / 0.18); m.scale.setScalar(0.6 + 0.4 * s); m.position.z = 0.13 + up * 0.28; }
    }
    cells.instanceMatrix.needsUpdate = true; cells.instanceColor.needsUpdate = true;
    const done = traced >= N ? Math.min(1, (t - N * STEP) / 0.6) : 0;
    seal.rotation.y = (reduce ? 0.5 : ms / 1000 * 0.6);
    seal.position.z = 1.9 + Math.sin(ms / 900) * (reduce ? 0 : 0.12) + done * 0.25;
    seal.scale.setScalar(0.85 + done * 0.15);
    now.lerp(target, 0.05);
    world.rotation.y = now.x * 0.35; world.rotation.x = now.y * 0.18;
    renderer.render(scene, camera);
    if (!reduce && visible) raf = requestAnimationFrame(frame);
  }
  new IntersectionObserver(([e]) => {
    const was = visible; visible = e.isIntersecting;
    if (visible && !was && !reduce) raf = requestAnimationFrame(frame);
    if (!visible) cancelAnimationFrame(raf);
  }).observe(host);
  raf = requestAnimationFrame(frame);
}

if (host) {
  // start after the page has drawn, so the 3D never slows the first paint
  if ('requestIdleCallback' in window) requestIdleCallback(start, { timeout: 1200 }); else setTimeout(start, 300);
}
