import { httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, linkedSignal, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Application, CryptoMap, LinkKind, MapNode, NodeKind } from '../model';
import { AtlasState } from '../state';
import { VerdictMark } from '../verdict';
import { VERDICTS, count, wording } from '../words';
import { MapCanvas } from './canvas';
import { Group, groupOf, reach, visible } from './layout';

const KIND_NAMES: Record<NodeKind, string> = {
  PROJECT: 'Project',
  SERVICE: 'Service',
  MODULE: 'Module',
  ENDPOINT: 'Server',
  KEY: 'Key',
  LIBRARY: 'Library',
  ALGORITHM: 'Algorithm',
};
const KINDS: NodeKind[] = ['ENDPOINT', 'PROJECT', 'SERVICE', 'MODULE', 'KEY', 'LIBRARY', 'ALGORITHM'];
const LINKS: Record<LinkKind, string> = {
  DEPENDS_ON: 'Is built from',
  INCLUDES: 'Uses cryptography in these libraries',
  SERVES: 'Answers at',
  HOLDS: 'Holds these keys and certificates',
  PRESENTS: 'Shows this certificate',
  USES: 'Uses these algorithms',
};

interface Section {
  title: string;
  nodes: MapNode[];
}

@Component({
  imports: [MapCanvas, RouterLink, VerdictMark],
  template: `
    <header>
      <h1>Map</h1>
      <label class="hidden" for="scope">Applications</label>
      <select id="scope" class="input" (change)="show($any($event.target).value)">
        <option value="" [selected]="!application()">All applications</option>
        @for (a of scanned(); track a.id) {
          <option [value]="a.id" [selected]="a.id === +(application() ?? 0)">{{ a.name }}</option>
        }
      </select>
      <fieldset>
        <legend class="hidden">What to show</legend>
        @for (v of verdicts; track v) {
          <label>
            <input type="checkbox" [checked]="!hidden().has(v)" (change)="toggle(v)" />
            <atlas-verdict [verdict]="v" />
          </label>
        }
        @if (empty()) {
          <label>
            <input type="checkbox" [checked]="!hidden().has('EMPTY')" (change)="toggle('EMPTY')" />
            {{ empty() }} modules without cryptography
          </label>
        }
      </fieldset>
    </header>

    @if (map.hasValue() && map.value()!.nodes.length) {
      <atlas-map-canvas [map]="map.value()!" [hidden]="hidden()" [selected]="selected()" (pick)="pick($event)" />
      <aside [attr.aria-label]="node() ? node()!.label : 'Everything on the map'">
        @if (node(); as n) {
          <button class="button plain close" type="button" (click)="pick(null)">Show everything</button>
          <h2>{{ n.label }}</h2>
          <p class="quiet">{{ describe(n) }}</p>
          @if (n.verdict) {
            <atlas-verdict [verdict]="n.verdict" />
          }
          @for (l of findings(); track l.app.id) {
            <p>
              <a [routerLink]="['/applications', l.app.id, 'inventory']" [queryParams]="l.query">See {{ text(l.count, 'finding') }}{{ application() || scanned().length < 2 ? '' : ' in ' + l.app.name }}</a>
            </p>
          }
          @if (affected().length) {
            <section>
              <h3>A change here can affect</h3>
              <ul>
                @for (a of affected(); track a.key) {
                  <li><button type="button" (click)="pick(a.key)">{{ a.label }} <span class="quiet">{{ kind(a) }}</span></button></li>
                }
              </ul>
            </section>
          }
          @for (g of links(); track g.title) {
            <section>
              <h3>{{ g.title }}</h3>
              <ul>
                @for (x of g.nodes; track x.key) {
                  <li>
                    <button type="button" (click)="pick(x.key)">
                      @if (x.verdict) {
                        <atlas-verdict [verdict]="x.verdict" [text]="false" />
                      }
                      {{ x.label }}
                    </button>
                  </li>
                }
              </ul>
            </section>
          }
        } @else {
          <label class="hidden" for="find">Find on the map</label>
          <input id="find" class="input" type="search" placeholder="Find on the map" [value]="wanted()" (input)="wanted.set($any($event.target).value)" />
          @for (g of everything(); track g.title) {
            <section>
              <h3>{{ g.title }}</h3>
              <ul>
                @for (x of g.nodes; track x.key) {
                  <li>
                    <button type="button" (click)="pick(x.key)">
                      @if (x.verdict) {
                        <atlas-verdict [verdict]="x.verdict" [text]="false" />
                      }
                      {{ x.label }}
                    </button>
                  </li>
                }
              </ul>
            </section>
          } @empty {
            <p class="quiet">Nothing on the map has that name.</p>
          }
        }
      </aside>
    } @else if (map.hasValue()) {
      <p class="empty">There is no finished scan to draw yet. <a routerLink="/">Go to applications</a> to start one.</p>
    }
  `,
  styles: `
    :host {
      display: grid;
      grid-template: auto minmax(0, 1fr) / minmax(0, 1fr) 300px;
      height: 100%;
    }
    header {
      grid-column: 1 / -1;
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 10px 18px;
      padding: 18px 24px;
      border-bottom: 1px solid var(--line);
    }
    fieldset {
      display: flex;
      flex-wrap: wrap;
      gap: 6px 18px;
      margin: 0 0 0 auto;
      padding: 0;
      border: 0;
    }
    fieldset label {
      display: inline-flex;
      align-items: center;
      gap: 7px;
      cursor: pointer;
    }
    fieldset input {
      margin: 0;
      accent-color: var(--ink);
    }
    aside {
      display: grid;
      align-content: start;
      gap: 8px;
      padding: 18px 20px;
      overflow: auto;
      border-left: 1px solid var(--line);
      background: var(--surface);
    }
    aside h2 {
      overflow-wrap: anywhere;
    }
    .close {
      justify-self: start;
      margin: -6px 0 0 -14px;
    }
    section {
      margin-top: 10px;
    }
    ul {
      margin: 4px 0 0;
      padding: 0;
      list-style: none;
    }
    li button {
      display: flex;
      align-items: center;
      gap: 8px;
      width: 100%;
      padding: 3px 6px;
      margin-left: -6px;
      border: 0;
      border-radius: 4px;
      background: none;
      text-align: left;
      overflow-wrap: anywhere;
      cursor: pointer;
    }
    li button:hover {
      background: var(--sunk);
    }
    .empty {
      padding: 24px;
    }
    @media (max-width: 900px) {
      :host {
        grid-template: auto 60vh auto / minmax(0, 1fr);
        height: auto;
      }
      aside {
        border-top: 1px solid var(--line);
        border-left: 0;
      }
    }
  `,
})
export class MapPage {
  /** From the address; missing for all applications together. */
  readonly application = input<string>();

