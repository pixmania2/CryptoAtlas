import {
  BufferAttribute, BufferGeometry, Color, ConeGeometry, DirectionalLight, DoubleSide, Group, HemisphereLight, InstancedMesh,
  LineBasicMaterial, LineSegments, Material, Matrix4, Mesh, MeshBasicMaterial, MeshPhysicalMaterial, MeshStandardMaterial, NeutralToneMapping,
  NormalBlending, OctahedronGeometry, PCFShadowMap, PMREMGenerator, PerspectiveCamera, PlaneGeometry, Points, Quaternion, Raycaster, Scene, ShaderMaterial, ShadowMaterial,
  SphereGeometry, TorusGeometry, Vector2, Vector3, WebGLRenderer,
} from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';
import { RoundedBoxGeometry } from 'three/addons/geometries/RoundedBoxGeometry.js';
import { Verdict } from '../model';
import { Plan } from '../risk/model';
import { VERDICTS } from '../words';
import { Arrangement, Solid, View, along, arrange, onGlobe, onMap, radius, territories } from './arrange';

/** The part of the picture that no text covers, in pixels from each edge. */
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

export interface StageEvents {
  /** Where the labels of the current view stand on the screen, after each frame, and how far it has arrived, from 0 to 1. */
  frame(points: Point[], arrived: number): void;
  hover(solid: Solid | null, at: Point): void;
  pick(solid: Solid): void;
}

/** From where each view is seen: around, and above the horizon. */
const ANGLES: Record<View, [number, number]> = {
  globe: [0, 0.2],
  map: [0, 0.92],
  kinds: [-0.3, 0.26],
  time: [-0.55, 0.42],
  plan: [-0.2, 0.6],
};
const TRAVEL = 1500; // milliseconds for a change of view
const SPREAD = 550; // between the first solid that leaves and the last
/** Points for each crystal that light and particles are drawn with. */
const MOTES = 9;
const PARALLELS = [-0.94, -0.7, -0.35, 0, 0.35, 0.7, 0.94];

interface Pose {
  target: Vector3;
  around: number;
  above: number;
  distance: number;
  /** Moves the picture so that its middle is the middle of the free area. */
  x: number;
  y: number;
}

/** Draws every use of cryptography as a solid and moves the solids from one view to the next. */
export class Stage {
  private readonly renderer: WebGLRenderer;
  private readonly scene = new Scene();
  private readonly camera = new PerspectiveCamera(32, 1, 0.1, 2000);
  private readonly world = new Group();
  private readonly sun = new DirectionalLight(0xffffff, 2.9);
  private readonly floor = new Mesh(new PlaneGeometry(1, 1), new ShadowMaterial({ opacity: 0.22 }));
  private readonly wall = new Mesh(new PlaneGeometry(1, 1), new MeshBasicMaterial({ transparent: true, opacity: 0, side: DoubleSide, depthWrite: false }));
  private readonly lines = new LineSegments(new BufferGeometry(), new LineBasicMaterial({ transparent: true }));
  private readonly borders = new LineSegments(new BufferGeometry(), new LineBasicMaterial({ transparent: true }));
  private readonly land = new Mesh(new BufferGeometry(), new MeshStandardMaterial({ roughness: 0.95, side: DoubleSide, transparent: true, polygonOffset: true, polygonOffsetFactor: 2, polygonOffsetUnits: 2 }));
  private readonly rim = new LineSegments(
    new BufferGeometry().setAttribute('position', new BufferAttribute(new Float32Array([-0.5, -0.5, 0, 0.5, -0.5, 0, 0.5, -0.5, 0, 0.5, 0.5, 0, 0.5, 0.5, 0, -0.5, 0.5, 0, -0.5, 0.5, 0, -0.5, -0.5, 0]), 3)),
    new LineBasicMaterial({ transparent: true }),
  );
  private readonly sparks = new Points(new BufferGeometry(), sparkMaterial());
  private meshes: Record<Verdict | 'lower' | 'core' | 'done', InstancedMesh> | null = null;

  private all: Solid[] = [];
  /** The place of each solid in the mesh of its verdict, and in the mesh of what is replaced. */
  private slots: { own: number; done: number }[] = [];
  private plan?: Plan;
  private view: View = 'globe';
  private arrangement: Arrangement = arrange('globe', []);
  private insets: Insets = { left: 0, top: 0, right: 0, bottom: 0 };
  private calm = false;

