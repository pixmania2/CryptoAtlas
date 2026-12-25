import { Color, InstancedMesh, Mesh, MeshBasicMaterial, MeshPhysicalMaterial, Vector3, BoxGeometry, DoubleSide } from 'three';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { near, solidGeometry, solidMaterial } from '../three/solids';
import { Frame, Show, put } from './show';

export interface StairsData {
  /** What is at risk today. */
  start: number;
  /** For each step of the plan, its days of work and what is still at risk after it. */
  steps: { days: number; left: number }[];
}

const LONG = 13;
const HIGH = 5.2;
const DEEP = 2.8;
const MANY = 40;
const HOP = 230;

/** The plan as a staircase. Each stair is one step of it, as wide as its work and as high as the risk that is left. */
export class Stairs extends Show<StairsData> {
  private data: StairsData = { start: 1, steps: [] };
  /** Left edge, width and height of each stair, now and in the end. */
  private now: [number, number, number][] = [];
  private to: [number, number, number][] = [];
  private on = -1;
  private readonly stairs = new InstancedMesh(new RoundedBoxGeometry(1, 1, 1, 2, 0.04), new MeshPhysicalMaterial({ roughness: 0.3, clearcoat: 0.8, clearcoatRoughness: 0.15 }), MANY + 1);
  private readonly ball = new Mesh(solidGeometry('OK'), solidMaterial('OK'));
  /** As high as the risk is today, for comparing. */
  private readonly today = new Mesh(new BoxGeometry(1, 1, 1), new MeshBasicMaterial({ transparent: true, opacity: 0.16, side: DoubleSide, depthWrite: false }));

  constructor(canvas: HTMLCanvasElement) {
    super(canvas);
    this.stairs.castShadow = this.stairs.receiveShadow = this.ball.castShadow = true;
    this.stairs.frustumCulled = false;
    this.scene.add(this.stairs, this.ball, this.today);
  }

  show(data: StairsData): void {
    if (JSON.stringify(data) === JSON.stringify(this.data)) {
      return;
    }
    this.data = data;
    // The first stair is today. More than fit are joined, two or more to a stair.
    const each = Math.ceil(data.steps.length / MANY) || 1;
    const joined = Array.from({ length: Math.ceil(data.steps.length / each) }, (_, i) => {
      const some = data.steps.slice(i * each, (i + 1) * each);
      return { days: some.reduce((n, s) => n + s.days, 0), left: some.at(-1)!.left };
    });
    const all = joined.reduce((n, s) => n + s.days, 0) || 1;
    const first = 1.3;
    let x = -LONG / 2 + first;
    this.to = [[-LONG / 2, first, HIGH]];
    for (const s of joined) {
      const wide = 0.18 + (s.days / all) * (LONG - first - 0.18 * joined.length);
      this.to.push([x, wide, Math.max(0.05, (HIGH * s.left) / Math.max(1e-9, data.start))]);
      x += wide;
    }
    this.now = this.to.map((t, i) => [t[0], t[1], this.now[i]?.[2] ?? 0.05]);
    this.on = -1;
    this.wake();
  }

  protected override pressed(e: PointerEvent): void {
    super.pressed(e);
    this.on = 0; // again
    this.wake();
  }

  protected view(): Frame {
    return { low: [-LONG / 2, 0, -DEEP / 2], high: [LONG / 2 + 0.7, HIGH + 1.4, DEEP / 2], around: 0.3, above: 0.42 };
  }

  protected advance(step: number): boolean {
    const speed = this.calm ? 1 : 1 - Math.exp(-step / 200);
    let busy = false;
    const at = new Vector3();
    this.now.forEach((n, i) => {
      n[2] = near(n[2], this.to[i][2], speed);
      busy ||= n[2] !== this.to[i][2];
      put(this.stairs, i, at.set(n[0] + n[1] / 2, n[2] / 2, 0), undefined, n[1] * 0.97, n[2], DEEP);
    });
    this.stairs.count = this.now.length;
    this.stairs.instanceMatrix.needsUpdate = true;
    this.today.scale.set(LONG, HIGH, 0.02);
    this.today.position.set(0, HIGH / 2, -DEEP / 2 - 0.05);

    const last = this.now.length - 1;
    this.ball.visible = last >= 0;
    if (last >= 0) {
      if (this.calm) {
        this.on = last;
      } else if (!busy || this.on > 0) {
        this.on = Math.min(last, Math.max(0, this.on) + step / HOP);
      }
      const on = Math.max(0, this.on);
      const i = Math.floor(on);
      const t = on - i;
      const [a, b] = [this.now[i], this.now[Math.min(last, i + 1)]];
      const middle = (s: [number, number, number]) => s[0] + s[1] / 2;
      const [low, high] = [b[2], a[2]];
      const size = 1.25;
      const squash = this.calm || on === last ? 1 : 1 - 0.28 * Math.max(0, 1 - Math.min(t, 1 - t) * 7);
      this.ball.scale.set(size / Math.sqrt(squash), size * squash, size / Math.sqrt(squash));
      this.ball.position.set(middle(a) + (middle(b) - middle(a)) * t, high + (low - high) * t + Math.sin(Math.PI * t) * 0.8 + 0.42 * size * squash, 0);
      busy ||= this.on < last;
    }
    return busy;
  }

  protected paint(color: (name: string) => Color): void {
    // Neighbours differ a little, so that thin stairs can be told apart.
    const own = color('quantum-pop');
    for (let i = 0; i <= MANY; i++) {
      this.stairs.setColorAt(i, own.clone().offsetHSL(0, 0, i % 2 ? 0.13 : 0));
    }
    this.stairs.instanceColor!.needsUpdate = true;
    (this.ball.material as MeshPhysicalMaterial).color.copy(color('ok-pop'));
    (this.today.material as MeshBasicMaterial).color.copy(color('ink'));
  }
}
