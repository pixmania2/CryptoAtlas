import { Component, computed, input } from '@angular/core';
import { Outcome } from './model';

const NAMES: Record<Outcome, string> = { PASSED: 'Passed', FAILED: 'Failed', NOT_SHOWN: 'Not shown', NOT_RUN: 'Not run' };
/** A tick, a cross, a question and a dash, drawn as lines in a 14 by 14 box. */
const SHAPES: Record<Outcome, string> = {
  PASSED: 'M2 7.5 5.5 11 12 3.5',
  FAILED: 'M3 3l8 8M11 3l-8 8',
  NOT_SHOWN: 'M4 4.6a3 3 0 1 1 4 2.8c-.7.3-1 .8-1 1.6M7 11.4v.6',
  NOT_RUN: 'M3 7h8',
};

@Component({
  selector: 'atlas-outcome',
  template: `
    <svg viewBox="0 0 14 14" aria-hidden="true"><path [attr.d]="shape()" [style.stroke]="color()" /></svg>
    <span [class.hidden]="!text()">{{ text() || name() }}</span>
  `,
  styles: `
    :host {
      display: inline-flex;
      align-items: baseline;
      gap: 8px;
    }
    svg {
      flex: none;
      width: 14px;
      height: 14px;
      translate: 0 2px;
    }
    path {
      fill: none;
      stroke-width: 2.2;
      stroke-linecap: round;
      stroke-linejoin: round;
    }
  `,
})
export class OutcomeMark {
  readonly outcome = input.required<Outcome>();
  /** Words beside the mark. Without them only screen readers get its name. */
  readonly text = input('');
  protected readonly shape = computed(() => SHAPES[this.outcome()]);
  protected readonly name = computed(() => NAMES[this.outcome()]);
  protected readonly color = computed(() => ({ PASSED: 'var(--ok)', FAILED: 'var(--weak)', NOT_SHOWN: 'var(--withdrawn)', NOT_RUN: 'var(--unknown)' })[this.outcome()]);
}
