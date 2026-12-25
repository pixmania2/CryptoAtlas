import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, linkedSignal, numberAttribute, signal, untracked } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Head } from '../head';
import { Hero } from '../hero';
import { SceneView } from '../solid/scene';
import { AtlasState, explain } from '../state';
import { count } from '../words';
import { Assumptions, Exposure, Fact, Part, RiskRow, Settings, THREATS, THREAT_NAMES, partName, points, steady, sum } from './model';
import { FIRST, LAST, QDaySlider, across } from './slider';
import { Working, percent } from './working';

const FEW = 10;
const FACTS: { fact: Fact; name: string; short: string; highest: number; step: number; hint: string }[] = [
  { fact: 'exposure', name: 'Exposure', short: 'Exposure', highest: 1, step: 0.1, hint: '0 to 1: how easily someone can record or reach it' },
  { fact: 'criticality', name: 'Criticality', short: 'Criticality', highest: 1, step: 0.1, hint: '0 to 1: how much it matters to the business' },
  { fact: 'secretYears', name: 'Years its data must stay secret', short: 'Secret for years', highest: 100, step: 1, hint: 'Years the data must stay secret' },
  { fact: 'trustYears', name: 'Years its signatures stay trusted', short: 'Trusted for years', highest: 100, step: 1, hint: 'Years its signatures stay trusted' },
];

interface Bar {
  key: string;
  name: string;
  until: number;
  chance: number;
  points: number;
}

