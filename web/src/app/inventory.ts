import { httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, linkedSignal, numberAttribute, untracked } from '@angular/core';
import { ActivatedRoute, Params, Router, RouterLink } from '@angular/router';
import { Head } from './head';
import { Hero } from './hero';
import { Page, Row, Verdict } from './model';
import { SceneView } from './solid/scene';
import { AtlasState } from './state';
import { VerdictMark } from './verdict';
import { VERDICTS, count, place, wording } from './words';

const FILTERS = [
  { key: 'verdict', title: 'Verdict' },
  { key: 'part', title: 'Part' },
  { key: 'primitive', title: 'Used for' },
  { key: 'evidence', title: 'Strongest evidence' },
  { key: 'running', title: 'Seen running' },
  { key: 'reachable', title: 'Compiled code' },
  { key: 'algorithm', title: 'Algorithm' },
  { key: 'context', title: 'Code' },
] as const;
const FIRST = 6;
const STEP = 100;

@Component({
  imports: [Head, Hero, RouterLink, SceneView, VerdictMark],
  template: `
    <atlas-hero [field]="4">
      <atlas-head class="wide" title="Inventory" [application]="application()" page="inventory">
        @if (scan(); as id) {
          <div class="exports">
            <span class="quiet">Download</span>
            <a [href]="'/api/scans/' + id + '/export/cbom'" download title="CycloneDX 1.7 cryptography bill of materials">CBOM</a>
            <a [href]="'/api/scans/' + id + '/export/sarif'" download title="For GitHub code scanning and editors">SARIF</a>
            <a [href]="'/api/scans/' + id + '/export/report'" download title="Everything, with all evidence">Full report</a>
          </div>
        }
      </atlas-head>
      @if (scan()) {
        <p class="big number" role="status">
          @if (shown(); as page) {
            {{ text2(page.total, 'finding') }}
          }
        </p>
        <fieldset class="verdicts">
          <legend class="hidden">Verdict</legend>
          @for (c of choices('verdict'); track c.value) {
            <label [style.--own]="'var(--' + c.value.toLowerCase() + '-pop)'">
              <input type="checkbox" [checked]="picked('verdict').includes(c.value)" (change)="toggle('verdict', c.value)" />
              <atlas-verdict [verdict]="$any(c.value)" />
              <b class="number">{{ c.count }}</b>
            </label>
          }
        </fieldset>
        <atlas-scene kind="pit" [data]="heap()" />
      }
    </atlas-hero>
    <div class="page">

      @if (scan()) {
        <div class="layout">
          <aside aria-label="Filters">
            @for (f of aside; track f.key) {
              @if (choices(f.key); as options) {
                @if (options.length > 1 || picked(f.key).length) {
                  <fieldset>
                    <legend>{{ f.title }}</legend>
                    @for (c of open.has(f.key) ? options : options.slice(0, first); track c.value) {
                      <label>
                        <input type="checkbox" [checked]="picked(f.key).includes(c.value)" (change)="toggle(f.key, c.value)" />
                        <span class="value">
                          {{ word(f.key, c.value) }}
                        </span>
                        <span class="quiet number">{{ c.count }}</span>
                      </label>
                    }
                    @if (options.length > first && !open.has(f.key)) {
                      <button type="button" class="more" (click)="unfold(f.key)">Show all {{ options.length }}</button>
                    }
                  </fieldset>
                }
              }
            }
          </aside>

          <section aria-label="Findings">
            <div class="tools">
              <label class="hidden" for="search">Search</label>
              <input id="search" class="input" type="search" placeholder="Search algorithms, files, calls" [value]="text() ?? ''" (input)="search($any($event.target).value)" />
              @if (filtered()) {
                <a [routerLink]="[]" [queryParams]="{}">Clear all filters</a>
              }
            </div>
            @if (shown(); as page) {
              @if (page.total) {
                <div class="panel scroll">
                  <table>
                    <thead>
                      <tr>
                        @for (c of columns; track c.key) {
                          <th scope="col" [attr.aria-sort]="order() === c.key ? (descending() === 'true' ? 'descending' : 'ascending') : null">
                            <button type="button" (click)="sort(c.key)">{{ c.title }}<span aria-hidden="true">{{ order() === c.key ? (descending() === 'true' ? ' ↓' : ' ↑') : '' }}</span></button>
                          </th>
                        }
                        <th scope="col">Running</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (row of page.rows; track row.id) {
                        <tr [style.--own]="'var(--' + row.verdict.toLowerCase() + '-pop)'">
                          <td class="what">
                            <a class="algorithm" [routerLink]="['/applications', application(), 'findings', row.id]" queryParamsHandling="preserve">
                              <atlas-verdict [verdict]="row.verdict" [text]="false" />{{ row.algorithm }}
                            </a>
                            @if (row.resolution === 'PARTIAL') {
                              <span class="quiet"> or others</span>
                            }
                          </td>
                          <td class="place">
                            {{ file(row) }}
                            @if (folder(row); as f) {
                              <span class="quiet">@for (step of f.split('/'); track $index; let last = $last) {<ng-container>{{ last ? step : step + '/' }}</ng-container><wbr />}</span>
                            }
                          </td>
                          <td>{{ row.part }}</td>
                          <td>{{ word('evidence', row.evidence) }}</td>
                          <td [class.quiet]="!row.seenRunning">{{ row.seenRunning === null ? '' : row.seenRunning ? 'Seen' : 'Not seen' }}</td>
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
                @if (page.rows.length < page.total) {
                  <button class="button" type="button" (click)="limit.set(limit() + step)">Show more</button>
                }
              } @else {
                <p class="panel empty">No finding matches. <a [routerLink]="[]" [queryParams]="{}">Clear all filters</a></p>
              }
            }
          </section>
        </div>
      }
    </div>
  `,
  styles: `
    .exports {
      display: flex;
      gap: 14px;
      margin-left: auto;
      padding: 6px 14px;
      border-radius: 99px;
      background: var(--surface);
    }
    .verdicts {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
      gap: 8px;
      margin-top: 12px;
    }
    .verdicts label {
      display: grid;
      gap: 2px;
      padding: 10px 14px;
      border: 2px solid transparent;
      border-radius: 10px;
      background: var(--surface);
      font-weight: 500;
      cursor: pointer;
      transition: transform 0.25s cubic-bezier(0.3, 1.8, 0.5, 1);
    }
    .verdicts label:hover {
      transform: translateY(-3px);
      border-color: var(--own);
    }
    .verdicts label:has(:checked) {
      border-color: var(--ink);
      background: var(--spot);
      color: var(--on-spot);
      --weak: #b3002a;
      --quantum: #6a2cff;
      --withdrawn: #9a4a00;
      --unknown: #0a60a5;
      --ok: #006c4a;
    }
    .verdicts label:has(:focus-visible) {
      outline: 2px solid var(--ink);
      outline-offset: 2px;
    }
    .verdicts input {
      position: absolute;
      opacity: 0;
    }
    .verdicts b {
      font: 800 28px/1 var(--display);
      letter-spacing: -0.02em;
    }
    .layout {
      display: grid;
      grid-template-columns: 210px minmax(0, 1fr);
      gap: 28px;
      align-items: start;
    }
    aside {
      display: grid;
      gap: 18px;
    }
    fieldset {
      min-width: 0;
      margin: 0;
      padding: 0;
      border: 0;
    }
    legend {
      margin-bottom: 4px;
      padding: 0;
      font-weight: 600;
    }
    aside label {
      display: flex;
      align-items: center;
      gap: 8px;
      padding: 2px 0;
      cursor: pointer;
    }
    aside input {
      flex: none;
      margin: 0;
      accent-color: var(--ink);
    }
    .value {
      flex: 1;
      min-width: 0;
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .more {
      padding: 2px 0;
      border: 0;
      background: none;
      color: var(--quiet);
      text-decoration: underline;
      cursor: pointer;
    }
    section {
      display: grid;
      gap: 12px;
      justify-items: start;
    }
    .tools {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 16px;
      width: 100%;
    }
    .tools .input {
      flex: 0 1 320px;
    }
    .scroll {
      width: 100%;
      overflow-x: auto;
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 7px 14px;
      border-bottom: 1px solid var(--line);
      text-align: left;
      vertical-align: top;
    }
    tbody tr:last-child td {
      border-bottom: 0;
    }
    tbody tr {
      transition: background-color 0.15s;
    }
    tbody tr:hover {
      background: color-mix(in srgb, var(--own) 14%, var(--surface));
    }
    .algorithm atlas-verdict {
      transition: transform 0.3s cubic-bezier(0.3, 1.8, 0.5, 1);
    }
    tr:hover .algorithm atlas-verdict {
      transform: scale(1.5) rotate(12deg);
    }
    th {
      color: var(--quiet);
      font-weight: 500;
      white-space: nowrap;
    }
    th button {
      padding: 0;
      border: 0;
      background: none;
      font-weight: 500;
      cursor: pointer;
    }
    td {
      white-space: nowrap;
    }
    td.what {
      min-width: 210px;
      white-space: normal;
    }
    td.place {
      width: 60%;
      min-width: 330px;
      white-space: normal;
      overflow-wrap: anywhere;
    }
    .place .quiet {
      display: block;
      font-size: 13px;
    }
    .algorithm {
      display: inline-flex;
      align-items: baseline;
      gap: 9px;
      font-weight: 500;
      text-decoration: none;
    }
    .algorithm:hover {
      text-decoration: underline;
    }
    .empty {
      width: 100%;
      padding: 24px;
    }
    @media (max-width: 900px) {
      .layout {
        grid-template-columns: minmax(0, 1fr);
      }
      aside {
        grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
      }
    }
  `,
})
export class Inventory {
  // From the address, so that every view of the inventory can be linked to and the back button works.
  readonly application = input.required({ transform: numberAttribute });
  readonly verdict = input<string | string[]>();
  readonly part = input<string | string[]>();
  readonly primitive = input<string | string[]>();
  readonly evidence = input<string | string[]>();
  readonly running = input<string | string[]>();
  readonly reachable = input<string | string[]>();
  readonly algorithm = input<string | string[]>();
  readonly context = input<string | string[]>();
  /** Findings picked elsewhere, such as on the map. */
  readonly id = input<string | string[]>();
  readonly text = input<string>();
  readonly order = input('verdict', { transform: (v?: string) => v ?? 'verdict' });
  readonly descending = input<string>();

