import { HttpClient, httpResource } from '@angular/common/http';
import { Component, effect, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { AssistantCard } from '../assistant';
import { AtlasState, explain } from '../state';
import { Advice, Fix, isBusy, mark, standing } from './model';
import { OutcomeMark } from './outcome';
import { WrittenPlanCard } from './plan';

/** On the page of a finding: what can be done about it. */
@Component({
  selector: 'atlas-advice',
  imports: [AssistantCard, OutcomeMark, RouterLink, WrittenPlanCard],
  template: `
    @if (advice.hasValue() && advice.value(); as a) {
      <h2>Fix</h2>
      <div class="panel">
        @if (a.plan) {
          <atlas-written-plan [plan]="a.plan" />
          @if (a.latest; as f) {
            <div class="row">
              <atlas-outcome [outcome]="mark(f)" [text]="standing(f)" />
              <a [routerLink]="['/fixes', f.id]">{{ f.title }}</a>
            </div>
          }

        } @else {
          <h3>{{ a.title }}</h3>
          <p>
            Crypto Atlas can try this on a temporary copy of your last commit. It builds the project in a container, runs your tests, checks the cryptography and scans again. Your folder is not changed.
          </p>
          <div class="row">
            @if (a.latest; as f) {
              <atlas-outcome [outcome]="mark(f)" [text]="standing(f)" />
              <a [routerLink]="['/fixes', f.id]">{{ f.status === 'DONE' ? 'See the evidence' : 'Follow it' }}</a>
            }
            @if (!busy(a.latest)) {
              <button [hidden]="!state.may('EDITOR')" type="button" class="button" [class.primary]="!a.latest" [disabled]="asking()" (click)="test()">{{ a.latest ? 'Test it again' : 'Test this fix' }}</button>
            }
          </div>
          @if (problem()) {
            <p class="problem" role="alert">{{ problem() }}</p>
          }
        }
        @if (a.draft && !busy(a.latest)) {
          <atlas-assistant [scan]="scan()" [finding]="finding()" [draft]="true" />
        }
      </div>
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 10px;
    }
    :host:empty {
      display: none;
    }
    .panel {
      display: grid;
      gap: 10px;
      padding: 16px;
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 10px 18px;
    }
  `,
})
export class AdviceCard {
  readonly application = input.required<number>();
  readonly scan = input.required<number>();
  readonly finding = input.required<string>();
  protected readonly mark = mark;
  protected readonly standing = standing;
  protected readonly busy = isBusy;
  protected readonly asking = signal(false);
  protected readonly problem = signal('');
  private readonly http = inject(HttpClient);
  protected readonly state = inject(AtlasState);
  private readonly router = inject(Router);
  protected readonly advice = httpResource<Advice | null>(() => `/api/scans/${this.scan()}/findings/${encodeURIComponent(this.finding())}/fix`);

  constructor() {
    effect((onCleanup) => {
      if (this.advice.hasValue() && isBusy(this.advice.value()?.latest)) {
        const timer = setInterval(() => this.advice.reload(), 1500);
        onCleanup(() => clearInterval(timer));
      }
    });
  }

  protected async test(): Promise<void> {
    this.asking.set(true);
    this.problem.set('');
    try {
      const fix = await firstValueFrom(this.http.post<Fix>(`/api/applications/${this.application()}/fixes`, { findingId: this.finding() }));
      await this.router.navigate(['/fixes', fix.id]);
    } catch (e) {
      this.problem.set(explain(e));
    } finally {
      this.asking.set(false);
    }
  }
}
