import { Color, DirectionalLight, InstancedMesh, Material, Matrix4, Mesh, Object3D, PerspectiveCamera, PlaneGeometry, Quaternion, Scene, ShadowMaterial, Vector3, WebGLRenderer } from 'three';
import { near, pageColors, studio, sunlight } from '../three/solids';

/** What a picture has to keep in view. */
export interface Frame {
  low: [number, number, number];
  high: [number, number, number];
  /** From where it is seen: around, and above the horizon. */
  around: number;
  above: number;
}

/** What the pictures at the top of the pages have in common: light, camera, colours, and a loop that rests when nothing moves. */
export abstract class Show<T> {
  protected readonly scene = new Scene();
  protected readonly camera = new PerspectiveCamera(26, 1, 0.1, 500);
  protected readonly renderer: WebGLRenderer;
  protected calm = false;
  /** Where the pointer is, from -1 to 1, or null when it is elsewhere. */
  protected pointer: { x: number; y: number } | null = null;
  protected drag: { x: number; turn: number } | null = null;
  protected turn = 0;
  /** Whether dragging turns the picture. Otherwise it leans a little towards the pointer. */
  protected turns = false;

  private readonly sun: DirectionalLight = sunlight();
  private readonly floor = new Mesh(new PlaneGeometry(400, 400), new ShadowMaterial({ opacity: 0.2 }));
  private readonly colors: (name: string) => string;
  private readonly undo: (() => void)[] = [];
  private lean = 0;
  private request = 0;
  private last = 0;
  private onScreen = true;

  /** Throws when the browser cannot draw in 3D. */
  constructor(protected readonly canvas: HTMLCanvasElement) {
    this.renderer = new WebGLRenderer({ canvas, antialias: true, alpha: true });
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    this.undo.push(studio(this.renderer, this.scene));
    this.colors = pageColors(canvas.parentElement!);
    this.floor.rotation.x = -Math.PI / 2;
    this.floor.receiveShadow = true;
    this.sun.shadow.mapSize.set(1024, 1024);
    this.scene.add(this.floor, this.sun, this.sun.target);

    this.listen(canvas, 'pointermove', (e) => this.moved(e as PointerEvent));
    this.listen(canvas, 'pointerleave', () => {
      this.pointer = null;
      this.wake();
    });
    this.listen(canvas, 'pointerdown', (e) => this.pressed(e as PointerEvent));
    this.listen(canvas, 'pointerup', () => (this.drag = null));
    this.listen(canvas, 'pointercancel', () => (this.drag = null));
    this.listen(document, 'visibilitychange', () => this.wake());
    const seen = new IntersectionObserver(([e]) => {
      this.onScreen = e.isIntersecting;
      this.wake();
    });
    seen.observe(canvas);
    const sized = new ResizeObserver(() => this.resize());
    sized.observe(canvas);
    this.undo.push(() => seen.disconnect(), () => sized.disconnect());
  }

  /** Shows this, moving there from what is shown now. */
  abstract show(data: T): void;

  /** What to keep in view. The width and height of the drawing are given as a ratio. */
  protected abstract view(aspect: number): Frame;

  /** Moves on by so many milliseconds, and says whether there is more to come. */
  protected abstract advance(step: number, time: number): boolean;

  /** Takes the colours of the page. */
  protected abstract paint(color: (name: string) => Color): void;

  still(calm: boolean): void {
    this.calm = calm;
    this.wake();
  }

  repaint(): void {
    this.paint((name) => new Color(this.colors(name)));
    this.wake();
  }

  dispose(): void {
    cancelAnimationFrame(this.request);
    this.undo.forEach((u) => u());
    this.scene.traverse((o: Object3D) => {
      const m = o as Mesh;
      m.geometry?.dispose();
      [m.material ?? []].flat().forEach((x: Material) => x.dispose());
      (o as InstancedMesh).isInstancedMesh && (o as InstancedMesh).dispose();
    });
    this.sun.dispose();
    this.renderer.dispose();
  }