/** What becomes readable or forgeable, and when. */
@Component({
  imports: [Head, Hero, QDaySlider, SceneView, Working],
  template: `
    <atlas-hero [field]="3">
      <atlas-head class="wide" title="Exposure" page="exposure" [application]="application()" />
      @if (exposure()) {
        @if (worst(); as w) {
          <p class="big">{{ odds(w.chance) }}</p>
        }
        <p class="lead">{{ lead() }}</p>
        @if (worst(); as w) {
          <p class="quiet">Of the hundred crystals, one stands open for each chance in a hundred. Move Q-Day below to see it change.</p>
          <atlas-scene kind="futures" [data]="w.chance" />
        }
      }
    </atlas-hero>
    <div class="page">
      @if (exposure(); as e) {
        @if (settings(); as s) {
          <section class="panel time" aria-label="Timeline">
            <atlas-q-day [(year)]="qDay" [settings]="s" [chances]="e.chances" />
            <div class="plot">
              @for (g of groups(); track g.threat) {
                <div class="group">
                  <h2>{{ g.title }}</h2>
                  <ul>
                    @for (b of g.bars; track b.key) {
                      <li>
                        <span class="name" [title]="b.name">{{ b.name }}</span>
                        <span class="lane">
                          <span class="bar" aria-hidden="true" [style.left.%]="across(e.now)" [style.width.%]="across(b.until) - across(e.now)">
                            <span class="late" [style.width.%]="late(b, e.now)"></span>
                          </span>
                          <span class="hidden">{{ g.words }} {{ b.until.toFixed(0) }}, chance {{ percent(b.chance) }}</span>
                          <span class="end number" aria-hidden="true" [class.inside]="across(b.until) > 84" [style.left.%]="across(b.until)">{{ b.until.toFixed(0) }}, {{ percent(b.chance) }}</span>
                        </span>
                      </li>
                    }
                  </ul>
                  @if (g.more > 0) {
                    <button type="button" class="button plain" (click)="everything.set(true)">Show {{ g.more }} more</button>
                  }
                </div>
              }
              <div class="lines" aria-hidden="true">
                <span class="q" [style.left.%]="across(qDay())"></span>
                @for (d of deadlines; track d.year) {
                  <span class="limit" [style.left.%]="across(d.year)"></span>
                }
              </div>
              <div class="years number" aria-hidden="true">
                @for (y of years; track y) {
                  <span [style.left.%]="across(y)">{{ y }}</span>
                }
              </div>
            </div>
            <p class="key quiet">
              <span class="swatch" aria-hidden="true"></span> matters until this year
              <span class="swatch full" aria-hidden="true"></span> still matters after Q-Day
              <span class="swatch dash" aria-hidden="true"></span> NIST: RSA, ECDSA, DH and ECDH deprecated after 2030, disallowed after 2035
              (<a href="https://csrc.nist.gov/pubs/ir/8547/final" target="_blank" rel="noreferrer">IR 8547</a>)
            </p>
          </section>

          <section>
            <h2>Risk points, with an early, middle and late Q-Day</h2>
            <div class="scroll panel" tabindex="0" role="region" aria-label="Risk points by Q-Day">
              <table class="cases">
                <thead>
                  <tr>
                    <th scope="col">Problem</th>
                    <th scope="col" class="right">Q-Day {{ e.assumptions.qDay }}, chosen</th>
                    @for (c of e.cases; track $index) {
                      <th scope="col" class="right">{{ ['Early', 'Middle', 'Late'][$index] }}, {{ c.qDay }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (t of threats; track t) {
                    <tr>
                      <th scope="row">{{ names[t] }}</th>
                      <td class="right number chosen fill" [style.--fill]="fill(e.totals[t], highest())">{{ points(e.totals[t]) }}</td>
                      @for (c of e.cases; track $index) {
                        <td class="right number fill" [style.--fill]="fill(c.totals[t], highest())">{{ points(c.totals[t]) }}</td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <p class="quiet">Each use of cryptography scores 0 to 100 for each problem it has, and these are the sums. {{ outside() }}</p>
          </section>

          <section>
            <h2>Where the points come from</h2>
            <div class="scroll panel" tabindex="0" role="region" aria-label="Scores">
              <table>
                <thead>
                  <tr><th scope="col">Part</th><th scope="col">Problem</th><th scope="col">Algorithm</th><th scope="col" class="right">Uses</th><th scope="col" class="right">Points</th><th scope="col" class="right">Highest</th><th scope="col"><span class="hidden">Working</span></th></tr>
                </thead>
                <tbody>
                  @for (r of rows(); track id(r)) {
                    <tr>
                      <th scope="row">{{ part(r.part) }}</th>
                      <td>{{ names[r.threat] }}</td>
                      <td>{{ r.algorithm }}</td>
                      <td class="right number">{{ r.findings }}</td>
                      <td class="right number fill" [style.--fill]="fill(r.points, e.rows[0].points)">{{ points(r.points) }}</td>
                      <td class="right number">{{ points(r.highest) }}</td>
                      <td class="right"><button type="button" class="button plain" [attr.aria-expanded]="open() === id(r)" (click)="open.set(open() === id(r) ? '' : id(r))">Working<span class="hidden"> of {{ r.algorithm }} in {{ part(r.part) }}</span></button></td>
                    </tr>
                    @if (open() === id(r)) {
                      <tr>
                        <td colspan="7" class="detail">
                          <atlas-working [scan]="r.scan" [finding]="r.worst" [threat]="r.threat" [assumptions]="e.assumptions" />
                        </td>
                      </tr>
                    }
                  } @empty {
                    <tr><td colspan="7">Nothing here has a score.</td></tr>
                  }
                </tbody>
              </table>
            </div>
            @if (e.rows.length > rows().length) {
              <button type="button" class="button" (click)="allRows.set(true)">Show all {{ e.rows.length }}</button>
            }
          </section>

          <section>
            <h2>What you know about each part</h2>
            <p>No scan can find these out. A grey value is used until you type your own, and an empty field goes back to it.</p>
            <div class="scroll panel" tabindex="0" role="region" aria-label="Facts about parts">
              <table>
                <thead>
                  <tr>
                    <th scope="col">Part</th>
                    @for (f of facts; track f.fact) {
                      <th scope="col" [title]="f.hint">{{ f.short }}</th>
                    }
                  </tr>
                </thead>
                <tbody>
                  @for (p of parts(); track p.key) {
                    <tr>
                      <th scope="row">{{ p.name }}</th>
                      @for (f of facts; track f.fact) {
                        <td>
                          <input class="input number" type="number" min="0" [disabled]="!state.may('EDITOR')" [max]="f.highest" [step]="f.step" [value]="p.set[f.fact] ?? ''" [placeholder]="p.facts[f.fact].value"
                            [title]="p.facts[f.fact].why" [attr.aria-label]="f.name + ', ' + p.name" [attr.aria-description]="'Now ' + p.facts[f.fact].value + '. ' + p.facts[f.fact].why"
                            (change)="know(p, f.fact, $any($event.target))" />
                          <small class="quiet">{{ origin(p, f.fact) }}</small>
                        </td>
                      }
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (e.parts.length > parts().length) {
              <button type="button" class="button" (click)="everything.set(true)">Show all {{ e.parts.length }} parts</button>
            }
          </section>

          <section>
            <h2>What everything assumes</h2>
            <div class="assume">
              <label class="field">Years the migration takes<input type="number" min="0" max="50" step="0.5" [value]="tried().migrationYears" (change)="attempt('migrationYears', $any($event.target))" /></label>
              <label class="field">Weight of exposure, against criticality<input type="number" min="0" max="1" step="0.1" [value]="tried().exposureWeight" (change)="attempt('exposureWeight', $any($event.target))" /></label>
              <label class="field">Weight of withdrawn algorithms, against broken ones<input type="number" min="0" max="1" step="0.1" [value]="tried().withdrawn" (change)="attempt('withdrawn', $any($event.target))" /></label>
            </div>
            <div class="buttons">
              <button [hidden]="!state.may('EDITOR')" type="button" class="button primary" [disabled]="!changed()" (click)="save()">Save for every page</button>
              <button type="button" class="button" [disabled]="!changed()" (click)="tried.set(s.assumptions)">Back to the saved values</button>
              <button type="button" class="button plain" (click)="tried.set(s.start)">Starting values</button>
              <span role="status" class="quiet">{{ changed() ? 'You are trying values that are not saved.' : '' }}</span>
            </div>
          </section>
        }
      }
      @if (problem()) {
        <p class="problem" role="alert">{{ problem() }}</p>
      }
    </div>
  `,
  styles: `
    section {
      display: grid;
      gap: 10px;
      min-width: 0;
    }
    section > .button {
      justify-self: start;
    }
    .fill {
      background: linear-gradient(var(--quantum-soft), var(--quantum-soft)) right 0 center / calc(var(--fill) - 4px) calc(100% - 8px) no-repeat;
      transition: background-size 0.5s cubic-bezier(0.2, 0.9, 0.3, 1);
    }
    .chosen.fill {
      background-image: linear-gradient(color-mix(in srgb, var(--quantum-pop) 32%, var(--surface)), color-mix(in srgb, var(--quantum-pop) 32%, var(--surface)));
    }
    /* The same width for all, so that the bars compare across the table. */
    .cases {
      min-width: 640px;
      table-layout: fixed;
    }
    .time {
      --names: clamp(96px, 18%, 200px);
      gap: 16px;
      padding: 18px 20px;
    }
    .plot {
      display: grid;
      gap: 16px;
      position: relative;
    }
    .group {
      display: grid;
      gap: 6px;
    }
    .group h2,
    .group button {
      position: relative;
      z-index: 1;
      width: fit-content;
      padding-right: 8px;
      background: var(--surface);
    }
    ul {
      display: grid;
      gap: 4px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    li {
      display: grid;
      grid-template-columns: var(--names) minmax(0, 1fr);
      align-items: center;
      height: 24px;
    }
    .name {
      overflow: hidden;
      padding-right: 12px;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .lane {
      position: relative;
      height: 100%;
    }
    .bar {
      position: absolute;
      top: 4px;
      height: 16px;
      min-width: 2px;
      border-radius: 0 8px 8px 0;
      overflow: hidden;
      background: color-mix(in srgb, var(--quantum-pop) 30%, var(--surface));
      transform-origin: left;
      animation: grow 0.9s cubic-bezier(0.2, 0.9, 0.3, 1) backwards;
    }
    .late {
      position: absolute;
      right: 0;
      height: 100%;
      background: var(--quantum-pop);
      transition: width 0.35s cubic-bezier(0.2, 0.9, 0.3, 1);
    }
    @keyframes grow {
      from {
        transform: scaleX(0);
      }
    }
    .end {
      position: absolute;
      z-index: 1;
      top: 3px;
      margin-left: 7px;
      padding: 0 3px;
      background: var(--surface);
      font-size: 12px;
      white-space: nowrap;
    }
    .end.inside {
      margin: 0 7px 0 0;
      transform: translateX(calc(-100% - 7px));
      border-radius: 3px;
    }
    .lines {
      position: absolute;
      inset: 0 0 18px var(--names);
      pointer-events: none;
    }
    .lines span {
      position: absolute;
      top: 0;
      bottom: 0;
      width: 0;
    }
    .q {
      border-left: 3px solid var(--ink);
      transition: left 0.25s cubic-bezier(0.2, 0.9, 0.3, 1);
    }
    .limit {
      border-left: 1px dashed var(--edge);
    }
    .years {
      position: relative;
      height: 18px;
      margin-left: var(--names);
      color: var(--quiet);
      font-size: 12px;
    }
    .years span {
      position: absolute;
      transform: translateX(-50%);
    }
    .key {
      max-width: none;
      font-size: 12px;
    }
    .swatch {
      display: inline-block;
      width: 14px;
      height: 10px;
      margin-left: 10px;
      background: color-mix(in srgb, var(--quantum-pop) 30%, var(--surface));
    }
    .swatch:first-child {
      margin-left: 0;
    }
    .swatch.full {
      background: var(--quantum-pop);
    }
    .swatch.dash {
      width: 0;
      margin-right: 4px;
      background: none;
      border-left: 1px dashed var(--edge);
    }
    .chosen {
      font-weight: 600;
    }
    .detail {
      padding: 16px;
      background: var(--ground);
    }
    td .input {
      width: 84px;
    }
    td small {
      display: block;
    }
    .assume,
    .buttons {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 12px 20px;
    }
    .buttons {
      align-items: center;
    }
    @media (max-width: 760px) {
      .time {
        padding: 14px 12px;
      }
    }
  `,
})
export class ExposurePage {
  readonly application = input.required({ transform: numberAttribute });

