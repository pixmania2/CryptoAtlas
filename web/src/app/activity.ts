import { DatePipe } from '@angular/common';
import { httpResource } from '@angular/common/http';
import { Component } from '@angular/core';
import { Hero } from './hero';
import { AuditEntry } from './model';

@Component({
  imports: [DatePipe, Hero],
  template: `
    <atlas-hero [field]="4">
      <h1>Activity</h1>
      <p class="big">Everything that was done here</p>
      <p class="lead">Newest first. Entries are never changed or removed.</p>
    </atlas-hero>
    <div class="page">
      @if (entries.hasValue() && entries.value().length) {
        <div class="scroll panel" tabindex="0" role="region" aria-label="Activities">
          <table>
            <thead>
              <tr><th scope="col">When</th><th scope="col">Who</th><th scope="col">What</th><th scope="col">Application</th><th scope="col">Details</th></tr>
            </thead>
            <tbody>
              @for (e of entries.value(); track $index) {
                <tr>
                  <td class="number">{{ e.at | date: 'd MMM y, HH:mm:ss' }}</td>
                  <td>{{ e.who || '–' }}</td>
                  <td><span class="what" [class]="kind(e.action)">{{ e.action }}</span></td>
                  <td>{{ e.subject }}</td>
                  <td class="quiet">{{ e.detail }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      } @else if (entries.hasValue()) {
        <p>Nothing has happened yet.</p>
      }
    </div>
  `,
  styles: `
    atlas-hero {
      min-height: 0;
    }
    .what {
      display: inline-block;
      padding: 1px 10px;
      border-radius: 99px;
      background: var(--sunk);
      font-weight: 500;
      white-space: nowrap;
    }
    .done {
      background: var(--ok-soft);
    }
    .bad {
      background: var(--weak-soft);
    }
    .new {
      background: var(--unknown-soft);
    }
    table {
      width: 100%;
      border-collapse: collapse;
    }
    th,
    td {
      padding: 8px 14px;
      border-bottom: 1px solid var(--line);
      text-align: left;
      vertical-align: top;
    }
    tr:last-child td {
      border-bottom: 0;
    }
    td:first-child {
      white-space: nowrap;
    }
    td:last-child {
      overflow-wrap: anywhere;
    }
  `,
})
export class Activity {
  protected readonly entries = httpResource<AuditEntry[]>(() => '/api/audit');

  protected kind(action: string): string {
    return /failed|removed|cancelled|could not/.test(action) ? 'bad' : /finished|tested|created/.test(action) ? 'done' : /added|requested|saved/.test(action) ? 'new' : '';
  }
}
