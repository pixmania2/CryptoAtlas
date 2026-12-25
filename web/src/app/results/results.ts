import { HttpClient, httpResource } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, afterNextRender, computed, effect, inject, input, linkedSignal, numberAttribute, resource, signal, untracked, viewChild, viewChildren } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Head } from '../head';
import { Page, Row, Verdict } from '../model';
import { Exposure, Plan, Scenario, Settings, points, steady, sum } from '../risk/model';
import { QDaySlider } from '../risk/slider';
import { slowly } from '../risk/exposure';
import { AtlasState, explain } from '../state';
import { VerdictBar, VerdictMark } from '../verdict';
import { VERDICTS, VERDICT_NAMES, count, place } from '../words';
import { Solid, VIEWS, View, arrange, solids } from './arrange';
import type { Point, Stage } from './stage';

const PAGE = 500; // the most that the server sends at once
const MOST = 2000; // more solids than this would only be a cloud
const NAMES: Record<View, string> = { globe: 'Everything', map: 'Where', kinds: 'What', time: 'Q-Day', plan: 'Plan' };
const NARROW = 900;

/** The result of a scan as one picture, which rearranges itself to answer one question after the other. */
@Component({
  imports: [Head, QDaySlider, RouterLink, VerdictBar, VerdictMark],
  template: `
    <div class="top"><atlas-head title="Results" page="results" [application]="application()" /></div>
    @if (problem()) {
      <p class="problem" role="alert">{{ problem() }}</p>
    }
    @if (app()?.latest?.counts; as counts) {
      <div class="stage" [class.off]="flat()" aria-hidden="true" [style.background]="field(before())">
        @for (v of [view()]; track v) {
          <div class="flood" [style.background]="field(v)"></div>
        }
        <canvas #canvas></canvas>
        @for (l of labels(); track $index) {
          <span class="tag" #tag>
            @if (view() === 'kinds') {
              <b>{{ l.detail }}</b> {{ verdictName(l.text) }}
            } @else {
              {{ l.text }} <b>{{ l.detail }}</b>
            }
          </span>
        }
        @if (hovered(); as h) {
          <div class="tip" [class.before]="h.at.x > width() - 300" [style.left.px]="h.at.x" [style.top.px]="h.at.y">
            <b>{{ h.solid.algorithm }}</b>
            <atlas-verdict [verdict]="h.solid.verdict" />
            <span class="quiet">{{ h.solid.part }}</span>
            <span class="quiet mono">{{ where(h.solid) }}</span>
          </div>
        }
      </div>

      <nav aria-label="Views of the result">
        @for (v of views; track v) {
          <button type="button" [attr.aria-current]="view() === v ? 'step' : null" (click)="jump(v)">{{ viewNames[v] }}</button>
        }
      </nav>

      <div class="story">
        <section #chapter data-view="globe" aria-labelledby="r-globe">
          <div class="text">
            <h2 id="r-globe"><span class="big number">{{ counts.findings.toLocaleString('en') }}</span> {{ counts.findings === 1 ? 'use' : 'uses' }} of cryptography in {{ app()!.name }}</h2>
            <p>{{ opening() }}</p>
            @if (flat()) {
              <atlas-verdict-bar [counts]="counts" />
              <p class="quiet">This browser cannot draw in 3D, so only the numbers are shown.</p>
            } @else {
              <p class="quiet">Every solid is one of them. Drag to turn, and click one to see its evidence.</p>
            }
            @if (left() > 0) {
              <p class="quiet">The {{ all().length.toLocaleString('en') }} most serious are drawn. {{ left().toLocaleString('en') }} more are in the inventory.</p>
            }
          </div>
        </section>

        <section #chapter data-view="map" aria-labelledby="r-map">
          <div class="text">
            <h2 id="r-map">{{ partsTitle() }}</h2>
            <p>The size of a territory is its share of all uses. The most serious lie at the far edge.</p>
            <ol>
              @for (p of parts(); track p.name) {
                <li>
                  <a [routerLink]="['/applications', application(), 'inventory']" [queryParams]="{ part: p.name }">{{ p.name }}</a>
                  <span class="number">{{ p.serious }} of {{ p.count }} to change</span>
                </li>
              }
            </ol>
            <p><a routerLink="/map" [queryParams]="{ application: application() }">See what depends on what</a></p>
          </div>
        </section>

        <section #chapter data-view="kinds" aria-labelledby="r-kinds">
          <div class="text">
            <h2 id="r-kinds">{{ kindsTitle() }}</h2>
            <ul>
              @for (v of present(); track v) {
                <li>
                  <a [routerLink]="['/applications', application(), 'inventory']" [queryParams]="{ verdict: v }"><atlas-verdict [verdict]="v" /></a>
                  <span class="number">{{ counts.verdicts[v].toLocaleString('en') }}</span>
                </li>
              }
            </ul>
          </div>
        </section>

        <section #chapter data-view="time" aria-labelledby="r-time">
          <div class="text wide">
            <h2 id="r-time">{{ timeTitle() }}</h2>
            <p>Each pile stands on the year until which it matters. Move <span class="whole">Q-Day</span>, and what still matters behind it breaks open.</p>
            @if (settings(); as s) {
              <atlas-q-day [(year)]="qDay" [settings]="s" [chances]="exposure()?.chances ?? []" />
            }
            @if (exposure(); as e) {
              <p><b class="number">{{ points(total(e)) }}</b> risk points with this Q-Day. <a [routerLink]="['/applications', application(), 'exposure']">See how they are worked out</a></p>
            }
          </div>
        </section>

        <section #chapter data-view="plan" aria-labelledby="r-plan">
          <div class="text">
            @if (plan(); as p) {
              @if (p.steps.length) {
                <h2 id="r-plan">{{ text(p.steps.length, 'step') }}, {{ months(p.years) }} of work</h2>
                <p>Each pile is one step of the suggested plan, in order. A replaced solid becomes a sphere.</p>
                <label for="work">After <b class="number">{{ worked().toFixed(1) }}</b> months of work</label>
                <input id="work" type="range" min="0" [max]="length()" step="0.1" [value]="worked()" (input)="work(+$any($event.target).value)" [attr.aria-valuetext]="worked().toFixed(1) + ' months'" />
                <dl>
                  <div><dt>Replaced</dt><dd class="number">{{ replaced() }} of {{ planned() }}</dd></div>
                  <div><dt>Risk points left</dt><dd class="number">{{ points(risk().planned) }}</dd></div>
                  <div><dt>If nothing is done</dt><dd class="number">{{ points(risk().nothing) }}</dd></div>
                </dl>
                <p class="quiet">What was recorded before a change stays readable later, so the points never fall to zero.</p>
                <p><a class="button primary" [routerLink]="['/applications', application(), 'planner']">Open the planner</a></p>
              } @else {
                <h2 id="r-plan">Nothing needs a plan</h2>
                <p>The scan found nothing that has to be replaced.</p>
              }
            } @else {
              <h2 id="r-plan">Working out the plan</h2>
            }
          </div>
        </section>
      </div>
    }
  `,
  styles: `
    :host {
      display: block;
      position: relative;
      --column: 440px;
      --line: color-mix(in srgb, var(--ink) 26%, transparent);
      --edge: color-mix(in srgb, var(--ink) 62%, transparent);
      --sunk: color-mix(in srgb, var(--ink) 12%, transparent);
    }
    .top {
      position: sticky;
      z-index: 3;
      top: 0;
      width: fit-content;
      padding: 28px 32px 0;
      margin-bottom: -62px;
    }
    .problem {
      position: relative;
      z-index: 4;
      margin: 80px 32px 0;
    }
    .stage {
      position: sticky;
      top: 0;
      height: var(--tall, 100vh);
      overflow: hidden;
    }
    .flood {
      position: absolute;
      inset: 0;
      animation: flood 1.1s cubic-bezier(0.6, 0, 0.2, 1);
    }
    @keyframes flood {
      from {
        clip-path: circle(0 at 68% 50%);
      }
      to {
        clip-path: circle(85% at 68% 50%);
      }
    }
    .stage.off > :not(.flood) {
      visibility: hidden;
    }
    canvas {
      position: relative;
      display: block;
      width: 100%;
      height: 100%;
      cursor: grab;
      touch-action: pan-y;
    }
    canvas:active {
      cursor: grabbing;
    }
    .tag {
      position: absolute;
      top: 0;
      left: 0;
      color: var(--ink);
      font-size: 14px;
      font-weight: 500;
      white-space: nowrap;
      pointer-events: none;
      will-change: transform;
    }
    .tag b {
      color: var(--ink);
      font-weight: 600;
    }
    .tip {
      position: absolute;
      display: grid;
      gap: 2px;
      max-width: 280px;
      margin: 16px;
      padding: 10px 12px;
      border-radius: var(--radius);
      background: var(--surface);
      box-shadow: 0 6px 24px rgb(8 12 12 / 20%);
      overflow-wrap: anywhere;
      pointer-events: none;
    }
    .tip.before {
      transform: translateX(calc(-100% - 32px));
    }
    nav {
      position: sticky;
      z-index: 3;
      top: calc(var(--tall, 100vh) - 68px);
      display: flex;
      gap: 2px;
      width: fit-content;
      height: 44px;
      margin: -68px 32px 24px auto;
      padding: 3px;
      border: 2px solid var(--ink);
      border-radius: 10px;
      background: var(--surface);
    }
    nav button {
      padding: 0 12px;
      border: 0;
      border-radius: var(--radius);
      background: none;
      color: var(--quiet);
      font-weight: 500;
      cursor: pointer;
    }
    nav button:hover {
      color: var(--ink);
    }
    nav button[aria-current] {
      background: var(--ink);
      color: var(--surface);
    }
    .story {
      position: relative;
      z-index: 2;
      margin-top: calc(-1 * var(--tall, 100vh));
      pointer-events: none;
    }
    section {
      display: flex;
      align-items: center;
      min-height: var(--tall, 100vh);
      padding: 96px 32px;
    }
    section:not(:last-child) {
      margin-bottom: 30vh;
    }
    .text {
      display: grid;
      gap: 16px;
      width: calc(var(--column) - 32px);
      font-size: 15px;
      pointer-events: auto;
    }
    h2 {
      font: 800 44px/1.02 var(--display);
      letter-spacing: -0.03em;
    }
    .whole {
      white-space: nowrap;
    }
    .big {
      display: block;
      font-size: clamp(120px, 24vh, 208px);
      line-height: 0.86;
      letter-spacing: -0.06em;
    }
    ul,
    ol {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    li {
      display: flex;
      justify-content: space-between;
      gap: 16px;
      padding: 7px 0;
      border-bottom: 1px solid var(--line);
    }
    li a {
      min-width: 0;
      overflow-wrap: anywhere;
    }
    li span.number {
      white-space: nowrap;
    }
    input[type='range'] {
      width: 100%;
      margin: 0;
      accent-color: var(--ink);
    }
    dl {
      margin: 0;
    }
    dl div {
      display: flex;
      justify-content: space-between;
      align-items: baseline;
      padding: 6px 0;
      border-bottom: 1px solid var(--line);
    }
    dd {
      margin: 0;
      font-size: 20px;
      font-weight: 600;
    }
    @media (max-width: 900px) {
      .top {
        padding: 16px 16px 0;
        margin-bottom: -50px;
      }
      section {
        align-items: end;
        padding: 0 0 64px;
      }
      .text {
        width: 100%;
        gap: 10px;
        padding: 16px;
        background: var(--surface);
        font-size: 14px;
      }
      h2 {
        font-size: 26px;
      }
      .big {
        display: inline;
        font-size: inherit;
        letter-spacing: inherit;
      }
      nav {
        top: calc(var(--tall, 100vh) - 56px);
        margin: -56px auto 12px;
      }
      nav button {
        padding: 0 9px;
      }
    }
  `,
})
export class ResultsPage {
  readonly application = input.required({ transform: numberAttribute });

