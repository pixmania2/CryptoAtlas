import {
  BufferAttribute, BufferGeometry, Color, CylinderGeometry, DoubleSide, Group, InstancedBufferAttribute, InstancedBufferGeometry, InstancedMesh,
  LineBasicMaterial, LineLoop, Material, Matrix4, Mesh, MeshBasicMaterial, MeshPhysicalMaterial, MeshStandardMaterial, PerspectiveCamera, Quaternion,
  Raycaster, RingGeometry, SRGBColorSpace, Scene, ShaderMaterial, Shape, ShapeGeometry, Vector2, Vector3, WebGLRenderer,
} from 'three';
import { Verdict } from '../model';
import { ease, near, pageColors, solidGeometry, solidMaterial, studio, sunlight } from '../three/solids';
import { VERDICTS } from '../words';
import { Layout, Placed, Plate, Reach, Vec, ends, reach } from './layout';

/** The part of the picture that nothing covers, in pixels from each edge. */
export interface Insets {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface Point {
  x: number;
  y: number;
}

export interface SceneEvents {
  /** After each frame: where the names of nodes and of floors belong on the screen, and how far they have arrived. */
  frame(nodes: Point[], plates: Point[], arrived: number): void;
  hover(key: string | null): void;
  pick(key: string | null): void;
}

interface Pose {
  target: Vector3;
  around: number;
  above: number;
  distance: number;
}

/** What is drawn for a node. */
interface Body {
  placed: Placed;
  form: Form;
  slot: number;
  at: Vector3;
  from: Vector3;
  to: Vector3;
  /** 0 when it is not there yet. */
  size: number;
  sizeFrom: number;
  sizeTo: number;
  /** 1 in full colour, 0 when it stands back. */
  light: number;
  lightTo: number;
  /** When the change reaches it, in milliseconds after the choice. */
  delay: number;
}

/** The solid of a verdict, or a plain disc for a node without cryptography of its own. */
type Form = Verdict | 'NONE';
const FORMS: Form[] = [...VERDICTS, 'NONE'];
/** From the middle of each solid to its foot. */
const FEET: Record<Form, number> = { WEAK: 0.52, QUANTUM: 0.62, WITHDRAWN: 0.42, UNKNOWN: 0.49, OK: 0.44, NONE: 0.15 };
const AROUND = -0.24;
const ABOVE = 0.46;
const TRAVEL = 1300; // milliseconds to a new place
const SPREAD = 500; // between the lowest floor and the highest
const HOP = 260; // for a change to pass one link
const STEPS = 28; // pieces of one link
const FAR = 900;

/** Draws the floors of the map, what stands on them and the links between. */
export class MapScene {
  private readonly renderer: WebGLRenderer;
  private readonly scene = new Scene();
  private readonly camera = new PerspectiveCamera(28, 1, 0.1, 2000);
  private readonly sun = sunlight();
  /** What stands back fades into this. */
  private readonly backdrop = { value: new Vector3() };
  private readonly grounds = new Group();
  private readonly links: Mesh<InstancedBufferGeometry, ShaderMaterial>;
  private readonly halo = new Mesh(new RingGeometry(0.72, 0.84, 64).rotateX(-Math.PI / 2), new MeshBasicMaterial({ transparent: true, side: DoubleSide, depthWrite: false, toneMapped: false }));
  private meshes = new Map<Form, InstancedMesh>();

  private layout: Layout = { placed: [], plates: [], edges: [] };
  private bodies: Body[] = [];
  private byKey = new Map<string, Body>();
  private strength = new Float32Array(0);
  private strengthTo = new Float32Array(0);
  private linkDelay = new Float32Array(0);
  private colors: Record<string, Color> = {};

  private began = -1e9;
  private first = true;
  private chosen: string | null = null;
  private focused: string | null = null;
  private focusedAt = -1e9;
  private calm = false;

  private insets: Insets = { left: 0, top: 0, right: 0, bottom: 0 };
  private pose: Pose = { target: new Vector3(), around: AROUND, above: ABOVE, distance: 60 };
  private wanted: Pose = { target: new Vector3(), around: AROUND, above: ABOVE, distance: 60 };
  /** False once someone has turned or zoomed, so that a new size of the window leaves their view alone. */
  private fitted = true;

