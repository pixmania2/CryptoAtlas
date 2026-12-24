import { Component, input } from '@angular/core';
import { Conflict } from './model';
import { LEVEL_NAMES, place, sentence } from './words';

/** Two kinds of evidence that cannot both be the whole truth. */
@Component({
  selector: 'atlas-conflict',
  template: `
    <h3>{{ conflict().title }}</h3>
    <p>{{ conflict().detail }}</p>
    <dl>
      @for (s of conflict().sides; track $index) {
        <div>
          <dt>{{ names[s.level] }}</dt>
          <dd>{{ sentence(s.detail) }} <span class="mono quiet">{{ at(s.location) }}</span></dd>
        </div>
      }
    </dl>
  `,
  styles: `
    :host {
      display: grid;
      gap: 6px;
      padding: 16px 20px;
      border: 1px solid var(--edge);
      border-radius: var(--radius);
      background: var(--surface);
    }
    dl {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
      gap: 12px 24px;
      margin: 6px 0 0;
    }
    dt {
      font-weight: 600;
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
  `,
})
export class ConflictCard {
  readonly conflict = input.required<Conflict>();
  protected readonly names = LEVEL_NAMES;
  protected readonly at = place;
  protected readonly sentence = sentence;
}
