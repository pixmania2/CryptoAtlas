import { DatePipe } from '@angular/common';
import { httpResource } from '@angular/common/http';
import { Component } from '@angular/core';
import { AuditEntry } from './model';

@Component({
  imports: [DatePipe],
  template: `
    <div class="page">
      <header>
        <h1>Activity</h1>
        <p class="quiet">What was done here, newest first. Entries are never changed or removed.</p>
      </header>
      @if (entries.hasValue() && entries.value().length) {
        <table class="panel">
          <thead>
            <tr><th scope="col">When</th><th scope="col">What</th><th scope="col">Application</th><th scope="col">Details</th></tr>
          </thead>
          <tbody>
            @for (e of entries.value(); track $index) {
              <tr>
                <td class="number">{{ e.at | date: 'd MMM y, HH:mm:ss' }}</td>
                <td>{{ e.action }}</td>
                <td>{{ e.subject }}</td>
                <td class="quiet">{{ e.detail }}</td>
              </tr>
            }
          </tbody>
        </table>
      } @else if (entries.hasValue()) {
        <p>Nothing has happened yet.</p>
      }
    </div>
  `,
  styles: `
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
}
