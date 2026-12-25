import { Component, DestroyRef, ElementRef, afterNextRender, computed, effect, inject, input, output, signal, untracked, viewChild, viewChildren } from '@angular/core';
import { CryptoMap } from '../model';
import { VERDICTS, VERDICT_NAMES } from '../words';
import { Group, Placed, arrange, reach } from './layout';
import type { Insets, MapScene, Point } from './scene';

const NARROW = 900;
/** More names than this could never be read at once. The panel lists them all. */
const NAMES = 240;

/** Draws the map in 3D. The page around it offers the same nodes as a list, for keyboards and screen readers. */
@Component({
  selector: 'atlas-map-canvas',
  template: `
    <div class="box" aria-hidden="true">
      <canvas #canvas></canvas>
      @for (p of layout().plates; track p.floor + p.verdict) {
        <span class="floor" #floor [class.back]="focus()">{{ p.verdict ? names[p.verdict] : p.floor }} <b>{{ p.count }}</b></span>
      }
      @for (p of named(); track p.node.key) {
        <span class="name" #name [class.chosen]="p.node.key === focus()">{{ p.node.label }}</span>
      }
    </div>
    @if (flat()) {
      <p class="flat">This browser cannot draw in 3D. The list has everything that is on the map.</p>
    } @else {
      <div class="zoom">
        <button class="button" type="button" (click)="scene()?.zoom(1.3)" aria-label="Zoom in">+</button>
        <button class="button" type="button" (click)="scene()?.zoom(1 / 1.3)" aria-label="Zoom out">−</button>
        <button class="button" type="button" (click)="scene()?.fit()">Fit</button>
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
      overflow: hidden;
    }
    .box {
      position: absolute;
      inset: 0;
    }
    canvas {
      display: block;
      width: 100%;
      height: 100%;
      cursor: grab;
      touch-action: none;
    }
    canvas:active {
      cursor: grabbing;
    }
    span {
      position: absolute;
      top: 0;
      left: 0;
      visibility: hidden;
      white-space: nowrap;
      pointer-events: none;
      will-change: transform;
    }
    .floor {
      font: 800 17px/1.2 var(--display);
      letter-spacing: -0.01em;
      transition: opacity 0.3s;
    }
    .floor b {
      margin-left: 2px;
      font-weight: 800;
      opacity: 0.6;
    }
    .floor.back {
      opacity: 0.45;
    }
    .name {
      padding: 0 5px;
      border-radius: 4px;
      background: color-mix(in srgb, var(--surface) 82%, transparent);
      font-size: 12px;
      font-weight: 500;
      line-height: 17px;
    }
    .name.chosen {
      z-index: 1;
      background: var(--spot);
      color: var(--on-spot);
      font-size: 14px;
      font-weight: 600;
      line-height: 22px;
    }
    .zoom {
      position: absolute;
      right: 354px;
      bottom: 20px;
      display: flex;
      gap: 4px;
    }
    .flat {
      position: absolute;
      top: 45%;
      left: 32px;
      max-width: 40ch;
      font-size: 16px;
    }
    @media (max-width: 900px) {
      canvas {
        touch-action: pan-y pinch-zoom;
      }
      .zoom {
        right: 12px;
        bottom: 12px;
      }
      .floor {
        font-size: 13px;
      }
    }
  `,
})
export class MapCanvas {
  readonly map = input.required<CryptoMap>();
  readonly hidden = input.required<ReadonlySet<Group>>();
  readonly selected = input<string | null>(null);
  /** What covers the upper edge of the picture. */
  readonly below = input.required<HTMLElement>();
  readonly pick = output<string | null>();

  protected readonly names = VERDICT_NAMES;
  protected readonly flat = signal(false);
  protected readonly scene = signal<MapScene | null>(null);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly canvas = viewChild.required<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly nameTags = viewChildren<ElementRef<HTMLElement>>('name');
  private readonly floorTags = viewChildren<ElementRef<HTMLElement>>('floor');

  /** The free area, once it is known. */
  private readonly aspect = signal(0);
  protected readonly layout = computed(() => arrange(this.map(), this.hidden(), this.aspect() || 1.4));
  private readonly hovered = signal<string | null>(null);
  protected readonly focus = computed(() => this.selected() ?? this.hovered());
  private readonly lit = computed(() => {
    const key = this.focus();
    if (!key) {
      return null;
    }
    const { above, below } = reach(this.layout().edges, key);
    return new Set([key, ...above.keys(), ...below]);
  });
  /** The nodes with a name in the picture, the most telling first. */
  protected readonly named = computed<Placed[]>(() => {
    const lit = this.lit();
    const all = [...this.layout().placed].sort((a, b) => weight(b) - weight(a));
    return lit ? all.filter((p) => lit.has(p.node.key)).slice(0, NAMES) : all.slice(0, NAMES);
  });
  private readonly places = computed(() => new Map(this.layout().placed.map((p, i) => [p.node.key, i])));