  protected readonly views = VIEWS;
  protected readonly viewNames = NAMES;
  protected readonly points = points;
  protected readonly text = count;
  protected readonly total = (e: Exposure) => sum(e.totals);

  private readonly http = inject(HttpClient);
  private readonly state = inject(AtlasState);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly canvas = viewChild<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly chapters = viewChildren<ElementRef<HTMLElement>>('chapter');
  private readonly tags = viewChildren<ElementRef<HTMLElement>>('tag');

  protected readonly app = computed(() => this.state.applications().find((a) => a.id === this.application()));
  private readonly scan = computed(() => this.app()?.latest?.id);
  private readonly rows = resource({
    params: () => this.scan(),
    loader: ({ params }) => this.load(params),
  });

  protected readonly settings = steady(httpResource<Settings>(() => '/api/assumptions'));
  protected readonly qDay = linkedSignal(() => this.settings()?.assumptions.qDay ?? 2038);
  private readonly asked = slowly(() => this.settings() && { ...this.settings()!.assumptions, qDay: this.qDay() });
  private readonly exposureResource = httpResource<Exposure>(() =>
    this.asked() && this.scan() ? { url: `/api/exposure?application=${this.application()}&scan=${this.scan()}`, method: 'POST', body: this.asked() } : undefined,
  );
  protected readonly exposure = steady(this.exposureResource);
  /** The plan with nothing left out and nothing delayed. */
  private readonly planResource = httpResource<Plan>(() => {
    const scenario: Scenario | undefined = this.settings() && { assumptions: this.settings()!.assumptions, daysPerMonth: 20, monthsPerWave: 3, waits: {}, dropped: [], days: {} };
    return scenario && this.scan() ? { url: `/api/plan?application=${this.application()}&scan=${this.scan()}`, method: 'POST', body: scenario } : undefined;
  });
  protected readonly plan = steady(this.planResource);

