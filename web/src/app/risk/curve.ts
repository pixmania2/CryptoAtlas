import { Component, ElementRef, computed, input, signal, viewChild } from '@angular/core';
import { Point, points } from './model';

const W = 800;
const H = 240;
const LEFT = 48;
const RIGHT = 132;
const TOP = 12;
const BOTTOM = 28;

export interface Line {
  name: string;
  values: Point[];
  /** Which of the point's numbers to draw. */
  of: 'planned' | 'nothing';
  style: 'plan' | 'nothing' | 'other';
}

/** Risk points over time, for one plan, for doing nothing and for a plan to compare with. */
@Component({
  selector: 'atlas-curve',
  template: `
    <div class="box" #box tabindex="0" role="img" [attr.aria-label]="summary()" (pointermove)="point($event)" (pointerleave)="at.set(null)" (keydown)="move($event)" (blur)="at.set(null)">
      <svg [attr.viewBox]="'0 0 ' + W + ' ' + H" aria-hidden="true">
        @for (t of ticks(); track t) {
          <line class="grid" [attr.x1]="LEFT" [attr.x2]="W - RIGHT" [attr.y1]="y(t)" [attr.y2]="y(t)" />
          <text class="tick" [attr.x]="LEFT - 8" [attr.y]="y(t) + 4" text-anchor="end">{{ points(t) }}</text>
        }
        @for (t of years(); track t) {
          <text class="tick" [attr.x]="x(t)" [attr.y]="H - 8" text-anchor="middle">{{ t === 0 ? 'Now' : t + (t === 1 ? ' year' : ' years') }}</text>
        }
        <path class="saved" [attr.d]="saved()" />
        @for (l of paths(); track l.name) {
          <path [class]="'line ' + l.style" [attr.d]="l.path" />
          <text class="name" [attr.x]="W - RIGHT + 8" [attr.y]="l.label + 4">{{ l.name }}</text>
        }
        @if (at() !== null) {
          <line class="cross" [attr.x1]="x(at()!)" [attr.x2]="x(at()!)" [attr.y1]="TOP" [attr.y2]="H - BOTTOM" />
          @for (r of reading(); track r.name) {
            <circle [attr.cx]="x(at()!)" [attr.cy]="y(r.value)" r="4" />
          }
        }
      </svg>
      @if (at() !== null) {
        <div class="tip panel" [style.left.%]="(100 * x(at()!)) / W" [class.flip]="x(at()!) > W / 2">
          <b>{{ at() === 0 ? 'Now' : 'In ' + at()!.toFixed(1) + ' years' }}</b>
          @for (r of reading(); track r.name) {
            <span><i [class]="r.style"></i>{{ r.name }} <span class="number">{{ points(r.value) }}</span></span>
          }
        </div>
      }
    </div>
  `,
  styles: `
    .box {
      position: relative;
      min-width: 520px;
    }
    svg {
      display: block;
      width: 100%;
      height: auto;
    }
    .grid {
      stroke: var(--line);
    }
    .tick {
      fill: var(--quiet);
      font-size: 12px;
    }
    .name {
      fill: var(--ink);
      font-size: 12px;
      font-weight: 500;
    }
    .line {
      fill: none;
      stroke: var(--ok);
      stroke-width: 4;
      stroke-linejoin: round;
      stroke-linecap: round;
    }
    .saved {
      fill: var(--ok-soft);
      animation: show 0.9s 0.5s backwards;
    }
    @keyframes show {
      from {
        opacity: 0;
      }
    }
    .line.nothing {
      stroke: var(--weak);
    }
    .line.other {
      stroke: var(--ink);
      stroke-width: 2;
      stroke-dasharray: 5 4;
    }
    .cross {
      stroke: var(--edge);
    }
    circle {
      fill: var(--ink);
      stroke: var(--surface);
      stroke-width: 2;
    }
    .tip {
      position: absolute;
      top: 12px;
      display: grid;
      margin-left: 12px;
      padding: 8px 12px;
      font-size: 13px;
      white-space: nowrap;
      pointer-events: none;
    }
    .tip.flip {
      margin-left: -12px;
      transform: translateX(-100%);
    }
    i {
      display: inline-block;
      width: 14px;
      margin-right: 6px;
      border-top: 3px solid var(--ok);
      vertical-align: middle;
    }
    i.nothing {
      border-color: var(--weak);
    }
    i.other {
      border-top-color: var(--ink);
      border-top-style: dashed;
    }
  `,
})
export class Curve {
  readonly lines = input.required<Line[]>();