  /** Seven numbers for each solid: place, then size, then the way up. */
  private from = new Float32Array(0);
  private now = new Float32Array(0);
  private to = new Float32Array(0);
  private order: number[] = [];
  /** How far each crystal is open and each solid is replaced, now and in the end. */
  private open = new Float32Array(0);
  private openTo = new Float32Array(0);
  private done = new Float32Array(0);
  private doneTo = new Float32Array(0);
  private began = -1e9;
  private together = false;
  /** 0 for the globe, 1 for the map. */
  private flat = 0;
  private flatFrom = 0;
  private landFrom = 0;
  private landNow = 0;
  private spin = 0;
  private spinFrom = 0;

  private pose: Pose = { target: new Vector3(), around: 0, above: 0.2, distance: 30, x: 0, y: 0 };
  private poseFrom: Pose = this.pose;
  private poseTo: Pose = this.pose;
  private turn = 0;
  private turnTo = 0;
  private year = 2038;
  private wallAt = 2038;
  private hovered = -1;
  private pointer: Point | null = null;
  private drag: { x: number; turn: number; moved: boolean } | null = null;

  private request = 0;
  private last = 0;
  private onScreen = true;
  private readonly undo: (() => void)[] = [];

  /** Throws when the browser cannot draw in 3D. */
  constructor(private readonly canvas: HTMLCanvasElement, private readonly events: StageEvents) {
    this.renderer = new WebGLRenderer({ canvas, antialias: true, alpha: true, powerPreference: 'high-performance' });
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    this.sparks.material.uniforms['ratio'].value = this.renderer.getPixelRatio();
    this.renderer.toneMapping = NeutralToneMapping;
    this.renderer.shadowMap.enabled = true;
    this.renderer.shadowMap.type = PCFShadowMap;
    const light = new PMREMGenerator(this.renderer);
    const room = new RoomEnvironment();
    this.scene.environmentIntensity = 0.62;
    this.scene.environment = light.fromScene(room, 0.03).texture;
    room.dispose();
    light.dispose();

    this.sun.castShadow = true;
    this.sun.shadow.mapSize.set(2048, 2048);
    this.sun.shadow.radius = 5;
    this.sun.shadow.normalBias = 0.05;
    this.floor.rotation.x = -Math.PI / 2;
    this.floor.receiveShadow = true;
    this.land.receiveShadow = true;
    this.wall.rotation.y = Math.PI / 2;
    this.wall.add(this.rim);
    this.sparks.frustumCulled = false;
    this.world.add(this.land, this.borders, this.lines, this.wall, this.sparks);
    this.scene.add(this.world, this.floor, this.sun, this.sun.target, new HemisphereLight(0xffffff, 0x889090, 0.35));

    this.listen(canvas, 'pointermove', (e) => this.moved(e as PointerEvent));
    this.listen(canvas, 'pointerdown', (e) => this.pressed(e as PointerEvent));
    this.listen(canvas, 'pointerup', () => this.released());
    this.listen(canvas, 'pointercancel', () => (this.drag = null));
    this.listen(canvas, 'pointerleave', () => this.left());
    this.listen(document, 'visibilitychange', () => this.wake());
    const seen = new IntersectionObserver(([e]) => {
      this.onScreen = e.isIntersecting;
      this.wake();
    });
    seen.observe(canvas);
    this.undo.push(() => seen.disconnect());
  }

  dispose(): void {
    cancelAnimationFrame(this.request);
    this.undo.forEach((u) => u());
    this.clear();
    for (const o of [this.floor, this.wall, this.rim, this.lines, this.borders, this.land, this.sparks]) {
      o.geometry.dispose();
      (o.material as Material).dispose();
    }
    this.scene.environment?.dispose();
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
    this.poseTo = this.frame(this.view);
    if (performance.now() - this.began > TRAVEL + SPREAD) {
      this.pose = this.poseFrom = this.poseTo;
    }
    this.wake();
  }

  /** Colours come from the page, so the picture follows its light and dark scheme. */
  paint(color: (name: string) => string): void {
    const set = (m: Material, name: string) => (m as MeshStandardMaterial).color.set(new Color(color(name)));
    if (this.meshes) {
      for (const v of VERDICTS) {
        set(this.meshes[v].material as Material, v.toLowerCase());
      }
      set(this.meshes.lower.material as Material, 'quantum');
      set(this.meshes.done.material as Material, 'ok');
      set(this.meshes.core.material as Material, 'ink');
    }
    set(this.land.material, 'sunk');
    set(this.borders.material, 'edge');
    set(this.lines.material, 'edge');
    set(this.wall.material, 'quantum');
    set(this.rim.material, 'quantum');
    this.sparks.material.uniforms['color'].value.set(new Color(color('quantum')));
    this.wake();
  }

