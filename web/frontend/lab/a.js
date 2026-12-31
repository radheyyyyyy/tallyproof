// Concept A, "Glass mark": Tickfig's own mark, the traced t and its green square, as thick glass that bends a
// spreadsheet behind it. Figures float round it; the wrong one turns over to show what the sheet says.
import { Group, Mesh, MeshPhysicalMaterial, MeshStandardMaterial, MeshBasicMaterial, PlaneGeometry, TubeGeometry, SphereGeometry,
  CurvePath, LineCurve3, CubicBezierCurve3, Vector3, DirectionalLight, AmbientLight, Color } from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { run, canvasTex, SANS, rrect, span } from './kit.js';

run((ctx) => {
  const { scene, camera, renderer, pointer, reduce } = ctx;
  if ('transmissionResolutionScale' in renderer) renderer.transmissionResolutionScale = ctx.phone ? 0.5 : 0.75;
  camera.position.set(0, 0, 16.5);
  scene.add(new AmbientLight(0xffffff, 0.25));
  const key = new DirectionalLight(0xffffff, 2.2); key.position.set(-4, 6, 6); scene.add(key);
  const rim = new DirectionalLight(0x9fc0ff, 1.4); rim.position.set(5, -2, -4); scene.add(rim);

  // the spreadsheet behind, seen through the glass
  const GRID_W = 2048, GRID_H = 1280;
  const sheet = canvasTex(GRID_W, GRID_H, (g, w, h, c) => {
    g.fillStyle = c.bg; g.fillRect(0, 0, w, h);
    const cols = 9, rows = 14, cw = w / cols, rh = h / rows;
    g.font = `500 34px ${SANS}`; g.textAlign = 'right'; g.textBaseline = 'middle';
    let seed = 7; const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
    for (let r = 0; r < rows; r++) for (let k = 0; k < cols; k++) {
      const x = k * cw, y = r * rh;
      g.strokeStyle = c.rule; g.lineWidth = 2; g.strokeRect(x, y, cw, rh);
      if (r === 0) { g.fillStyle = c.cell; g.fillRect(x + 1, y + 1, cw - 2, rh - 2); continue; }
      const v = k === 0 ? 'Q' + (1 + (r % 4)) : (rnd() * 9000 + 100).toFixed(k % 3 ? 0 : 2);
      g.fillStyle = (r === 5 && k === 4) ? c.ok : (r === 9 && k === 6) ? c.bad : c.slate;
      if ((r === 5 && k === 4) || (r === 9 && k === 6)) { g.globalAlpha = 0.16; g.fillRect(x + 2, y + 2, cw - 4, rh - 4); g.globalAlpha = 1; }
      g.fillText(Number(v) ? Number(v).toLocaleString('en-US') : v, x + cw - 22, y + rh / 2);
    }
    // fade the grid out well inside the edges, so it never shows a hard border against the page
    const fade = g.createRadialGradient(w / 2, h / 2, h * 0.12, w / 2, h / 2, h * 0.58);
    const bgT = c.bg.length === 7 ? c.bg + '00' : 'rgba(0,0,0,0)';
    fade.addColorStop(0, bgT); fade.addColorStop(0.55, c.bg + 'b0'); fade.addColorStop(1, c.bg);
    g.fillStyle = fade; g.fillRect(0, 0, w, h);
    g.fillStyle = fade; g.fillRect(0, 0, w, h);
  });
  const back = new Mesh(new PlaneGeometry(30, 18.75), new MeshBasicMaterial({ map: sheet.tex, toneMapped: false }));
  back.position.set(0, 0, -4.5); back.rotation.x = -0.12; scene.add(back);

  // the mark, from the logo's own path (256-unit box): stem, curve, foot, and the cross bar
  const s = 1 / 36, P = (x, y) => new Vector3((x - 128) * s, (128 - y) * s, 0);
  const R = 17 * s, K = 0.5523 * 44;
  const stem = new CurvePath();
  stem.add(new LineCurve3(P(106, 30), P(106, 154)));
  stem.add(new CubicBezierCurve3(P(106, 154), P(106, 154 + K), P(150 - K, 198), P(150, 198)));
  stem.add(new LineCurve3(P(150, 198), P(156, 198)));
  const bar = new CurvePath(); bar.add(new LineCurve3(P(60, 86), P(170, 86)));
  const glass = new MeshPhysicalMaterial({
    color: 0xffffff, metalness: 0, roughness: 0.04, transmission: 1, thickness: 1.4, ior: 1.52,
    dispersion: ctx.phone ? 0 : 3.5, iridescence: 0.35, iridescenceIOR: 1.25, iridescenceThicknessMaximum: 380,
    clearcoat: 1, clearcoatRoughness: 0.04, specularIntensity: 1, envMapIntensity: 1.25, attenuationColor: new Color('#dbe8ff'), attenuationDistance: 6
  });
  const mark = new Group(); scene.add(mark);
  const seg = ctx.phone ? 96 : 220;
  mark.add(new Mesh(new TubeGeometry(stem, seg, R, ctx.phone ? 24 : 48, false), glass));
  mark.add(new Mesh(new TubeGeometry(bar, 64, R, ctx.phone ? 24 : 48, false), glass));
  const cap = new SphereGeometry(R, ctx.phone ? 24 : 48, ctx.phone ? 16 : 32);
  for (const p of [P(106, 30), P(156, 198), P(60, 86), P(170, 86)]) { const m = new Mesh(cap, glass); m.position.copy(p); mark.add(m); }
  const jade = new MeshPhysicalMaterial({ color: 0x8ff0c4, metalness: 0, roughness: 0.08, transmission: 1, thickness: 1.6, ior: 1.6,
    attenuationColor: new Color('#0e9f6e'), attenuationDistance: 0.55, clearcoat: 1, clearcoatRoughness: 0.05, emissive: new Color('#0e9f6e'), emissiveIntensity: 0.08 });
  const square = new Mesh(new RoundedBoxGeometry(52 * s, 52 * s, 30 * s, 6, 10 * s), jade);
  square.position.copy(P(204, 198)); mark.add(square);
  mark.position.set(0.15, 0.1, 0); mark.scale.setScalar(1.08);

  // floating figures: paper chips with a number, a mark and a short label
  const chips = [];
  function chip(text, label, kind, pos, flipText) {
    const W = 2.6, H = 1.1, grp = new Group(); grp.position.copy(pos); scene.add(grp);
    const slab = new Mesh(new RoundedBoxGeometry(W, H, 0.12, 6, 0.18), new MeshStandardMaterial({ roughness: 0.55 }));
    grp.add(slab);
    const faces = [text, flipText || text].map((t, i) => {
      const k = i ? 'bad2' : kind;
      const ct = canvasTex(520, 220, (g, w, h, c) => {
        const col = k === 'ok' ? c.ok : c.bad;
        g.fillStyle = col; rrect(g, 28, 70, 80, 80, 22); g.fill();
        g.strokeStyle = '#fff'; g.lineWidth = 10; g.lineCap = 'round'; g.lineJoin = 'round'; g.beginPath();
        if (k === 'ok') { g.moveTo(48, 112); g.lineTo(62, 126); g.lineTo(90, 96); }
        else if (k === 'bad2') { g.moveTo(46, 110); g.lineTo(90, 110); g.moveTo(74, 94); g.lineTo(90, 110); g.lineTo(74, 126); }
        else { g.moveTo(52, 94); g.lineTo(84, 126); g.moveTo(84, 94); g.lineTo(52, 126); }
        g.stroke();
        g.fillStyle = c.quiet; g.font = `500 30px ${SANS}`; g.fillText(i ? 'the sheet says' : label, 132, 86);
        g.fillStyle = i ? c.bad : c.ink; g.font = `700 66px ${SANS}`; g.fillText(t, 130, 156);
        if (k === 'bad') { const tw = g.measureText(t).width; g.strokeStyle = c.bad; g.lineWidth = 6; g.beginPath(); g.moveTo(128, 136); g.lineTo(134 + tw, 136); g.stroke(); }
      });
      const face = new Mesh(new PlaneGeometry(W * 0.94, H * 0.9), new MeshBasicMaterial({ map: ct.tex, transparent: true, toneMapped: false }));
      face.position.z = i ? -0.065 : 0.065; if (i) face.rotation.y = Math.PI; grp.add(face);
      return ct;
    });
    const it = { grp, slab, faces, pos: pos.clone(), phase: Math.random() * 6, flips: !!flipText };
    chips.push(it); return it;
  }
  chip('46.1%', 'Gross margin', 'bad', new Vector3(-3.7, 2.6, 1.6), '41.8%');
  chip('$4.82M', 'Revenue', 'ok', new Vector3(3.8, 2.9, -0.4));
  chip('12.4%', 'Growth', 'ok', new Vector3(3.6, -2.6, 1.6));
  chip('318', 'New accounts', 'ok', new Vector3(-3.7, -2.9, -0.2));

  const theme = (c) => {
    sheet.paint(c); for (const ch of chips) { ch.slab.material.color.set(c.paper); ch.faces.forEach((f) => f.paint(c)); }
    rim.color.set(c.dark ? '#5d7fc0' : '#9fc0ff'); key.intensity = c.dark ? 1.6 : 2.2;
  };
  theme(ctx.c);

  return {
    stillAt: 2.2, theme,
    resize(w, h) { const narrow = w / h < 1; camera.position.z = narrow ? 20 : 16.5; for (const ch of chips) ch.grp.visible = !narrow || ch.flips || ch.pos.y < 0; },
    frame(t) {
      const sp = reduce ? 0 : 1;
      mark.rotation.y = Math.sin(t * 0.35) * 0.45 * sp + pointer.sx * 0.5 + ctx.scroll * 1.2;
      mark.rotation.x = -0.08 + Math.sin(t * 0.27) * 0.08 * sp - pointer.sy * 0.25;
      mark.position.y = 0.1 + Math.sin(t * 0.8) * 0.12 * sp;
      scene.environmentRotation.y = t * 0.15 * sp;
      for (const ch of chips) {
        ch.grp.position.y = ch.pos.y + Math.sin(t * 0.9 + ch.phase) * 0.14 * sp;
        let ry = -ch.pos.x * 0.06 + pointer.sx * 0.15;
        if (ch.flips) { const c = t % 7; ry += Math.PI * (span(c, 2.2, 3.0) - span(c, 6.0, 6.8)); }
        ch.grp.rotation.set(-pointer.sy * 0.1 + Math.sin(t * 0.6 + ch.phase) * 0.05 * sp, ry, Math.sin(t * 0.5 + ch.phase) * 0.04 * sp);
      }
      back.position.x = -pointer.sx * 0.4; back.position.y = -pointer.sy * 0.25;
    }
  };
}, { envBlur: 0.02 });