  /** The verdict is chosen at the top of the page, and everything else beside the table. */
  protected readonly aside = FILTERS.filter((f) => f.key !== 'verdict');
  protected readonly first = FIRST;
  protected readonly step = STEP;
  protected readonly columns = [
    { key: 'algorithm', title: 'Algorithm' },
    { key: 'place', title: 'Place' },
    { key: 'part', title: 'Part' },
    { key: 'evidence', title: 'Strongest evidence' },
  ];
  protected readonly word = wording;
  protected readonly file = (row: Row) => place(row).replace(/^(?!\w+:\/\/).*\//, '');
  protected readonly folder = (row: Row) => (row.path.includes('://') ? '' : row.path.slice(0, Math.max(0, row.path.lastIndexOf('/'))));
  protected readonly text2 = count;
  protected readonly open = new Set<string>();

  private readonly state = inject(AtlasState);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private typing?: ReturnType<typeof setTimeout>;

  protected readonly scan = computed(() => this.state.applications().find((a) => a.id === this.application())?.latest?.id);
  private readonly query = computed(() => {
    const q: Record<string, string[]> = {};
    for (const f of FILTERS) {
      const picked = this.picked(f.key);
      if (picked.length) {
        q[f.key] = picked;
      }
    }
    const ids = list(this.id());
    if (ids.length) {
      q['id'] = ids;
    }
    // Test code says little about the product, so it takes a click to include it.
    return { context: ['PRODUCTION'], ...q };
  });
  protected readonly filtered = computed(() => !!this.text() || !!this.id() || FILTERS.some((f) => this.picked(f.key).length));
  protected readonly limit = linkedSignal({ source: () => [this.query(), this.text(), this.scan()], computation: () => STEP });
  private readonly page = httpResource<Page>(() => {
    const scan = this.scan();
    return scan
      ? {
          url: `/api/scans/${scan}/findings`,
          params: { ...this.query(), text: this.text() ?? '', order: this.order(), descending: this.descending() ?? 'false', limit: this.limit() },
        }
      : undefined;
  });
  /** Keeps the last results on screen while new ones are on their way. */
  protected readonly shown = linkedSignal<Page | undefined, Page | undefined>({
    source: () => (this.page.hasValue() ? this.page.value() : undefined),
    computation: (now, before) => now ?? before?.value,
  });

  /** What the table lists, as solids. A verdict that is not picked is still offered as a choice, but not in the heap. */
  protected readonly heap = computed(
    () => {
      const picked = this.picked('verdict');
      const count = (v: Verdict) => (picked.length && !picked.includes(v) ? 0 : (this.shown()?.choices['verdict']?.find((c) => c.value === v)?.count ?? 0));
      return { counts: Object.fromEntries(VERDICTS.map((v) => [v, count(v)])) as Record<Verdict, number> };
    },
    { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) },
  );