  /** Shows these solids. The first ones to arrive gather from all around. */
  show(all: Solid[], plan: Plan | undefined): void {
    const same = all.length === this.all.length && all.every((s, i) => s.id === this.all[i].id);
    this.all = all;
    this.plan = plan;
    if (!same) {
      this.build();
    }
    this.go(this.view);
  }

  /** Moves to a view, from wherever everything is at this moment. */
  go(view: View): void {
    // The globe unrolls into the map, so between these two the solids must stay on the ground.
    this.together = ['globe', 'map'].includes(view) && ['globe', 'map'].includes(this.view) && this.landNow > 0.5;
    this.view = view;
    this.arrangement = arrange(view, this.all, this.plan);
    this.from.set(this.now);
    this.arrangement.spots.forEach((s, i) => this.to.set([...s.at, s.shown ? 1 : 0, ...s.up], i * 7));
    const [low, high] = [this.arrangement.low[0], this.arrangement.high[0]];
    this.order = this.arrangement.spots.map((s) => (s.at[0] - low) / Math.max(1, high - low)); // from the left to the right
    this.flatFrom = this.flat;
    this.landFrom = this.landNow;
    this.spin = Math.atan2(Math.sin(this.spin), Math.cos(this.spin)); // the short way back
    this.spinFrom = this.spin;
    this.poseFrom = this.pose;
    this.poseTo = this.frame(view);
    this.turn = Math.atan2(Math.sin(this.turn), Math.cos(this.turn));
    this.turnTo = 0;
    this.began = performance.now();
    const points = this.arrangement.lines.flatMap((l) => [...l.from, ...l.to]);
    this.lines.geometry.setAttribute('position', new BufferAttribute(new Float32Array(points), 3));
    this.lines.geometry.computeBoundingSphere();
    this.wall.scale.set(this.arrangement.high[2] - this.arrangement.low[2], this.arrangement.high[1], 1);
    this.hover(-1);
    this.wake();
  }

  /** Breaks open what still matters after Q-Day. */
  qDay(year: number): void {
    this.year = year;
    this.wake();
  }

  /** Replaces what the plan has changed after so many years. Null for today. */
  finished(years: number | null): void {
    this.all.forEach((s, i) => (this.doneTo[i] = years !== null && s.fixed !== null && s.fixed <= years + 1e-9 ? 1 : 0));
    this.wake();
  }

  private listen(on: EventTarget, name: string, action: (e: Event) => void): void {
    on.addEventListener(name, action);
    this.undo.push(() => on.removeEventListener(name, action));
  }

  private clear(): void {
    for (const m of Object.values(this.meshes ?? {})) {
      this.world.remove(m);
      m.geometry.dispose();
      (m.material as Material).dispose();
      m.dispose();
    }
    this.meshes = null;
  }