  private pointers = new Map<number, Point>();
  private drag: { moved: number; pan: boolean } | null = null;
  private hovered: string | null = null;
  private request = 0;
  private last = 0;
  private readonly undo: (() => void)[] = [];

  /** Throws when the browser cannot draw in 3D. */
  constructor(private readonly canvas: HTMLCanvasElement, private readonly events: SceneEvents) {
    this.renderer = new WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: 'high-performance' });
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    this.undo.push(studio(this.renderer, this.scene));
    this.links = new Mesh(new InstancedBufferGeometry(), linkMaterial());
    this.links.frustumCulled = false;
    this.links.renderOrder = 20;
    this.halo.renderOrder = 21;
    this.halo.visible = false;
    this.scene.add(this.grounds, this.links, this.halo, this.sun, this.sun.target);

    this.listen(canvas, 'pointerdown', (e) => this.pressed(e as PointerEvent));
    this.listen(canvas, 'pointermove', (e) => this.moved(e as PointerEvent));
    this.listen(canvas, 'pointerup', (e) => this.released(e as PointerEvent));
    this.listen(canvas, 'pointercancel', (e) => this.dropped(e as PointerEvent));
    this.listen(canvas, 'pointerleave', () => this.hover(null));
    this.listen(canvas, 'wheel', (e) => this.wheeled(e as WheelEvent));
    this.listen(canvas, 'contextmenu', (e) => e.preventDefault());
    this.listen(document, 'visibilitychange', () => this.wake());
  }

  dispose(): void {
    cancelAnimationFrame(this.request);
    this.undo.forEach((u) => u());
    this.clear();
    this.clearGrounds();
    this.links.geometry.dispose();
    this.links.material.dispose();
    this.halo.geometry.dispose();
    this.halo.material.dispose();
    this.sun.dispose();
    this.renderer.dispose();
  }

  /** Without motion, every change is there at once. */
  still(calm: boolean): void {
    this.calm = calm;
    this.wake();
  }

  resize(width: number, height: number, insets: Insets): void {
    this.insets = insets;
    this.renderer.setSize(width, height, false);
    this.camera.aspect = width / height;
    if (this.fitted) {
      this.frame();
      this.pose = { ...this.wanted, target: this.wanted.target.clone() };
    }
    this.wake();
  }

  /** Colours come from the page, so the picture follows its light and dark scheme. */
  paint(host: HTMLElement): void {
    const color = pageColors(host);
    for (const name of [...VERDICTS.map((v) => `${v.toLowerCase()}-pop`), 'field-1', 'surface', 'edge', 'ink']) {
      this.colors[name] = new Color(color(name));
    }
    const { r, g, b } = this.colors['field-1'].getRGB({ r: 0, g: 0, b: 0 }, SRGBColorSpace);
    this.backdrop.value.set(r, g, b);
    this.tint();
    this.wake();
  }

  /** Shows a layout. What was there already moves to its new place, and the rest arrives floor by floor from below. */
  show(layout: Layout): void {
    const same = layout.placed.length === this.layout.placed.length && layout.placed.every((p, i) => p.node.key === this.layout.placed[i].node.key && p.at.join() === this.layout.placed[i].at.join());
    this.layout = layout;
    if (same && !this.first) {
      return;
    }
    const before = this.byKey;
    const slots = new Map<Form, number>();
    this.bodies = layout.placed.map((placed) => {
      const old = before.get(placed.node.key);
      const form: Form = placed.node.verdict ?? 'NONE';
      const slot = slots.get(form) ?? 0;
      slots.set(form, slot + 1);
      const to = new Vector3(...placed.at);
      const from = old ? old.at.clone() : to.clone().add(new Vector3(0, this.first ? 7 : 2, 0));
      const size = old?.size ?? 0;
      return { placed, form, slot, at: from.clone(), from, to, size, sizeFrom: size, sizeTo: placed.size, light: old?.light ?? 1, lightTo: 1, delay: 0 };
    });
    this.byKey = new Map(this.bodies.map((b) => [b.placed.node.key, b]));
    this.build();
    this.ground();
    this.began = performance.now();
    this.first = false;
    this.focusedAt = -1e9;
    this.tint();
    this.aim();
    this.fit();
  }

  /** Follows a change to this node through everything that leans on it. */
  choose(key: string | null): void {
    if (key === this.chosen) {
      return;
    }
    this.chosen = key;
    if (key) {
      this.approach(key);
    } else {
      this.fit();
    }
    this.focus();
  }

  /** Draws once more, and says again where everything is. */
  refresh(): void {
    this.wake();
  }

  fit(): void {
    this.fitted = true;
    this.frame();
    this.wake();
  }

  zoom(by: number): void {
    this.fitted = false;
    this.wanted.distance = Math.max(8, Math.min(FAR, this.wanted.distance / by));
    this.wake();
  }

  // ---- What is drawn ----

  private clear(): void {
    for (const m of this.meshes.values()) {
      this.scene.remove(m);
      m.geometry.dispose();
      (m.material as Material).dispose();
      m.dispose();
    }
    this.meshes.clear();
  }

  private clearGrounds(): void {
    for (const o of [...this.grounds.children]) {
      o.traverse((x) => {
        const m = x as Mesh;
        m.geometry.dispose();
        (m.material as Material).dispose();
      });
      this.grounds.remove(o);
    }
  }

  private build(): void {
    this.clear();
    for (const form of FORMS) {
      const many = this.bodies.filter((b) => b.form === form).length;
      if (many) {
        const geometry = form === 'NONE' ? new CylinderGeometry(0.42, 0.42, 0.26, 32) : solidGeometry(form, many);
        geometry.setAttribute('light', new InstancedBufferAttribute(new Float32Array(many), 1));
        const m = new InstancedMesh(geometry, fading(form === 'NONE' ? new MeshPhysicalMaterial({ roughness: 0.6 }) : solidMaterial(form), form, this.backdrop), many);
        m.castShadow = m.receiveShadow = true;
        m.frustumCulled = false;
        this.meshes.set(form, m);
        this.scene.add(m);
      }
    }
    const n = this.layout.edges.length;
    const g = new InstancedBufferGeometry();
    const strip: number[] = [];
    const index: number[] = [];
    for (let i = 0; i <= STEPS; i++) {
      strip.push(i / STEPS, -1, 0, i / STEPS, 1, 0);
      if (i < STEPS) {
        index.push(i * 2, i * 2 + 1, i * 2 + 2, i * 2 + 1, i * 2 + 3, i * 2 + 2);
      }
    }
    g.setAttribute('position', new BufferAttribute(new Float32Array(strip), 3));
    g.setIndex(index);
    for (const [name, size] of [['upper', 3], ['lower', 3], ['tint', 3], ['state', 3]] as const) {
      g.setAttribute(name, new InstancedBufferAttribute(new Float32Array(n * size), size));
    }
    g.instanceCount = n;
    this.links.geometry.dispose();
    this.links.geometry = g;
    this.links.visible = n > 0;
    this.strength = new Float32Array(n);
    this.strengthTo = new Float32Array(n);
    this.linkDelay = new Float32Array(n);
  }

  private ground(): void {
    this.clearGrounds();
    for (const p of this.layout.plates) {
      const shape = rounded(p.width - 0.2, p.depth, 0.5);
      const plate = new Mesh(new ShapeGeometry(shape, 8).rotateX(-Math.PI / 2), new MeshStandardMaterial({ roughness: 0.6, transparent: true, depthWrite: false, side: DoubleSide }));
      plate.receiveShadow = true;
      const rim = new LineLoop(new BufferGeometry().setFromPoints(shape.getPoints(8).map((q) => new Vector3(q.x, 0.005, -q.y))), new LineBasicMaterial({ transparent: true }));
      plate.add(rim);
      plate.position.set(...p.at);
      plate.renderOrder = rim.renderOrder = 1 + p.at[1];
      plate.userData = p;
      this.grounds.add(plate);
    }
  }

  private colorOf(form: Form): Color {
    return this.colors[form === 'NONE' ? 'edge' : `${form.toLowerCase()}-pop`];
  }

  private tint(): void {
    if (!this.colors['ink']) {
      return;
    }
    for (const [form, m] of this.meshes) {
      (m.material as MeshPhysicalMaterial).color.copy(this.colorOf(form));
    }
    for (const o of this.grounds.children) {
      const plate = o as Mesh<BufferGeometry, MeshStandardMaterial>;
      const { verdict } = plate.userData as Plate;
      plate.material.color.copy(this.colors['surface']);
      if (verdict) {
        plate.material.color.lerp(this.colorOf(verdict), 0.45);
      }
      ((plate.children[0] as LineLoop).material as LineBasicMaterial).color.copy(verdict ? this.colorOf(verdict) : this.colors['ink']);
    }
    const tint = this.links.geometry.getAttribute('tint') as BufferAttribute | undefined;
    this.layout.edges.forEach((e, i) => {
      const c = this.colorOf(this.byKey.get(ends(e).lower)!.form);
      tint!.setXYZ(i, c.r, c.g, c.b);
    });
    if (tint) {
      tint.needsUpdate = true;
    }
  }

  /** Follows the chosen node, or the one under the pointer when none is chosen. */
  private focus(): void {
    const key = this.chosen ?? this.hovered;
    if (key !== this.focused) {
      this.focused = key;
      this.focusedAt = performance.now();
      this.aim();
    }
    this.wake();
  }

  /** Says what is lit, and when the change gets there. */
  private aim(): void {
    const key = this.focused && this.byKey.has(this.focused) ? this.focused : null;
    const r: Reach | null = key ? reach(this.layout.edges, key) : null;
    const wait = this.chosen ? HOP : 0;
    for (const b of this.bodies) {
      const own = b.placed.node.key;
      b.lightTo = !r || own === key || r.above.has(own) || r.below.has(own) ? 1 : 0;
      b.delay = (r?.above.get(own) ?? 0) * wait;
    }
    const hops = (k: string) => (k === key ? 0 : r?.above.get(k));
    this.layout.edges.forEach((e, i) => {
      const { upper, lower } = ends(e);
      const [from, to] = [hops(lower), hops(upper)];
      const spreads = from !== undefined && to !== undefined;
      this.strengthTo[i] = !r ? 0.3 : spreads ? 1 : upper === key ? 0.75 : 0.03;
      this.linkDelay[i] = spreads ? from * wait : 0;
      (this.links.geometry.getAttribute('state') as BufferAttribute).setY(i, r && spreads ? 1 : 0);
    });
  }

  // ---- The camera ----

  /** The nearest place from which these points fit into the free area. */
  private frame(points = this.corners(), least = 0): void {
    const size = this.renderer.getSize(new Vector2());
    if (!points.length || !size.y) {
      return;
    }
    const w = this.wanted;
    [w.around, w.above] = least ? [w.around, w.above] : [AROUND, ABOVE];
    const free = { x: Math.max(80, size.x - this.insets.left - this.insets.right), y: Math.max(80, size.y - this.insets.top - this.insets.bottom) };
    const { back, right, up } = axes(w);
    const focal = size.y / 2 / Math.tan((this.camera.fov * Math.PI) / 360);
    const target = points.reduce((sum, p) => sum.add(p), new Vector3()).divideScalar(points.length);
    let distance = 0;
    for (let round = 0; round < 6; round++) {
      const at = points.map((p) => p.clone().sub(target));
      let [low, high] = [Math.max(...at.map((p) => p.dot(back))) + 0.5, FAR];
      const spread = (d: number) => {
        const x = at.map((p) => (p.dot(right) * focal) / (d - p.dot(back)));
        const y = at.map((p) => (p.dot(up) * focal) / (d - p.dot(back)));
        return { left: Math.min(...x), right: Math.max(...x), low: Math.min(...y), high: Math.max(...y) };
      };
      for (let i = 0; i < 30; i++) {
        const d = (low + high) / 2;
        const s = spread(d);
        if (s.right - s.left <= free.x && s.high - s.low <= free.y) {
          high = d;
        } else {
          low = d;
        }
      }
      distance = high;
      const s = spread(distance);
      target.addScaledVector(right, (((s.left + s.right) / 2) * distance) / focal).addScaledVector(up, (((s.low + s.high) / 2) * distance) / focal);
    }
    w.target = target;
    w.distance = Math.max(distance, least);
  }

  private corners(): Vector3[] {
    return this.layout.plates.flatMap((p) => [-1, 1].flatMap((x) => [-1, 1].flatMap((z) => [0, 1.4].map((y) => new Vector3(p.at[0] + (x * p.width) / 2, p.at[1] + y - 0.3, p.at[2] + (z * p.depth) / 2)))));
  }

  /** Moves towards a node and what it touches, but never so close that the floors are lost. */
  private approach(key: string): void {
    const r = reach(this.layout.edges, key);
    const points = this.bodies.filter((b) => b.placed.node.key === key || r.above.has(b.placed.node.key) || r.below.has(b.placed.node.key)).flatMap((b) => [-1.4, 1.4].flatMap((x) => [-0.8, 1.6].map((y) => b.to.clone().add(new Vector3(x, y, 0)))));
    this.fitted = false;
    const full = { ...this.wanted, target: this.wanted.target.clone() };
    this.frame();
    const whole = this.wanted.distance;
    Object.assign(this.wanted, full);
    this.frame(points, whole * 0.78);
  }

  private look(speed: number): boolean {
    const [p, w] = [this.pose, this.wanted];
    p.target.lerp(w.target, speed);
    p.around += (w.around - p.around) * speed;
    p.above += (w.above - p.above) * speed;
    p.distance += (w.distance - p.distance) * speed;
    const busy = p.target.distanceTo(w.target) > 0.002 * w.distance || Math.abs(p.around - w.around) + Math.abs(p.above - w.above) > 0.001 || Math.abs(p.distance / w.distance - 1) > 0.001;
    this.camera.position.copy(axes(p).back).multiplyScalar(p.distance).add(p.target);
    this.camera.lookAt(p.target);
    this.camera.near = p.distance / 50;
    this.camera.far = p.distance * 6 + 100;
    const size = this.renderer.getSize(new Vector2());
    this.camera.setViewOffset(size.x, size.y, (this.insets.right - this.insets.left) / 2, (this.insets.bottom - this.insets.top) / 2, size.x, size.y);
    this.camera.updateMatrixWorld();
    return busy;
  }

  // ---- Frames ----

  private wake(): void {
    if (!this.request && !document.hidden) {
      this.last = performance.now();
      this.request = requestAnimationFrame((t) => this.tick(t));
    }
  }

  private tick(time: number): void {
    this.request = 0;
    const step = Math.min(50, Math.max(0, time - this.last));
    this.last = time;
    if (this.advance(time, step) && !document.hidden) {
      this.request = requestAnimationFrame((t) => this.tick(t));
    }
    this.renderer.render(this.scene, this.camera);
    const size = this.renderer.getSize(new Vector2());
    const project = (x: number, y: number, z: number) => {
      const p = new Vector3(x, y, z).project(this.camera);
      return { x: ((p.x + 1) / 2) * size.x, y: ((1 - p.y) / 2) * size.y };
    };
    this.events.frame(
      this.bodies.map((b) => project(b.at.x, b.at.y - 0.12, b.at.z + 0.45 * b.size)),
      this.layout.plates.map((p) => project(p.at[0] - p.width / 2 + (p.verdict ? 0.3 : -0.2), p.at[1], p.at[2] + p.depth / 2 + (p.verdict ? 0.1 : -0.4))),
      this.calm ? 1 : Math.max(0, Math.min(1, (time - this.began - TRAVEL * 0.6) / 500)),
    );
  }

  /** Moves everything on by one frame, and says whether there is more to come. */
  private advance(time: number, step: number): boolean {
    const passed = this.calm ? Infinity : time - this.began;
    const since = this.calm ? Infinity : time - this.focusedAt;
    const top = Math.max(1, ...this.layout.plates.map((p) => p.at[1]));
    const speed = this.calm ? 1 : 1 - Math.exp(-step / 110);
    let busy = passed < TRAVEL + SPREAD + 600;

    const matrix = new Matrix4();
    const [size, turn] = [new Vector3(), new Quaternion()];
    for (const b of this.bodies) {
      const t = ease((passed - (b.to.y / top) * SPREAD) / TRAVEL);
      b.at.lerpVectors(b.from, b.to, t);
      b.size = b.sizeFrom + (b.sizeTo - b.sizeFrom) * Math.min(1, t * 1.5);
      const reached = since >= b.delay;
      b.light = near(b.light, reached || !b.lightTo ? b.lightTo : 0, speed);
      const key = b.placed.node.key;
      // A node jumps when the change arrives.
      const jump = this.chosen && this.focused && b.lightTo && b.delay && reached ? Math.sin(Math.PI * Math.min(1, (since - b.delay) / 420)) * 0.45 : 0;
      busy ||= b.light !== b.lightTo || (this.chosen !== null && b.lightTo === 1 && since < b.delay + 420);
      const scale = b.size * (key === this.chosen ? 1.25 : key === this.hovered ? 1.15 : 1) * (0.72 + 0.28 * b.light) + jump * 0.3;
      size.setScalar(Math.max(scale, 1e-4));
      const mesh = this.meshes.get(b.form)!;
      mesh.setMatrixAt(b.slot, matrix.compose(new Vector3(b.at.x, b.at.y + jump + FEET[b.form] * scale, b.at.z), turn, size));
      (mesh.geometry.getAttribute('light') as BufferAttribute).setX(b.slot, 0.12 + 0.88 * b.light);
    }
    for (const m of this.meshes.values()) {
      m.instanceMatrix.needsUpdate = true;
      m.geometry.getAttribute('light').needsUpdate = true;
    }

    const halo = this.byKey.get(this.chosen ?? this.hovered ?? '');
    this.halo.visible = !!halo && !!this.colors['ink'];
    if (halo && this.halo.visible) {
      this.halo.material.color.copy(this.colors['ink']);
      const wave = this.calm || !this.chosen ? 0 : (since % 1500) / 1500;
      this.halo.position.copy(halo.at).setY(halo.at.y + 0.03);
      this.halo.scale.setScalar(halo.size * (1.2 + wave * 0.9));
      this.halo.material.opacity = 1 - wave;
    }

    for (const o of this.grounds.children) {
      const plate = o as Mesh<BufferGeometry, MeshStandardMaterial>;
      const p = plate.userData as Plate;
      const t = ease((passed - (p.at[1] / top) * SPREAD) / (TRAVEL * 0.7));
      const dim = this.focused ? 0.6 : 1;
      plate.material.opacity = t * dim * (p.verdict ? 0.85 : 0.5);
      ((plate.children[0] as LineLoop).material as LineBasicMaterial).opacity = t * dim * 0.8;
      plate.scale.setScalar(0.9 + 0.1 * t);
    }

    const g = this.links.geometry;
    if (this.layout.edges.length) {
      const [upper, lower, state] = ['upper', 'lower', 'state'].map((n) => g.getAttribute(n) as BufferAttribute);
      this.layout.edges.forEach((e, i) => {
        const { upper: u, lower: l } = ends(e);
        const [a, b] = [this.byKey.get(u)!, this.byKey.get(l)!];
        upper.setXYZ(i, a.at.x, a.at.y + 0.05, a.at.z);
        lower.setXYZ(i, b.at.x, b.at.y + 0.9 * b.size, b.at.z);
        const waiting = this.strengthTo[i] === 1 && since < this.linkDelay[i];
        this.strength[i] = near(this.strength[i], waiting ? 0.03 : this.strengthTo[i], speed);
        busy ||= this.strength[i] !== this.strengthTo[i];
        state.setX(i, this.strength[i]);
        state.setZ(i, this.linkDelay[i] / 1000);
      });
      upper.needsUpdate = lower.needsUpdate = state.needsUpdate = true;
    }
    const u = this.links.material.uniforms;
    u['grown'].value = ease((passed - TRAVEL * 0.7) / (SPREAD + 900));
    u['time'].value = this.calm ? -1 : since / 1000;
    u['wide'].value = this.pose.distance * 0.0011;

    const moving = this.look(speed);
    const reachOf = this.layout.plates.reduce((m, p) => Math.max(m, Math.abs(p.at[0]) + p.width / 2, p.depth), 4) + top / 2;
    this.sun.target.position.set(0, top / 2, 0);
    this.sun.position.set(-0.25, 1, 0.35).multiplyScalar(reachOf * 2).add(this.sun.target.position);
    const s = this.sun.shadow.camera;
    [s.left, s.right, s.top, s.bottom, s.near, s.far] = [-reachOf, reachOf, reachOf, -reachOf, 0.1, reachOf * 5];
    s.updateProjectionMatrix();
    return busy || moving || (this.focused !== null && !this.calm);
  }

  // ---- Hands ----

  private listen(on: EventTarget, name: string, action: (e: Event) => void): void {
    on.addEventListener(name, action, { passive: false });
    this.undo.push(() => on.removeEventListener(name, action));
  }

  private pressed(e: PointerEvent): void {
    this.pointers.set(e.pointerId, { x: e.offsetX, y: e.offsetY });
    this.drag = { moved: this.drag?.moved ?? 0, pan: e.button === 2 || e.button === 1 || e.shiftKey };
    if (e.pointerType !== 'touch') {
      this.canvas.setPointerCapture(e.pointerId);
    }
  }

  private moved(e: PointerEvent): void {
    const old = this.pointers.get(e.pointerId);
    const now = { x: e.offsetX, y: e.offsetY };
    if (!old || !this.drag) {
      if (e.pointerType !== 'touch') {
        this.hover(this.under(now));
      }
      return;
    }
    const [x, y] = [now.x - old.x, now.y - old.y];
    this.drag.moved += Math.abs(x) + Math.abs(y);
    if (this.drag.moved > 4) {
      this.fitted = false;
      this.hover(null);
      if (this.pointers.size === 2) {
        const other = [...this.pointers].find(([id]) => id !== e.pointerId)![1];
        this.zoom(Math.hypot(now.x - other.x, now.y - other.y) / Math.max(1, Math.hypot(old.x - other.x, old.y - other.y)));
        this.shift(x / 2, y / 2);
      } else if (this.drag.pan) {
        this.shift(x, y);
      } else {
        this.wanted.around -= x * 0.006;
        this.wanted.above = Math.max(0.08, Math.min(1.4, this.wanted.above + y * 0.005));
      }
      this.wake();
    }
    this.pointers.set(e.pointerId, now);
  }

  private released(e: PointerEvent): void {
    const still = this.drag && this.drag.moved <= 4 && this.pointers.size === 1 && e.button === 0;
    this.dropped(e);
    if (still) {
      this.events.pick(this.under({ x: e.offsetX, y: e.offsetY }));
    }
  }

  private dropped(e: PointerEvent): void {
    this.pointers.delete(e.pointerId);
    if (!this.pointers.size) {
      this.drag = null;
    }
  }

  private wheeled(e: WheelEvent): void {
    e.preventDefault();
    const size = this.renderer.getSize(new Vector2());
    const by = Math.exp(-e.deltaY * (e.deltaMode === 1 ? 0.03 : 0.0012));
    const before = this.wanted.distance;
    this.zoom(by);
    // What is under the pointer stays there.
    const t = 1 - this.wanted.distance / before;
    this.shift((this.insets.left + (size.x - this.insets.left - this.insets.right) / 2 - e.offsetX) * t, (this.insets.top + (size.y - this.insets.top - this.insets.bottom) / 2 - e.offsetY) * t, before);
  }

  /** Moves the picture by so many pixels. */
  private shift(x: number, y: number, distance = this.wanted.distance): void {
    const { right, up } = axes(this.wanted);
    const unit = (2 * distance * Math.tan((this.camera.fov * Math.PI) / 360)) / this.renderer.getSize(new Vector2()).y;
    this.wanted.target.addScaledVector(right, -x * unit).addScaledVector(up, y * unit);
  }

  private hover(key: string | null): void {
    if (key !== this.hovered) {
      this.hovered = key;
      this.canvas.style.cursor = key ? 'pointer' : '';
      this.events.hover(key);
      this.focus();
    }
  }

  private under(p: Point): string | null {
    const size = this.renderer.getSize(new Vector2());
    const ray = new Raycaster();
    ray.setFromCamera(new Vector2((p.x / size.x) * 2 - 1, 1 - (p.y / size.y) * 2), this.camera);
    let best: { distance: number; key: string | null } = { distance: Infinity, key: null };
    for (const b of this.bodies) {
      const at = new Vector3(b.at.x, b.at.y + 0.45 * b.size, b.at.z);
      const distance = at.distanceTo(ray.ray.origin);
      if (distance < best.distance && ray.ray.distanceToPoint(at) < 0.62 * b.size) {
        best = { distance, key: b.placed.node.key };
      }
    }
    return best.key;
  }
}

