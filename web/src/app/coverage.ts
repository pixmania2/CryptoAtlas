import { httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, numberAttribute, untracked } from '@angular/core';
import { ConflictCard } from './conflict';
import { Head } from './head';
import { Hero } from './hero';
import { Coverage } from './model';
import { AtlasState } from './state';
import { count } from './words';

@Component({
  imports: [ConflictCard, Head, Hero],
  template: `
    <atlas-hero [field]="5">
      <atlas-head class="wide" title="Coverage" [application]="application()" page="coverage" />
      @if (data.hasValue()) {
        @let c = data.value()!.coverage;
        <p class="big">{{ text(c.filesScanned, 'Java file') }} read</p>
        <p class="lead">
          The newest scan also read {{ text(c.classesScanned, 'compiled class', 'compiled classes') }}.
          This page lists what it could not see, because an empty result proves nothing without it.
        </p>
        <ul class="key">
          @for (k of kinds(); track k.kind) {
            <li><i [class]="k.kind" aria-hidden="true"></i><b class="number">{{ k.count.toLocaleString('en') }}</b> {{ k.name }}</li>
          }
        </ul>
        @if (tiles().each > 1) {
          <p class="quiet">Each tile stands for about {{ tiles().each }} files.</p>
        }
        <div class="tiles" aria-hidden="true">
          @for (t of tiles().all; track $index) {
            <i [class]="t" [style.animation-delay.ms]="$index * tiles().pace"></i>
          }
        </div>
      }
    </atlas-hero>
    <div class="page">
      @if (data.hasValue()) {
        @let c = data.value()!.coverage;

        @if (data.value()!.conflicts.length) {
          <section>
            <h2>Evidence that disagrees</h2>
            @for (x of data.value()!.conflicts; track $index) {
              <atlas-conflict [conflict]="x" />
            }
          </section>
        }

        <section>
          <h2>What the scan did not see</h2>
          <ul class="panel">
            @for (n of c.notes; track $index) {
              <li>{{ n }}.</li>
            }
            @if (c.failedFiles.length) {
              <li>
                <details>
                  <summary>{{ text(c.failedFiles.length, 'file') }} could not be read</summary>
                  <p class="mono">@for (f of c.failedFiles; track f) {{{ f }}<br />}</p>
                </details>
              </li>
            }
            @if (c.reducedConfidence.length) {
              <li>
                <details>
                  <summary>{{ text(c.reducedConfidence.length, 'file') }} read with less certainty, because a library was not available or part of the file could not be parsed</summary>
                  <p class="mono">@for (f of c.reducedConfidence; track f) {{{ f }}<br />}</p>
                </details>
              </li>
            }
            @if (unread().length) {
              <li>Files in languages that this version does not read: @for (u of unread(); track u[0]; let last = $last) {<span class="mono">.{{ u[0] }}</span> ({{ u[1] }}){{ last ? '.' : ', ' }}}</li>
            }
            @if (!c.notes.length && !c.failedFiles.length && !c.reducedConfidence.length && !unread().length) {
              <li>Nothing was left out that the scan knows of.</li>
            }
          </ul>
        </section>

        @if (libraries().length) {
          <section>
            <h2>Cryptography inside libraries</h2>
            <p class="quiet">Calls to cryptography in each library's own code, and how many of them the application can reach.</p>
            <table class="panel">
              <thead>
                <tr><th scope="col">Library</th><th scope="col">Crypto calls</th><th scope="col">Reachable</th></tr>
              </thead>
              <tbody>
                @for (l of libraries(); track l.library) {
                  <tr><td class="mono">{{ l.library }}</td><td class="number">{{ l.calls }}</td><td class="number" [class.quiet]="!l.reached">{{ l.reached }}</td></tr>
                }
              </tbody>
            </table>
          </section>
        }
      }
    </div>
  `,
  styles: `
    section {
      display: grid;
      gap: 10px;
      justify-items: start;
    }
    atlas-conflict {
      width: 100%;
    }
    .key {
      display: flex;
      flex-wrap: wrap;
      gap: 6px 20px;
      padding: 0;
      font-weight: 500;
    }
    .key li {
      display: flex;
      align-items: center;
      gap: 7px;
      padding: 0;
      border: 0;
    }
    i {
      display: block;
      width: 16px;
      height: 16px;
      border: 2px solid var(--ink);
      border-radius: 4px;
    }
    .full {
      background: var(--ink);
    }
    .less {
      background: var(--spot);
    }
    .tiles {
      position: absolute;
      inset: 84px 32px 32px auto;
      display: flex;
      flex-wrap: wrap;
      align-content: center;
      justify-content: center;
      gap: 6px;
      width: 40%;
    }
    .tiles i {
      flex: none;
      width: var(--tile, 26px);
      height: var(--tile, 26px);
      border-radius: 7px;
      animation: pop 0.5s cubic-bezier(0.3, 1.7, 0.5, 1) backwards;
    }
    .tiles:has(:nth-child(90)) {
      --tile: 15px;
      gap: 4px;
    }
    .tiles:not(:has(:nth-child(50))) {
      --tile: 34px;
    }
    @keyframes pop {
      from {
        transform: scale(0) rotate(-90deg);
      }
    }
    @media (max-width: 760px) {
      .tiles {
        position: static;
        order: 1;
        width: auto;
        padding: 8px 0 20px;
      }
    }
    section ul {
      width: 100%;
      margin: 0;
      padding: 6px 20px;
      list-style: none;
    }
    section li {
      padding: 10px 0;
      border-bottom: 1px solid var(--line);
    }
    section li:last-child {
      border-bottom: 0;
    }
    summary {
      cursor: pointer;
    }
    details p {
      max-width: none;
      margin-top: 8px;
      overflow-wrap: anywhere;
    }
    table {
      border-collapse: collapse;
    }
    th,
    td {
      padding: 7px 18px;
      border-bottom: 1px solid var(--line);
      text-align: left;
    }
    th:not(:first-child),
    td:not(:first-child) {
      text-align: right;
    }
    tbody tr:last-child td {
      border-bottom: 0;
    }
  `,
})
export class CoveragePage {
  readonly application = input.required({ transform: numberAttribute });
  protected readonly text = count;
  private readonly state = inject(AtlasState);
  private readonly scan = computed(() => this.state.applications().find((a) => a.id === this.application())?.latest?.id);
  protected readonly data = httpResource<Coverage>(() => (this.scan() ? `/api/scans/${this.scan()}/coverage` : undefined));
  protected readonly unread = computed(() => Object.entries(this.data.hasValue() ? this.data.value().coverage.notScanned : {}));
  protected readonly kinds = computed(() => {
    const c = this.data.hasValue() ? this.data.value().coverage : null;
    const less = c?.reducedConfidence.length ?? 0;
    return [
      { kind: 'full', name: 'read in full', count: Math.max(0, (c?.filesScanned ?? 0) - less) },
      { kind: 'less', name: 'read with less certainty', count: less },
      { kind: 'unread', name: 'not read', count: (c?.failedFiles.length ?? 0) + this.unread().reduce((n, [, files]) => n + files, 0) },
    ].filter((k) => k.count > 0);
  });
  /** A tile for each file, or for several in a large project. */
  protected readonly tiles = computed(() => {
    const total = this.kinds().reduce((n, k) => n + k.count, 0);
    const each = Math.ceil(total / 240) || 1;
    const all = this.kinds().flatMap((k) => Array.from({ length: Math.max(1, Math.round(k.count / each)) }, () => k.kind));
    return { each, all, pace: Math.min(14, 900 / Math.max(1, all.length)) };
  });
  protected readonly libraries = computed(() =>
    this.data.hasValue() ? [...this.data.value().coverage.libraries].sort((a, b) => b.reached - a.reached || b.calls - a.calls) : [],
  );

  constructor() {
    effect(() => {
      const id = this.application();
      untracked(() => this.state.choose(id));
    });
  }
}