  private build(): void {
    this.clear();
    const n = this.all.length;
    // A mesh holds only its own solids, so that a large project does not draw thousands of invisible ones.
    const counts: Record<Verdict, number> = { WEAK: 0, QUANTUM: 0, WITHDRAWN: 0, UNKNOWN: 0, OK: 0 };
    let replaceable = 0;
    this.slots = this.all.map((s) => ({ own: counts[s.verdict]++, done: s.verdict === 'OK' ? -1 : replaceable++ }));
    const mesh = (many: number, geometry: BufferGeometry, material: Material) => {
      const m = new InstancedMesh(geometry, material, Math.max(1, many));
      m.count = many;
      m.castShadow = m.receiveShadow = true;
      m.frustumCulled = false;
      this.world.add(m);
      return m;
    };
    const solid = (roughness: number, flatShading = false) => new MeshPhysicalMaterial({ roughness, flatShading, clearcoat: 0.5, clearcoatRoughness: 0.25 });
    const crystal = () => cut(new MeshPhysicalMaterial({ roughness: 0.16, metalness: 0.25, flatShading: true, clearcoat: 1, clearcoatRoughness: 0.05, iridescence: 0.8, iridescenceIOR: 1.5, envMapIntensity: 1.7 }));
    const half = (down: boolean) => {
      const g = facets(new ConeGeometry(0.56, 0.58, 4)).translate(0, 0.29, 0).rotateY(0.3);
      return down ? g.rotateX(Math.PI).rotateY(0.6) : g; // turned back, so that the two halves meet
    };
    const ball = () => (n > 500 ? new SphereGeometry(0.42, 16, 11) : new SphereGeometry(0.42, 28, 18));
    this.meshes = {
      WEAK: mesh(counts.WEAK, new ConeGeometry(0.6, 0.98, 3).rotateY(Math.PI + 0.25), solid(0.32, true)),
      QUANTUM: mesh(counts.QUANTUM, half(false), crystal()),
      lower: mesh(counts.QUANTUM, half(true), crystal()),
      core: mesh(counts.QUANTUM, new OctahedronGeometry(0.15), new MeshBasicMaterial({ toneMapped: false })),
      WITHDRAWN: mesh(counts.WITHDRAWN, new RoundedBoxGeometry(0.78, 0.78, 0.78, 3, 0.09), solid(0.4)),
      UNKNOWN: mesh(counts.UNKNOWN, new TorusGeometry(0.33, 0.13, 14, 36), solid(0.45)),
      OK: mesh(counts.OK, ball(), solid(0.28)),
      done: mesh(replaceable, ball(), solid(0.28)),
    };

    const spots = arrange(this.view, this.all, this.plan).spots;
    const r = radius(n);
    this.now = new Float32Array(n * 7);
    spots.forEach((s, i) => {
      const [x, y, z] = s.at;
      this.now.set([x * 2.6, (y - r) * 2.6 + r, z * 2.6, 0, ...s.up], i * 7);
    });
    this.from = this.now.slice();
    this.to = this.now.slice();
    this.open = new Float32Array(n);
    this.openTo = new Float32Array(n);
    this.done = new Float32Array(n);
    this.doneTo = new Float32Array(n);
    this.unroll(true);
    const g = this.sparks.geometry;
    for (const [name, size] of [['position', 3], ['seed', 1], ['strength', 1]] as const) {
      g.setAttribute(name, new BufferAttribute(new Float32Array(n * MOTES * size), size));
    }
    const seed = g.getAttribute('seed') as BufferAttribute;
    for (let i = 0; i < n * MOTES; i++) {
      seed.setX(i, i % MOTES === 0 ? 0 : ((i * 0.618034) % 1) + 0.0001); // the first of each is its glow, which stays
    }
  }

  /** Bends the ground between the globe and the map. The meridians are the borders between parts. */
  private unroll(rebuild = false): void {
    const r = radius(this.all.length);
    const point = (longitude: number, height: number, lift: number) => {
      const a = onGlobe(longitude, height, r + lift);
      const b = onMap(longitude, height, r);
      a[1] -= lift;
      b[1] += lift;
      return a.map((x, i) => x + (b[i] - x) * this.flat);
    };
    const [wide, high] = [72, 28];
    const land: number[] = [];
    for (let y = 0; y <= high; y++) {
      for (let x = 0; x <= wide; x++) {
        // Even steps of latitude, because even steps of height would make the poles pointed.
        land.push(...point((x / wide) * 2 * Math.PI - Math.PI, Math.sin((y / high) * Math.PI - Math.PI / 2), 0));
      }
    }
    const borders: number[] = [];
    const line = (n: number, at: (t: number) => number[]) => {
      for (let i = 0; i < n; i++) {
        borders.push(...at(i / n), ...at((i + 1) / n));
      }
    };
    for (const t of territories(this.all)) {
      line(32, (x) => point(t.west, Math.sin((x - 0.5) * Math.PI), 0.02));
    }
    line(32, (x) => point(Math.PI, Math.sin((x - 0.5) * Math.PI), 0.02));
    for (const p of [-1, ...PARALLELS, 1]) {
      line(72, (x) => point(x * 2 * Math.PI - Math.PI, p, 0.02));
    }
    const put = (g: BufferGeometry, values: number[]) => {
      const old = g.getAttribute('position') as BufferAttribute | undefined;
      if (old && old.array.length === values.length) {
        old.set(values);
        old.needsUpdate = true;
      } else {
        g.setAttribute('position', new BufferAttribute(new Float32Array(values), 3));
      }
    };
    put(this.land.geometry, land);
    put(this.borders.geometry, borders);
    if (rebuild) {
      const index: number[] = [];
      for (let y = 0; y < high; y++) {
        for (let x = 0; x < wide; x++) {
          const a = y * (wide + 1) + x;
          index.push(a, a + 1, a + wide + 1, a + 1, a + wide + 2, a + wide + 1);
        }
      }
      this.land.geometry.setIndex(index);
    }
    this.land.geometry.computeVertexNormals();
    this.land.geometry.computeBoundingSphere();
    this.borders.geometry.computeBoundingSphere();
  }