  protected readonly state = inject(AtlasState);
  private readonly router = inject(Router);
  protected readonly verdicts = VERDICTS;
  protected readonly text = count;

  protected readonly scanned = computed(() => this.state.applications().filter((a) => a.latest));
  /** Changes when a scan finishes, so that the map is fetched again. */
  private readonly scans = computed(() => this.scanned().map((a) => a.latest!.id).join());
  protected readonly map = httpResource<CryptoMap>(() => {
    const application = this.application();
    return this.state.loaded() ? { url: '/api/map', params: { ...(application ? { application } : {}), of: this.scans() } } : undefined;
  });
  /** These would crowd out the ones that need attention. */
  protected readonly hidden = signal<ReadonlySet<Group>>(new Set<Group>(['OK', 'EMPTY']));
  protected readonly wanted = signal('');
  protected readonly selected = linkedSignal<string | undefined, string | null>({ source: this.application, computation: () => null });

  private readonly whole = computed<CryptoMap>(() => (this.map.hasValue() ? this.map.value() : { nodes: [], edges: [] }));
  private readonly byKey = computed(() => new Map(this.whole().nodes.map((n) => [n.key, n])));
  protected readonly node = computed(() => this.byKey().get(this.selected() ?? '') ?? null);

  protected readonly empty = computed(() => this.whole().nodes.filter((n) => groupOf(n) === 'EMPTY').length);