  protected readonly threats = THREATS;
  protected readonly names = THREAT_NAMES;
  protected readonly facts = FACTS;
  protected readonly across = across;
  protected readonly percent = percent;
  protected readonly points = points;
  protected readonly part = partName;
  protected readonly years = Array.from({ length: (LAST - FIRST) / 5 }, (_, i) => 2030 + 5 * i).filter((y) => y < LAST);
  protected readonly deadlines = [{ year: 2031 }, { year: 2036 }]; // the last days are in 2030 and 2035

  protected readonly everything = signal(false);
  protected readonly allRows = signal(false);
  protected readonly open = signal('');
  protected readonly problem = signal('');

  private readonly http = inject(HttpClient);
  protected readonly state = inject(AtlasState);
  private readonly settingsResource = httpResource<Settings>(() => '/api/assumptions');
  protected readonly settings = steady(this.settingsResource);
  /** The assumptions on the screen, which may not be saved. */
  protected readonly tried = linkedSignal<Assumptions>(() => this.settings()?.assumptions ?? { qDay: 2038, migrationYears: 5, exposureWeight: 0.4, withdrawn: 0.5 });
  protected readonly qDay = linkedSignal(() => this.tried().qDay);
  private readonly wanted = computed<Assumptions>(() => ({ ...this.tried(), qDay: this.qDay() }));
  protected readonly changed = computed(() => JSON.stringify(ordered(this.wanted())) !== JSON.stringify(ordered(this.settings()?.assumptions)));
  private readonly latest = computed(() => this.state.applications().find((a) => a.id === this.application())?.latest?.id);
  private readonly asked = slowly(this.wanted);
  private readonly resource = httpResource<Exposure>(() =>
    this.settings() && this.latest() ? { url: `/api/exposure?application=${this.application()}&scan=${this.latest()}`, method: 'POST', body: this.asked() } : undefined,
  );
  protected readonly exposure = steady(this.resource);