  /** The nearest place of the camera from which a view fits into the free area. */
  private frame(view: View): Pose {
    const { low, high } = this.arrangement;
    const size = this.renderer.getSize(new Vector2());
    const free = { width: Math.max(80, size.x - this.insets.left - this.insets.right), height: Math.max(80, size.y - this.insets.top - this.insets.bottom) };
    const target = new Vector3((low[0] + high[0]) / 2, (low[1] + high[1]) / 2, (low[2] + high[2]) / 2);
    const [around, above] = ANGLES[view];
    const corners = [low, high].flatMap((a) => [low, high].flatMap((b) => [low, high].map((c) => new Vector3(a[0], b[1], c[2]).sub(target))));
    const back = new Vector3(Math.sin(around) * Math.cos(above), Math.sin(above), Math.cos(around) * Math.cos(above));
    const right = new Vector3(Math.cos(around), 0, -Math.sin(around));
    const up = new Vector3().crossVectors(back, right);
    const focal = size.y / 2 / Math.tan((this.camera.fov * Math.PI) / 360);
    const bounds = (distance: number) => {
      const b = { left: Infinity, right: -Infinity, bottom: Infinity, top: -Infinity };
      for (const c of corners) {
        const scale = focal / Math.max(0.01, distance - c.dot(back));
        b.left = Math.min(b.left, c.dot(right) * scale);
        b.right = Math.max(b.right, c.dot(right) * scale);
        b.bottom = Math.min(b.bottom, c.dot(up) * scale);
        b.top = Math.max(b.top, c.dot(up) * scale);
      }
      return b;
    };
    let near = Math.max(...corners.map((c) => c.dot(back))) + 0.5;
    let far = 1500;
    for (let i = 0; i < 40; i++) {
      const middle = (near + far) / 2;
      const b = bounds(middle);
      if (b.right - b.left <= free.width && b.top - b.bottom <= free.height) {
        far = middle;
      } else {
        near = middle;
      }
    }
    const b = bounds(far);
    return {
      target,
      around,
      above,
      distance: far,
      x: size.x / 2 - (this.insets.left + free.width / 2) + (b.left + b.right) / 2,
      y: size.y / 2 - (this.insets.top + free.height / 2) - (b.top + b.bottom) / 2,
    };
  }

  private wake(): void {
    if (!this.request && this.onScreen && !document.hidden) {
      this.last = performance.now();
      this.request = requestAnimationFrame((t) => this.tick(t));
    }
  }

  private tick(time: number): void {
    this.request = 0;
    const step = Math.min(50, Math.max(0, time - this.last));
    this.last = time;
    if (this.advance(time, step)) {
      this.request = requestAnimationFrame((t) => this.tick(t));
    }
    this.renderer.render(this.scene, this.camera);
    this.events.frame(this.arrangement.labels.map((l) => this.project(l.at)), this.calm ? 1 : Math.min(1, Math.max(0, (time - this.began) / TRAVEL)));
  }

