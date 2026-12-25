import { DatePipe } from '@angular/common';
import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, effect, inject, input, linkedSignal, numberAttribute, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Head } from '../head';
import { Hero } from '../hero';
import { Verdict } from '../model';
import type { PitData } from '../solid/pit';
import { SceneView } from '../solid/scene';
import { AtlasState, explain } from '../state';
import { VerdictMark } from '../verdict';
import { VERDICTS, VERDICT_NAMES, count } from '../words';
import { Added, Change, History, Moment, Use } from './model';
import { Timeline } from './timeline';

type Source = 'commits' | 'scans';

const MOST = 200;

/** How the cryptography of an application changed, and what the gate for pull requests would say. */
@Component({
  imports: [DatePipe, Head, Hero, RouterLink, SceneView, Timeline, VerdictMark],
  template: `
    <atlas-hero [field]="2">
      <atlas-head class="wide" title="History" [application]="application()" page="history" />
      @if (data.hasValue()) {
        <p class="big">{{ headline() }}</p>
        <p class="lead">
          @if (moments().length > 1) {
            {{ start() ? 'From ' + start()!.name + ' to ' + end()?.name : 'At ' + end()?.name }}, counting everything that is weak, withdrawn, breakable by a quantum computer or not known.
          } @else {
            Replay the past to see when each use of weak cryptography came in, and which commit brought it.
          }
        </p>
        @if (data.value().noReplay; as why) {
          <p class="quiet">The past cannot be replayed. {{ why }}</p>
        } @else if (busy()) {
          <div class="replay">
            <p role="status">{{ data.value().replay?.progress || 'Waiting for a worker' }}</p>
            <button [hidden]="!state.may('EDITOR')" class="button" type="button" (click)="cancel()">Cancel</button>
          </div>
        } @else {
          <form [hidden]="!state.may('EDITOR')" class="replay" (submit)="replay($event, steps.value, most.value)">
            <label class="field">
              Look at
              <select #steps name="steps">
                <option value="AUTO">releases, or else commits</option>
                <option value="RELEASES">releases</option>
                <option value="COMMITS">commits</option>
              </select>
            </label>
            <label class="field">
              At most
              <select #most name="most">
                <option value="12">12 moments</option>
                <option value="24">24 moments</option>
                <option value="48">48 moments</option>
              </select>
            </label>
            <button class="button primary" type="submit">{{ data.value().commits.length ? 'Replay again' : 'Replay the past' }}</button>
          </form>
          <p class="quiet">
            Past commits are read in a temporary copy, source code and settings only. Your folder is not touched.
            @if (data.value().incomplete) {
              This copy has only its newest commits; <code>git fetch --unshallow</code> fetches the others.
            }
          </p>
        }
        @if (end(); as m) {
          <atlas-scene kind="pit" [data]="heap()" />
        }
      }
    </atlas-hero>
    <div class="page">
      @if (problem() || lastFailed()) {
        <p class="problem" role="alert">{{ problem() || 'The last replay failed. ' + lastFailed() }}</p>
      }
      @if (data.hasValue()) {
        @if (moments().length) {
          <section aria-labelledby="time">
            <div class="title">
              <h2 id="time">Uses of cryptography over time</h2>
              <div class="switch" role="group" aria-label="What to show">
                <button type="button" [attr.aria-pressed]="source() === 'commits'" [disabled]="!data.value().commits.length" (click)="source.set('commits')">Past commits</button>
                <button type="button" [attr.aria-pressed]="source() === 'scans'" [disabled]="!data.value().scans.length" (click)="source.set('scans')">Your scans</button>
              </div>
            </div>
            <p class="quiet">
              {{ source() === 'commits' ? 'Each column is one release or commit, read with the rules of today.' : 'Each column is one scan. Scans also read compiled code and recordings, so they count more than a replay does.' }}
              Choose a column to see what changed up to it.
            </p>
            <div class="panel chart">
              <atlas-timeline [moments]="moments()" [from]="from()" [to]="to()" (choose)="pick($event)" />
              <details>
                <summary>Show the numbers as a table</summary>
                <div class="scroll" tabindex="0" role="region" aria-label="Numbers for each moment">
                  <table>
                    <thead>
                      <tr>
                        <th scope="col">Moment</th>
                        <th scope="col">Date</th>
                        @for (v of verdicts; track v) {
                          <th scope="col" class="right">{{ names[v] }}</th>
                        }
                        <th scope="col">{{ source() === 'commits' ? 'Commit message' : 'All' }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      @for (m of moments(); track m.key) {
                        <tr>
                          <th scope="row">{{ m.name }}</th>
                          <td>{{ m.at | date: 'd MMM y' }}</td>
                          @for (v of verdicts; track v) {
                            <td class="right number">{{ m.verdicts[v] }}</td>
                          }
                          <td>{{ m.detail }}</td>
                        </tr>
                      }
                    </tbody>
                  </table>
                </div>
              </details>
            </div>
          </section>

          <section aria-labelledby="change">
            <h2 id="change">What changed</h2>
            <div class="between">
              <label class="field">
                From
                <select name="from" (change)="from.set($any($event.target).value)">
                  <option value="" [selected]="!from()">the beginning</option>
                  @for (m of earlier(); track m.key) {
                    <option [value]="m.key" [selected]="m.key === from()">{{ m.name }}, {{ m.at | date: 'd MMM y' }}</option>
                  }
                </select>
              </label>
              <label class="field">
                To
                <select name="to" (change)="pick($any($event.target).value)">
                  @for (m of moments(); track m.key) {
                    <option [value]="m.key" [selected]="m.key === to()">{{ m.name }}, {{ m.at | date: 'd MMM y' }}</option>
                  }
                </select>
              </label>
              <label class="check"><input type="checkbox" [checked]="fine()" (change)="fine.set($any($event.target).checked)" /> Also list uses with no known problem</label>
            </div>
            @if (change.hasValue()) {
              @let c = change.value()!;
              <p role="status">
                <b>{{ came().length }}</b> came, <b>{{ went().length }}</b> went, {{ c.moved.length }} moved and {{ c.same }} stayed as they were.
                @if (stopped()) {
                  The gate would stop {{ stopped() }} of the new ones today.
                }
              </p>
              @if (c.note) {
                <p class="problem">{{ c.note }}</p>
              }
              @if (came().length) {
                <h3>Came</h3>
                <ul class="panel uses">
                  @for (a of came().slice(0, most); track $index) {
                    <li>
                      <atlas-verdict [verdict]="a.use.verdict" [text]="false" />
                      <div class="what">
                        <p><b>{{ a.use.algorithm }}</b><span class="mono quiet at">{{ place(a.use) }}</span></p>
                        @if (a.by; as by) {
                          <p class="quiet">{{ by.at | date: 'd MMM y' }}, commit <span class="mono">{{ by.hash.slice(0, 10) }}</span>: {{ by.subject }}</p>
                        } @else if (source() === 'commits') {
                          <p class="quiet">The line itself is older, so something it depends on changed.</p>
                        }
                        @if (a.excused) {
                          <p class="quiet">Exception of {{ a.excused }}</p>
                        }
                      </div>
                      <span class="gate" [class.stop]="a.blocked">{{ a.blocked ? 'The gate stops it' : a.excused ? 'Has an exception' : a.use.verdict === 'UNKNOWN' ? 'Needs a look' : 'Allowed' }}</span>
                    </li>
                  }
                </ul>
                @if (came().length > most) {
                  <p class="quiet">{{ came().length - most }} more are not listed here. Choose moments that are closer together to see them.</p>
                }
              }
              @if (went().length) {
                <h3>Went</h3>
                <ul class="panel uses">
                  @for (u of went().slice(0, most); track $index) {
                    <li>
                      <atlas-verdict [verdict]="u.verdict" [text]="false" />
                      <div class="what">
                        <p><b>{{ u.algorithm }}</b><span class="mono quiet at">{{ place(u) }}</span></p>
                      </div>
                    </li>
                  }
                </ul>
              }
              @if (c.moved.length) {
                <details>
                  <summary>{{ text(c.moved.length, 'use') }} only moved</summary>
                  <ul class="moved">
                    @for (m of c.moved.slice(0, most); track $index) {
                      <li>{{ m.to.algorithm }}<span class="mono quiet at">{{ place(m.from) }} to {{ place(m.to) }}</span></li>
                    }
                  </ul>
                </details>
              }
            } @else if (change.error()) {
              <p class="problem" role="alert">{{ explain(change.error()) }}</p>
            }
          </section>
        } @else {
          <p class="panel none">There is nothing to compare yet. Replay the past, or <a routerLink="/">scan the project</a>.</p>
        }

        @let r = data.value().rules;
        <section aria-labelledby="gate">
          <h2 id="gate">The gate for pull requests</h2>
          <p>
            <code>atlas gate</code> checks a change before it is merged into your main branch. It stops new cryptography that is
            <b>{{ blocks() }}</b>. What was there before never stops anybody.
            @if (r.allow.length) {
              Always allowed: {{ r.allow.join(', ') }}.
            }
          </p>
          <pre class="panel mono" tabindex="0" aria-label="Command that checks a change">atlas gate {{ folder() }} --base main</pre>
          @if (r.problem) {
            <p class="problem">{{ r.problem }}. The usual policy is used instead.</p>
          } @else if (r.exceptions.length) {
            <div class="scroll panel" tabindex="0" role="region" aria-label="Exceptions">
              <table>
                <caption class="hidden">Exceptions in atlas.yaml</caption>
                <thead>
                  <tr>
                    <th scope="col">Exception</th>
                    <th scope="col">Owner</th>
                    <th scope="col">Reason</th>
                    <th scope="col">Last day</th>
                    <th scope="col" class="right">Uses today</th>
                  </tr>
                </thead>
                <tbody>
                  @for (e of r.exceptions; track $index) {
                    <tr>
                      <th scope="row">{{ e.subject }}</th>
                      <td>{{ e.owner }}</td>
                      <td>{{ e.reason }}</td>
                      <td>{{ e.until | date: 'd MMM y' }}@if (e.expired) {<b class="over"> ended</b>}</td>
                      <td class="right number">{{ e.uses }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <p class="quiet">There are no exceptions. They go into <code>atlas.yaml</code>, and each needs an owner, a reason and a last day.</p>
          }
        </section>
      }
    </div>
  `,
  styles: `
    section {
      display: grid;
      gap: 12px;
      margin-bottom: 20px;
    }
    h2 {
      font: 800 22px/1.15 var(--display);
      letter-spacing: -0.02em;
    }
    .title,
    .between,
    .replay {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 12px 16px;
    }
    .title {
      align-items: center;
      justify-content: space-between;
    }
    .switch {
      display: flex;
      gap: 2px;
      padding: 3px;
      border-radius: 9px;
      background: var(--sunk);
    }
    .switch button {
      min-height: 30px;
      padding: 0 14px;
      border: 0;
      border-radius: 6px;
      background: none;
      font-weight: 500;
      cursor: pointer;
    }
    .switch button[aria-pressed='true'] {
      background: var(--spot);
      color: var(--on-spot);
    }
    .switch button:disabled {
      opacity: 0.55;
      cursor: default;
    }
    .chart {
      display: grid;
      gap: 16px;
      padding: 20px;
      border-radius: 14px;
    }
    summary {
      cursor: pointer;
    }
    .check {
      display: flex;
      align-items: center;
      gap: 8px;
      min-height: 34px;
    }
    .check input {
      width: 16px;
      height: 16px;
      margin: 0;
      accent-color: var(--ink);
    }
    .field select {
      max-width: min(320px, 78vw);
    }
    .uses {
      margin: 0;
      padding: 4px 18px;
      list-style: none;
    }
    .uses li {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr) auto;
      align-items: baseline;
      gap: 4px 12px;
      padding: 9px 0;
      border-bottom: 1px solid var(--line);
    }
    .uses li:last-child {
      border-bottom: 0;
    }
    .what p {
      max-width: none;
      overflow-wrap: anywhere;
    }
    .at {
      margin-left: 10px;
    }
    .gate {
      color: var(--quiet);
      white-space: nowrap;
    }
    .gate.stop {
      padding: 1px 9px;
      border-radius: 5px;
      background: var(--weak-soft);
      color: var(--ink);
      font-weight: 500;
    }
    .moved li {
      overflow-wrap: anywhere;
    }
    pre {
      margin: 0;
      padding: 12px 16px;
      overflow-x: auto;
    }
    .none {
      padding: 20px;
    }
    @media (max-width: 760px) {
      .uses li {
        grid-template-columns: auto minmax(0, 1fr);
      }
      .gate {
        grid-column: 2;
        justify-self: start;
      }
    }
  `,
})
export class HistoryPage {
  readonly application = input.required({ transform: numberAttribute });
  protected readonly verdicts = VERDICTS;
  protected readonly names = VERDICT_NAMES;
  protected readonly text = count;
  protected readonly explain = explain;
  protected readonly most = MOST;
  protected readonly problem = signal('');
  protected readonly fine = signal(false);