  protected readonly parts = computed(() => {
    const all = [...(this.exposure()?.parts ?? [])].sort((a, b) => sum(b.totals) - sum(a.totals));
    return this.everything() ? all : all.slice(0, FEW);
  });
  protected readonly rows = computed(() => {
    const all = this.exposure()?.rows ?? [];
    return this.allRows() ? all : all.slice(0, FEW);
  });
  protected readonly groups = computed(() =>
    (['READ_LATER', 'FORGED_LATER'] as const)
      .map((threat) => {
        const bars = new Map<string, Bar>();
        for (const r of this.exposure()?.rows ?? []) {
          if (r.threat === threat) {
            const b = bars.get(r.part) ?? { key: r.part, name: partName(r.part), until: 0, chance: 0, points: 0 };
            bars.set(r.part, { ...b, until: Math.max(b.until, r.until!), chance: Math.max(b.chance, r.chance), points: b.points + r.points });
          }
        }
        const all = [...bars.values()].sort((a, b) => b.points - a.points);
        const shown = this.everything() ? all : all.slice(0, FEW);
        return {
          threat,
          title: threat === 'READ_LATER' ? 'What is recorded now must stay secret until' : 'What is signed must stay trusted until',
          words: threat === 'READ_LATER' ? 'must stay secret until' : 'must stay trusted until',
          bars: shown,
          more: all.length - shown.length,
        };
      })
      .filter((g) => g.bars.length),
  );
  /** The part whose recordings are the most likely to be read in time. */
  protected readonly worst = computed<Bar | undefined>(() => [...(this.groups().find((g) => g.threat === 'READ_LATER')?.bars ?? [])].sort((a, b) => b.chance - a.chance)[0]);
  protected readonly lead = computed(() => {
    const worst = this.worst();
    if (!worst) {
      return 'Nothing the scan found exchanges keys or encrypts data in a way that a quantum computer breaks.';
    }
    return `What ${worst.name} sends before its migration is done must stay secret until ${worst.until.toFixed(0)}. The chance that a quantum computer can read a recording of it before then is ${percent(worst.chance)}.`;
  });
  protected readonly outside = computed(() => {
    const n = this.exposure()?.unknown ?? 0;
    return n ? `${count(n, 'use')} of an algorithm that is not known ${n === 1 ? 'has' : 'have'} no score.` : '';
  });

