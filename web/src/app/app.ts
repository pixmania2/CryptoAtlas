import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AtlasState } from './state';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  template: `
    <nav aria-label="Main">
      <a class="skip" href="#content" (click)="skip($event, content)">Skip to content</a>
      <a class="brand" routerLink="/">Crypto Atlas</a>
      <a routerLink="/" routerLinkActive="here" [routerLinkActiveOptions]="{ exact: true }" ariaCurrentWhenActive="page">Applications</a>
      @if (state.current(); as app) {
        <a [routerLink]="['/applications', app.id, 'results']" routerLinkActive="here" ariaCurrentWhenActive="page">Results</a>
      }
      <a routerLink="/map" routerLinkActive="here" ariaCurrentWhenActive="page">Map</a>
      @if (state.current(); as app) {
        <a [routerLink]="['/applications', app.id, 'inventory']" routerLinkActive="here" ariaCurrentWhenActive="page">Inventory</a>
        <a [routerLink]="['/applications', app.id, 'exposure']" routerLinkActive="here" ariaCurrentWhenActive="page">Exposure</a>
        <a [routerLink]="['/applications', app.id, 'planner']" routerLinkActive="here" ariaCurrentWhenActive="page">Planner</a>
        <a [routerLink]="['/applications', app.id, 'fixes']" routerLinkActive="here" ariaCurrentWhenActive="page">Fix lab</a>
        <a [routerLink]="['/applications', app.id, 'coverage']" routerLinkActive="here" ariaCurrentWhenActive="page">Coverage</a>
      }
      <a routerLink="/activity" routerLinkActive="here" ariaCurrentWhenActive="page">Activity</a>
    </nav>
    <main #content id="content" tabindex="0">
      @if (state.unreachable()) {
        <p class="problem gone" role="alert">The Crypto Atlas server does not answer. Start it again and this page will carry on.</p>
      }
      <router-outlet />
    </main>
  `,
  styles: `
    :host {
      display: grid;
      grid-template-columns: 184px minmax(0, 1fr);
      height: 100%;
    }
    nav {
      display: flex;
      flex-direction: column;
      gap: 2px;
      padding: 24px 12px;
      border-right: 1px solid var(--line);
    }
    nav a {
      padding: 7px 12px;
      border-radius: var(--radius);
      color: var(--quiet);
      font-weight: 500;
      text-decoration: none;
    }
    nav a:hover {
      color: var(--ink);
    }
    nav a.here {
      background: var(--sunk);
      color: var(--ink);
    }
    nav a.brand {
      margin-bottom: 18px;
      color: var(--ink);
      font-size: 17px;
      font-weight: 600;
    }
    main {
      min-width: 0;
      overflow: auto;
      outline: none;
    }
    .gone {
      margin: 20px 32px 0;
    }
    nav a.skip {
      position: absolute;
      left: 12px;
      top: -60px;
      z-index: 10;
      padding: 8px 12px;
      background: var(--ink);
      color: var(--surface);
    }
    nav a.skip:focus {
      top: 8px;
    }
    @media (max-width: 760px) {
      :host {
        grid-template: auto minmax(0, 1fr) / minmax(0, 1fr);
      }
      nav {
        flex-direction: row;
        padding: 8px;
        overflow-x: auto;
        border-right: 0;
        border-bottom: 1px solid var(--line);
      }
      nav a.brand {
        margin: 0;
        font-size: 14px;
        white-space: nowrap;
      }
    }
  `,
})
export class App {
  protected readonly state = inject(AtlasState);

  protected skip(event: Event, content: HTMLElement): void {
    event.preventDefault();
    content.focus();
  }
}