  protected readonly state = inject(AtlasState);
  private readonly http = inject(HttpClient);
  /** A finished scan adds a moment. */
  private readonly newest = computed(() => this.state.applications().find((a) => a.id === this.application())?.latest?.id);
  protected readonly data = httpResource<History>(() => `/api/applications/${this.application()}/history?scan=${this.newest() ?? 0}`);
  protected readonly busy = computed(() => {
    const r = this.data.hasValue() ? this.data.value().replay : null;
    return r?.status === 'QUEUED' || r?.status === 'RUNNING';
  });
  protected readonly lastFailed = computed(() => {
    const r = this.data.hasValue() ? this.data.value().replay : null;
    return r?.status === 'FAILED' ? r.problem : '';
  });
  /** Past commits when there are any, until the person chooses. */
  protected readonly source = linkedSignal<Source>(() => {
    this.application();
    return this.data.hasValue() && !this.data.value().commits.length ? 'scans' : 'commits';
  });
  protected readonly moments = computed<Moment[]>(() => (this.data.hasValue() ? this.data.value()[this.source()] : []));
  private readonly keys = computed(() => this.moments().map((m) => m.key).join());
  protected readonly to = linkedSignal(() => this.keys().split(',').at(-1)!);
  protected readonly from = linkedSignal(() => (this.keys().includes(',') ? this.keys().split(',')[0] : ''));
  protected readonly start = computed(() => this.moments().find((m) => m.key === this.from()));
  protected readonly end = computed(() => this.moments().find((m) => m.key === this.to()));
  protected readonly earlier = computed(() => this.moments().slice(0, this.moments().findIndex((m) => m.key === this.to())));
  protected readonly change = httpResource<Change>(() =>
    this.to() ? { url: `/api/applications/${this.application()}/compare`, params: { to: this.to(), ...(this.from() ? { from: this.from() } : {}) } } : undefined,
  );
  protected readonly came = computed<Added[]>(() => (this.change.hasValue() ? sorted(this.change.value().added.filter((a) => this.listed(a.use)), (a) => a.use.verdict) : []));
  protected readonly went = computed<Use[]>(() => (this.change.hasValue() ? sorted(this.change.value().removed.filter((u) => this.listed(u)), (u) => u.verdict) : []));
  protected readonly stopped = computed(() => this.came().filter((a) => a.blocked).length);
  protected readonly heap = computed<PitData>(() => ({ counts: this.end()!.verdicts }), { equal: (a, b) => JSON.stringify(a) === JSON.stringify(b) });
  protected readonly folder = computed(() => {
    const folder = this.state.applications().find((a) => a.id === this.application())?.folder ?? '.';
    return /\s/.test(folder) ? `"${folder}"` : folder;
  });
  protected readonly blocks = computed(() => {
    const words = VERDICTS.filter((v) => this.data.hasValue() && this.data.value().rules.block.includes(v)).map((v) => VERDICT_NAMES[v].toLowerCase());
    return words.length > 1 ? `${words.slice(0, -1).join(', ')} or ${words.at(-1)}` : (words[0] ?? 'nothing, because the policy blocks no verdict');
  });
  protected readonly headline = computed(() => {
    const now = this.end();
    if (!now) {
      return 'What came, what went, and when';
    }
    const before = this.start();
    if (!before) {
      return `${count(troubled(now), 'use')} to look at`;
    }
    const more = troubled(now) - troubled(before);
    return more === 0 ? 'As many weak uses as before' : `${Math.abs(more).toLocaleString('en')} ${more > 0 ? 'more' : 'fewer'} to worry about`;
  });

