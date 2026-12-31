// A curtain hung along a wall segment (`from` → `to`), drawn as two pleated panels that
// slide apart as `position` goes from 0 (closed) to 1 (open).
import * as THREE from 'three';
import { cyl, shadows } from './kit.js';
import { roomRects } from '../config.js';

const PLEATS = 6;
const PLEAT_DEPTH = 0.052;
const PLEAT_SEGMENTS = 72;

function pleatedCloth(height) {
  const geo = new THREE.PlaneGeometry(1, height, PLEAT_SEGMENTS, 8);
  const pos = geo.attributes.position;
  for (let i = 0; i < pos.count; i++) {
    const u = pos.getX(i) + 0.5;
    pos.setZ(i, Math.sin(u * Math.PI * 2 * PLEATS) * PLEAT_DEPTH);
  }
  geo.translate(0.5, height / 2, 0);
  geo.computeVertexNormals();
  return geo;
}

export class CoverUnit {
  constructor(cfg, room) {
    this.cfg = cfg;
    this.id = cfg.id;
    this.hoverGoal = 0;

    const [x1, z1] = cfg.from;
    const [x2, z2] = cfg.to;
    const dx = x2 - x1;
    const dz = z2 - z1;
    const span = Math.hypot(dx, dz);
    const ux = dx / span;
    const uz = dz / span;
    const sill = cfg.sill ?? 0.1;
    const top = cfg.top ?? 2.3;
    const height = Math.max(0.4, top - sill);

    this.group = new THREE.Group();
    // Face the room the curtain belongs to, so the pleats catch the light from inside.
    let nx = dz / span;
    let nz = -dx / span;
    if (room) {
      // The middle of the block the curtain hangs on (an L-shaped room has several).
      const mx = (x1 + x2) / 2;
      const mz = (z1 + z2) / 2;
      const blocks = roomRects(room).map(([bx, bz, bw, bd]) => [bx + bw / 2, bz + bd / 2]);
      const near = blocks.reduce((a, b) => (Math.hypot(b[0] - mx, b[1] - mz) < Math.hypot(a[0] - mx, a[1] - mz) ? b : a));
      const toRoomX = near[0] - mx;
      const toRoomZ = near[1] - mz;
      if (nx * toRoomX + nz * toRoomZ < 0) { nx = -nx; nz = -nz; }
    }
    this.group.position.set(x1 + nx * 0.13, 0, z1 + nz * 0.13);
    this.group.rotation.y = Math.atan2(-dz, dx);

    const color = new THREE.Color(cfg.color || '#cdc2b2');
    const cloth = new THREE.MeshStandardMaterial({
      color,
      roughness: 0.94,
      metalness: 0,
      emissive: color.clone().multiplyScalar(0.16),
      emissiveIntensity: 1,
      side: THREE.DoubleSide,
    });
    const geo = pleatedCloth(height);
    this.half = span / 2 + 0.03;
    this.left = new THREE.Mesh(geo, cloth);
    this.left.position.y = sill;
    this.rightPivot = new THREE.Group();
    this.rightPivot.position.set(span, 0, 0);
    this.rightPivot.rotation.y = Math.PI;
    this.right = new THREE.Mesh(geo, cloth);
    this.right.position.y = sill;
    this.rightPivot.add(this.right);

    const railMat = new THREE.MeshStandardMaterial({ color: '#4a484d', roughness: 0.35, metalness: 0.55 });
    const rail = cyl(0.017, 0.017, span + 0.16, railMat, 12);
    rail.rotation.z = -Math.PI / 2;
    rail.position.set(-0.08, top + 0.055, 0);
    const bracket = (x) => {
      const m = cyl(0.035, 0.035, 0.035, railMat, 8);
      m.position.set(x, top + 0.055, 0);
      return m;
    };
    this.group.add(rail, bracket(-0.1), bracket(span + 0.1), this.left, this.rightPivot);
    shadows(this.group);

    this.hit = new THREE.Mesh(
      new THREE.BoxGeometry(span, top - sill + 0.2, 0.36),
      new THREE.MeshBasicMaterial({ visible: false }),
    );
    this.hit.position.set(span / 2, (sill + top) / 2, 0.12);
    this.hit.visible = false;
    this.hit.userData = { kind: 'cover', id: cfg.id };
    this.group.add(this.hit);

    this.span = span;
    this.top = top;
    this.position = 0;
    this.goal = 0;
    this.write();
  }

  anchor(v) {
    return v.set(this.span / 2, this.top - 0.15, 0.18).applyMatrix4(this.group.matrixWorld);
  }

  apply(state, { instant = false } = {}) {
    const raw = Number.isFinite(state?.position) ? state.position : +(Boolean(state?.on));
    this.goal = THREE.MathUtils.clamp(raw, 0, 1);
    if (instant) this.position = this.goal;
    this.write();
  }

  write() {
    const w = this.half * (1 - this.position * 0.83);
    this.left.scale.x = w;
    this.right.scale.x = w;
  }

  update(dt) {
    if (Math.abs(this.goal - this.position) < 0.002) {
      if (this.position === this.goal) return false;
      this.position = this.goal;
      this.write();
      return true;
    }
    this.position += (this.goal - this.position) * (1 - Math.exp(-dt * 5.5));
    this.write();
    return true;
  }
}