  /** Scores and plan are there, or will not come. Until then the solids would have to set out twice. */
  private readonly settled = computed(() => (this.exposure() || this.exposureResource.error()) && (this.plan() || this.planResource.error()));

  /** Q-Day moves no finding to another year, so the solids are only joined again when something else changed. */
  protected readonly all = computed(() => (this.rows.hasValue() && this.settled() ? solids(this.rows.value()!, this.exposure(), this.plan()) : []), {
    equal: (a, b) => JSON.stringify(a) === JSON.stringify(b),
  });
  protected readonly left = computed(() => (this.rows.hasValue() ? Math.max(0, (this.app()?.latest?.counts?.findings ?? 0) - this.all().length) : 0));

  protected readonly view = signal<View>('globe');
  /** The view before this one, whose colour is still there while the next one floods in. */
  protected readonly before = linkedSignal<View, View>({ source: this.view, computation: (now, previous) => previous?.source ?? now });
  protected readonly field = (v: View) => `var(--field-${VIEWS.indexOf(v) + 1})`;
  protected readonly flat = signal(false);
  protected readonly width = signal(0);
  protected readonly hovered = signal<{ solid: Solid; at: Point } | null>(null);
  protected readonly labels = computed(() => (this.all().length ? arrange(this.view(), this.all(), this.plan()).labels : []));
  private readonly stage = signal<Stage | null>(null);