  constructor() {
    const calm = matchMedia('(prefers-reduced-motion: reduce)');
    const dark = matchMedia('(prefers-color-scheme: dark)');
    const undo: (() => void)[] = [];
    const listen = (m: MediaQueryList, action: () => void) => {
      m.addEventListener('change', action);
      undo.push(() => m.removeEventListener('change', action));
    };
    listen(calm, () => this.scene()?.still(calm.matches));
    listen(dark, () => this.scene()?.paint(this.host));
    let gone = false;
    inject(DestroyRef).onDestroy(() => {
      gone = true;
      undo.forEach((u) => u());
      this.scene()?.dispose();
    });

    afterNextRender(() => {
      const resized = new ResizeObserver(() => this.resize());
      resized.observe(this.host);
      resized.observe(this.below());
      undo.push(() => resized.disconnect());
      import('./scene')
        .then((m) => {
          if (!gone) {
            const scene = new m.MapScene(this.canvas().nativeElement, {
              frame: (nodes, plates, arrived) => this.label(nodes, plates, arrived),
              hover: (key) => this.hovered.set(key),
              pick: (key) => this.pick.emit(key),
            });
            scene.still(calm.matches);
            scene.paint(this.host);
            this.scene.set(scene);
            this.resize();
          }
        })
        .catch(() => this.flat.set(true));
    });
    effect(() => {
      const [scene, layout] = [this.scene(), this.layout()];
      if (scene && this.aspect()) {
        untracked(() => scene.show(layout));
      }
    });
    // New names have no place before the next frame.
    effect(() => {
      this.nameTags();
      this.floorTags();
      this.scene()?.refresh();
    });
    effect(() => {
      const [scene, key] = [this.scene(), this.selected()];
      this.layout();
      untracked(() => scene?.choose(key));
    });
  }

  private resize(): void {
    const { clientWidth: width, clientHeight: height } = this.host;
    if (width && height) {
      const insets: Insets = innerWidth <= NARROW ? { left: 12, right: 12, top: 12, bottom: 56 } : { left: 36, right: 372, top: this.below().offsetHeight + 24, bottom: 48 };
      this.aspect.set(Math.round(((width - insets.left - insets.right) / (height - insets.top - insets.bottom)) * 5) / 5);
      this.scene()?.resize(width, height, insets);
    }
  }

  /** Puts the names where their solids are, and hides the lesser of two that overlap. */
  private label(nodes: Point[], plates: Point[], arrived: number): void {
    const taken: { left: number; right: number; top: number; bottom: number }[] = [];
    const put = (element: HTMLElement, x: number, y: number) => {
      const [width, height] = [element.offsetWidth, element.offsetHeight];
      const box = { left: x, right: x + width, top: y, bottom: y + height };
      const free = taken.every((o) => box.left > o.right + 2 || box.right < o.left - 2 || box.top > o.bottom || box.bottom < o.top);
      if (free) {
        taken.push(box);
        element.style.transform = `translate(${x}px, ${y}px)`;
      }
      element.style.visibility = free && arrived ? 'visible' : 'hidden';
    };
    const focus = this.focus();
    const tags = this.nameTags().map((t, i) => ({ element: t.nativeElement, key: this.named()[i]?.node.key }));
    const spot = (key: string | undefined): Point | undefined => nodes[this.places().get(key ?? '') ?? -1];
    const heights = new Map(this.layout().placed.map((p) => [p.node.key as string | undefined, p.at[1]]));
    const place = (t: (typeof tags)[number]) => {
      const p = spot(t.key);
      if (p) {
        put(t.element, p.x - t.element.offsetWidth / 2, p.y);
      }
    };
    // The titles of the upper floors stand to their left, those of the grounds below in front of them.
    const titles = () =>
      this.floorTags().forEach((t, i) => {
        const at = plates[i];
        if (at) {
          const { verdict, at: ground } = this.layout().plates[i];
          // A name can be wider than the ground that it stands on.
          const edge = Math.min(at.x, ...tags.filter((x) => heights.get(x.key) === ground[1]).map((x) => (spot(x.key)?.x ?? Infinity) - x.element.offsetWidth / 2));
          put(t.nativeElement, verdict ? at.x : Math.max(8, edge - 8 - t.nativeElement.offsetWidth), verdict ? at.y : at.y - 10);
        }
      });
    // Names that belong to the chosen node matter more than titles, and titles more than any other name.
    if (focus) {
      tags.filter((t) => t.key === focus).forEach(place);
      tags.filter((t) => t.key !== focus).forEach(place);
      titles();
    } else {
      titles();
      tags.forEach(place);
    }
  }
}

/** Parts of the application before algorithms, then the worst, then the ones found most often. */
function weight(p: Placed): number {
  const n = p.node;
  return (n.kind === 'ALGORITHM' ? 0 : 100) + (n.verdict ? VERDICTS.length - VERDICTS.indexOf(n.verdict) : 0) * 10 + p.size;
}