  constructor() {
    effect(() => {
      const id = this.application();
      untracked(() => this.state.choose(id));
    });
  }

  protected picked(filter: (typeof FILTERS)[number]['key']): string[] {
    return list(this[filter]());
  }

  protected choices(filter: string) {
    const all = this.shown()?.choices[filter] ?? [];
    return filter === 'verdict' ? VERDICTS.flatMap((v) => all.filter((c) => c.value === v)) : all;
  }

  protected toggle(filter: (typeof FILTERS)[number]['key'], value: string): void {
    const picked = this.picked(filter);
    const next = picked.includes(value) ? picked.filter((p) => p !== value) : [...picked, value];
    this.go({ [filter]: next.length ? next : null });
  }

  protected unfold(filter: string): void {
    this.open.add(filter);
  }

  protected search(text: string): void {
    clearTimeout(this.typing);
    this.typing = setTimeout(() => this.go({ text: text.trim() || null }, true), 200);
  }

  protected sort(column: string): void {
    this.go({ order: column, descending: this.order() === column && this.descending() !== 'true' ? 'true' : null });
  }

  private go(change: Params, replaceUrl = false): void {
    this.router.navigate([], { relativeTo: this.route, queryParams: change, queryParamsHandling: 'merge', replaceUrl });
  }
}

/** An address gives one value as text and several as a list. */
function list(value: string | string[] | undefined): string[] {
  return value === undefined ? [] : Array.isArray(value) ? value : [value];
}
