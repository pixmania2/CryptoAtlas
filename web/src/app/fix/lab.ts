import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, numberAttribute, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Head } from '../head';
import { Hero } from '../hero';
import type { GatesData } from '../solid/gates';
import { SceneView } from '../solid/scene';
import { AtlasState, explain } from '../state';
import { VerdictMark } from '../verdict';
import { count } from '../words';
import { Fixable, isBusy, mark, standing, step } from './model';
import { OutcomeMark } from './outcome';

/** Every finding that has a recipe, with what happened when it was tried. */
@Component({
  imports: [Head, Hero, OutcomeMark, RouterLink, SceneView, VerdictMark],
  template: `
    <atlas-hero [field]="1">
      <atlas-head class="wide" title="Fix lab" [application]="application()" page="fixes" />
      @if (data.hasValue() && data.value().scanId) {
        @let d = data.value()!;
        @if (total()) {
          <p class="big">{{ passed() ? passed() + ' of ' + total() + ' proven' : total() + ' to put to the test' }}</p>
        }
        <p class="lead">
          {{ total() === 1 ? '1 finding has' : total() + ' findings have' }} a recipe that can change the code by itself. Each one is tried on a temporary copy, in a container, and has to pass six steps.
          @if (d.plans) {
            {{ d.plans === 1 ? '1 more needs' : d.plans + ' more need' }} a person; open a finding in the <a [routerLink]="['/applications', application(), 'inventory']">inventory</a> to read its plan.
          }
        </p>
        @if (total()) {
          <atlas-scene kind="gates" [data]="gates()" />
        }
      }
    </atlas-hero>
    <div class="page">
      @if (data.hasValue() && data.value().scanId) {
        @let d = data.value()!;
        @if (untried().length) {
          <p>
            <button [hidden]="!state.may('EDITOR')" type="button" class="button primary" [disabled]="asking()" (click)="test(untried())">
              {{ untried().length === 1 ? 'Test the one that was not tried' : 'Test all ' + untried().length + ' that were not tried' }}
            </button>
          </p>
        }
        @if (problem()) {
          <p class="problem" role="alert">{{ problem() }}</p>
        }
        @for (g of d.groups; track g.recipe) {
          <section [attr.aria-labelledby]="'recipe-' + g.recipe">
            <h2 [id]="'recipe-' + g.recipe">{{ g.title }}</h2>
            <p class="mono quiet">{{ g.recipe }}</p>
            <ul class="panel">
              @for (p of g.places; track p.findingId) {
                <li>
                  <div class="what">
                    <atlas-verdict [verdict]="p.verdict" [text]="false" />
                    <a [routerLink]="['/applications', application(), 'findings', p.findingId]">{{ p.algorithm }}</a>
                    <span class="mono quiet">{{ p.place }}</span>
                  </div>
                  <div class="state">
                    @if (p.latest; as f) {
                      <a [routerLink]="['/fixes', f.id]"><atlas-outcome [outcome]="mark(f)" [text]="standing(f)" /><span class="hidden"> for {{ p.algorithm }} in {{ p.place }}</span></a>
                    }
                    @if (!p.latest || p.latest.status === 'FAILED' || p.latest.status === 'CANCELLED') {
                      <button [hidden]="!state.may('EDITOR')" type="button" class="button" [disabled]="asking()" (click)="test([p.findingId])">Test<span class="hidden"> the fix for {{ p.algorithm }} in {{ p.place }}</span></button>
                    }
                  </div>
                </li>
              }
            </ul>
          </section>
        } @empty {
          <p class="panel none">No finding of the newest scan fits a recipe.</p>
        }
      }
    </div>
  `,
  styles: `
    section {
      display: grid;
      gap: 6px;
    }
    h2 {
      font: 800 22px/1.15 var(--display);
      letter-spacing: -0.02em;
    }
    ul {
      margin: 6px 0 0;
      padding: 4px 18px;
      list-style: none;
    }
    li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: 6px 24px;
      min-height: 48px;
      padding: 7px 0;
      border-bottom: 1px solid var(--line);
    }
    li atlas-verdict {
      transition: transform 0.3s cubic-bezier(0.3, 1.8, 0.5, 1);
    }
    li:hover atlas-verdict {
      transform: scale(1.5) rotate(12deg);
    }
    li:last-child {
      border-bottom: 0;
    }
    .what {
      display: flex;
      flex: 1 1 380px;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 2px 10px;
      min-width: 0;
    }
    .what .mono {
      overflow-wrap: anywhere;
    }
    .state {
      display: flex;
      align-items: center;
      gap: 14px;
    }
    .none {
      padding: 20px;
    }
  `,
})
export class FixLabPage {
  readonly application = input.required({ transform: numberAttribute });
  protected readonly text = count;
  protected readonly mark = mark;
  protected readonly standing = standing;
  protected readonly asking = signal(false);
  protected readonly problem = signal('');
  private readonly http = inject(HttpClient);
  protected readonly state = inject(AtlasState);
  protected readonly data = httpResource<Fixable>(() => `/api/applications/${this.application()}/fixable`);
  private readonly places = computed(() => (this.data.hasValue() ? this.data.value().groups.flatMap((g) => g.places) : []));
  protected readonly total = computed(() => this.places().length);
  protected readonly passed = computed(() => this.places().filter((p) => p.latest?.result === 'PASSED').length);
  /** Which gate stopped a fix is on its own page. Here it lies beside them. */
  protected readonly gates = computed<GatesData>(
    () => ({
      gates: [],
      tries: this.places().map(({ verdict, latest }) => {
        const passed = latest?.result === 'PASSED';
        return { verdict, through: passed ? 6 : isBusy(latest) ? step(latest!) : 0, trying: latest?.status === 'RUNNING', stuck: latest?.status === 'DONE' && !passed };
      }),
    }),
    { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) },
  );
  protected readonly untried = computed(() => this.places().filter((p) => !p.latest).map((p) => p.findingId));

  constructor() {
    effect((onCleanup) => {
      if (this.places().some((p) => isBusy(p.latest))) {
        const timer = setInterval(() => this.data.reload(), 1500);
        onCleanup(() => clearInterval(timer));
      }
    });
    effect(() => {
      const id = this.application();
      untracked(() => this.state.choose(id));
    });
  }

  protected async test(findings: string[]): Promise<void> {
    this.asking.set(true);
    this.problem.set('');
    try {
      for (const findingId of findings) {
        await firstValueFrom(this.http.post(`/api/applications/${this.application()}/fixes`, { findingId }));
      }
    } catch (e) {
      this.problem.set(explain(e));
    } finally {
      this.asking.set(false);
      this.data.reload();
    }
  }
}
