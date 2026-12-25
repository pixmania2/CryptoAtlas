import { Component, input } from '@angular/core';
import { WrittenPlan } from './model';

/** Work for a person, where a program must not make the change. */
@Component({
  selector: 'atlas-written-plan',
  template: `
    <h3>{{ plan().title }}</h3>
    <p><b>Written plan.</b> No program should make this change by itself. {{ plan().why }}</p>
    <ol>
      @for (s of plan().steps; track $index) {
        <li>{{ s }}</li>
      }
    </ol>
  `,
  styles: `
    :host {
      display: grid;
      gap: 8px;
    }
    b {
      font-weight: 600;
    }
    ol {
      display: grid;
      gap: 6px;
      max-width: 72ch;
      margin: 4px 0 0;
      padding-left: 22px;
    }
  `,
})
export class WrittenPlanCard {
  readonly plan = input.required<WrittenPlan>();
}