function axes(p: { around: number; above: number }): { back: Vector3; right: Vector3; up: Vector3 } {
  const back = new Vector3(Math.sin(p.around) * Math.cos(p.above), Math.sin(p.above), Math.cos(p.around) * Math.cos(p.above));
  const right = new Vector3(Math.cos(p.around), 0, -Math.sin(p.around));
  return { back, right, up: new Vector3().crossVectors(back, right) };
}

/** Lets each solid fade into the page by its attribute "light". */
function fading(material: MeshPhysicalMaterial, form: Form, backdrop: { value: Vector3 }): MeshPhysicalMaterial {
  const before = material.onBeforeCompile;
  material.onBeforeCompile = (shader, renderer) => {
    before.call(material, shader, renderer);
    shader.uniforms['backdrop'] = backdrop;
    shader.vertexShader = shader.vertexShader.replace('#include <common>', '#include <common>\nattribute float light;\nvarying float vLight;').replace('#include <begin_vertex>', '#include <begin_vertex>\nvLight = light;');
    shader.fragmentShader = shader.fragmentShader
      .replace('#include <common>', '#include <common>\nuniform vec3 backdrop;\nvarying float vLight;')
      .replace('#include <dithering_fragment>', '#include <dithering_fragment>\ngl_FragColor.rgb = mix(backdrop, gl_FragColor.rgb, vLight);');
  };
  material.customProgramCacheKey = () => `map ${form}`; // the text of the function above is the same for all
  return material;
}

