import { Color, InstancedMesh, MeshPhysicalMaterial, Quaternion, Vector3 } from 'three';
import { Verdict } from '../model';
import { solidGeometry, solidMaterial } from '../three/solids';
import { VERDICTS } from '../words';
import { MOST, share } from './share';
import { Frame, Show, put } from './show';

export interface PitData {
  counts: Record<Verdict, number>;
  /** While a scan runs, everything is lifted up and circles. */
  busy?: boolean;
}

interface Ball {
  verdict: Verdict;
  at: Vector3;
  before: Vector3;
  how: Quaternion;
  /** Grows when it arrives and shrinks when it leaves. */
  size: number;
  leaving: boolean;
  wait: number;
}

const HIGH = 8;
const DEEP = 2.2;
const MOUND = 0.55; // how strongly they gather, so that the heap has a slope on each side
const STEP = 1000 / 120;
const GRAVITY = 26;
const LONGEST = 7000; // a heap comes to rest before this, or is stopped

/** A heap of solids, one for each finding. They fall into place, and the pointer pushes them aside. */
export class Pit extends Show<PitData> {
  private balls: Ball[] = [];
  private data: PitData = { counts: { WEAK: 0, QUANTUM: 0, WITHDRAWN: 0, UNKNOWN: 0, OK: 0 } };
  private radius = 0;
  /** The size to grow or shrink to. A sudden change would blow the heap apart. */
  private radiusTo = 0.5;
  private wide = 8;
  private awake = 0;
  private behind = 0;
  private readonly meshes = Object.fromEntries<InstancedMesh>(
    VERDICTS.map((v) => {
      const m = new InstancedMesh(solidGeometry(v), solidMaterial(v), MOST * 2);
      m.castShadow = m.receiveShadow = true;
      m.frustumCulled = false;
      m.count = 0;
      this.scene.add(m);
      return [v, m];
    }),
  ) as Record<Verdict, InstancedMesh>;

  show(data: PitData): void {
    this.data = data;
    const wanted = share(data.counts);
    for (const v of VERDICTS) {
      const here = this.balls.filter((b) => b.verdict === v && !b.leaving);
      here.slice(wanted[v]).forEach((b) => (b.leaving = true));
      for (let i = here.length; i < wanted[v]; i++) {
        this.balls.push(this.arrive(v));
      }
    }
    // They arrive in a mixed order, and not one verdict after the other.
    const fresh = this.balls.filter((b) => b.wait < 0);
    fresh.forEach((b, i) => (b.wait = ((i * 0.618034) % 1) * Math.min(1300, fresh.length * 16)));
    this.fit();
    this.stir();
  }

  private arrive(verdict: Verdict): Ball {
    const at = new Vector3((Math.random() - 0.5) * this.wide * 1.4, HIGH + 1 + Math.random() * 3, (Math.random() - 0.5) * DEEP);
    return { verdict, at, before: at.clone().add(new Vector3((Math.random() - 0.5) * 0.02, 0.05, 0)), how: new Quaternion().random(), size: 0, leaving: false, wait: -1 };
  }

  protected override resize(): void {
    super.resize();
    this.fit();
    this.stir();
  }

  /** The heap fills about the same part of the picture, however many there are. */
  private fit(): void {
    this.wide = HIGH * Math.max(0.6, this.camera.aspect) * 0.44 - 0.3;
    const n = Math.max(1, this.balls.filter((b) => !b.leaving).length);
    this.radiusTo = Math.min(1.15, Math.max(0.2, Math.cbrt((0.62 * 2 * this.wide * HIGH * DEEP) / (n * 7))));
    this.radius ||= this.radiusTo;
  }

  private stir(): void {
    this.awake = LONGEST;
    this.wake();
  }

  protected view(aspect: number): Frame {
    const x = (HIGH * aspect) / 2;
    return { low: [-x * 0.94, 0, -0.5], high: [x * 0.94, HIGH * 0.94, 0.5], around: 0, above: 0.12 };
  }

  protected advance(step: number): boolean {
    if (this.pointer && !this.calm) {
      this.awake = Math.max(this.awake, 1500);
    }
    if (this.calm) {
      // The heap as it would come to rest, at once.
      this.balls = this.balls.filter((b) => !b.leaving);
      for (let i = 0; this.awake > 0 && i < 420; i++) {
        this.move(STEP * 1.5, false);
      }
      this.awake = 0;
    }
    this.behind = Math.min(40, this.behind + step);
    let fastest = 0;
    while (this.awake > 0 && this.behind >= STEP) {
      this.behind -= STEP;
      this.awake -= STEP;
      fastest = Math.max(fastest, this.move(STEP, !!this.data.busy));
    }
    this.balls = this.balls.filter((b) => !b.leaving || b.size > 0.02);
    if (this.data.busy && !this.calm) {
      this.awake = LONGEST;
    } else if (fastest > 0 && fastest < 0.25 && Math.abs(this.radiusTo - this.radius) < 0.002 && this.balls.every((b) => b.size === 1)) {
      this.awake = Math.min(this.awake, 250);
    }
    this.draw();
    return this.awake > 0;
  }