  protected resize(): void {
    const { clientWidth: width, clientHeight: height } = this.canvas;
    if (width && height) {
      this.renderer.setSize(width, height, false);
      this.camera.aspect = width / height;
      this.wake();
    }
  }

  protected wake(): void {
    if (!this.request && this.onScreen && !document.hidden) {
      this.last = performance.now();
      this.request = requestAnimationFrame((t) => this.tick(t));
    }
  }

  protected pressed(e: PointerEvent): void {
    if (this.turns) {
      this.drag = { x: e.clientX, turn: this.turn };
      this.canvas.setPointerCapture(e.pointerId);
    }
  }

  private listen(on: EventTarget, name: string, action: (e: Event) => void): void {
    on.addEventListener(name, action);
    this.undo.push(() => on.removeEventListener(name, action));
  }

  private moved(e: PointerEvent): void {
    this.pointer = { x: (e.offsetX / this.canvas.clientWidth) * 2 - 1, y: 1 - (e.offsetY / this.canvas.clientHeight) * 2 };
    if (this.drag) {
      this.turn = this.drag.turn + (e.clientX - this.drag.x) * 0.01;
    }
    this.wake();
  }

  private tick(time: number): void {
    this.request = 0;
    const step = Math.min(40, Math.max(0, time - this.last));
    this.last = time;
    const more = this.advance(step, time);
    const wanted = this.turns || this.calm ? 0 : (this.pointer?.x ?? 0) * 0.16;
    this.lean = near(this.lean, wanted, 1 - Math.exp(-step / 160));
    this.look();
    this.renderer.render(this.scene, this.camera);
    if ((more || this.lean !== wanted) && this.onScreen && !document.hidden) {
      this.request = requestAnimationFrame((t) => this.tick(t));
    }
  }

  /** Puts the camera as near as the frame allows. */
  private look(): void {
    const f = this.view(this.camera.aspect);
    const around = f.around - this.lean;
    const middle = new Vector3((f.low[0] + f.high[0]) / 2, (f.low[1] + f.high[1]) / 2, (f.low[2] + f.high[2]) / 2);
    const back = new Vector3(Math.sin(around) * Math.cos(f.above), Math.sin(f.above), Math.cos(around) * Math.cos(f.above));
    const right = new Vector3(Math.cos(around), 0, -Math.sin(around));
    const up = new Vector3().crossVectors(back, right);
    const tall = Math.tan((this.camera.fov * Math.PI) / 360);
    let distance = 1;
    for (const x of [f.low[0], f.high[0]]) {
      for (const y of [f.low[1], f.high[1]]) {
        for (const z of [f.low[2], f.high[2]]) {
          const c = new Vector3(x, y, z).sub(middle);
          distance = Math.max(distance, c.dot(back) + Math.max(Math.abs(c.dot(right)) / (tall * this.camera.aspect), Math.abs(c.dot(up)) / tall));
        }
      }
    }
    this.camera.position.copy(back).multiplyScalar(distance).add(middle);
    this.camera.lookAt(middle);
    this.camera.near = distance / 40;
    this.camera.far = distance * 8;
    this.camera.updateProjectionMatrix();
    this.camera.updateMatrixWorld();

    const reach = middle.distanceTo(new Vector3(...f.high)) + 1;
    this.sun.target.position.copy(middle);
    this.sun.position.copy(middle).add(new Vector3(-0.6, 1.3, 0.75).multiplyScalar(reach * 1.6));
    const s = this.sun.shadow.camera;
    [s.left, s.right, s.top, s.bottom, s.near, s.far] = [-reach, reach, reach, -reach, 0.1, reach * 5];
    s.updateProjectionMatrix();
  }
}

const matrix = new Matrix4();
const size = new Vector3();
const straight = new Quaternion();

/** Puts one copy of a mesh somewhere. A size of nothing hides it. */
export function put(mesh: InstancedMesh, i: number, at: Vector3, how: Quaternion = straight, wide = 1, high = wide, deep = wide): void {
  mesh.setMatrixAt(i, matrix.compose(at, how, size.set(Math.max(wide, 1e-4), Math.max(high, 1e-4), Math.max(deep, 1e-4))));
}
