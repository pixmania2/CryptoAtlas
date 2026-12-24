import { Component, computed, inject, input } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { AtlasState } from './state';

/** The heading of a page about one application, which also switches between applications. */
@Component({
  selector: 'atlas-head',
  imports: [RouterLink],
  template: `
    <header>
      <h1>{{ title() }}</h1>
      <label class="hidden" for="application">Application</label>
      <select id="application" class="input" (change)="go($any($event.target).value)">
        @for (a of state.applications(); track a.id) {
          <option [value]="a.id" [selected]="a.id === application()">{{ a.name }}</option>
        }
      </select>
      <ng-content />
    </header>
    @if (app() && !app()!.latest) {
      <p class="panel none">{{ app()!.name }} has no finished scan yet. <a routerLink="/">Go to applications</a> to start one.</p>
    }
  `,
  styles: `
    header {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 10px 16px;
    }
    .none {
      margin-top: 20px;
      padding: 20px;
    }
  `,
})
export class Head {
  readonly title = input.required<string>();
  readonly application = input.required<number>();
  /** The last part of the page's address. */
  readonly page = input.required<string>();
  protected readonly state = inject(AtlasState);
  protected readonly app = computed(() => this.state.applications().find((a) => a.id === this.application()));
  private readonly router = inject(Router);

  protected go(id: string): void {
    this.state.choose(Number(id));
    this.router.navigate(['/applications', id, this.page()]);
  }
}
