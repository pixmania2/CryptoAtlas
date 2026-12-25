import { Component, computed, input } from '@angular/core';
import { Counts, Verdict } from './model';
import { VERDICTS, VERDICT_NAMES } from './words';

/** One shape per verdict, so that it never depends on colour alone. Drawn in a 12 by 12 box. */
export const SHAPES: Record<Verdict, string> = {
  WEAK: 'M6 .8 11.6 11H.4Z',
  QUANTUM: 'M6 0 12 6 6 12 0 6Z',
  WITHDRAWN: 'M1 1h10v10H1Z',
  UNKNOWN: 'M6 .5a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11Zm0 2.4a3.1 3.1 0 1 0 0 6.2 3.1 3.1 0 0 0 0-6.2Z',
  OK: 'M6 .8a5.2 5.2 0 1 1 0 10.4A5.2 5.2 0 0 1 6 .8Z',
};

@Component({
  selector: 'atlas-verdict',
  template: `
    <svg viewBox="0 0 12 12" aria-hidden="true"><path [attr.d]="shape()" [style.fill]="color()" fill-rule="evenodd" /></svg>
    <span [class.hidden]="!text()">{{ name() }}</span>
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: center;
      gap: 7px;
      white-space: nowrap;
    }
    svg {
      flex: none;
      width: 11px;
      height: 11px;
    }
  `,
})
export class VerdictMark {
  readonly verdict = input.required<Verdict>();
  /** Whether to show the verdict's name. It is always there for screen readers. */
  readonly text = input(true);
  protected readonly shape = computed(() => SHAPES[this.verdict()]);
  protected readonly name = computed(() => VERDICT_NAMES[this.verdict()]);
  protected readonly color = computed(() => `var(--${this.verdict().toLowerCase()})`);
}

/** How an application's findings divide, with every number written out below. */
@Component({
  selector: 'atlas-verdict-bar',
  imports: [VerdictMark],
  template: `
    <div class="bar" aria-hidden="true">
      @for (v of present(); track v) {
        <span [style.flex-grow]="counts().verdicts[v]" [style.background]="'var(--' + v.toLowerCase() + '-pop)'" [title]="counts().verdicts[v] + ' ' + names[v].toLowerCase()"></span>
      }
    </div>
    <ul>
      @for (v of present(); track v) {
        <li><atlas-verdict [verdict]="v" [text]="false" /><b class="number">{{ counts().verdicts[v] }}</b> {{ names[v].toLowerCase() }}</li>
      }
    </ul>
  `,
  styles: `
    .bar {
      display: flex;
      gap: 3px;
      height: 20px;
      transform-origin: left;
      animation: grow 0.8s cubic-bezier(0.2, 0.9, 0.3, 1) backwards;
    }
    @keyframes grow {
      from {
        transform: scaleX(0);
      }
    }
    .bar span {
      min-width: 4px;
      border-radius: 3px;
      transition: flex-grow 0.6s cubic-bezier(0.2, 0.9, 0.3, 1);
    }
    .bar span:first-child {
      border-radius: 10px 3px 3px 10px;
    }
    .bar span:last-child {
      border-radius: 3px 10px 10px 3px;
    }
    ul {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 20px;
      margin: 10px 0 0;
      padding: 0;
      list-style: none;
    }
    li {
      display: inline-flex;
      align-items: center;
      gap: 6px;
    }
    b {
      font-weight: 600;
    }
  `,
})
export class VerdictBar {
  readonly counts = input.required<Counts>();
  protected readonly names = VERDICT_NAMES;
  protected readonly present = computed(() => VERDICTS.filter((v) => this.counts().verdicts[v] > 0));
}