  /** Moves everything on by one frame, and says whether there is more to come. */
  private advance(time: number, step: number): boolean {
    const passed = this.calm ? Infinity : time - this.began;
    const whole = ease(passed / TRAVEL);
    const n = this.all.length;
    for (let i = 0; i < n; i++) {
      const t = this.together ? whole : ease((passed - this.order[i] * SPREAD) / TRAVEL);
      const lift = this.together || t === 1 ? 0 : Math.sin(Math.PI * t) * 1.6;
      for (let k = i * 7; k < i * 7 + 7; k++) {
        this.now[k] = this.from[k] + (this.to[k] - this.from[k]) * t;
      }
      this.now[i * 7 + 1] += lift;
    }

    const flatTo = this.view === 'globe' ? 0 : 1;
    const landTo = this.view === 'globe' || this.view === 'map' ? 1 : 0;
    const flat = this.flatFrom + (flatTo - this.flatFrom) * whole;
    this.landNow = this.landFrom + (landTo - this.landFrom) * Math.min(1, whole * 1.6);
    if (flat !== this.flat) {
      this.flat = flat;
      this.unroll();
    }
    this.land.visible = this.borders.visible = this.landNow > 0.01;
    this.land.material.opacity = this.landNow;
    this.borders.material.opacity = this.landNow * 0.55;
    this.lines.material.opacity = whole * 0.6;
    this.floor.visible = this.view !== 'globe';

    const turning = this.view === 'globe' && !this.calm;
    if (turning) {
      this.spin += this.drag || this.hovered >= 0 ? 0 : step * 0.00013;
    } else {
      this.spin = this.spinFrom * (1 - whole);
    }
    this.world.rotation.y = this.spin;

    const speed = this.calm ? 1 : 1 - Math.exp(-step / 130);
    let busy = passed < TRAVEL + SPREAD;
    this.aim();
    for (let i = 0; i < n; i++) {
      this.open[i] = near(this.open[i], this.openTo[i], speed);
      this.done[i] = near(this.done[i], this.doneTo[i], speed);
      busy ||= this.open[i] !== this.openTo[i] || this.done[i] !== this.doneTo[i];
    }
    this.wallAt = near(this.wallAt, this.year, speed);
    this.turn = near(this.turn, this.turnTo, speed);
    busy ||= this.wallAt !== this.year || this.turn !== this.turnTo;
    this.wall.material.opacity = whole * 0.12;
    this.rim.material.opacity = whole * 0.9;
    this.wall.visible = this.view === 'time';
    const { low, high } = this.arrangement;
    this.wall.position.set(along(this.wallAt), high[1] / 2, (low[2] + high[2]) / 2);

    this.look(whole);
    this.place(time);
    const leaking = !this.calm && this.open.some((o) => o > 0);
    return (busy || turning || leaking) && this.onScreen && !document.hidden;
  }

  private aim(): void {
    for (let i = 0; i < this.all.length; i++) {
      const s = this.all[i];
      this.openTo[i] = this.view === 'time' && s.verdict === 'QUANTUM' && s.until !== null && s.until > this.year ? 1 : 0;
    }
  }

  private look(t: number): void {
    const [a, b] = [this.poseFrom, this.poseTo];
    const mix = (x: number, y: number) => x + (y - x) * t;
    const p = (this.pose = {
      target: a.target.clone().lerp(b.target, t),
      around: mix(a.around, b.around),
      above: mix(a.above, b.above),
      distance: mix(a.distance, b.distance),
      x: mix(a.x, b.x),
      y: mix(a.y, b.y),
    });
    const around = p.around + this.turn;
    this.camera.position.set(Math.sin(around) * Math.cos(p.above), Math.sin(p.above), Math.cos(around) * Math.cos(p.above)).multiplyScalar(p.distance).add(p.target);
    this.camera.lookAt(p.target);
    this.camera.near = p.distance / 50;
    this.camera.far = p.distance * 6;
    const size = this.renderer.getSize(new Vector2());
    this.camera.setViewOffset(size.x, size.y, p.x, p.y, size.x, size.y);
    this.camera.updateMatrixWorld();

    const { low, high } = this.arrangement;
    const reach = Math.hypot(high[0] - low[0], high[1] - low[1], high[2] - low[2]) / 2 + 2;
    this.sun.target.position.copy(p.target);
    this.sun.position.copy(p.target).add(new Vector3(-0.55, 1.15, 0.6).multiplyScalar(reach * 1.6));
    const s = this.sun.shadow.camera;
    [s.left, s.right, s.top, s.bottom, s.near, s.far] = [-reach, reach, reach, -reach, 0.1, reach * 4.5];
    s.updateProjectionMatrix();
    this.floor.position.set(p.target.x, -0.015, p.target.z);
    this.floor.scale.set(reach * 6, reach * 6, 1);
  }

