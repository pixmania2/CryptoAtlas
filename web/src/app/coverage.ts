import { httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, numberAttribute, untracked } from '@angular/core';
import { ConflictCard } from './conflict';
import { Head } from './head';
import { Coverage } from './model';
import { AtlasState } from './state';
import { count } from './words';

@Component({
  imports: [ConflictCard, Head],
  template: `
    <div class="page">
      <atlas-head title="Coverage" [application]="application()" page="coverage" />
      @if (data.hasValue()) {
        @let c = data.value()!.coverage;
        <p>
          The newest scan read {{ text(c.filesScanned, 'Java file') }} and {{ text(c.classesScanned, 'compiled class', 'compiled classes') }}.
          This page lists what it could not see, because an empty result proves nothing without it.
        </p>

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
                  <summary>{{ text(c.reducedConfidence.length, 'file') }} read with less certainty, because a library was not available</summary>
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
    ul {
      width: 100%;
      margin: 0;
      padding: 6px 20px;
      list-style: none;
    }
    li {
      padding: 10px 0;
      border-bottom: 1px solid var(--line);
    }
    li:last-child {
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
