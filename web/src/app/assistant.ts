import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, inject, input, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Fix } from './fix/model';
import { AtlasState, explain } from './state';
import { count } from './words';

interface About {
  model: string | null;
  place: string | null;
}

/** Exactly what would be sent. The digest says with the go-ahead that this is what the person saw. */
interface Question {
  model: string;
  place: string;
  task: string;
  text: string;
  files: string[];
  left: string[];
  hidden: number;
  digest: string;
}

/** Asks a language model about one finding, after showing what it would be told. Shows nothing when no model is chosen. */
@Component({
  selector: 'atlas-assistant',
  template: `
    @if (about.hasValue() && about.value().model && state.may('EDITOR')) {
      @if (answer(); as a) {
        <div class="answer" role="status">
          <p class="label">Written by {{ a.model }}. Crypto Atlas has not checked it.</p>
          <p class="text">{{ a.text }}</p>
        </div>
      } @else if (question(); as q) {
        <div class="ask">
          <p>
            <b>This would be sent to {{ q.model }} on {{ q.place }}:</b>
            {{ q.files.length ? 'the finding and code from ' + q.files.join(', ') : 'the finding, without any code' }}.
            @if (q.hidden) {
              {{ text(q.hidden, 'text') }} that {{ q.hidden === 1 ? 'looks' : 'look' }} like a password or key {{ q.hidden === 1 ? 'was' : 'were' }} taken out.
            }
            @if (q.left.length) {
              Not sent, because the name says it may hold secrets: {{ q.left.join(', ') }}.
            }
          </p>
          <details>
            <summary>Read all of it</summary>
            <pre tabindex="0">{{ q.task }}

{{ q.text }}</pre>
          </details>
          <div class="row">
            <button type="button" class="button primary" [disabled]="busy()" (click)="send(q)">{{ busy() ? 'Waiting for the answer' : draft() ? 'Send it and test the draft' : 'Send it' }}</button>
            <button type="button" class="button plain" [disabled]="busy()" (click)="question.set(null)">Do not send</button>
          </div>
        </div>
      } @else {
        <div class="row">
          <button type="button" class="button" [disabled]="busy()" (click)="look()">{{ draft() ? 'Let AI draft a change' : 'Let AI explain this' }}</button>
          <span class="quiet">{{ draft() ? 'You see first what is sent. The draft goes through the same six steps, and never counts as proven.' : 'You see first what is sent.' }}</span>
        </div>
      }
      @if (problem()) {
        <p class="problem" role="alert">{{ problem() }}</p>
      }
    }
  `,
  styles: `
    :host,
    .ask,
    .answer {
      display: grid;
      gap: 10px;
    }
    .row {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 10px 14px;
    }
    .ask,
    .answer {
      padding: 14px 16px;
      border: 1.5px dashed var(--edge);
      border-radius: var(--radius);
    }
    .label {
      font-weight: 600;
    }
    .text {
      max-width: 70ch;
      white-space: pre-line;
    }
    summary {
      width: fit-content;
      cursor: pointer;
    }
    pre {
      max-height: 340px;
      margin: 8px 0 0;
      padding: 12px;
      border-radius: var(--radius);
      background: var(--sunk);
      font: 13px/1.5 var(--mono);
      overflow: auto;
      overflow-wrap: anywhere;
      white-space: pre-wrap;
    }
  `,
})
export class AssistantCard {
  readonly scan = input.required<number>();
  readonly finding = input.required<string>();
  /** Whether to ask for a change instead of an explanation. */
  readonly draft = input(false);

  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);
  protected readonly state = inject(AtlasState);
  protected readonly text = count;
  protected readonly about = httpResource<About>(() => '/api/ai');
  protected readonly question = signal<Question | null>(null);
  protected readonly answer = signal<{ model: string; text: string } | null>(null);
  protected readonly busy = signal(false);
  protected readonly problem = signal('');
  private readonly address = computed(() => `/api/scans/${this.scan()}/findings/${encodeURIComponent(this.finding())}/ai`);

  protected look(): Promise<void> {
    return this.run(async () => this.question.set(await firstValueFrom(this.http.get<Question>(this.address(), { params: { kind: this.draft() ? 'DRAFT' : 'EXPLAIN' } }))));
  }

  protected send(q: Question): Promise<void> {
    return this.run(async () => {
      const seen = { digest: q.digest };
      if (this.draft()) {
        const fix = await firstValueFrom(this.http.post<Fix>(`${this.address()}/draft`, seen));
        await this.router.navigate(['/fixes', fix.id]);
      } else {
        this.answer.set(await firstValueFrom(this.http.post<{ model: string; text: string }>(`${this.address()}/explain`, seen)));
      }
    });
  }

  private async run(action: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.problem.set('');
    try {
      await action();
    } catch (e) {
      this.problem.set(explain(e));
    } finally {
      this.busy.set(false);
    }
  }
}
