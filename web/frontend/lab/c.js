// Concept C, "The checking lens": figures from a report circle a glass lens with a green tick inside. Each figure is
// checked as it passes in front of the lens: it lights up green, or red with what the sheet says. Pointer tilts the
// ring; scrolling turns it faster.
import { Group, Mesh, MeshPhysicalMaterial, MeshStandardMaterial, MeshBasicMaterial, PlaneGeometry, SphereGeometry, ExtrudeGeometry, Shape,
  TorusGeometry, Vector3, DirectionalLight, AmbientLight, Color } from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { run, canvasTex, SANS, rrect, damp } from './kit.js';

run((ctx) => {
  const { scene, camera, renderer, pointer, reduce } = ctx;
  if ('transmissionResolutionScale' in renderer) renderer.transmissionResolutionScale = ctx.phone ? 0.5 : 0.8;
  camera.position.set(0, 1.2, 15); camera.lookAt(0, 0, 0);
  scene.add(new AmbientLight(0xffffff, 0.35));
  const key = new DirectionalLight(0xffffff, 2.0); key.position.set(-5, 8, 6); scene.add(key);
  const rim = new DirectionalLight(0x8fb4ff, 1.2); rim.position.set(6, -3, -5); scene.add(rim);

  // the lens
  const lens = new Mesh(new SphereGeometry(2.25, ctx.phone ? 48 : 96, ctx.phone ? 32 : 64), new MeshPhysicalMaterial({
    color: 0xffffff, roughness: 0.03, transmission: 1, thickness: 2.2, ior: 1.45, dispersion: ctx.phone ? 0 : 2.5,
    iridescence: 0.25, iridescenceThicknessMaximum: 420, clearcoat: 1, clearcoatRoughness: 0.03, attenuationColor: new Color('#e3eeff'), attenuationDistance: 8
  }));
  scene.add(lens);
  // the tick inside it, in green glass
  const tickShape = new Shape();
  tickShape.moveTo(-1.0, 0.05); tickShape.lineTo(-0.62, 0.43); tickShape.lineTo(-0.3, 0.1); tickShape.lineTo(0.62, 1.02); tickShape.lineTo(1.0, 0.64); tickShape.lineTo(-0.3, -0.66); tickShape.lineTo(-1.0, 0.05);
  const tick = new Mesh(new ExtrudeGeometry(tickShape, { depth: 0.36, bevelEnabled: true, bevelThickness: 0.12, bevelSize: 0.1, bevelSegments: 8 }),
    new MeshPhysicalMaterial({ color: 0x7fe8b9, roughness: 0.1, transmission: 0.6, thickness: 1, ior: 1.5, clearcoat: 1, emissive: new Color('#0e9f6e'), emissiveIntensity: 0.25 }));
  tick.geometry.center(); tick.scale.setScalar(1.15); scene.add(tick);
  // a thin halo ring that the figures ride on
  const ringGroup = new Group(); scene.add(ringGroup); ringGroup.rotation.set(-0.38, 0, 0.12);
  const halo = new Mesh(new TorusGeometry(4.6, 0.012, 8, 220), new MeshBasicMaterial({ transparent: true, opacity: 0.35, toneMapped: false }));
  halo.rotation.x = Math.PI / 2; ringGroup.add(halo);

  // the figures: number tiles round the ring
  const VALUES = [['$4.82M', 1], ['12.4%', 1], ['46.1%', 0, '41.8%'], ['318', 1], ['2.3%', 1], ['$15,081', 1], ['61%', 0, '16%'], ['$165.72', 1],
                  ['5.3%', 1], ['658', 1], ['19%', 0, '13%'], ['$845', 1], ['1,240', 1], ['$28.17', 0, '$22.91']];
  const N = ctx.phone ? 10 : VALUES.length;
  const tiles = [];
  for (let i = 0; i < N; i++) {
    const [txt, ok, sheet] = VALUES[i];
    const grp = new Group(); ringGroup.add(grp);
    const slab = new Mesh(new RoundedBoxGeometry(1.9, 0.86, 0.1, 5, 0.16), new MeshStandardMaterial({ roughness: 0.5 }));
    grp.add(slab);
    const ct = canvasTex(400, 180, (g, w, h, c, state) => {
      const col = state === 1 ? (ok ? c.ok : c.bad) : c.ink;
      if (state === 1) { g.fillStyle = ok ? 'rgba(14,159,110,0.12)' : 'rgba(217,45,58,0.12)'; rrect(g, 0, 0, w, h, 34); g.fill(); }
      g.textAlign = 'center'; g.textBaseline = 'middle';
      g.fillStyle = col; g.font = `700 ${state === 1 && !ok ? 60 : 72}px ${SANS}`;
      g.fillText(txt, w / 2, state === 1 && !ok ? 66 : 92);
      if (state === 1 && !ok) {
        const tw = g.measureText(txt).width; g.strokeStyle = c.bad; g.lineWidth = 6; g.beginPath(); g.moveTo(w / 2 - tw / 2 - 4, 66); g.lineTo(w / 2 + tw / 2 + 4, 66); g.stroke();
        g.font = `600 34px ${SANS}`; g.fillText('sheet: ' + sheet, w / 2, 134);
      }
    });
    const face = new Mesh(new PlaneGeometry(1.8, 0.81), new MeshBasicMaterial({ map: ct.tex, transparent: true, toneMapped: false }));
    face.position.z = 0.056; grp.add(face);
    tiles.push({ grp, slab, ct, a0: (i / N) * Math.PI * 2, state: -1, lit: 0 });
  }

  const theme = (c) => {
    for (const t of tiles) { t.slab.material.color.set(c.paper); t.ct.paint(c, t.state === 1 ? 1 : 0); }
    halo.material.color.set(c.trace); rim.color.set(c.dark ? '#5d7fc0' : '#8fb4ff');
  };
  theme(ctx.c);

  let spin = 0;
  return {
    stillAt: 3, theme,
    resize(w, h) { camera.position.z = w / h < 1 ? 20 : 15; },
    frame(t, dt) {
      const sp = reduce ? 0 : 1;
      spin += (0.16 + ctx.scroll * 0.6) * (dt || 0) * sp;
      ringGroup.rotation.x = -0.38 - pointer.sy * 0.2; ringGroup.rotation.z = 0.12 + pointer.sx * 0.15;
      for (const tl of tiles) {
        const a = tl.a0 + spin + (reduce ? 0.3 : 0);
        tl.grp.position.set(Math.sin(a) * 4.6, 0, Math.cos(a) * 4.6);
        tl.grp.lookAt(tl.grp.position.clone().multiplyScalar(2).applyMatrix4(ringGroup.matrixWorld).sub(new Vector3()).length() ? camera.position.clone().applyMatrix4(ringGroup.matrixWorld.clone().invert()) : camera.position);
        // checked as it passes in front of the lens; the mark fades as it goes round the back
        const front = Math.cos(a);                     // 1 = nearest the viewer
        const want = front > 0.55 ? 1 : front < -0.3 ? 0 : tl.state === 1 ? 1 : 0;
        if (want !== tl.state) { tl.state = want; tl.ct.paint(ctx.c, want); }
        tl.lit = damp(tl.lit, want, 6, dt || 0.016);
        tl.grp.scale.setScalar(1 + tl.lit * 0.12);
      }
      lens.rotation.y = t * 0.1 * sp; tick.rotation.y = Math.sin(t * 0.6) * 0.5 * sp + pointer.sx * 0.4; tick.rotation.x = -pointer.sy * 0.25;
      tick.position.y = Math.sin(t * 0.9) * 0.08 * sp;
      scene.environmentRotation.y = t * 0.12 * sp;
    }
  };
}, { envBlur: 0.02 });
