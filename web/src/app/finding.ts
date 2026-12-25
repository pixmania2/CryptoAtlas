import { httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, numberAttribute, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AssistantCard } from './assistant';
import { AdviceCard } from './fix/advice';
import { ConflictCard } from './conflict';
import { Hero } from './hero';
import { Detail, Level, Verdict } from './model';
import { SceneView } from './solid/scene';
import { AtlasState } from './state';
import { Working } from './risk/working';
import { VerdictMark } from './verdict';
import { LEVELS, LEVEL_NAMES, meaning, place, sentence, wording } from './words';

/** The field colour that goes with each verdict's own. */
const FIELDS: Record<Verdict, 1 | 2 | 3 | 4 | 5> = { WEAK: 3, QUANTUM: 4, WITHDRAWN: 5, UNKNOWN: 1, OK: 1 };

@Component({
  imports: [AdviceCard, AssistantCard, ConflictCard, Hero, RouterLink, SceneView, VerdictMark, Working],
  template: `
    @if (detail.hasValue()) {
      @let d = detail.value()!;
      <atlas-hero [field]="fields[d.verdict]">
        <a class="back" [routerLink]="['/applications', application(), 'inventory']" queryParamsHandling="preserve">Back to the inventory</a>
        <h1 class="big">{{ d.name }}</h1>
        <atlas-verdict [verdict]="d.verdict" />
        <p class="lead">{{ meaning(d) }}</p>
        @if (d.finding.resolution === 'PARTIAL') {
          <p>
            Other algorithms can be used here too.
            @for (o of d.others; track o.id) {
              <a class="other" [routerLink]="['/applications', application(), 'findings', o.id]"><atlas-verdict [verdict]="o.verdict" [text]="false" />{{ o.name }}</a>
            }
          </p>
        } @else if (d.others.length) {
          <p>
            The same call can also use
            @for (o of d.others; track o.id) {
              <a class="other" [routerLink]="['/applications', application(), 'findings', o.id]"><atlas-verdict [verdict]="o.verdict" [text]="false" />{{ o.name }}</a>
            }
          </p>
        }
        <atlas-scene kind="podium" [data]="podium()!" />
      </atlas-hero>
    }
    <div class="page">
      @if (detail.status() === 'error') {
        <a class="back" [routerLink]="['/applications', application(), 'inventory']" queryParamsHandling="preserve">Back to the inventory</a>
      }
      @if (detail.hasValue()) {
        @let d = detail.value()!;

        <dl>
          <div><dt>Place</dt><dd class="mono">{{ at(d.finding.location) }}</dd></div>
          <div><dt>In</dt><dd class="mono">{{ d.finding.location.symbol }}</dd></div>
          <div><dt>Part</dt><dd>{{ d.part }}</dd></div>
          <div><dt>Used for</dt><dd>{{ word('primitive', d.primitive) }}</dd></div>
          @if (d.finding.rawValue) {
            <div><dt>Written as</dt><dd class="mono">{{ d.finding.rawValue }}</dd></div>
          }
          <div><dt>Id</dt><dd class="mono">{{ d.finding.id }}</dd></div>
        </dl>

        @for (c of d.conflicts; track $index) {
          <atlas-conflict [conflict]="c" />
        }

        <atlas-working [scan]="scan()!" [finding]="d.finding.id" />

        @if (d.finding.context === 'PRODUCTION') {
          @for (id of [d.finding.id]; track id) {
            <atlas-assistant [scan]="scan()!" [finding]="id" />
            <atlas-advice [application]="application()" [scan]="scan()!" [finding]="id" />
          }
        }

        <section>
          <h2>Evidence</h2>
          <div class="evidence">
            @for (e of evidence(); track e.level) {
              <div class="panel" [class.none]="!e.found.length">
                <h3><span class="plate" aria-hidden="true"></span>{{ e.name }}</h3>
                @for (f of e.found; track $index) {
                  <p>{{ sentence(f.detail) }}</p>
                  @if (at(f.location) !== at(d.finding.location)) {
                    <p class="mono quiet">{{ at(f.location) }}</p>
                  }
                } @empty {
                  <p class="quiet">{{ e.absent }}</p>
                }
              </div>
            }
          </div>
          @if (!d.finding.typeConfidence) {
            <p class="quiet">A library that this file uses was not available, so the call was recognised by its imports and not by its exact type.</p>
          }
        </section>

        @if (d.source; as s) {
          <section>
            <h2>Code</h2>
            @if (s.changed) {
              <p>This file was saved after the scan, so the marked line may have moved. Scan again to be sure.</p>
            }
            <pre class="panel" tabindex="0"><ol [attr.start]="s.firstLine">@for (l of s.lines; track $index) {<li [class.here]="s.firstLine + $index === d.finding.location.line" [value]="s.firstLine + $index"><code>{{ l || ' ' }}</code></li>}</ol></pre>
          </section>
        }

        @if (d.finding.trail.length) {
          <section>
            <h2>How the algorithm was worked out</h2>
            <ol class="trail">
              @for (s of d.finding.trail; track $index) {
                <li>{{ sentence(s.description) }} <span class="mono quiet">{{ at(s.location) }}</span></li>
              }
            </ol>
          </section>
        }
      } @else if (detail.status() === 'error') {
        <p class="panel missing">The newest scan has no such finding. It may have been fixed since.</p>
      }
    </div>
  `,
  styles: `
    .back {
      width: fit-content;
    }
    atlas-hero > atlas-verdict {
      width: fit-content;
      padding: 5px 14px 5px 11px;
      border-radius: 99px;
      background: var(--surface);
      font-weight: 600;
    }
    h1 {
      overflow-wrap: anywhere;
    }
    /* The same plates as in the picture: yellow where there is evidence, an outline where there is none. */
    .plate {
      display: inline-block;
      width: 20px;
      height: 9px;
      margin-right: 8px;
      border: 1.5px solid var(--ink);
      border-radius: 3px;
      background: var(--spot);
    }
    .none .plate {
      border-color: var(--edge);
      background: none;
    }
    .other {
      display: inline-flex;
      align-items: baseline;
      gap: 6px;
      margin-right: 12px;
    }
    dl {
      display: flex;
      flex-wrap: wrap;
      gap: 12px 32px;
      margin: 0;
    }
    dl > div {
      min-width: 0;
    }
    dt {
      color: var(--quiet);
    }
    dd {
      margin: 0;
      overflow-wrap: anywhere;
    }
    section {
      display: grid;
      gap: 10px;
    }
    .evidence {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
      gap: 10px;
    }
    .evidence > div {
      padding: 14px;
      overflow-wrap: anywhere;
    }
    .evidence p {
      margin-top: 6px;
    }
    .evidence .none {
      border-style: dashed;
      background: none;
      color: var(--quiet);
    }
    pre {
      margin: 0;
      padding: 10px 0;
      overflow-x: auto;
    }
    pre ol {
      width: max-content;
      min-width: 100%;
      margin: 0;
      padding: 0 0 0 56px;
      font-family: var(--mono);
      font-size: 13px;
    }
    pre li {
      padding: 0 16px 0 8px;
      white-space: pre;
    }
    pre li::marker {
      color: var(--quiet);
    }
    pre li.here {
      background: var(--spot);
      box-shadow: -56px 0 0 var(--spot);
      color: var(--on-spot);
      font-weight: 600;
    }
    pre li.here::marker {
      color: var(--on-spot);
    }
    .trail {
      margin: 0;
      padding-left: 22px;
    }
    .missing {
      padding: 20px;
    }
  `,
})
export class FindingPage {
  readonly application = input.required({ transform: numberAttribute });
  readonly finding = input.required<string>();