function rounded(width: number, depth: number, r: number): Shape {
  const [x, y] = [width / 2, depth / 2];
  return new Shape()
    .moveTo(-x + r, -y)
    .lineTo(x - r, -y)
    .quadraticCurveTo(x, -y, x, -y + r)
    .lineTo(x, y - r)
    .quadraticCurveTo(x, y, x - r, y)
    .lineTo(-x + r, y)
    .quadraticCurveTo(-x, y, -x, y - r)
    .lineTo(-x, -y + r)
    .quadraticCurveTo(-x, -y, -x + r, -y);
}

/** Ribbons that always face the camera. Light runs up the ones along which a change spreads. */
function linkMaterial(): ShaderMaterial {
  return new ShaderMaterial({
    transparent: true,
    depthWrite: false,
    side: DoubleSide,
    uniforms: { time: { value: -1 }, grown: { value: 0 }, wide: { value: 0.05 } },
    vertexShader: `
      attribute vec3 upper, lower, tint, state;
      uniform float wide;
      varying float vUp, vSide, vStrength, vPulse, vDelay;
      varying vec3 vTint;
      vec3 along(float t) {
        // Between two floors a link hangs down. Within one it is an arch.
        float h = max(upper.y - lower.y, 0.0);
        float arch = 1.0 - smoothstep(0.5, 1.5, h);
        vec3 a = upper + vec3(0.0, mix(-h * 0.55, 2.2, arch), 0.0);
        vec3 b = lower + vec3(0.0, mix(h * 0.55, 2.0, arch), 0.0);
        float s = 1.0 - t;
        return upper * s * s * s + a * 3.0 * s * s * t + b * 3.0 * s * t * t + lower * t * t * t;
      }
      void main() {
        float t = position.x;
        vec4 here = viewMatrix * vec4(along(t), 1.0);
        vec3 way = (viewMatrix * vec4(along(min(1.0, t + 0.02)) - along(max(0.0, t - 0.02)), 0.0)).xyz;
        vec2 across = normalize(vec2(-way.y, way.x) + 1e-5);
        here.xy += across * position.y * wide * (state.x > 0.35 ? 1.0 + 1.6 * state.x : 1.0);
        vUp = 1.0 - t;
        vSide = position.y;
        vStrength = state.x;
        vPulse = state.y;
        vDelay = state.z;
        vTint = tint;
        gl_Position = projectionMatrix * here;
      }`,
    fragmentShader: `
      uniform float time, grown;
      varying float vUp, vSide, vStrength, vPulse, vDelay;
      varying vec3 vTint;
      void main() {
        if (vUp > grown) discard;
        float soft = 1.0 - smoothstep(0.45, 1.0, abs(vSide));
        float light = 0.0;
        if (vPulse > 0.5 && time >= 0.0) {
          float head = fract((time - vDelay) * 0.55) * 1.3;
          float behind = head - vUp;
          light = behind > 0.0 ? exp(-behind * 7.0) : exp(behind * 60.0);
        }
        gl_FragColor = vec4(mix(vTint, vec3(1.0), light * 0.55), soft * min(1.0, vStrength * (vPulse > 0.5 ? 0.6 + light : 1.0)));
        #include <colorspace_fragment>
      }`,
  });
}