  protected readonly problem = computed(() => {
    const error = this.rows.error() ?? this.exposureResource.error() ?? this.planResource.error();
    return error ? explain(error.cause ?? error) : '';
  });

  // ---- What the text says ----

  protected readonly present = computed(() => VERDICTS.filter((v) => (this.app()?.latest?.counts?.verdicts[v] ?? 0) > 0));
  protected readonly opening = computed(() => {
    const v = this.app()!.latest!.counts!.verdicts;
    const said = [v.WEAK ? `${v.WEAK.toLocaleString('en')} can be broken today` : '', v.QUANTUM ? `${v.QUANTUM.toLocaleString('en')} by a large quantum computer` : ''].filter(Boolean);
    return said.length === 2 ? `${said[0]}, and ${said[1]}.` : v.WEAK ? `${said[0]}.` : v.QUANTUM ? `${v.QUANTUM.toLocaleString('en')} can be broken by a large quantum computer.` : 'None of them is known to be breakable.';
  });
  protected readonly parts = computed(() => {
    const parts = new Map<string, { name: string; count: number; serious: number }>();
    for (const s of this.all()) {
      const p = parts.get(s.part) ?? { name: s.part, count: 0, serious: 0 };
      p.count++;
      p.serious += serious(s.verdict) ? 1 : 0;
      parts.set(s.part, p);
    }
    return [...parts.values()].sort((a, b) => b.serious - a.serious || b.count - a.count).slice(0, 5);
  });
  protected readonly partsTitle = computed(() => {
    const [first] = this.parts();
    return first?.serious ? `${first.name} has the most to change` : 'Where they are';
  });
  protected readonly kindsTitle = computed(() => {
    const c = this.app()!.latest!.counts!;
    const n = VERDICTS.filter(serious).reduce((total, v) => total + c.verdicts[v], 0);
    return n ? `${n.toLocaleString('en')} of ${c.findings.toLocaleString('en')} need to change` : 'Nothing needs to change';
  });
  protected readonly timeTitle = computed(() => {
    const quantum = this.all().filter((s) => s.verdict === 'QUANTUM' && s.until !== null);
    const open = quantum.filter((s) => s.until! > this.qDay()).length;
    return quantum.length ? `${open} of ${quantum.length} still matter after ${this.qDay()}` : 'Nothing waits for a quantum computer';
  });

