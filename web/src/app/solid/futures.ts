import { Color, InstancedMesh, MeshBasicMaterial, MeshPhysicalMaterial, OctahedronGeometry, Quaternion, Vector3 } from 'three';
import { halfCrystal, near, solidMaterial } from '../three/solids';
import { Frame, Show, put } from './show';

const SIDE = 10;
const GAP = 1.25;
const X = new Vector3(1, 0, 0);

/** A chance as a hundred crystals. As many are broken open as the chance has percent. */
export class Futures extends Show<number> {
  private readonly open = new Float32Array(SIDE * SIDE);
  private wanted = 0;
  private grown = 0;
  private readonly upper = this.mesh(new InstancedMesh(halfCrystal(false), solidMaterial('QUANTUM'), SIDE * SIDE));
  private readonly lower = this.mesh(new InstancedMesh(halfCrystal(true), solidMaterial('QUANTUM'), SIDE * SIDE));
  private readonly core = this.mesh(new InstancedMesh(new OctahedronGeometry(0.32), new MeshBasicMaterial({ toneMapped: false }), SIDE * SIDE));

  private mesh(m: InstancedMesh): InstancedMesh {
    m.castShadow = m.receiveShadow = true;
    m.frustumCulled = false;
    this.scene.add(m);
    return m;
  }

  show(chance: number): void {
    this.wanted = Math.round(chance * 100);
    this.wake();
  }

  protected view(): Frame {
    const half = (SIDE * GAP) / 2;
    return { low: [-half, 0, -half], high: [half, 1.6, half], around: -0.3, above: 0.7 };
  }

  protected advance(step: number): boolean {
    const speed = this.calm ? 1 : 1 - Math.exp(-step / 120);
    this.grown = this.calm ? 1 : Math.min(1, this.grown + step / 1100);
    let busy = this.grown < 1;
    let moving = 0;
    const tilt = new Quaternion();
    const at = new Vector3();
    for (let i = 0; i < SIDE * SIDE; i++) {
      // Row by row from the front, so that the broken ones can be counted. A few at a time, so that it runs through them like a wave.
      const to = i < this.wanted && this.grown === 1 ? 1 : 0;
      if (this.open[i] !== to && (this.calm || moving < 14)) {
        moving++;
        this.open[i] = near(this.open[i], to, speed);
      }
      busy ||= this.open[i] !== to;
      const [column, row] = [i % SIDE, Math.floor(i / SIDE)];
      const size = Math.min(1, Math.max(0, this.grown * 2.2 - (column + row) / 16));
      const o = this.open[i];
      at.set((column - (SIDE - 1) / 2) * GAP, 0.62, ((SIDE - 1) / 2 - row) * GAP);
      put(this.lower, i, at, undefined, size);
      put(this.core, i, at.clone().setY(0.62 + 0.24 * o), undefined, size * o);
      put(this.upper, i, at.setY(0.62 + 0.5 * o), tilt.setFromAxisAngle(X, -0.9 * o), size);
    }
    for (const m of [this.upper, this.lower, this.core]) {
      m.instanceMatrix.needsUpdate = true;
    }
    return busy;
  }

  protected paint(color: (name: string) => Color): void {
    for (const m of [this.upper, this.lower]) {
      (m.material as MeshPhysicalMaterial).color.copy(color('quantum-pop'));
    }
    (this.core.material as MeshBasicMaterial).color.copy(color('spot'));
  }
}
