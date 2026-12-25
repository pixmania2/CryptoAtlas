import { BoxGeometry, Color, InstancedMesh, Mesh, MeshPhysicalMaterial, Quaternion, TorusGeometry, Vector3 } from 'three';
import { Verdict } from '../model';
import { near, solidGeometry, solidMaterial } from '../three/solids';
import { VERDICTS } from '../words';
import { Frame, Show, put } from './show';

export type GateState = 'PASSED' | 'FAILED' | 'NOT_SHOWN' | 'NOT_RUN';

/** One solid for each fix. */
export interface Try {
  verdict: Verdict;
  /** How many gates it is through, from 0 to 6. With all six it is a sphere, because its algorithm is replaced. */
  through: number;
  /** It stands in the next gate because that is being tried. */
  trying?: boolean;
  /** It did not get further. */
  stuck?: boolean;
}

export interface GatesData {
  gates: GateState[];
  tries: Try[];
}

const GAP = 1.75;
const FIRST = 0;
const LAST = FIRST + 5 * GAP;
const MANY = 60;

/** The six steps of a test as six gates in a row. */
export class Gates extends Show<GatesData> {
  private data: GatesData = { gates: [], tries: [] };
  private now: { x: number; y: number; z: number; done: number; roll: number }[] = [];
  private color: ((name: string) => Color) | null = null;
  private readonly rings = Array.from({ length: 6 }, (_, i) => {
    const m = new Mesh(new TorusGeometry(0.98, 0.13, 20, 60), new MeshPhysicalMaterial({ roughness: 0.25, clearcoat: 0.9, clearcoatRoughness: 0.12 }));
    m.rotation.y = Math.PI / 2;
    m.position.set(FIRST + i * GAP, 0.92, 0);
    m.castShadow = m.receiveShadow = true;
    this.scene.add(m);
    return m;
  });
  private readonly rail = new Mesh(new BoxGeometry(1, 0.1, 0.5), new MeshPhysicalMaterial({ roughness: 0.5 }));
  private readonly meshes = Object.fromEntries<InstancedMesh>(
    [...VERDICTS, 'done' as const].map((v) => {
      const own = v === 'done' ? 'OK' : v;
      const m = new InstancedMesh(solidGeometry(own), solidMaterial(own), MANY);
      m.castShadow = m.receiveShadow = true;
      m.frustumCulled = false;
      this.scene.add(m);
      return [v, m];
    }),
  ) as Record<Verdict | 'done', InstancedMesh>;

  constructor(canvas: HTMLCanvasElement) {
    super(canvas);
    this.rail.receiveShadow = true;
    this.scene.add(this.rail);
  }

  show(data: GatesData): void {
    this.data = { ...data, tries: data.tries.slice(0, MANY) };
    this.now = this.data.tries.map((_, i) => this.now[i] ?? { x: -7 - (i % 12) * 0.5, y: 0, z: 0, done: 0, roll: 0 });
    if (this.color) {
      this.paint(this.color);
    }
    this.wake();
  }

  /** How long the block is in which these stand, three side by side and two on top of each other. */
  private rows(which: (t: Try) => boolean): number {
    return Math.ceil(this.data.tries.filter(which).length / 6) * 0.95;
  }

  private get single(): boolean {
    return this.data.tries.length <= 1;
  }

  protected view(): Frame {
    return { low: [this.single ? -2 : -1.8 - this.rows((t) => t.through < 6 && !t.trying && !t.stuck), 0, -1.2], high: [this.single ? LAST + 2 : LAST + 1.8 + this.rows((t) => t.through >= 6), 2.1, 1.6], around: -0.42, above: 0.3 };
  }

  protected advance(step: number, time: number): boolean {
    const speed = this.calm ? 1 : 1 - Math.exp(-step / 420);
    let busy = false;
    const counts = { WEAK: 0, QUANTUM: 0, WITHDRAWN: 0, UNKNOWN: 0, OK: 0, done: 0 };
    const at = new Vector3();
    const how = new Quaternion();
    const back = new Vector3(0, 0, -1);
    const queue = { before: 0, after: 0, stuck: 0 };
    this.data.tries.forEach((t, i) => {
      const n = this.now[i];
      const [x, z, y] = this.place(t, queue);
      const before = n.x;
      n.x = near(n.x, x, speed);
      n.z = near(n.z, z, speed);
      n.y = near(n.y, y, speed);
      n.roll += (n.x - before) / 0.45;
      const through = t.through >= 6 && n.x > LAST - 0.2;
      n.done = near(n.done, through ? 1 : 0, this.calm ? 1 : 1 - Math.exp(-step / 120));
      busy ||= n.x !== x || n.z !== z || n.y !== y || n.done !== (through ? 1 : 0) || !!t.trying;
      const shake = t.trying && !this.calm ? Math.sin(time / 260) * 0.16 : 0;
      const size = this.single ? 1.5 : 0.95;
      at.set(n.x + shake, 0.1 + n.y + 0.46 * size, n.z);
      how.setFromAxisAngle(back, n.roll + shake * 2);
      put(this.meshes[t.verdict], counts[t.verdict]++, at, how, size * (1 - n.done));
      put(this.meshes.done, counts.done++, at, how, size * n.done);
    });
    for (const [v, m] of Object.entries(this.meshes)) {
      m.count = counts[v as Verdict];
      m.instanceMatrix.needsUpdate = true;
    }
    const { low, high } = this.view();
    this.rail.scale.x = high[0] - low[0];
    this.rail.position.set((high[0] + low[0]) / 2, 0.05, 0);
    return busy && !this.calm;
  }

  /** Where a solid ends up. Those that wait stand in a block before the first gate, those that are through behind the last. */
  private place(t: Try, queue: { before: number; after: number; stuck: number }): [number, number, number] {
    const row = (k: number, from: number, way: number): [number, number, number] => [from + way * Math.floor(k / 6) * 0.95, ((k % 3) - 1) * 0.95, Math.floor((k % 6) / 3) * 0.86];
    if (t.trying) {
      return [FIRST + Math.min(5, t.through) * GAP, 0, 0];
    }
    if (this.single) {
      return [t.through >= 6 ? LAST + 1.3 : t.through === 0 && !t.stuck ? -1.3 : FIRST + t.through * GAP - 1, 0, 0];
    }
    return t.through >= 6 ? row(queue.after++, LAST + 1.4, 1) : t.stuck ? [FIRST + 1 + (queue.stuck++ % 10), 1.5, 0] : row(queue.before++, FIRST - 1.4, -1);
  }

  protected paint(color: (name: string) => Color): void {
    this.color = color;
    const names: Record<GateState, string> = { PASSED: 'ok-pop', FAILED: 'weak-pop', NOT_SHOWN: 'withdrawn-pop', NOT_RUN: 'on-frame' };
    this.rings.forEach((r, i) => r.material.color.copy(color(names[this.data.gates[i] ?? 'NOT_RUN'])));
    this.rail.material.color.copy(color('ink'));
    for (const v of VERDICTS) {
      (this.meshes[v].material as MeshPhysicalMaterial).color.copy(color(`${v.toLowerCase()}-pop`));
    }
    (this.meshes.done.material as MeshPhysicalMaterial).color.copy(color('ok-pop'));
  }
}