  // ---- The work done so far ----

  protected readonly length = computed(() => Math.ceil((this.plan()?.years ?? 0) * 120) / 10);
  protected readonly worked = linkedSignal<number, number>({ source: this.length, computation: () => 0 });
  protected readonly planned = computed(() => this.all().filter((s) => s.fixed !== null).length);
  protected readonly replaced = computed(() => this.all().filter((s) => s.fixed !== null && s.fixed <= this.worked() / 12 + 1e-9).length);
  protected readonly risk = computed(() => {
    const curve = this.plan()?.curve ?? [];
    const years = this.worked() / 12;
    const next = Math.max(1, curve.findIndex((p) => p.years >= years));
    const [a, b] = [curve[next - 1], curve[next]];
    if (!a || !b) {
      return { planned: a?.planned ?? 0, nothing: a?.nothing ?? 0 };
    }
    const t = Math.min(1, (years - a.years) / (b.years - a.years));
    return { planned: a.planned + (b.planned - a.planned) * t, nothing: a.nothing + (b.nothing - a.nothing) * t };
  });
  private playing = 0;

  constructor() {
    const calm = matchMedia('(prefers-reduced-motion: reduce)');
    const dark = matchMedia('(prefers-color-scheme: dark)');
    const undo: (() => void)[] = [];
    const listen = (m: MediaQueryList, action: () => void) => {
      m.addEventListener('change', action);
      undo.push(() => m.removeEventListener('change', action));
    };
    listen(calm, () => this.stage()?.still(calm.matches));
    listen(dark, () => this.paint());
    let gone = false;
    inject(DestroyRef).onDestroy(() => {
      gone = true;
      cancelAnimationFrame(this.playing);
      undo.forEach((u) => u());
      this.stage()?.dispose();
    });

    effect(() => {
      const id = this.application();
      untracked(() => this.state.choose(id));
    });

    // The text is there first. Drawing starts when its program has arrived.
    effect((onCleanup) => {
      const canvas = this.canvas()?.nativeElement;
      if (!canvas) {
        return;
      }
      let stage: Stage | null = null;
      let left = false;
      import('./stage')
        .then((m) => {
          if (!left && !gone) {
            stage = new m.Stage(canvas, { frame: (p, arrived) => this.label(p, arrived), hover: (solid, at) => this.hovered.set(solid && { solid, at }), pick: (s) => this.pick(s) });
            stage.still(calm.matches);
            this.stage.set(stage);
          }
        })
        .catch(() => this.flat.set(true));
      onCleanup(() => {
        left = true;
        stage?.dispose();
        this.stage.set(null);
      });
    });

    afterNextRender(() => {
      const main = this.host.closest('main')!;
      const resized = new ResizeObserver(() => {
        this.host.style.setProperty('--tall', `${main.clientHeight}px`);
        this.width.set(main.clientWidth);
        this.resize();
      });
      resized.observe(main);
      undo.push(() => resized.disconnect());
    });
    effect((onCleanup) => {
      const seen = new IntersectionObserver(
        (entries) => {
          for (const e of entries) {
            if (e.isIntersecting) {
              this.view.set((e.target as HTMLElement).dataset['view'] as View);
            }
          }
        },
        { root: this.host.closest('main'), rootMargin: '-50% 0px -50% 0px' },
      );
      this.chapters().forEach((c) => seen.observe(c.nativeElement));
      onCleanup(() => seen.disconnect());
    });

    effect(() => {
      const [stage, all] = [this.stage(), this.all()];
      if (stage && all.length) {
        untracked(() => {
          this.resize();
          stage.show(all, this.plan());
          this.paint();
        });
      }
    });
    effect(() => {
      const view = this.view();
      const stage = this.stage();
      untracked(() => {
        stage?.go(view);
        this.resize();
        cancelAnimationFrame(this.playing);
        if (view === 'plan') {
          this.play(calm.matches);
        }
      });
    });
    effect(() => this.stage()?.qDay(this.qDay()));
    effect(() => {
      this.all();
      this.stage()?.finished(this.view() === 'plan' ? this.worked() / 12 : null);
    });
  }