  constructor() {
    effect(() => {
      const id = this.application();
      untracked(() => {
        this.state.choose(id);
        this.open.set('');
      });
    });
    effect(() => {
      const error = this.resource.error();
      untracked(() => this.problem.set(error ? explain(error) : ''));
    });
  }

  protected odds(chance: number): string {
    return chance > 0 && chance < 0.005 ? 'Under 1 in 100' : `${Math.round(chance * 100)} in 100`;
  }

  /** A bar behind a number, as long as its share of the highest one. */
  protected fill(value: number, highest: number): string {
    return `${highest > 0 ? Math.round((100 * value) / highest) : 0}%`;
  }

  protected readonly highest = computed(() => {
    const e = this.exposure();
    return e ? Math.max(...THREATS.flatMap((t) => [e.totals[t], ...e.cases.map((c) => c.totals[t])])) : 0;
  });

  protected id(r: RiskRow): string {
    return [r.part, r.threat, r.algorithm].join('|');
  }

  /** How much of a bar lies after Q-Day, as a percentage. */
  protected late(b: Bar, now: number): number {
    return Math.max(0, Math.min(100, (100 * (Math.min(b.until, LAST) - this.qDay())) / (Math.min(b.until, LAST) - now)));
  }

  protected origin(p: Part, fact: Fact): string {
    const i = p.facts[fact];
    return i.origin === 'OWNER' ? 'Set here' : i.origin === 'FILE' ? 'From atlas.yaml' : i.origin === 'INHERITED' ? i.why.replace(/, which.*/, '') : 'Starting value';
  }

  protected attempt(name: keyof Assumptions, field: HTMLInputElement): void {
    if (field.value !== '' && field.checkValidity()) {
      this.tried.set({ ...this.wanted(), [name]: Number(field.value) });
    } else {
      field.value = String(this.tried()[name]);
    }
  }

  protected async know(p: Part, fact: Fact, field: HTMLInputElement): Promise<void> {
    if (field.validity.rangeOverflow || field.validity.rangeUnderflow || field.validity.badInput) {
      this.problem.set(`This must be a number from 0 to ${field.max}.`);
      field.value = String(p.set[fact] ?? '');
      return;
    }
    await this.attemptTo(async () => {
      await firstValueFrom(this.http.put(`/api/applications/${p.application}/facts`, { part: p.name, ...p.set, [fact]: field.value === '' ? null : Number(field.value) }));
      this.resource.reload();
    });
  }

  protected async save(): Promise<void> {
    await this.attemptTo(async () => {
      await firstValueFrom(this.http.put('/api/assumptions', this.wanted()));
      this.settingsResource.reload();
    });
  }

  private async attemptTo(action: () => Promise<void>): Promise<void> {
    try {
      this.problem.set('');
      await action();
    } catch (e) {
      this.problem.set(explain(e));
    }
  }
}

function ordered(a: Assumptions | undefined): unknown {
  return a && [a.qDay, a.migrationYears, a.exposureWeight, a.withdrawn];
}

/** Follows a value once it has stood still for a moment, so that dragging does not ask the server for every year. */
export function slowly<T>(source: () => T): () => T {
  const calm = signal(untracked(source));
  effect((onCleanup) => {
    const value = source();
    const timer = setTimeout(() => calm.set(value), 80);
    onCleanup(() => clearTimeout(timer));
  });
  return calm;
}
