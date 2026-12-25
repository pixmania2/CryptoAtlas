import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, linkedSignal, numberAttribute, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Head } from '../head';
import { Hero } from '../hero';
import { SceneView } from '../solid/scene';
import { AtlasState, explain } from '../state';
import { count } from '../words';
import { Curve, Line } from './curve';
import { slowly } from './exposure';
import { Exposure, Plan, SavedPlan, Scenario, Settings, Step, partName, points, steady } from './model';
import { QDaySlider } from './slider';

/** What to change first, and what happens if something is late, dropped or done by more people. */
@Component({
  imports: [Curve, Head, Hero, QDaySlider, RouterLink, SceneView],
  template: `
    <atlas-hero [field]="2">
      <atlas-head class="wide" title="Planner" page="planner" [application]="application()" />
      @if (plan(); as p) {
        @if (settings()) {
          @if (p.steps.length) {
            <p class="big">{{ count(p.steps.length, 'step') }} down in {{ long(p.years) }}</p>
          }
          <p class="lead" role="status">{{ lead(p) }}</p>
          @if (p.steps.length) {
            <p class="quiet">Each stair is a step of the plan, as wide as its work and as high as the risk that is left. The pane behind shows the risk of today.</p>
            <atlas-scene kind="stairs" [data]="stairs()" />
          }
        }
      }
    </atlas-hero>
    <div class="page">
      @if (plan(); as p) {
        @if (settings(); as s) {
          <section>
            <h2>Risk points over time</h2>
            <div class="scroll panel chart"><atlas-curve [lines]="lines()" /></div>
            <p class="quiet">Each moment shows what would stay at risk if all open work were finished then. What was recorded before a step is done stays recorded, so the plan cannot reach zero.</p>
          </section>

          <section class="panel what" aria-label="What if">
            <h2>What if</h2>
            <atlas-q-day [(year)]="qDay" [settings]="s" />
            <div class="fields">
              <label class="field">Working days a month for this<input type="number" min="1" max="10000" [value]="team()" (change)="set(team, $any($event.target))" /></label>
              <label class="field">Months in a wave<input type="number" min="1" max="24" [value]="wave()" (change)="set(wave, $any($event.target))" /></label>
            </div>
            <details>
              <summary>Delay a part, or leave it out{{ partsChanged() }}</summary>
              <div class="scroll" tabindex="0" role="region" aria-label="Parts in the plan">
                <table>
                  <thead><tr><th scope="col">Part</th><th scope="col">Work can start in months</th><th scope="col">Will be switched off</th></tr></thead>
                  <tbody>
                    @for (part of parts(); track part) {
                      <tr>
                        <th scope="row">{{ name(part) }}</th>
                        <td><input class="input number" type="number" min="0" max="240" [attr.aria-label]="'Months until work on ' + name(part) + ' can start'" [value]="waits()[part] ?? 0" [disabled]="dropped().includes(part)" (change)="wait(part, $any($event.target))" /></td>
                        <td><input type="checkbox" [attr.aria-label]="name(part) + ' will be switched off'" [checked]="dropped().includes(part)" (change)="drop(part, $any($event.target).checked)" /></td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            </details>
            <button type="button" class="button" [disabled]="!touched()" (click)="reset()">Start over</button>
          </section>

          <section>
            <h2>Waves</h2>
            @for (w of waves(); track w.wave) {
              <article class="panel" [attr.aria-label]="'Wave ' + w.wave">
                <header>
                  <h3>Wave {{ w.wave }}</h3>
                  <span class="quiet">from month {{ (w.wave - 1) * wave() + 1 }}, {{ days(w.days) }}</span>
                </header>
                <ol>
                  @for (step of w.steps; track step.id) {
                    <li>
                      <div class="step">
                        <div>
                          <b>{{ step.title }}</b>
                          @if (step.parts.length) {
                            <span> in {{ names(step.parts) }}</span>
                          }
                          <p class="quiet">{{ step.reason }}</p>
                        </div>
                        <label class="days"><span class="hidden">Days for {{ step.title }} {{ names(step.parts) }}</span><input class="input number" type="number" min="0" max="10000" step="any" [value]="step.days" (change)="estimate(step, $any($event.target))" /> days</label>
                        <span class="number fall">@if (step.before) {{{ points(step.before) }} to {{ points(step.after) }}<span class="hidden"> risk points</span>} @else {No points}</span>
                      </div>
                      <span class="when" aria-hidden="true"><span [style.left.%]="(100 * step.start) / p.years" [style.width.%]="(100 * (step.end - step.start)) / p.years"></span></span>
                      <details>
                        <summary>Details<span class="hidden"> of {{ step.title }} {{ names(step.parts) }}</span></summary>
                        <p>{{ step.advice }}</p>
                        @for (n of step.needs; track n.step) {
                          <p>After “{{ title(n.step) }}”. {{ n.why }}.</p>
                        }
                        @if (step.findings.length) {
                          <p>
                            {{ count(step.findings.length, 'use') }}:
                            @for (f of step.findings.slice(0, 12); track f) {
                              <a class="mono" [routerLink]="['/applications', application(), 'findings', name(f)]">{{ name(f) }}</a>&ngsp;
                            }
                            @if (step.findings.length > 12) {
                              and {{ step.findings.length - 12 }} more
                            }
                          </p>
                        }
                        <p class="quiet">{{ step.estimated ? 'The days are a starting guess from the number of places. Type your own.' : 'You set the days.' }}</p>
                      </details>
                    </li>
                  }
                </ol>
              </article>
            } @empty {
              <p class="panel none">Nothing here needs to change.</p>
            }
            @if (p.unknown) {
              <p>{{ count(p.unknown, 'use') }} cannot be planned, because the algorithm is not known. <a [routerLink]="['/applications', application(), 'inventory']" [queryParams]="{ verdict: 'UNKNOWN' }">Find out which it is</a> first.</p>
            }
          </section>

          <section>
            <h2>Compare plans</h2>
            <form [hidden]="!state.may('EDITOR')" (submit)="keep($event, called)">
              <label class="field">Name for this plan<input #called type="text" maxlength="100" required /></label>
              <button class="button primary">Keep this plan</button>
            </form>
            @if (saved().length) {
              <div class="scroll panel" tabindex="0" role="region" aria-label="Plans">
                <table>
                  <thead><tr><th scope="col">Plan</th><th scope="col" class="right">Q-Day</th><th scope="col" class="right">Days</th><th scope="col" class="right">Finished in</th><th scope="col" class="right">Points left</th><th scope="col"><span class="hidden">Actions</span></th></tr></thead>
                  <tbody>
                    <tr>
                      <th scope="row">On this page</th>
                      <td class="right number">{{ qDay() }}</td>
                      <td class="right number">{{ points(p.days) }}</td>
                      <td class="right number">{{ long(p.years) }}</td>
                      <td class="right number">{{ points(left(p)) }}</td>
                      <td></td>
                    </tr>
                    @for (o of saved(); track o.id) {
                      <tr>
                        <th scope="row">{{ o.name }}</th>
                        <td class="right number">{{ o.scenario.assumptions.qDay }}</td>
                        <td class="right number">{{ points(o.plan.days) }}</td>
                        <td class="right number">{{ long(o.plan.years) }}</td>
                        <td class="right number">{{ points(left(o.plan)) }}</td>
                        <td class="right actions">
                          <button type="button" class="button plain" [attr.aria-pressed]="against() === o.id" (click)="against.set(against() === o.id ? null : o.id)">{{ against() === o.id ? 'Hide in the chart' : 'Show in the chart' }}<span class="hidden"> for {{ o.name }}</span></button>
                          <button type="button" class="button plain" (click)="load(o.scenario)">Open<span class="hidden"> {{ o.name }}</span></button>
                          <button [hidden]="!state.may('EDITOR')" type="button" class="button plain" (click)="remove(o)">Remove<span class="hidden"> {{ o.name }}</span></button>
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            }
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
      gap: 12px;
      min-width: 0;
    }
    .when {
      position: relative;
      height: 8px;
      margin: 4px 0 2px;
      border-radius: 4px;
      background: var(--sunk);
    }
    .when span {
      position: absolute;
      top: 0;
      bottom: 0;
      min-width: 8px;
      border-radius: 4px;
      background: var(--ok-pop);
      transition:
        left 0.6s cubic-bezier(0.2, 0.9, 0.3, 1),
        width 0.6s cubic-bezier(0.2, 0.9, 0.3, 1);
    }
    .chart {
      padding: 14px 14px 6px;
    }
    .what {
      gap: 16px;
      padding: 18px 20px;
      justify-items: start;
    }
    .what > atlas-q-day,
    .what > details {
      width: 100%;
    }
    .fields,
    form {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 12px 20px;
    }
    summary {
      width: fit-content;
      cursor: pointer;
    }
    article header {
      display: flex;
      align-items: baseline;
      gap: 12px;
      padding: 14px 18px;
      border-radius: 5px 5px 0 0;
      background: var(--field-1);
    }
    article:nth-of-type(3n + 2) header {
      background: var(--field-4);
    }
    article:nth-of-type(3n) header {
      background: var(--field-5);
    }
    article h3 {
      font: 800 22px/1 var(--display);
      letter-spacing: -0.02em;
    }
    ol {
      margin: 0;
      padding: 0;
      list-style: none;
    }
    li {
      display: grid;
      gap: 4px;
      padding: 12px 18px;
    }
    li + li {
      border-top: 1px solid var(--line);
    }
    .step {
      display: grid;
      grid-template-columns: minmax(0, 1fr) auto 130px;
      align-items: center;
      gap: 6px 20px;
    }
    .step b {
      font-weight: 600;
    }
    .fall {
      text-align: right;
    }
    .days input {
      width: 76px;
    }
    li details {
      color: var(--ink);
    }
    li details p {
      margin-top: 6px;
    }
    li summary {
      color: var(--quiet);
    }
    td .input {
      width: 90px;
    }
    .actions {
      white-space: nowrap;
    }
    .none {
      padding: 20px;
    }
    @media (max-width: 760px) {
      .step {
        grid-template-columns: auto 1fr;
      }
      .step > div {
        grid-column: 1 / -1;
      }
    }
  `,
})
export class PlannerPage {
  readonly application = input.required({ transform: numberAttribute });

