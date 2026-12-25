import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, numberAttribute, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Hero } from '../hero';
import type { GatesData } from '../solid/gates';
import { SceneView } from '../solid/scene';
import { AtlasState, explain } from '../state';
import { FixDetail, Fixable, Outcome, isBusy, step } from './model';
import { OutcomeMark } from './outcome';
import { WrittenPlanCard } from './plan';

/** Does the fix work? One try of a fix, with the result of every check and the change itself. */
@Component({
  imports: [Hero, OutcomeMark, RouterLink, SceneView, WrittenPlanCard],
  template: `
    @if (detail.hasValue()) {
      @let f = detail.value()!.fix;
      <atlas-hero [field]="1">
        <a class="back" [routerLink]="['/applications', f.applicationId, 'fixes']">Back to the fix lab</a>
        <h1 class="big">{{ f.title }}</h1>
        <p class="lead">
          <a [routerLink]="['/applications', f.applicationId, 'findings', f.findingId]">{{ f.algorithm }}</a> in <span class="mono">{{ f.place }}</span>, {{ f.application }}
        </p>
        @if (!detail.value()!.report?.plan) {
          <atlas-scene kind="gates" [data]="gates()" />
        }
      </atlas-hero>
    }
    <div class="page">
      @if (detail.hasValue()) {
        @let f = detail.value()!.fix;
        @let r = detail.value()!.report;

        @if (busy()) {
          <div class="panel now">
            <p role="status">{{ f.progress || 'Waiting for its turn' }}</p>
            <p class="quiet">The first try in a project takes longest, because its libraries and the containers have to be downloaded.</p>
            <button [hidden]="!state.may('EDITOR')" type="button" class="button" (click)="cancel()">Cancel</button>
          </div>
        } @else if (f.status === 'FAILED') {
          <p class="problem" role="alert">{{ f.problem }}</p>
        } @else if (f.status === 'CANCELLED') {
          <p class="panel now">This was cancelled before it was finished.</p>
        }

        @if (r) {
          @if (r.plan) {
            <div class="panel now"><atlas-written-plan [plan]="r.plan" /></div>
          } @else {
            <div class="panel now" [class.bad]="r.result === 'FAILED'">
              <h2>{{ headline() }}</h2>
              <p>{{ r.summary }}</p>
              <div class="row">
                @if (r.result === 'PASSED') {
                  @if (f.branch) {
                    <p role="status">Branch <span class="mono">{{ f.branch }}</span> is in your repository. Nothing was checked out, merged or pushed.</p>
                  } @else if (r.commit) {
                    <button [hidden]="!state.may('EDITOR')" type="button" class="button primary" [disabled]="working()" (click)="branch()">Create a branch</button>
                  }
                }
                <a [href]="'/api/fixes/' + f.id + '/evidence'" download>Download the evidence</a>
                @if (r.diff) {
                  <a [href]="'/api/fixes/' + f.id + '/diff'" download>Download the diff</a>
                }
              </div>
              @if (problem()) {
                <p class="problem" role="alert">{{ problem() }}</p>
              }
            </div>

            @if (r.caveats.length) {
              <section>
                <h2>Read before you merge</h2>
                <ul class="caveats">
                  @for (c of r.caveats; track $index) {
                    <li>{{ c }}</li>
                  }
                </ul>
              </section>
            }

            <section>
              <h2>The six steps</h2>
              <ol class="panel steps">
                @for (s of r.stages; track s.name) {
                  <li>
                    <h3 [class]="s.outcome"><atlas-outcome [outcome]="s.outcome" /> {{ s.name }}</h3>
                    <p [class.quiet]="s.outcome === 'NOT_RUN'">{{ s.summary }}</p>
                    @if (s.checks.length) {
                      <ul>
                        @for (c of s.checks; track $index) {
                          <li><atlas-outcome [outcome]="c.outcome" /><div><b>{{ c.name }}.</b>&ngsp;<span class="detail">{{ c.detail }}</span></div></li>
                        }
                      </ul>
                    }
                  </li>
                }
              </ol>
            </section>

            @if (r.diff) {
              <section>
                <h2>The change</h2>
                <pre class="panel" tabindex="0" aria-label="The change, as a diff">@for (l of lines(); track $index) {<code [class]="l.kind">{{ l.text }}
</code>}</pre>
              </section>
            }

            @if (r.solved.length > 1) {
              <section>
                <h2>Findings that this solves</h2>
                <ul class="mono">
                  @for (s of r.solved; track s) {
                    <li>{{ s }}</li>
                  }
                </ul>
              </section>
            }
            <p class="quiet">
              Tested in {{ seconds() }} seconds by Crypto Atlas {{ r.toolVersion }}@if (r.commit) {, on commit <span class="mono">{{ r.commit.slice(0, 10) }}</span>}@if (r.images.length) {, in containers of <span class="mono">{{ r.images.join(', ') }}</span>}.
            </p>
          }
        }
      } @else if (detail.status() === 'error') {
        <p class="panel now">There is no such fix.</p>
      }
    </div>
  `,
  styles: `
    .back {
      width: fit-content;
    }
    section {
      display: grid;
      gap: 10px;
      min-width: 0;
    }
    .lead .mono,
    .detail {
      overflow-wrap: anywhere;
    }
    .now {
      display: grid;
      gap: 12px;
      justify-items: start;
      padding: 18px 20px;
    }
    .bad {
      border-color: var(--weak);
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 10px 20px;
    }
    .caveats {
      display: grid;
      gap: 6px;
      max-width: 76ch;
      margin: 0;
      padding-left: 20px;
    }
    .steps {
      margin: 0;
      padding: 4px 20px;
      list-style: none;
    }
    .steps > li {
      display: grid;
      gap: 6px;
      padding: 16px 0;
      border-bottom: 1px solid var(--line);
    }
    .steps > li:last-child {
      border-bottom: 0;
    }
    .steps h3 {
      display: flex;
      align-items: center;
      gap: 10px;
      font: 800 19px/1.1 var(--display);
      letter-spacing: -0.01em;
    }
    .steps h3 atlas-outcome {
      padding: 7px 9px 9px;
      border-radius: 50%;
      background: var(--unknown-soft);
    }
    .steps h3.PASSED atlas-outcome {
      background: var(--ok-soft);
    }
    .steps h3.FAILED atlas-outcome {
      background: var(--weak-soft);
    }
    .steps h3.NOT_SHOWN atlas-outcome {
      background: var(--withdrawn-soft);
    }
    .steps ul {
      display: grid;
      gap: 6px;
      margin: 4px 0 0;
      padding: 0;
      list-style: none;
    }
    .steps ul li {
      display: flex;
      gap: 10px;
      max-width: 90ch;
    }
    .steps b {
      font-weight: 600;
    }
    .detail {
      white-space: pre-line;
    }
    pre {
      margin: 0;
      padding: 12px 0;
      overflow-x: auto;
      font-family: var(--mono);
      font-size: 13px;
    }
    pre code {
      display: block;
      width: max-content;
      min-width: 100%;
      padding: 0 16px;
      font: inherit;
    }
    .added {
      background: var(--ok-soft);
    }
    .removed {
      background: var(--weak-soft);
    }
    .about {
      color: var(--quiet);
    }
  `,
})
export class FixPage {
  readonly fix = input.required({ transform: numberAttribute });
  protected readonly working = signal(false);
  protected readonly problem = signal('');
  private readonly http = inject(HttpClient);
  protected readonly state = inject(AtlasState);
  protected readonly detail = httpResource<FixDetail>(() => `/api/fixes/${this.fix()}`);
  protected readonly busy = computed(() => this.detail.hasValue() && isBusy(this.detail.value().fix));
  private readonly report = computed(() => (this.detail.hasValue() ? this.detail.value().report : null));
  /** A fix does not say how its finding was judged, but the list of all fixes does. */
  private readonly lab = httpResource<Fixable>(() => (this.detail.hasValue() ? `/api/applications/${this.detail.value().fix.applicationId}/fixable` : undefined));
  protected readonly gates = computed<GatesData>(
    () => {
      const { fix, report } = this.detail.value()!;
      const gates = report?.stages.map((s) => s.outcome) ?? Array.from({ length: 6 }, (_, i): Outcome => (isBusy(fix) && i < step(fix) ? 'PASSED' : 'NOT_RUN'));
      const stop = gates.findIndex((g) => g !== 'PASSED');
      const through = stop < 0 ? 6 : stop;
      const places = this.lab.hasValue() ? this.lab.value().groups.flatMap((g) => g.places) : [];
      return { gates, tries: [{ verdict: places.find((p) => p.findingId === fix.findingId)?.verdict ?? 'WEAK', through, trying: isBusy(fix), stuck: !!report && through < 6 }] };
    },
    { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) },
  );
  protected readonly seconds = computed(() => Math.round(this.report()?.seconds ?? 0));
  protected readonly headline = computed(() => {
    const r = this.report()!;
    const step = r.stages.find((s) => s.outcome === (r.result === 'FAILED' ? 'FAILED' : 'NOT_SHOWN'))?.name;
    return r.result === 'PASSED' ? 'All six steps passed' : r.result === 'FAILED' ? `Do not use this change. The step “${step}” failed.` : `Not proven. The step “${step}” could not be shown.`;
  });
  protected readonly lines = computed(() =>
    (this.report()?.diff ?? '').replace(/\n$/, '').split('\n').map((text) => ({
      text: text || ' ',
      kind: /^(\+\+\+|---|diff |index |@@|new file)/.test(text) ? 'about' : text.startsWith('+') ? 'added' : text.startsWith('-') ? 'removed' : '',
    })),
  );

  constructor() {
    effect((onCleanup) => {
      if (this.busy()) {
        const timer = setInterval(() => this.detail.reload(), 1000);
        onCleanup(() => clearInterval(timer));
      }
    });
    effect(() => {
      if (this.detail.hasValue()) {
        this.state.choose(this.detail.value().fix.applicationId);
      }
    });
  }

  protected cancel(): Promise<void> {
    return this.ask('cancel');
  }

  protected branch(): Promise<void> {
    return this.ask('branch');
  }

  private async ask(what: string): Promise<void> {
    this.working.set(true);
    this.problem.set('');
    try {
      await firstValueFrom(this.http.post(`/api/fixes/${this.fix()}/${what}`, null));
      this.detail.reload();
    } catch (e) {
      this.problem.set(explain(e));
    } finally {
      this.working.set(false);
    }
  }
}