  protected readonly W = W;
  protected readonly H = H;
  protected readonly LEFT = LEFT;
  protected readonly RIGHT = RIGHT;
  protected readonly TOP = TOP;
  protected readonly BOTTOM = BOTTOM;
  protected readonly points = points;
  /** The moment that is pointed at, in years. */
  protected readonly at = signal<number | null>(null);
  private readonly box = viewChild.required<ElementRef<HTMLElement>>('box');

  private readonly last = computed(() => Math.max(1, ...this.lines().map((l) => l.values.at(-1)?.years ?? 0)));
  private readonly step = computed(() => {
    const top = Math.max(1, ...this.lines().flatMap((l) => l.values.map((v) => v[l.of])));
    const rough = 10 ** Math.floor(Math.log10(top / 3));
    return [1, 2, 5, 10].map((m) => m * rough).find((s) => top / s <= 4.5)!;
  });
  private readonly top = computed(() => {
    const highest = Math.max(1, ...this.lines().flatMap((l) => l.values.map((v) => v[l.of])));
    return Math.ceil(highest / this.step()) * this.step();
  });
  protected readonly ticks = computed(() => Array.from({ length: Math.round(this.top() / this.step()) + 1 }, (_, i) => i * this.step()));
  protected readonly years = computed(() => {
    const gap = Math.max(1, Math.ceil(this.last() / 6));
    return Array.from({ length: Math.floor(this.last() / gap) + 1 }, (_, i) => i * gap);
  });
  protected readonly paths = computed(() => {
    const all = this.lines().map((l) => ({
      ...l,
      path: l.values.map((v, i) => `${i ? 'L' : 'M'}${this.x(v.years).toFixed(1)} ${this.y(v[l.of]).toFixed(1)}`).join(''),
      label: this.y(l.values.at(-1)?.[l.of] ?? 0),
    }));
    // Names at the ends of the lines keep a line of text between them, inside the drawing.
    [...all].sort((a, b) => a.label - b.label).forEach((l, i, sorted) => (l.label = i ? Math.max(l.label, sorted[i - 1].label + 15) : l.label));
    const over = Math.max(0, ...all.map((l) => l.label - (H - BOTTOM)));
    all.forEach((l) => (l.label -= over));
    return all;
  });
  /** The area between doing nothing and the plan. */
  protected readonly saved = computed(() => {
    const corners = (style: Line['style']) => {
      const l = this.lines().find((x) => x.style === style);
      return (l?.values ?? []).map((v) => `${this.x(v.years).toFixed(1)} ${this.y(v[l!.of]).toFixed(1)}`);
    };
    const all = [...corners('nothing'), ...corners('plan').reverse()];
    return all.length ? `M${all.join('L')}Z` : '';
  });
  protected readonly reading = computed(() => this.lines().map((l) => ({ name: l.name, style: l.style, value: this.value(l, this.at() ?? 0) })));
  protected readonly summary = computed(() => 'Risk points over time. ' + this.lines().map((l) => `${l.name}: ${points(l.values[0]?.[l.of] ?? 0)} now, ${points(l.values.at(-1)?.[l.of] ?? 0)} at the end.`).join(' '));

  protected x(years: number): number {
    return LEFT + ((W - LEFT - RIGHT) * years) / this.last();
  }

  protected y(value: number): number {
    return H - BOTTOM - ((H - TOP - BOTTOM) * value) / this.top();
  }

  private value(l: Line, years: number): number {
    return (l.values.filter((v) => v.years <= years + 1e-9).at(-1) ?? l.values[0])?.[l.of] ?? 0;
  }

  protected point(e: PointerEvent): void {
    const r = this.box().nativeElement.getBoundingClientRect();
    this.go((((e.clientX - r.left) / r.width) * W - LEFT) / (W - LEFT - RIGHT) * this.last());
  }

  protected move(e: KeyboardEvent): void {
    const by = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
    if (by) {
      e.preventDefault();
      this.go((this.at() ?? 0) + (this.at() === null ? 0 : (by * this.last()) / 48));
    }
  }

  private go(years: number): void {
    this.at.set(Math.min(this.last(), Math.max(0, (Math.round((years / this.last()) * 48) * this.last()) / 48)));
  }
}