  protected readonly points = points;
  protected readonly name = partName;
  protected readonly count = count;
  protected readonly problem = signal('');

  private readonly http = inject(HttpClient);
  protected readonly state = inject(AtlasState);
  protected readonly settings = steady(httpResource<Settings>(() => '/api/assumptions'));
  protected readonly qDay = linkedSignal(() => this.settings()?.assumptions.qDay ?? 2038);
  protected readonly team = signal(20);
  protected readonly wave = signal(3);
  protected readonly waits = signal<Record<string, number>>({});
  protected readonly dropped = signal<string[]>([]);
  private readonly estimates = signal<Record<string, number>>({});
  /** A plan to draw beside this one. */
  protected readonly against = signal<number | null>(null);

  private readonly scenario = computed<Scenario>(() => ({
    assumptions: { ...this.settings()!.assumptions, qDay: this.qDay() },
    daysPerMonth: this.team(),
    monthsPerWave: this.wave(),
    waits: this.waits(),
    dropped: this.dropped(),
    days: this.estimates(),
  }));
  private readonly asked = slowly(() => (this.settings() ? this.scenario() : undefined));
  private readonly latest = computed(() => this.state.applications().find((a) => a.id === this.application())?.latest?.id);
  private readonly resource = httpResource<Plan>(() =>
    this.asked() && this.latest() ? { url: `/api/plan?application=${this.application()}&scan=${this.latest()}`, method: 'POST', body: this.asked() } : undefined,
  );
  protected readonly plan = steady(this.resource);
  /** The parts come from the scores, because a part that is left out of the plan must stay in the list. */
  private readonly exposure = steady(httpResource<Exposure>(() => (this.latest() ? { url: `/api/exposure?application=${this.application()}&scan=${this.latest()}`, method: 'POST' } : undefined)));
  protected readonly parts = computed(() => (this.exposure()?.parts ?? []).filter((p) => Object.values(p.totals).some((t) => t > 0)).map((p) => p.key));
  private readonly savedResource = httpResource<SavedPlan[]>(() => `/api/plans?application=${this.application()}`);
  private readonly savedPlans = steady(this.savedResource);
  protected readonly saved = computed(() => this.savedPlans() ?? []);

