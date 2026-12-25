import { Color, CylinderGeometry, EdgesGeometry, Group, LineBasicMaterial, LineSegments, Mesh, MeshPhysicalMaterial } from 'three';
import { Verdict } from '../model';
import { near, solidGeometry, solidMaterial } from '../three/solids';
import { Frame, Show } from './show';

export interface PodiumData {
  verdict: Verdict;
  /** For each kind of evidence, from the bottom up, whether there is any. */
  evidence: boolean[];
}

const TALL = 0.34;
const GAP = 0.09;

/** One finding, on a stack with a plate for each kind of evidence. Where there is none, only an outline stands. */
export class Podium extends Show<PodiumData> {
  private readonly stack = new Group();
  private readonly solid = new Group();
  private data: PodiumData | null = null;
  private grown = 0;
  private spin = 0;
  private color: ((name: string) => Color) | null = null;

  constructor(canvas: HTMLCanvasElement) {
    super(canvas);
    this.turns = true;
    this.scene.add(this.stack, this.solid);
  }

  show(data: PodiumData): void {
    if (JSON.stringify(data) === JSON.stringify(this.data)) {
      return;
    }
    this.data = data;
    this.grown = 0;
    for (const g of [this.stack, this.solid]) {
      for (const o of [...g.children] as Mesh[]) {
        o.geometry.dispose();
        (o.material as MeshPhysicalMaterial).dispose();
        g.remove(o);
      }
    }
    data.evidence.forEach((found, i) => {
      const plate = new CylinderGeometry(1.42 - i * 0.1, 1.42 - i * 0.1, TALL, 6);
      const o = found ? new Mesh(plate, new MeshPhysicalMaterial({ roughness: 0.3, clearcoat: 0.8, clearcoatRoughness: 0.15, flatShading: true })) : new LineSegments(new EdgesGeometry(plate), new LineBasicMaterial());
      o.castShadow = o.receiveShadow = found;
      this.stack.add(o);
    });
    const s = new Mesh(solidGeometry(data.verdict), solidMaterial(data.verdict));
    s.castShadow = true;
    this.solid.add(s);
    if (this.color) {
      this.paint(this.color);
    }
    this.wake();
  }

  protected view(): Frame {
    return { low: [-1.5, 0, -1.2], high: [1.5, 4.5, 1.2], around: 0.35, above: 0.24 };
  }

  protected advance(step: number, time: number): boolean {
    this.grown = this.calm ? 1 : near(this.grown, 1, 1 - Math.exp(-step / 260));
    this.spin += this.calm || this.drag ? 0 : step * 0.0005;
    const n = this.stack.children.length;
    this.stack.children.forEach((o, i) => {
      const t = Math.min(1, Math.max(0, this.grown * (1 + n * 0.12) - i * 0.12));
      o.position.y = TALL / 2 + i * (TALL + GAP) + (1 - t) * 1.6;
      o.scale.setScalar(Math.max(0.001, t));
      o.rotation.y = this.turn * 0.4 + (1 - t) * 2;
    });
    const top = n * (TALL + GAP);
    this.solid.position.y = top + 1.12 + (this.calm ? 0 : Math.sin(time / 900) * 0.07);
    this.solid.scale.setScalar(Math.max(0.001, this.grown * 1.75));
    this.solid.rotation.set(0.12, this.spin + this.turn, 0);
    return !this.calm;
  }

  protected paint(color: (name: string) => Color): void {
    this.color = color;
    if (!this.data) {
      return;
    }
    const own = color(`${this.data.verdict.toLowerCase()}-pop`);
    this.stack.children.forEach((o, i) => ((o as Mesh).material as MeshPhysicalMaterial).color.copy(this.data!.evidence[i] ? color('spot') : color('ink')));
    ((this.solid.children[0] as Mesh).material as MeshPhysicalMaterial).color.copy(own);
  }
}