  private place(time: number): void {
    const m = this.meshes;
    if (!m) {
      return;
    }
    const matrix = new Matrix4();
    const [at, up, size, moved] = [new Vector3(), new Vector3(), new Vector3(), new Vector3()];
    const [stand, tilt] = [new Quaternion(), new Quaternion()];
    const Y = new Vector3(0, 1, 0);
    const X = new Vector3(1, 0, 0);
    const put = (mesh: InstancedMesh, i: number, where: Vector3, how: Quaternion, scale: number) => mesh.setMatrixAt(i, matrix.compose(where, how, size.setScalar(Math.max(scale, 1e-4))));
    for (let i = 0; i < this.all.length; i++) {
      const k = i * 7;
      at.set(this.now[k], this.now[k + 1], this.now[k + 2]);
      stand.setFromUnitVectors(Y, up.set(this.now[k + 4], this.now[k + 5], this.now[k + 6]).normalize());
      const whole = this.now[k + 3] * (i === this.hovered ? 1.3 : 1);
      const left = whole * (1 - this.done[i]);
      const v = this.all[i].verdict;
      const { own, done } = this.slots[i];
      if (v === 'QUANTUM') {
        const open = this.open[i];
        const trembling = open > 0 && open < 1 && !this.calm ? Math.sin(time / 18 + i) * 0.03 : 0;
        moved.copy(at).addScaledVector(up, 0.2 * open);
        put(m.QUANTUM, own, moved, tilt.setFromAxisAngle(X, -0.55 * open + trembling).premultiply(stand), left * (1 - 0.1 * open));
        moved.copy(at).addScaledVector(up, -0.06 * open);
        put(m.lower, own, moved, stand, left * (1 - 0.1 * open));
        this.spark(i, at, open * left);
        put(m.core, own, moved.copy(at).addScaledVector(up, 0.06), stand, left * open);
      } else {
        put(m[v], own, at, stand, left);
      }
      if (done >= 0) {
        put(m.done, done, at, stand, whole * this.done[i]);
      }
    }
    this.sparks.visible = this.open.some((o) => o > 0);
    this.sparks.geometry.getAttribute('position').needsUpdate = this.sparks.geometry.getAttribute('strength').needsUpdate = true;
    this.sparks.material.uniforms['time'].value = this.calm ? 0 : time / 1000;
    this.sparks.material.uniforms['calm'].value = this.calm ? 1 : 0;
    this.sparks.material.uniforms['size'].value = (this.renderer.getSize(new Vector2()).y / 2) * this.camera.projectionMatrix.elements[5];
    for (const x of Object.values(m)) {
      x.instanceMatrix.needsUpdate = true;
    }
  }

  /** Light and particles that escape from a crystal, as far as it is open. */
  private spark(i: number, at: Vector3, strength: number): void {
    const position = this.sparks.geometry.getAttribute('position') as BufferAttribute;
    const strengths = this.sparks.geometry.getAttribute('strength') as BufferAttribute;
    for (let k = i * MOTES; k < (i + 1) * MOTES; k++) {
      position.setXYZ(k, at.x, at.y, at.z);
      strengths.setX(k, strength);
    }
  }

  private project(at: readonly [number, number, number]): Point {
    const size = this.renderer.getSize(new Vector2());
    const p = new Vector3(...at).applyAxisAngle(new Vector3(0, 1, 0), this.spin).project(this.camera);
    return { x: ((p.x + 1) / 2) * size.x, y: ((1 - p.y) / 2) * size.y };
  }

  private moved(e: PointerEvent): void {
    this.pointer = { x: e.offsetX, y: e.offsetY };
    if (this.drag) {
      const by = e.clientX - this.drag.x;
      this.drag.moved ||= Math.abs(by) > 4;
      if (this.drag.moved) {
        const wanted = this.drag.turn - by * 0.006;
        this.turnTo = this.view === 'globe' ? wanted : Math.max(-0.9, Math.min(0.9, wanted));
        this.hover(-1);
      }
      this.wake();
    } else if (e.pointerType !== 'touch') {
      this.hover(this.under(this.pointer));
    }
  }

  private pressed(e: PointerEvent): void {
    this.drag = { x: e.clientX, turn: this.turnTo, moved: false };
    this.pointer = { x: e.offsetX, y: e.offsetY };
    if (e.pointerType !== 'touch') {
      this.canvas.setPointerCapture(e.pointerId);
    }
  }

  private released(): void {
    const still = this.drag && !this.drag.moved;
    this.drag = null;
    const i = still && this.pointer ? this.under(this.pointer) : -1;
    if (i >= 0) {
      this.events.pick(this.all[i]);
    }
  }

  private left(): void {
    this.pointer = null;
    this.hover(-1);
  }

  private hover(i: number): void {
    if (i !== this.hovered || i >= 0) {
      this.hovered = i;
      this.events.hover(this.all[i] ?? null, this.pointer ?? { x: 0, y: 0 });
      this.wake();
    }
  }