  protected readonly waves = computed(() => {
    const all: { wave: number; days: number; steps: Step[] }[] = [];
    for (const s of this.plan()?.steps ?? []) {
      if (all.at(-1)?.wave !== s.wave) {
        all.push({ wave: s.wave, days: 0, steps: [] });
      }
      all.at(-1)!.days += s.days;
      all.at(-1)!.steps.push(s);
    }
    return all;
  });
  protected readonly stairs = computed(() => {
    const p = this.plan();
    return { start: p?.curve[0]?.planned ?? 0, steps: (p?.steps ?? []).map((s) => ({ days: s.days, left: between(p!.curve, s.end) })) };
  });
  protected readonly lines = computed<Line[]>(() => {
    const curve = this.plan()?.curve ?? [];
    const other = this.saved().find((s) => s.id === this.against());
    return [
      { name: 'Doing nothing', values: curve, of: 'nothing', style: 'nothing' },
      { name: 'This plan', values: curve, of: 'planned', style: 'plan' },
      ...(other ? [{ name: other.name.length > 18 ? other.name.slice(0, 17) + '…' : other.name, values: other.plan.curve, of: 'planned', style: 'other' } as Line] : []),
    ];
  });
  protected readonly touched = computed(
    () => this.qDay() !== this.settings()?.assumptions.qDay || this.team() !== 20 || this.wave() !== 3 || this.dropped().length > 0 || Object.keys(this.waits()).length > 0 || Object.keys(this.estimates()).length > 0,
  );
  protected readonly partsChanged = computed(() => {
    const n = this.dropped().length + Object.keys(this.waits()).filter((p) => !this.dropped().includes(p)).length;
    return n ? ` (${n} changed)` : '';
  });

