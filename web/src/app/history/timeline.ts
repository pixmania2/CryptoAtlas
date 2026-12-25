import { DatePipe } from '@angular/common';
import { Component, computed, input, output } from '@angular/core';
import { Verdict } from '../model';
import { VerdictMark } from '../verdict';
import { VERDICTS, VERDICT_NAMES } from '../words';
import { Moment } from './model';

/** Steps for an axis from 0: three or four round numbers that reach at least as high as the highest column. */
export function ticks(highest: number): number[] {
  const rough = Math.max(1, highest) / 4;
  const power = 10 ** Math.floor(Math.log10(rough));
  const step = Math.max(1, [1, 2, 5, 10].map((n) => n * power).find((n) => n >= rough)!);
  return Array.from({ length: Math.ceil(Math.max(1, highest) / step) + 1 }, (_, i) => i * step);
}

/** One column for each moment, stacked by verdict with the worst at the foot. A click chooses a moment. */
@Component({
  selector: 'atlas-timeline',
  imports: [DatePipe, VerdictMark],
  template: `
    <ul class="legend">
      @for (v of present(); track v) {
        <li><atlas-verdict [verdict]="v" /></li>
      }
    </ul>
    <div class="outer">
      <div class="axis" aria-hidden="true">
        @for (t of steps(); track t) {
          <span class="number" [style.bottom.%]="(t / top()) * 100">{{ t }}</span>
        }
      </div>
      <div class="scroller">
        <div class="plot" [style.min-width.px]="width()">
          @for (t of steps(); track t) {
            <span class="line" aria-hidden="true" [class.foot]="t === 0" [style.bottom.%]="(t / top()) * 100"></span>
          }
          @for (m of moments(); track m.key; let i = $index) {
            <button type="button" [class.chosen]="m.key === to()" [class.within]="within(i)" [attr.aria-pressed]="m.key === to()" (click)="choose.emit(m.key)" [attr.aria-label]="label(m)">
              <span class="column">
                @for (v of upwards; track v) {
                  @if (m.verdicts[v]) {
                    <i [style.height.%]="(m.verdicts[v] / top()) * 100" [style.background]="'var(--' + v.toLowerCase() + '-pop)'"></i>
                  }
                }
              </span>
              <span class="tip" [class.left]="i > moments().length / 2">
                <b>{{ m.name }}</b>
                <span class="quiet">{{ m.at | date: 'd MMM y' }}</span>
                @for (v of present(); track v) {
                  <span class="row"><atlas-verdict [verdict]="v" /><b class="number">{{ m.verdicts[v] }}</b></span>
                }
              </span>
            </button>
          }
        </div>
        <div class="names" aria-hidden="true" [style.min-width.px]="width()">
          @for (m of moments(); track m.key; let i = $index) {
            <span>@if (named(i)) {<b>{{ m.name.length > 14 ? m.name.slice(0, 13) + '…' : m.name }}</b>{{ m.at | date: 'MMM y' }}}</span>
          }
        </div>
      </div>
    </div>
  `,
  styles: `
    :host {
      display: grid;
      gap: 18px;
    }
    .legend {
      display: flex;
      flex-wrap: wrap;
      gap: 4px 20px;
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .outer {
      display: grid;
      grid-template-columns: 34px minmax(0, 1fr);
      gap: 8px;
    }
    .axis,
    .plot {
      position: relative;
      height: 240px;
    }
    .axis {
      margin-top: 8px;
    }
    .axis span {
      position: absolute;
      right: 0;
      transform: translateY(50%);
      color: var(--quiet);
      font-size: 12px;
    }
    .scroller {
      padding-top: 8px;
      overflow-x: auto;
      overflow-y: hidden;
    }
    .line {
      position: absolute;
      right: 0;
      left: 0;
      border-top: 1px solid var(--line);
    }
    .line.foot {
      border-color: var(--edge);
    }
    .plot,
    .names {
      display: grid;
      grid-auto-columns: minmax(0, 1fr);
      grid-auto-flow: column;
    }
    button {
      position: relative;
      height: 240px;
      padding: 0;
      border: 0;
      background: none;
      cursor: pointer;
    }
    button:hover,
    button.within {
      background: color-mix(in srgb, var(--sunk) 55%, transparent);
    }
    button.chosen {
      background: var(--sunk);
      box-shadow: inset 0 -4px var(--ink);
    }
    button:focus-visible {
      outline-offset: -2px;
    }
    .column {
      position: absolute;
      inset: 0;
      display: flex;
      flex-direction: column;
      justify-content: end;
      width: min(30px, 62%);
      margin: auto;
      pointer-events: none;
    }
    .column i {
      display: block;
      flex: none;
      min-height: 3px;
      border-bottom: 2px solid var(--surface);
      transition: height 0.5s cubic-bezier(0.2, 0.9, 0.3, 1);
    }
    .column i:first-child {
      border-radius: 4px 4px 0 0;
    }
    .tip {
      position: absolute;
      z-index: 2;
      top: 6px;
      left: calc(50% + 20px);
      display: none;
      gap: 4px;
      min-width: 170px;
      padding: 10px 12px;
      border: 1px solid var(--edge);
      border-radius: 8px;
      background: var(--surface);
      box-shadow: 0 6px 20px rgb(8 12 12 / 16%);
      text-align: left;
      pointer-events: none;
    }
    .tip.left {
      right: calc(50% + 20px);
      left: auto;
    }
    button:hover .tip,
    button:focus-visible .tip {
      display: grid;
    }
    .row {
      display: flex;
      justify-content: space-between;
      gap: 16px;
    }
    .names span {
      padding: 8px 2px 4px;
      color: var(--quiet);
      font-size: 12px;
      line-height: 1.35;
      white-space: nowrap;
    }
    .names span {
      display: grid;
      justify-content: center;
      justify-items: center;
    }
    .names span:last-child {
      justify-content: end;
      justify-items: end;
    }
    .names b {
      display: block;
      color: var(--ink);
      font-weight: 500;
    }
  `,
})
export class Timeline {
  readonly moments = input.required<Moment[]>();
  readonly from = input<string>('');
  readonly to = input<string>('');
  readonly choose = output<string>();
  protected readonly upwards = [...VERDICTS].reverse();
  protected readonly present = computed(() => VERDICTS.filter((v) => this.moments().some((m) => m.verdicts[v] > 0)));
  protected readonly steps = computed(() => ticks(Math.max(...this.moments().map(total))));
  protected readonly top = computed(() => this.steps().at(-1)!);
  private readonly range = computed(() => {
    const at = (key: string) => this.moments().findIndex((m) => m.key === key);
    return [at(this.from()), at(this.to())];
  });

  private readonly each = computed(() => Math.ceil(this.moments().length / 14));
  protected readonly width = computed(() => this.moments().length * (this.each() === 1 ? 74 : 38));

  protected within(i: number): boolean {
    const [from, to] = this.range();
    return i >= from && i <= to;
  }

  /** With many columns only some have room for a name. */
  protected named(i: number): boolean {
    return (this.moments().length - 1 - i) % this.each() === 0;
  }

  protected label(m: Moment): string {
    const parts = this.present().filter((v: Verdict) => m.verdicts[v]).map((v) => `${m.verdicts[v]} ${VERDICT_NAMES[v].toLowerCase()}`);
    return `${m.name}, ${new Date(m.at).toLocaleDateString('en', { dateStyle: 'medium' })}: ${parts.join(', ') || 'no cryptography'}`;
  }
}

export function total(m: Moment): number {
  return VERDICTS.reduce((n, v) => n + m.verdicts[v], 0);
}