  protected readonly fields = FIELDS;
  protected readonly meaning = meaning;
  protected readonly at = place;
  protected readonly sentence = sentence;
  protected readonly word = wording;
  private readonly state = inject(AtlasState);
  protected readonly scan = computed(() => this.state.applications().find((a) => a.id === this.application())?.latest?.id);
  protected readonly detail = httpResource<Detail>(() => (this.scan() ? `/api/scans/${this.scan()}/findings/${encodeURIComponent(this.finding())}` : undefined));
  protected readonly evidence = computed(() => {
    const d = this.detail.hasValue() ? this.detail.value() : null;
    return d ? LEVELS.map((level) => ({ level, name: LEVEL_NAMES[level], found: d.finding.proof.filter((p) => p.level === level), absent: absent(level, d) })) : [];
  });
  protected readonly podium = computed(() => {
    const d = this.detail.hasValue() ? this.detail.value() : null;
    return d && { verdict: d.verdict, evidence: this.evidence().map((e) => e.found.length > 0) };
  });

  constructor() {
    effect(() => {
      const id = this.application();
      untracked(() => this.state.choose(id));
    });
  }
}

/** What it means that this kind of evidence is missing. Missing evidence is never proof that something is unused. */
function absent(level: Level, d: Detail): string {
  if (level === 'OBSERVED' && d.finding.seenRunning === false) {
    return 'Not seen while the recording was made. That does not mean it is unused.';
  }
  if (level === 'REACHABLE' && d.finding.reachable === false) {
    return "No path from the application's entry points leads here.";
  }
  return 'No evidence of this kind.';
}