  constructor() {
    effect(() => {
      const id = this.application();
      untracked(() => {
        this.state.choose(id);
        this.reset();
        this.against.set(null);
      });
    });
    effect(() => {
      const error = this.resource.error();
      untracked(() => this.problem.set(error ? explain(error) : ''));
    });
  }

  protected lead(p: Plan): string {
    const end = p.curve.at(-1);
    return p.steps.length && end
      ? `${count(p.steps.length, 'step')} and ${this.days(p.days)}, finished in ${this.long(p.years)}. That leaves ${points(end.planned)} risk points in ${end.years} years, against ${points(end.nothing)} if nothing is done.`
      : 'There is nothing to plan.';
  }

  protected left(p: Plan): number {
    return p.curve.at(-1)?.planned ?? 0;
  }

  protected long(years: number): string {
    return years < 2 ? count(Math.max(1, Math.ceil(years * 12)), 'month') : `${years.toFixed(1)} years`;
  }

  protected days(n: number): string {
    return `${n.toLocaleString('en', { maximumFractionDigits: 1 })} ${n === 1 ? 'day' : 'days'} of work`;
  }

  protected names(parts: string[]): string {
    return parts.map(partName).join(', ');
  }

  protected title(id: string): string {
    return this.plan()?.steps.find((s) => s.id === id)?.title ?? id;
  }

  protected set(target: { (): number; set(value: number): void }, field: HTMLInputElement): void {
    if (this.valid(field)) {
      target.set(Number(field.value));
    } else {
      field.value = String(target());
    }
  }

  protected wait(part: string, field: HTMLInputElement): void {
    if (this.valid(field)) {
      this.waits.update(({ [part]: _, ...others }) => (Number(field.value) ? { ...others, [part]: Number(field.value) } : others));
    } else {
      field.value = String(this.waits()[part] ?? 0);
    }
  }

  protected drop(part: string, off: boolean): void {
    this.dropped.update((all) => (off ? [...all, part] : all.filter((p) => p !== part)));
  }

  protected estimate(step: Step, field: HTMLInputElement): void {
    if (this.valid(field)) {
      this.estimates.update((all) => ({ ...all, [step.id]: Number(field.value) }));
    } else {
      field.value = String(step.days);
    }
  }

  private valid(field: HTMLInputElement): boolean {
    const fits = field.value !== '' && field.checkValidity();
    this.problem.set(fits ? '' : `This must be a number from ${field.min} to ${field.max}.`);
    return fits;
  }

  protected reset(): void {
    this.qDay.set(this.settings()?.assumptions.qDay ?? 2038);
    this.team.set(20);
    this.wave.set(3);
    this.waits.set({});
    this.dropped.set([]);
    this.estimates.set({});
  }

  protected load(s: Scenario): void {
    this.qDay.set(s.assumptions.qDay);
    this.team.set(s.daysPerMonth);
    this.wave.set(s.monthsPerWave);
    this.waits.set(s.waits);
    this.dropped.set(s.dropped);
    this.estimates.set(s.days);
  }

  protected async keep(event: Event, field: HTMLInputElement): Promise<void> {
    event.preventDefault();
    await this.change(() => firstValueFrom(this.http.post(`/api/plans?application=${this.application()}`, { name: field.value, scenario: this.scenario() })));
    if (!this.problem()) {
      field.value = '';
    }
  }

  protected async remove(plan: SavedPlan): Promise<void> {
    if (this.against() === plan.id) {
      this.against.set(null);
    }
    await this.change(() => firstValueFrom(this.http.delete(`/api/plans/${plan.id}`)));
  }

  private async change(action: () => Promise<unknown>): Promise<void> {
    try {
      this.problem.set('');
      await action();
      this.savedResource.reload();
    } catch (e) {
      this.problem.set(explain(e));
    }
  }
}

/** What the plan leaves at risk at a moment, between the points of its curve. */
function between(curve: Plan['curve'], years: number): number {
  const next = Math.max(1, curve.findIndex((p) => p.years >= years));
  const [a, b] = [curve[next - 1], curve[next]];
  return a && b ? a.planned + (b.planned - a.planned) * Math.min(1, (years - a.years) / (b.years - a.years)) : (a?.planned ?? 0);
}
