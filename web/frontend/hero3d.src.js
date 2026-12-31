// The 3D scene in the landing page's first screen: "a figure, traced to its cells".
// A glass card holds a figure from a report. A line draws itself from the card down into a field of glossy cells,
// the cells it came from light up, and the card turns to what the sheet really says. Then it settles and repeats.
// Built with three.js (MIT) following the Three.js Skills guides (materials, lighting, performance), bundled and
// minified into static/hero3d.js by web/frontend/build.sh. Still frame for reduced motion; picture if no WebGL.
import {
  WebGLRenderer, Scene, PerspectiveCamera, Group, Mesh, InstancedMesh, Object3D, Color, PMREMGenerator,
  MeshPhysicalMaterial, MeshBasicMaterial, PlaneGeometry, CanvasTexture, SRGBColorSpace, NeutralToneMapping,
  CatmullRomCurve3, TubeGeometry, Vector3, DirectionalLight, AmbientLight
} from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';

const host = document.getElementById('hero3d');
const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
const css = (n) => getComputedStyle(document.documentElement).getPropertyValue(n).trim();
const ease = (x) => x <= 0 ? 0 : x >= 1 ? 1 : x * x * (3 - 2 * x);
const span = (t, a, b) => ease((t - a) / (b - a));

function start() {
  let renderer;
  try { renderer = new WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'low-power' }); }
  catch (e) { return; }
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.75));
  renderer.outputColorSpace = SRGBColorSpace;
  renderer.toneMapping = NeutralToneMapping;
  host.appendChild(renderer.domElement);

  const scene = new Scene();
  const pmrem = new PMREMGenerator(renderer);
  scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
  pmrem.dispose();
  scene.add(new AmbientLight(0xffffff, 0.35));
  const key = new DirectionalLight(0xffffff, 1.4); key.position.set(-3, 6, 5); scene.add(key);

  const camera = new PerspectiveCamera(30, 1, 0.1, 100);
  camera.position.set(0, 3.2, 13);
  camera.lookAt(0, 0, 0);
  const world = new Group(); scene.add(world);

  // the field of cells: one instanced mesh, one draw call
  const COLS = 6, ROWS = 5, S = 0.86, GAP = 0.16, P = S + GAP;
  const field = new Group(); world.add(field);
  field.position.set(0, -1.75, 0);
  field.rotation.set(-1.0, 0, -0.55);
  const cellMat = new MeshPhysicalMaterial({ roughness: 0.28, metalness: 0.15, clearcoat: 1, clearcoatRoughness: 0.12 });
  const cells = new InstancedMesh(new RoundedBoxGeometry(S, S, 0.34, 4, 0.12), cellMat, COLS * ROWS);
  field.add(cells);
  const at = [];
  for (let r = 0; r < ROWS; r++) for (let c = 0; c < COLS; c++) at.push(new Vector3((c - (COLS - 1) / 2) * P, ((ROWS - 1) / 2 - r) * P, 0));
  const SOURCES = [1 * COLS + 4, 3 * COLS + 1];          // the two cells the figure came from
  const dummy = new Object3D(), tint = new Color(), base = new Color(), glow = new Color();

  // the glass card with the figure on it
  const card = new Group(); world.add(card);
  card.position.set(0.1, 1.95, 1.2);
  const cardMat = new MeshPhysicalMaterial({ roughness: 0.45, clearcoat: 0.7, clearcoatRoughness: 0.2 });
  const slab = new Mesh(new RoundedBoxGeometry(3.7, 2.05, 0.14, 5, 0.16), cardMat);
  card.add(slab);
  const cvs = document.createElement('canvas'); cvs.width = 740; cvs.height = 410;
  const tex = new CanvasTexture(cvs); tex.colorSpace = SRGBColorSpace; tex.anisotropy = 4;
  const face = new Mesh(new PlaneGeometry(3.5, 1.94), new MeshBasicMaterial({ map: tex, transparent: true, toneMapped: false }));
  face.position.z = 0.075; card.add(face);

  // the trace lines from the card into the two cells
  field.updateMatrixWorld(true);
  const lineMat = new MeshBasicMaterial({ toneMapped: false, transparent: true });
  const traces = SOURCES.map((i, k) => {
    const end = field.localToWorld(at[i].clone().setZ(0.2));
    const startP = new Vector3(card.position.x + (k ? -0.55 : 0.55), card.position.y - 1.02, card.position.z);
    const mid = startP.clone().lerp(end, 0.5).add(new Vector3(k ? -0.9 : 0.9, 0.35, 0.6));
    const m = new Mesh(new TubeGeometry(new CatmullRomCurve3([startP, mid, end]), 80, 0.035, 8, false), lineMat);
    world.add(m);
    return m;
  });

  let colors = {}, lastPhase = -1;
  function readColors() {
    colors = {
      cell: css('--cell-3d') || '#12294a', paper: css('--paper-3d') || '#ffffff', ok: css('--tick') || '#0e9f6e', bad: css('--pencil') || '#d92d3a',
      ink: css('--ink') || '#0b1f3a', slate: css('--slate') || '#4a5b72', trace: css('--trace-line') || '#2b6cff'
    };
    base.set(colors.cell); glow.set(colors.ok); lineMat.color.set(colors.trace); cardMat.color.set(colors.paper);
    lastPhase = -1;
  }
  function drawCard(phase) {                              // 0 = the report's figure, 1 = checked against the sheet
    if (phase === lastPhase) return; lastPhase = phase;
    const g = cvs.getContext('2d'); g.clearRect(0, 0, cvs.width, cvs.height);
    const sans = '"Mona Sans", "Plex", -apple-system, "Segoe UI", sans-serif';
    g.fillStyle = colors.slate; g.font = `500 34px ${sans}`;
    g.fillText(phase ? 'Gross margin, from the sheet' : 'Gross margin, from the report', 44, 76);
    g.font = `700 150px ${sans}`;
    if (!phase) { g.fillStyle = colors.ink; g.fillText('46.1%', 40, 250); }
    else {
      g.fillStyle = colors.bad; g.fillText('41.8%', 40, 250);
      g.font = `600 34px ${sans}`; g.fillStyle = colors.slate;
      const label = 'The report says 46.1%'; g.fillText(label, 46, 330);
      const w = g.measureText(label).width, w2 = g.measureText('The report says ').width;
      g.strokeStyle = colors.bad; g.lineWidth = 4; g.beginPath(); g.moveTo(46 + w2, 318); g.lineTo(46 + w, 318); g.stroke();
    }
    tex.needsUpdate = true;
  }

  // motion
  const LOOP = 9;
  let px = 0, py = 0, tx = 0, ty = 0;
  host.addEventListener('pointermove', (e) => {
    const r = host.getBoundingClientRect();
    tx = (e.clientX - r.left) / r.width - 0.5; ty = (e.clientY - r.top) / r.height - 0.5;
  });
  host.addEventListener('pointerleave', () => { tx = 0; ty = 0; });

  function frame(time) {
    const t = time % LOOP;
    const draw = span(t, 1.2, 3.0) * (1 - span(t, 7.6, 8.6));
    const light = span(t, 2.7, 3.3) * (1 - span(t, 7.4, 8.4));
    traces.forEach((m) => m.geometry.setDrawRange(0, Math.floor(m.geometry.index.count * draw / 6) * 6));
    lineMat.opacity = 0.3 + 0.7 * draw;
    drawCard(t > 3.4 && t < 8.1 ? 1 : 0);
    for (let i = 0; i < at.length; i++) {
      const src = SOURCES.includes(i);
      const wave = reduce ? 0 : Math.sin(time * 1.2 + at[i].x * 0.9 + at[i].y * 0.6) * 0.05;
      dummy.position.set(at[i].x, at[i].y, wave + (src ? 0.32 * light : 0));
      dummy.updateMatrix(); cells.setMatrixAt(i, dummy.matrix);
      tint.copy(base); if (src) tint.lerp(glow, light);
      cells.setColorAt(i, tint);
    }
    cells.instanceMatrix.needsUpdate = true; cells.instanceColor.needsUpdate = true;
    px += (tx - px) * 0.06; py += (ty - py) * 0.06;
    card.position.y = 1.95 + (reduce ? 0 : Math.sin(time * 0.9) * 0.08);
    card.rotation.set(-0.08 + py * 0.12, -0.18 + px * 0.3, 0.02);
    world.rotation.set(py * 0.06, px * 0.12, 0);
    renderer.render(scene, camera);
  }

  function size() {
    const w = host.clientWidth, h = host.clientHeight; if (!w || !h) return;
    renderer.setSize(w, h, false); camera.aspect = w / h;
    camera.position.z = w / h < 1 ? 15.5 : 13;
    camera.updateProjectionMatrix();
  }
  new ResizeObserver(size).observe(host); size();
  readColors();
  if (document.fonts && document.fonts.ready) document.fonts.ready.then(() => { lastPhase = -1; });

  if (reduce) {
    const still = () => { readColors(); frame(4.6); };
    still(); host.classList.add('live');
    new MutationObserver(still).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    return;
  }
  new MutationObserver(readColors).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
  let running = false; const t0 = performance.now();
  const loop = (now) => frame((now - t0) / 1000);
  new IntersectionObserver(([e]) => {
    if (e.isIntersecting && !running) { running = true; renderer.setAnimationLoop(loop); }
    else if (!e.isIntersecting && running) { running = false; renderer.setAnimationLoop(null); }
  }).observe(host);
  frame(0); host.classList.add('live');
}

if (host) (window.requestIdleCallback || ((f) => setTimeout(f, 200)))(start);
