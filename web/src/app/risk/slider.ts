import { Component, computed, input, model } from '@angular/core';
import { percent } from './working';
import { Settings } from './model';

export const FIRST = 2026;
export const LAST = 2061;

export function across(year: number): number {
  return (100 * (Math.min(LAST, Math.max(FIRST, year)) - FIRST)) / (LAST - FIRST);
}

/** Chooses Q-Day on a line of years, above the chance that a quantum computer exists by each year. */
@Component({
  selector: 'atlas-q-day',
  template: `
    <div class="head">
      <label for="q-day">Q-Day, the year by which a quantum computer that breaks RSA is as likely as not</label>
      <output for="q-day" class="number">{{ year() }}</output>
    </div>
    <div class="track">
      @if (chances().length) {
        <svg viewBox="0 0 100 40" preserveAspectRatio="none" aria-hidden="true">
          <path class="area" [attr.d]="path() + 'L100 40L0 40Z'" />
          <path class="line" [attr.d]="path()" vector-effect="non-scaling-stroke" />
        </svg>
      }
      <input id="q-day" type="range" [min]="low" [max]="high" step="1" [value]="year()" (input)="year.set(+$any($event.target).value)" [attr.aria-valuetext]="year()" />
    </div>
    <div class="choices" role="group" aria-label="Q-Day in the survey">
      @for (c of choices(); track c.name) {
        <button type="button" class="button" [attr.aria-pressed]="year() === c.year" (click)="year.set(c.year)">{{ c.name }}, {{ c.year }}</button>
      }
      <span class="quiet">{{ note() }} <a [href]="settings().source" target="_blank" rel="noreferrer">Survey of 26 experts</a></span>
    </div>
  `,
  styles: `
    :host {
      display: grid;
      gap: 8px;
    }
    .head {
      display: flex;
      justify-content: space-between;
      align-items: baseline;
      gap: 16px;
    }
    label {
      font-weight: 500;
    }
    output {
      font-size: 24px;
      font-weight: 600;
    }
    .track {
      margin-left: var(--names, 0);
    }
    svg {
      display: block;
      width: 100%;
      height: 44px;
    }
    .area {
      fill: var(--sunk);
    }
    .line {
      fill: none;
      stroke: var(--edge);
      stroke-width: 2;
    }
    /* The middle of the thumb, and not its edge, has to stand on the year. */
    input {
      display: block;
      width: calc((100% * 34 / 35) + 18px - (100% / 35));
      margin: 0 0 0 calc(100% / 35 - 9px);
      height: 24px;
      appearance: none;
      background: none;
      cursor: grab;
    }
    input::-webkit-slider-runnable-track {
      height: 2px;
      background: var(--edge);
    }
    input::-moz-range-track {
      height: 2px;
      background: var(--edge);
    }
    input::-webkit-slider-thumb {
      appearance: none;
      width: 18px;
      height: 18px;
      margin-top: -8px;
      border: 0;
      border-radius: 50%;
      background: var(--ink);
    }
    input::-moz-range-thumb {
      width: 18px;
      height: 18px;
      border: 0;
      border-radius: 50%;
      background: var(--ink);
    }
    .choices {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px;
    }
    .choices span {
      margin-left: 8px;
    }
    button[aria-pressed='true'] {
      border-color: var(--ink);
      background: var(--sunk);
    }
  `,
})
export class QDaySlider {
  readonly year = model.required<number>();
  readonly settings = input.required<Settings>();
  readonly chances = input<{ year: number; chance: number }[]>([]);
  /** One year in from each end of the drawing, so that the thumb stays inside it. */
  protected readonly low = FIRST + 1;
  protected readonly high = LAST - 1;

  protected readonly choices = computed(() => {
    const s = this.settings();
    return [
      { name: 'Early', year: s.early },
      { name: 'Middle', year: s.middle },
      { name: 'Late', year: s.late },
    ];
  });
  protected readonly path = computed(() =>
    this.chances()
      .filter((c) => c.year <= LAST)
      .map((c, i) => `${i ? 'L' : 'M'}${across(c.year).toFixed(2)} ${(39 - 38 * c.chance).toFixed(2)}`)
      .join(''),
  );
  protected readonly note = computed(() => {
    const of = (year: number) => this.chances().find((c) => c.year === year)?.chance;
    const [a, b] = [of(2030), of(2035)];
    return a === undefined || b === undefined ? '' : `Chance by 2030: ${percent(a)}. By 2035: ${percent(b)}.`;
  });
}