  constructor() {
    effect((onCleanup) => {
      if (this.busy()) {
        const timer = setInterval(() => this.data.reload(), 1000);
        onCleanup(() => clearInterval(timer));
      }
    });
    effect(() => {
      const id = this.application();
      untracked(() => this.state.choose(id));
    });
  }

  protected place(u: Use): string {
    return u.line ? `${u.path}:${u.line}` : u.path;
  }

  /** Chooses the later moment, and moves the earlier one before it when needed. */
  protected pick(key: string): void {
    const keys = this.moments().map((m) => m.key);
    const at = keys.indexOf(key);
    this.to.set(key);
    if (keys.indexOf(this.from()) >= at) {
      this.from.set(at > 0 ? keys[at - 1] : '');
    }
  }

  protected async replay(event: Event, steps: string, most: string): Promise<void> {
    event.preventDefault();
    await this.ask(`/api/applications/${this.application()}/replays`, { steps, most: Number(most) });
    this.source.set('commits');
  }

  protected async cancel(): Promise<void> {
    await this.ask(`/api/replays/${this.data.value()!.replay!.id}/cancel`, null);
  }

  private async ask(address: string, body: unknown): Promise<void> {
    this.problem.set('');
    try {
      await firstValueFrom(this.http.post(address, body));
    } catch (e) {
      this.problem.set(explain(e));
    }
    this.data.reload();
  }

  private listed(u: Use): boolean {
    return this.fine() || u.verdict !== 'OK';
  }
}

function sorted<T>(all: T[], verdict: (t: T) => Verdict): T[] {
  return [...all].sort((a, b) => VERDICTS.indexOf(verdict(a)) - VERDICTS.indexOf(verdict(b)));
}

function troubled(m: Moment): number {
  return VERDICTS.filter((v) => v !== 'OK').reduce((n, v) => n + m.verdicts[v], 0);
}