  /** One step of motion. Returns the highest speed. */
  private move(step: number, circling: boolean): number {
    const dt = step / 1000;
    const r = (this.radius += (this.radiusTo - this.radius) * Math.min(1, dt * 4));
    const push = this.pushed();
    let fastest = 0;
    const here = this.balls.filter((b) => (b.wait = Math.max(0, b.wait - (this.calm ? step * 6 : step))) === 0);
    for (const b of here) {
      b.size = b.leaving ? b.size * 0.93 : Math.min(1, b.size + dt * 5);
      const speed = b.at.clone().sub(b.before).multiplyScalar(circling ? 0.985 : 0.994);
      const limit = 14 * dt;
      if (speed.length() > limit) {
        speed.setLength(limit);
      }
      fastest = Math.max(fastest, speed.length() / dt);
      b.before.copy(b.at);
      b.at.add(speed);
      if (circling) {
        // Around the middle, on a flat ring.
        const [x, y] = [b.at.x, b.at.y - HIGH * 0.5];
        const far = Math.hypot(x / 1.9, y) || 1;
        const pull = (far - HIGH * 0.27) * 9;
        b.at.x += (-(x / far) * pull + (y / far) * 9) * dt * dt;
        b.at.y += (-(y / far) * pull - (x / far) * 9) * dt * dt;
      } else {
        b.at.y -= GRAVITY * dt * dt;
        b.at.x -= MOUND * GRAVITY * ((b.at.x - this.wide * 0.22) / this.wide) * dt * dt;
      }
      // A solid rolls as it moves.
      const angle = speed.length() / r;
      if (angle > 0.004) {
        b.how.premultiply(new Quaternion().setFromAxisAngle(new Vector3(speed.z, 0, -speed.x).normalize(), Math.min(0.3, Math.hypot(speed.x, speed.z) / r)));
      }
      if (push) {
        const d = new Vector3(b.at.x - push.x, b.at.y - push.y, 0);
        const far = d.length();
        const reach = 1.25 + r;
        if (far < reach) {
          b.at.addScaledVector(d.divideScalar(far || 1), (reach - far) * 0.16);
        }
      }
    }
    for (let round = 0; round < 3; round++) {
      for (let i = 0; i < here.length; i++) {
        const a = here[i];
        for (let k = i + 1; k < here.length; k++) {
          const b = here[k];
          const [x, y, z] = [b.at.x - a.at.x, b.at.y - a.at.y, b.at.z - a.at.z];
          const apart = r * (a.size + b.size) * 0.97;
          const squared = x * x + y * y + z * z;
          if (squared < apart * apart && squared > 1e-9) {
            const far = Math.sqrt(squared);
            const by = ((apart - far) / far) * 0.42;
            a.at.x -= x * by;
            a.at.y -= y * by;
            a.at.z -= z * by;
            b.at.x += x * by;
            b.at.y += y * by;
            b.at.z += z * by;
          }
        }
      }
      for (const b of here) {
        b.at.x = Math.max(-this.wide + r, Math.min(this.wide - r, b.at.x));
        b.at.z = Math.max(-DEEP / 2, Math.min(DEEP / 2, b.at.z));
        if (b.at.y < r) {
          b.at.y = r;
          b.before.x += (b.at.x - b.before.x) * 0.06;
        }
      }
    }
    return fastest;
  }

  /** The place that the pointer points at, in the plane of the heap. */
  private pushed(): Vector3 | null {
    if (!this.pointer || this.calm) {
      return null;
    }
    const ray = new Vector3(this.pointer.x, this.pointer.y, 0.5).unproject(this.camera).sub(this.camera.position);
    return this.camera.position.clone().addScaledVector(ray, -this.camera.position.z / ray.z);
  }

  private draw(): void {
    const counts = { WEAK: 0, QUANTUM: 0, WITHDRAWN: 0, UNKNOWN: 0, OK: 0 };
    for (const b of this.balls) {
      put(this.meshes[b.verdict], counts[b.verdict]++, b.at, b.how, b.size * this.radius * 2.16);
    }
    for (const v of VERDICTS) {
      this.meshes[v].count = counts[v];
      this.meshes[v].instanceMatrix.needsUpdate = true;
    }
  }

  protected paint(color: (name: string) => Color): void {
    for (const v of VERDICTS) {
      (this.meshes[v].material as MeshPhysicalMaterial).color.copy(color(`${v.toLowerCase()}-pop`));
    }
  }
}
