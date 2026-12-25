import { DatePipe } from '@angular/common';
import { Component, ElementRef, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Application, Scan } from './model';
import { AtlasState, explain, isActive } from './state';
import { VerdictBar } from './verdict';
import { count } from './words';

@Component({
  imports: [DatePipe, RouterLink, VerdictBar],
  template: `
    <div class="page">
      <header>
        <h1>Applications</h1>
        @if (state.applications().length) {
          <button class="button" type="button" (click)="adding.set(!adding())" [attr.aria-expanded]="adding() || null">Add an application</button>
        }
      </header>

      @if (adding() || (state.loaded() && !state.applications().length)) {
        <form class="panel" (submit)="add($event, folder.value, name.value)">
          @if (!state.applications().length) {
            <div>
              <h2>Add your first application</h2>
              <p class="quiet">Crypto Atlas reads a project folder on this computer and maps the cryptography in it. It never changes the folder, and nothing leaves this computer.</p>
            </div>
          }
          <label class="field wide">
            Project folder
            <input #folder name="folder" required autocomplete="off" spellcheck="false" placeholder="E:\\GitHub\\CryptoAtlas\\lab" />
          </label>
          <label class="field">
            Name
            <input #name name="name" autocomplete="off" placeholder="The folder's name" />
          </label>
          <button class="button primary" type="submit" [disabled]="busy()">Add</button>
          @if (problem()) {
            <p class="problem" role="alert">{{ problem() }}</p>
          }
        </form>
      }

      @for (app of state.applications(); track app.id) {
        <article class="panel" [attr.aria-label]="app.name">
          <div class="top">
            <div class="name">
              <h2>{{ app.name }}</h2>
              <p class="quiet mono">{{ app.folder }}</p>
            </div>
            @if (app.current && active(app.current)) {
              <p class="progress" role="status"><span class="pulse" aria-hidden="true"></span>{{ app.current.status === 'QUEUED' ? app.current.progress || 'Waiting for a worker' : app.current.progress }}</p>
              <button class="button" type="button" (click)="state.cancel(app.current)">Cancel</button>
            } @else {
              @if (app.latest) {
                <a class="button primary" [routerLink]="['/applications', app.id, 'results']">See the results</a>
              }
              <button class="button" [class.primary]="!app.latest" type="button" (click)="open(app)">{{ app.latest ? 'Scan again' : 'Scan' }}</button>
              <button class="button plain" type="button" (click)="leaving.set(app)">Remove</button>
            }
          </div>

          @if (app.current?.status === 'FAILED') {
            <p class="problem"><b>The last scan failed.</b> {{ app.current?.problem }}</p>
          }

          @if (app.latest?.counts; as counts) {
            <atlas-verdict-bar [counts]="counts" />
            <div class="bottom">
              <p>
                <a [routerLink]="['/applications', app.id, 'inventory']"><b>{{ text(counts.findings, 'use') }} of cryptography</b></a>
                in {{ text(counts.parts, 'part') }}
                @if (counts.conflicts) {
                  · <a [routerLink]="['/applications', app.id, 'coverage']">{{ text(counts.conflicts, 'contradiction') }}</a>
                }
                @if (counts.seen !== null) {
                  · {{ counts.seen }} seen running
                }
              </p>
              <a routerLink="/map" [queryParams]="{ application: app.id }">Open the map</a>
              <span class="quiet">Scanned {{ app.latest?.finishedAt | date: 'd MMM y, HH:mm' }} in {{ app.latest?.seconds?.toFixed(1) }} s</span>
            </div>
          } @else if (!app.current) {
            <p class="quiet">Not scanned yet. Build the project first, so that its compiled code and libraries can be read too.</p>
          }
        </article>
      }
    </div>

    <dialog #scanning aria-labelledby="scan-title">
      @if (chosen(); as app) {
        <form method="dialog" (submit)="scan(app, probe.checked, recording.value)">
          <h2 id="scan-title">Scan {{ app.name }}</h2>
          <label class="field">
            Recording of the running program (optional)
            <input #recording name="recording" autocomplete="off" spellcheck="false" [value]="app.latest?.options?.recordings?.[0] ?? ''" placeholder="E:\\GitHub\\CryptoAtlas\\atlas.jfr" />
          </label>
          <p class="quiet">Make one with <code>atlas record</code>. Files ending in .jfr inside the project folder are found on their own.</p>
          <label class="check">
            <input #probe type="checkbox" [checked]="app.latest?.options?.probe ?? false" />
            <span>Contact the servers listed in the project's atlas.yaml<br /><span class="quiet">Only tick this for servers you are allowed to test.</span></span>
          </label>
          <div class="actions">
            <button class="button plain" type="button" (click)="scanning.close()">Cancel</button>
            <button class="button primary" type="submit">Start the scan</button>
          </div>
        </form>
      }
    </dialog>

    @if (leaving(); as app) {
      <div class="sure" role="alertdialog" aria-labelledby="sure-title">
        <p id="sure-title"><b>Remove {{ app.name }} and all of its scans?</b> The project folder itself is not touched.</p>
        <button class="button plain" type="button" (click)="leaving.set(null)">Keep it</button>
        <button class="button primary" type="button" (click)="remove(app)">Remove</button>
      </div>
    }
    @if (failed()) {
      <div class="sure" role="alert">
        <p>{{ failed() }}</p>
        <button class="button plain" type="button" (click)="failed.set('')">Close</button>
      </div>
    }
  `,
  styles: `
    header {
      display: flex;
      align-items: center;
      justify-content: space-between;
      min-height: 34px;
    }
    form.panel {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 14px;
      padding: 20px;
    }
    form.panel > div,
    form.panel > p {
      flex-basis: 100%;
    }
    form.panel h2 {
      margin-bottom: 4px;
    }
    .field {
      flex: 1 1 200px;
    }
    .wide {
      flex-grow: 3;
    }
    article {
      display: grid;
      gap: 16px;
      padding: 20px;
    }
    .top,
    .bottom {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 8px 12px;
    }
    .bottom {
      gap: 8px 24px;
    }
    .bottom > :last-child {
      margin-left: auto;
    }
    .name {
      flex: 1 1 300px;
      min-width: 0;
    }
    .name p {
      overflow-wrap: anywhere;
    }
    .progress {
      display: inline-flex;
      align-items: center;
      gap: 9px;
    }
    .pulse {
      width: 9px;
      height: 9px;
      border-radius: 50%;
      background: var(--ink);
      animation: pulse 1.2s ease-in-out infinite alternate;
    }
    @keyframes pulse {
      to {
        opacity: 0.2;
      }
    }
    dialog {
      width: min(520px, calc(100vw - 32px));
      padding: 24px;
      border: 1px solid var(--line);
      border-radius: 10px;
      background: var(--surface);
      color: var(--ink);
    }
    dialog::backdrop {
      background: rgb(8 12 12 / 45%);
    }
    dialog form {
      display: grid;
      gap: 14px;
    }
    .check {
      display: flex;
      gap: 10px;
    }
    .check input {
      width: 16px;
      height: 16px;
      margin-top: 3px;
      accent-color: var(--ink);
    }
    .actions {
      display: flex;
      justify-content: end;
      gap: 8px;
    }
    .sure {
      position: fixed;
      right: 24px;
      bottom: 24px;
      left: 24px;
      display: flex;
      align-items: center;
      gap: 12px;
      width: fit-content;
      margin: auto;
      padding: 14px 18px;
      border: 1px solid var(--edge);
      border-radius: 10px;
      background: var(--surface);
      box-shadow: 0 8px 30px rgb(8 12 12 / 18%);
    }
  `,
})
export class Applications {
  protected readonly state = inject(AtlasState);
  protected readonly adding = signal(false);
  protected readonly busy = signal(false);
  protected readonly problem = signal('');
  protected readonly failed = signal('');
  protected readonly chosen = signal<Application | null>(null);
  protected readonly leaving = signal<Application | null>(null);
  protected readonly text = count;
  protected readonly active: (scan: Scan) => boolean = isActive;
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('scanning');

  protected async add(event: Event, folder: string, name: string): Promise<void> {
    event.preventDefault();
    this.busy.set(true);
    this.problem.set('');
    try {
      const added = await this.state.add(folder, name);
      this.adding.set(false);
      this.open({ ...added, latest: null, current: null });
    } catch (e) {
      this.problem.set(explain(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected open(app: Application): void {
    this.chosen.set(app);
    this.dialog().nativeElement.showModal();
  }

  protected async scan(app: Application, probe: boolean, recording: string): Promise<void> {
    this.state.choose(app.id);
    await this.attempt(() => this.state.scan(app.id, { probe, sourceOnly: false, recordings: recording.trim() ? [recording.trim().replace(/^"(.*)"$/, '$1')] : [] }));
  }

  protected async remove(app: Application): Promise<void> {
    this.leaving.set(null);
    await this.attempt(() => this.state.remove(app.id));
  }

  private async attempt(action: () => Promise<void>): Promise<void> {
    try {
      await action();
    } catch (e) {
      this.failed.set(explain(e));
    }
  }
}