  protected jump(view: View): void {
    const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const chapter = this.chapters().find((c) => c.nativeElement.dataset['view'] === view)!;
    chapter.nativeElement.scrollIntoView({ behavior: calm ? 'instant' : 'smooth', block: 'center' });
  }

  protected work(months: number): void {
    cancelAnimationFrame(this.playing);
    this.worked.set(months);
  }

  protected verdictName(v: string): string {
    return VERDICT_NAMES[v as Verdict].toLowerCase();
  }

  protected where(s: Solid): string {
    return place({ path: s.path, line: s.line, symbol: '' });
  }

  protected months(years: number): string {
    return count(Math.max(1, Math.round(years * 12)), 'month').replace(' ', '\u00a0');
  }

  /** Carries the plan out once, from today to its end. */
  private play(calm: boolean): void {
    if (calm) {
      return;
    }
    this.worked.set(0);
    const began = performance.now() + 2200; // when the solids have arrived
    const step = (now: number) => {
      const t = Math.min(1, Math.max(0, (now - began) / 6000));
      this.worked.set(Math.round(t * this.length() * 10) / 10);
      if (t < 1) {
        this.playing = requestAnimationFrame(step);
      }
    };
    this.playing = requestAnimationFrame(step);
  }

  private async load(scan: number): Promise<Row[]> {
    const rows: Row[] = [];
    for (let total = Infinity; rows.length < Math.min(total, MOST); ) {
      const page = await firstValueFrom(this.http.get<Page>(`/api/scans/${scan}/findings`, { params: { context: 'PRODUCTION', limit: PAGE, offset: rows.length } }));
      if (!page.rows.length) {
        break;
      }
      rows.push(...page.rows);
      total = page.total;
    }
    return rows;
  }

  private pick(s: Solid): void {
    this.router.navigate(['/applications', this.application(), 'findings', s.id]);
  }

  private resize(): void {
    const box = this.canvas()?.nativeElement.parentElement;
    if (box?.clientWidth) {
      const narrow = box.clientWidth <= NARROW;
      this.stage()?.resize(box.clientWidth, box.clientHeight, narrow ? { left: 16, right: 16, top: 70, bottom: Math.min(box.clientHeight * 0.68, this.textHeight() + 72) } : { left: 500, right: 48, top: 84, bottom: 96 });
    }
  }

  /** On a narrow screen the text lies over the lower part of the picture. */
  private textHeight(): number {
    return this.chapters().find((c) => c.nativeElement.dataset['view'] === this.view())?.nativeElement.firstElementChild?.clientHeight ?? 0;
  }

  private paint(): void {
    this.stage()?.paint();
  }

  /** Puts the labels where their solids are, and hides the lesser of two that overlap. */
  private label(at: Point[], arrived: number): void {
    const labels = this.labels();
    const taken: { x: number; y: number; width: number }[] = [];
    this.tags()
      .map((t, i) => ({ element: t.nativeElement, at: at[i], weight: labels[i]?.weight ?? 0 }))
      .filter((t) => t.at)
      .sort((a, b) => b.weight - a.weight)
      .forEach(({ element, at: { x, y } }) => {
        const width = element.offsetWidth;
        const free = taken.every((o) => Math.abs(o.x - x) > (o.width + width) / 2 + 6 || Math.abs(o.y - y) > 18);
        element.style.visibility = free ? 'visible' : 'hidden';
        element.style.opacity = String(Math.max(0, arrived * 3 - 2)); // when their solids are nearly there
        element.style.transform = `translate(${x - width / 2}px, ${y - 10}px)`;
        if (free) {
          taken.push({ x, y, width });
        }
      });
  }
}

function serious(v: Verdict): boolean {
  return v === 'WEAK' || v === 'QUANTUM' || v === 'WITHDRAWN';
}
