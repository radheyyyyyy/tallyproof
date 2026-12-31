// Concept B, "Marked-up pages": a report page lies on the spreadsheets it came from. A scan line moves down the page
// and each figure gets its mark as it passes: green ticks pop up, the wrong one gets a red mark and a line down to
// the cell that disagrees. Pages fan apart as you scroll; the stack tilts toward the pointer.
import { Group, Mesh, MeshPhysicalMaterial, MeshBasicMaterial, PlaneGeometry, ExtrudeGeometry, Shape, TubeGeometry, CatmullRomCurve3,
  Vector3, DirectionalLight, AmbientLight, AdditiveBlending, DoubleSide, Color } from 'three';
import { run, canvasTex, SANS, rrect, span, ease } from './kit.js';

run((ctx) => {
  const { scene, camera, pointer, reduce } = ctx;
  camera.position.set(0, 0.4, 13.5); camera.lookAt(0, -0.2, 0);
  scene.add(new AmbientLight(0xffffff, 0.55));
  const key = new DirectionalLight(0xffffff, 1.9); key.position.set(-5, 7, 8); scene.add(key);
  const fill = new DirectionalLight(0xbcd2ff, 0.6); fill.position.set(6, -3, 4); scene.add(fill);

  const W = 4.4, H = W * 1.36, CW = 1024, CH = Math.round(1024 * 1.36);
  const L = (x, y) => new Vector3((x / CW - 0.5) * W, (0.5 - y / CH) * H, 0);
  // a page that isn't perfectly flat: a gentle lift at one corner
  function paperGeo(lift) {
    const g = new PlaneGeometry(W, H, 24, 32), p = g.attributes.position;
    for (let i = 0; i < p.count; i++) {
      const x = p.getX(i) / W + 0.5, y = p.getY(i) / H + 0.5;
      p.setZ(i, lift * Math.pow(Math.max(0, x + y - 1.2), 2) + 0.04 * Math.sin(x * 3.1) * Math.sin(y * 2.3));
    }
    g.computeVertexNormals(); return g;
  }
  const paperMat = (tex) => new MeshPhysicalMaterial({ map: tex, roughness: 0.82, sheen: 0.35, sheenRoughness: 0.8, side: DoubleSide });

  // the report page, with four figures in it
  const FIGS = [
    { x: 300, y: 470, w: 200, text: '$4.82M', ok: true },
    { x: 610, y: 700, w: 150, text: '12.4%', ok: true },
    { x: 380, y: 930, w: 160, text: '46.1%', ok: false },
    { x: 520, y: 1160, w: 110, text: '318', ok: true }
  ];
  const report = canvasTex(CW, CH, (g, w, h, c, lit) => {
    g.fillStyle = c.paper; g.fillRect(0, 0, w, h);
    g.fillStyle = c.ink; g.font = `700 54px ${SANS}`; g.fillText('Q3 board update', 90, 170);
    g.fillStyle = c.quiet; g.font = `500 28px ${SANS}`; g.fillText('Finance · page 2', 92, 222);
    g.fillStyle = c.rule; g.fillRect(90, 262, w - 180, 3);
    // lines of text as soft bars, with the figures set into them
    for (let y = 340; y < h - 120; y += 58) {
      const f = FIGS.find((q) => Math.abs(q.y - y - 22) < 30);
      const end = w - 90 - ((y * 37) % 160);
      g.fillStyle = c.rule; g.globalAlpha = 0.9;
      if (!f) { rrect(g, 90, y, end - 90, 22, 11); g.fill(); g.globalAlpha = 1; continue; }
      rrect(g, 90, y, f.x - 106, 22, 11); g.fill(); rrect(g, f.x + f.w + 16, y, end - f.x - f.w - 16, 22, 11); g.fill(); g.globalAlpha = 1;
      const on = lit && lit.has(f.text);
      if (on) { g.fillStyle = f.ok ? 'rgba(14,159,110,0.14)' : 'rgba(217,45,58,0.14)'; rrect(g, f.x - 8, y - 22, f.w + 16, 64, 12); g.fill(); }
      g.fillStyle = on ? (f.ok ? c.ok : c.bad) : c.ink; g.font = `700 50px ${SANS}`; g.fillText(f.text, f.x, y + 28);
      if (on && !f.ok) { g.strokeStyle = c.bad; g.lineWidth = 5; g.beginPath(); g.moveTo(f.x - 4, y + 12); g.lineTo(f.x + g.measureText(f.text).width + 4, y + 12); g.stroke(); }
    }
  });
  // the spreadsheets underneath
  const sheetTex = (seed, hot) => canvasTex(CW, CH, (g, w, h, c) => {
    g.fillStyle = c.paper; g.fillRect(0, 0, w, h);
    const cols = 6, rows = 22, cw = (w - 120) / cols, rh = (h - 200) / rows;
    g.fillStyle = c.cell; g.fillRect(60, 100, w - 120, rh);
    g.font = `500 26px ${SANS}`; g.textAlign = 'right'; g.textBaseline = 'middle'; let s = seed;
    for (let r = 0; r < rows; r++) for (let k = 0; k < cols; k++) {
      const x = 60 + k * cw, y = 100 + r * rh;
      g.strokeStyle = c.rule; g.lineWidth = 2; g.strokeRect(x, y, cw, rh);
      if (!r) continue;
      if (hot && r === hot[0] && k === hot[1]) { g.fillStyle = 'rgba(217,45,58,0.16)'; g.fillRect(x + 2, y + 2, cw - 4, rh - 4); }
      s = (s * 16807) % 2147483647; g.fillStyle = hot && r === hot[0] && k === hot[1] ? c.bad : c.slate;
      g.fillText(hot && r === hot[0] && k === hot[1] ? '41.8%' : (s % 90000 / 10).toFixed(1), x + cw - 16, y + rh / 2);
    }
  });
  const HOT = [9, 3];
  const sheetA = sheetTex(11, HOT), sheetB = sheetTex(29, null);

  const stack = new Group(); scene.add(stack);
  stack.rotation.set(-0.62, 0.18, 0.1); stack.position.set(0.2, -0.3, 0);
  const pB = new Mesh(paperGeo(0.3), paperMat(sheetB.tex)); stack.add(pB);
  const pA = new Mesh(paperGeo(0.5), paperMat(sheetA.tex)); stack.add(pA);
  const pR = new Mesh(paperGeo(0.9), paperMat(report.tex)); stack.add(pR);

  // a soft shadow under the stack
  const shadowTex = canvasTex(256, 256, (g, w, h) => {
    const gr = g.createRadialGradient(w / 2, h / 2, 10, w / 2, h / 2, w / 2);
    gr.addColorStop(0, 'rgba(11,31,58,0.30)'); gr.addColorStop(1, 'rgba(11,31,58,0)'); g.fillStyle = gr; g.fillRect(0, 0, w, h);
  });
  const shadow = new Mesh(new PlaneGeometry(W * 1.9, H * 1.5), new MeshBasicMaterial({ map: shadowTex.tex, transparent: true, depthWrite: false }));
  shadow.position.z = -0.35; stack.add(shadow);

  // the scan line
  const beamTex = canvasTex(64, 256, (g, w, h) => {
    const gr = g.createLinearGradient(0, 0, 0, h); gr.addColorStop(0, 'rgba(43,108,255,0)'); gr.addColorStop(0.5, 'rgba(43,108,255,0.85)'); gr.addColorStop(1, 'rgba(43,108,255,0)');
    g.fillStyle = gr; g.fillRect(0, 0, w, h);
  });
  const beam = new Mesh(new PlaneGeometry(W * 1.04, 0.5), new MeshBasicMaterial({ map: beamTex.tex, transparent: true, blending: AdditiveBlending, depthWrite: false, toneMapped: false }));
  stack.add(beam);

  // the marks: glossy rounded badges with a tick or a cross, standing off the page
  function badgeGeo(size) {
    const r = size * 0.28, s = size / 2, sh = new Shape();
    sh.moveTo(-s + r, -s); sh.lineTo(s - r, -s); sh.quadraticCurveTo(s, -s, s, -s + r); sh.lineTo(s, s - r); sh.quadraticCurveTo(s, s, s - r, s);
    sh.lineTo(-s + r, s); sh.quadraticCurveTo(-s, s, -s, s - r); sh.lineTo(-s, -s + r); sh.quadraticCurveTo(-s, -s, -s + r, -s);
    return new ExtrudeGeometry(sh, { depth: size * 0.18, bevelEnabled: true, bevelThickness: size * 0.08, bevelSize: size * 0.07, bevelSegments: 6, curveSegments: 10 });
  }
  const white = new MeshPhysicalMaterial({ color: 0xffffff, roughness: 0.25, clearcoat: 1 });
  const badges = FIGS.map((f) => {
    const g = new Group(), size = 0.48;
    const mat = new MeshPhysicalMaterial({ roughness: 0.18, clearcoat: 1, clearcoatRoughness: 0.08 });
    g.add(new Mesh(badgeGeo(size), mat));
    const pts = f.ok ? [[-0.15, 0.0], [-0.04, -0.11], [0.17, 0.12]] : [[-0.12, 0.12], [0.12, -0.12]];
    const glyph = (a) => new Mesh(new TubeGeometry(new CatmullRomCurve3(a.map(([x, y]) => new Vector3(x, y, size * 0.27)), false, 'catmullrom', 0), 32, 0.035, 10, false), white);
    g.add(glyph(pts)); if (!f.ok) g.add(glyph([[0.12, 0.12], [-0.12, -0.12]]));
    const at = L(f.x + f.w + 60, f.y - 12); g.position.set(at.x, at.y, 0.25); g.scale.setScalar(0.001);
    stack.add(g); return { g, mat, f, y: f.y / CH };
  });
  // the line from the wrong figure down to the cell that disagrees
  const wrong = FIGS[2];
  const from = L(wrong.x + wrong.w / 2, wrong.y + 30), to = L(60 + (HOT[1] + 0.5) * ((CW - 120) / 6), 100 + (HOT[0] + 0.5) * ((CH - 200) / 22));
  const traceMat = new MeshBasicMaterial({ toneMapped: false, transparent: true });
  let trace = null;
  function buildTrace(gap) {
    if (trace) { stack.remove(trace); trace.geometry.dispose(); }
    const a = from.clone().setZ(0.08), b = to.clone().setZ(pA.position.z + 0.06), mid = a.clone().lerp(b, 0.5).add(new Vector3(0.9, 0.2, 0.9 + gap));
    trace = new Mesh(new TubeGeometry(new CatmullRomCurve3([a, mid, b]), 90, 0.028, 8, false), traceMat); stack.add(trace);
  }

  let lastGap = -1;
  const theme = (c) => {
    sheetA.paint(c); sheetB.paint(c); report.paint(c, lit); traceMat.color.set(c.bad);
    badges.forEach((b) => b.mat.color.set(b.f.ok ? c.ok : c.bad)); white.color.set('#ffffff');
  };
  let lit = new Set(), litKey = '';
  theme(ctx.c);

  const LOOP = 8.5;
  return {
    stillAt: 6.2, theme,
    resize(w, h) { camera.position.z = w / h < 1 ? 17 : 13.5; },
    frame(t) {
      const c = reduce ? 6.2 : t % LOOP;
      const fan = ctx.scroll;
      const gap = 0.55 + fan * 1.4;
      pR.position.z = gap; pA.position.z = gap * 0.45; pB.position.z = 0;
      pA.position.x = -0.55 - fan * 0.8; pA.position.y = 0.18; pA.rotation.z = 0.05 + fan * 0.05; pB.position.x = -1.1 - fan * 1.6; pB.position.y = 0.36; pB.rotation.z = 0.1 + fan * 0.1;
      if (Math.abs(gap - lastGap) > 0.01) { buildTrace(gap); lastGap = gap; }
      const scan = span(c, 0.6, 4.6);                       // 0 to 1 down the page
      const out = span(c, 7.4, 8.3);
      beam.position.set(0, (0.5 - (0.08 + scan * 0.84)) * H, gap + 0.06);
      beam.material.opacity = (scan > 0 && scan < 1 ? 1 : 0) * (1 - out);
      const now = new Set();
      badges.forEach((b) => {
        const k = Math.max(0, Math.min(1, (scan - b.y + 0.06) * 6));
        const pop = k <= 0 ? 0 : 1 + Math.sin(k * Math.PI) * 0.25 * (1 - k) + (k < 1 ? (k - 1) * 0.6 : 0);
        b.g.scale.setScalar(Math.max(0.001, pop * (1 - out)));
        b.g.position.z = gap + 0.28 + Math.sin(t * 2 + b.y * 9) * 0.03;
        b.g.rotation.set(0, Math.sin(t * 1.3 + b.y * 7) * 0.15, 0);
        if (k > 0.2 && out < 0.5) now.add(b.f.text);
      });
      const key2 = [...now].join(); if (key2 !== litKey) { litKey = key2; lit = now; report.paint(ctx.c, lit); }
      const tr = span(c, 3.2, 4.2) * (1 - out);
      trace.geometry.setDrawRange(0, Math.floor(trace.geometry.index.count * tr / 3) * 3);
      stack.rotation.set(-0.62 - pointer.sy * 0.12, 0.18 + pointer.sx * 0.22 + Math.sin(t * 0.3) * 0.04 * (reduce ? 0 : 1), 0.1);
      stack.position.y = -0.3 + Math.sin(t * 0.7) * 0.06 * (reduce ? 0 : 1);
    }
  };
});
