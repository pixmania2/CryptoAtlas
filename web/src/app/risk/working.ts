import { httpResource } from '@angular/common/http';
import { Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AtlasState } from '../state';
import { Assumptions, Input, Score, THREAT_NAMES, Threat, points, steady } from './model';

const NAMES: Record<string, string> = {
  V: 'How much the algorithm counts',
  now: 'Today',
  Y: 'Years the migration takes',
  X: 'Years the data must stay secret',
  T: 'Years signatures stay trusted',
  end: 'Last day of the certificate',
  Q: 'Q-Day',
  P: 'Chance that it comes in time',
  E: 'Exposure',
  C: 'Criticality',
  wE: 'Weight of exposure',
};

const ORIGINS: Record<Input['origin'], string> = {
  OWNER: 'Set here',
  FILE: 'atlas.yaml',
  EVIDENCE: 'Known',
  INHERITED: 'Taken over',
  ASSUMPTION: 'Assumption',
  DEFAULT: 'Starting value',
  CALCULATED: 'Calculated',
};

/** How the scores of one finding were worked out, with every number and where it comes from. */
@Component({
  selector: 'atlas-working',
  imports: [RouterLink],
  template: `
    @for (s of scores(); track s.threat) {
      <section>
        <h2>{{ names[s.threat] }}: {{ points(s.value) }} of 100</h2>
        <p class="number">{{ formula(s) }}</p>
        <div class="scroll panel" tabindex="0" role="region" [attr.aria-label]="'Inputs of ' + names[s.threat]">
          <table>
            <thead>
              <tr><th scope="col">Input</th><th scope="col" class="right">Value</th><th scope="col">From</th><th scope="col">Why</th></tr>
            </thead>
            <tbody>
              @for (i of s.inputs; track i.name) {
                <tr>
                  <th scope="row">{{ input(i) }}</th>
                  <td class="right number">{{ value(i) }}</td>
                  <td>{{ origins[i.origin] }}</td>
                  <td class="quiet">{{ i.why }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
        @if (!assumptions() && application(); as id) {
          <p><a [routerLink]="['/applications', id, 'exposure']">Change these values under Exposure</a></p>
        }
      </section>
    }
  `,
  styles: `
    :host,
    section {
      display: grid;
      gap: 10px;
      min-width: 0;
    }
    :host {
      gap: 20px;
    }
    :host:empty {
      display: none;
    }
  `,
})
export class Working {
  readonly scan = input.required<number>();
  readonly finding = input.required<string>();
  /** Shows only this problem. */
  readonly threat = input<Threat>();
  /** The assumptions to use instead of the saved ones. */
  readonly assumptions = input<Assumptions>();

  protected readonly names = THREAT_NAMES;
  protected readonly origins = ORIGINS;
  protected readonly points = points;
  private readonly state = inject(AtlasState);
  protected readonly application = computed(() => this.state.current()?.id);
  private readonly resource = httpResource<Score[]>(() => ({
    url: `/api/scans/${this.scan()}/findings/${encodeURIComponent(this.finding())}/scores`,
    method: 'POST',
    body: this.assumptions() ?? null,
  }));
  private readonly all = steady(this.resource);
  protected readonly scores = computed(() => (this.all() ?? []).filter((s) => !this.threat() || s.threat === this.threat()));

  protected input(i: Input): string {
    return NAMES[i.name] ?? i.name;
  }

  protected value(i: Input): string {
    return i.name === 'now' || i.name === 'end' ? i.value.toFixed(1) : i.name === 'P' ? percent(i.value) : String(i.value);
  }

  protected formula(s: Score): string {
    const of = (name: string) => s.inputs.find((i) => i.name === name)?.value ?? 0;
    const w = of('wE');
    return `100 × ${of('V')} × ${s.chance.toFixed(3).replace(/\.?0+$/, '')} × (${w} × ${of('E')} + ${+(1 - w).toFixed(4)} × ${of('C')}) = ${s.value.toFixed(1)}`;
  }
}

export function percent(chance: number): string {
  return chance > 0 && chance < 0.01 ? 'under 1%' : `${Math.round(chance * 100)}%`;
}