  /** The solid at this place on the screen, or -1. */
  private under(p: Point): number {
    const size = this.renderer.getSize(new Vector2());
    const ray = new Raycaster();
    ray.setFromCamera(new Vector2((p.x / size.x) * 2 - 1, 1 - (p.y / size.y) * 2), this.camera);
    let best = { distance: Infinity, i: -1 };
    const at = new Vector3();
    for (let i = 0; i < this.all.length; i++) {
      const k = i * 7;
      if (this.now[k + 3] > 0.5) {
        at.set(this.now[k], this.now[k + 1], this.now[k + 2]).applyAxisAngle(new Vector3(0, 1, 0), this.spin);
        const distance = at.distanceTo(ray.ray.origin);
        if (distance < best.distance && ray.ray.distanceToPoint(at) < 0.5) {
          best = { distance, i };
        }
      }
    }
    // What is behind the globe cannot be pointed at.
    return best.i >= 0 && this.view === 'globe' && best.distance > this.camera.position.distanceTo(new Vector3(0, radius(this.all.length), 0)) ? -1 : best.i;
  }
}

function ease(t: number): number {
  const x = Math.max(0, Math.min(1, t));
  return x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2;
}

function near(now: number, wanted: number, speed: number): number {
  return Math.abs(wanted - now) < 0.004 ? wanted : now + (wanted - now) * speed;
}

/** Gives every corner of a facet its own number, from which the edges can be found when it is drawn. */
function facets(g: BufferGeometry): BufferGeometry {
  const flat = g.toNonIndexed();
  const normal = flat.getAttribute('normal');
  const corner = new Float32Array(normal.count * 3).fill(1);
  for (let i = 0; i < normal.count; i++) {
    if (Math.abs(normal.getY(i)) < 0.95) {
      corner.set([0, 1, 2].map((k) => (i % 3 === k ? 1 : 0)), i * 3);
    }
  }
  flat.setAttribute('corner', new BufferAttribute(corner, 3));
  g.dispose();
  return flat;
}

/** Bright edges and a deeper colour towards the points, as in a cut stone. */
function cut(material: MeshPhysicalMaterial): MeshPhysicalMaterial {
  material.onBeforeCompile = (shader) => {
    shader.vertexShader = shader.vertexShader
      .replace('#include <common>', '#include <common>\nattribute vec3 corner;\nvarying vec3 vCorner;\nvarying float vDepth;')
      .replace('#include <begin_vertex>', '#include <begin_vertex>\nvCorner = corner;\nvDepth = abs(position.y) / 0.58;');
    shader.fragmentShader = shader.fragmentShader
      .replace('#include <common>', '#include <common>\nvarying vec3 vCorner;\nvarying float vDepth;')
      .replace('#include <color_fragment>', '#include <color_fragment>\ndiffuseColor.rgb *= mix(1.15, 0.5, vDepth);')
      .replace(
        '#include <emissivemap_fragment>',
        `#include <emissivemap_fragment>
        vec3 near = vCorner / max(fwidth(vCorner), vec3(1e-4));
        float edge = 1.0 - smoothstep(0.4, 1.8, min(near.x, min(near.y, near.z)));
        totalEmissiveRadiance += (diffuse * 0.5 + 0.35) * edge;`,
      );
  };
  return material;
}

function sparkMaterial(): ShaderMaterial {
  return new ShaderMaterial({
    transparent: true,
    depthWrite: false,
    blending: NormalBlending,
    uniforms: { color: { value: new Color() }, time: { value: 0 }, calm: { value: 0 }, size: { value: 1 }, ratio: { value: 1 } },
    vertexShader: `
      attribute float seed;
      attribute float strength;
      uniform float time, calm, size, ratio;
      varying float vAlpha;
      void main() {
        vec3 at = position;
        float glow = step(seed, 0.0);
        float life = fract(time * (0.16 + 0.1 * fract(seed * 7.0)) + seed * 13.0);
        float turn = seed * 40.0 + life * 2.5;
        at += (1.0 - glow) * vec3(sin(turn) * (0.15 + 0.3 * life), 0.3 + life * 2.6, cos(turn) * (0.15 + 0.3 * life));
        vAlpha = strength * mix(sin(life * 3.14159) * (1.0 - calm), 0.5, glow);
        vec4 eye = modelViewMatrix * vec4(at, 1.0);
        gl_PointSize = ratio * size * mix(0.13, 2.1, glow) / -eye.z;
        gl_Position = projectionMatrix * eye;
      }`,
    fragmentShader: `
      uniform vec3 color;
      varying float vAlpha;
      void main() {
        float d = length(gl_PointCoord - 0.5) * 2.0;
        gl_FragColor = vec4(color, vAlpha * pow(max(0.0, 1.0 - d), 1.6));
        #include <colorspace_fragment>
      }`,
  });
}