  protected readonly everything = computed<Section[]>(() => {
    const wanted = this.wanted().trim().toLowerCase();
    const nodes = visible(this.whole(), this.hidden()).filter((n) => n.label.toLowerCase().includes(wanted));
    return KINDS.map((k) => ({ title: plural(k), nodes: nodes.filter((n) => n.kind === k) })).filter((g) => g.nodes.length);
  });

  /** Links of the chosen node, hidden algorithms included. */
  protected readonly links = computed<Section[]>(() => {
    const n = this.node();
    const groups = new Map<string, MapNode[]>();
    for (const e of n ? this.whole().edges : []) {
      if (e.from === n!.key || e.to === n!.key) {
        const outward = e.from === n!.key;
        if (!outward && n!.kind !== 'ALGORITHM') {
          continue; // listed under what a change can affect
        }
        const title = outward ? LINKS[e.link] : 'Is used by';
        groups.set(title, [...(groups.get(title) ?? []), this.byKey().get(outward ? e.to : e.from)!]);
      }
    }
    return [...groups].map(([title, nodes]) => ({ title, nodes: nodes.sort((a, b) => rank(a) - rank(b) || a.label.localeCompare(b.label)) }));
  });

  /** Everything that leans on the chosen node, directly or through something else. */
  protected readonly affected = computed<MapNode[]>(() => {
    const n = this.node();
    if (!n || n.kind === 'ALGORITHM') {
      return [];
    }
    return [...reach(this.whole().edges, n.key).above].map((k) => this.byKey().get(k)!);
  });

  protected readonly findings = computed(() => {
    const n = this.node();
    if (!n?.findings.length) {
      return [];
    }
    const query: Record<string, string> | null = n.kind === 'ALGORITHM' ? { algorithm: n.label } : ['PROJECT', 'SERVICE', 'MODULE'].includes(n.kind) ? { part: n.label } : null;
    const found: { app: Application; count: number; query: Record<string, string | string[]> }[] = [];
    for (const app of this.scanned()) {
      const own = n.findings.filter((f) => f.startsWith(`${app.latest!.id}/`));
      if (own.length) {
        found.push({ app, count: own.length, query: query ?? { id: own.map((f) => f.slice(f.indexOf('/') + 1)) } });
      }
    }
    return found;
  });

  constructor() {
    effect(() => {
      const id = Number(this.application());
      if (id) {
        this.state.choose(id);
      }
    });
  }

  /** Chooses a node, and shows its group when that is hidden. */
  protected pick(key: string | null): void {
    const group = key ? groupOf(this.byKey().get(key)!) : null;
    if (group && this.hidden().has(group)) {
      this.toggle(group);
    }
    this.selected.set(key);
  }

  protected kind(n: MapNode): string {
    return KIND_NAMES[n.kind].toLowerCase();
  }

  protected describe(n: MapNode): string {
    switch (n.kind) {
      case 'KEY':
        return n.detail.charAt(0).toUpperCase() + n.detail.slice(1);
      case 'ENDPOINT':
        return `${n.detail} server`;
      case 'LIBRARY':
        return `Library, ${n.detail}`;
      case 'ALGORITHM':
        return `Algorithm for ${wording('primitive', n.detail).toLowerCase()}`;
      default:
        return KIND_NAMES[n.kind];
    }
  }

  protected toggle(group: Group): void {
    const next = new Set(this.hidden());
    if (!next.delete(group)) {
      next.add(group);
    }
    this.hidden.set(next);
  }

  protected show(application: string): void {
    this.router.navigate([], { queryParams: { application: application || null } });
  }

}

function plural(kind: NodeKind): string {
  return kind === 'LIBRARY' ? 'Libraries' : KIND_NAMES[kind] + 's';
}

function rank(n: MapNode): number {
  return n.verdict ? VERDICTS.indexOf(n.verdict) : VERDICTS.length;
}
