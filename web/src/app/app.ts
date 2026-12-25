import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { SignIn } from './sign-in';
import { AtlasState } from './state';

@Component({
  selector: 'app-root',
  imports: [RouterLink, RouterLinkActive, RouterOutlet, SignIn],
  template: `
    <nav aria-label="Main">
      <a class="skip" href="#content" (click)="skip($event, content)">Skip to content</a>
      <a class="brand" routerLink="/">Crypto <br />Atlas</a>
      @if (state.session()?.role) {
        <a routerLink="/" routerLinkActive="here" [routerLinkActiveOptions]="{ exact: true }" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M2 2h5v5H2zM9 2h5v5H9zM2 9h5v5H2zM9 9h5v5H9z" /></svg>Applications</a>
        @if (state.current(); as app) {
          <a [routerLink]="['/applications', app.id, 'results']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 1.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13M1.5 8h13M8 1.5c-4.5 4-4.5 9 0 13M8 1.5c4.5 4 4.5 9 0 13" /></svg>Results</a>
        }
        <a routerLink="/map" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M4 4.5 12 3M4 4.5 6.5 12.5M12 3 6.5 12.5M4 2.7a1.8 1.8 0 1 0 0 3.6 1.8 1.8 0 0 0 0-3.6M12 1.2a1.8 1.8 0 1 0 0 3.6 1.8 1.8 0 0 0 0-3.6M6.5 10.7a1.8 1.8 0 1 0 0 3.6 1.8 1.8 0 0 0 0-3.6" /></svg>Map</a>
        @if (state.current(); as app) {
          <a [routerLink]="['/applications', app.id, 'inventory']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M2 3h2M2 8h2M2 13h2M6.5 3H14M6.5 8H14M6.5 13H14" /></svg>Inventory</a>
          <a [routerLink]="['/applications', app.id, 'exposure']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M8 1.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13M8 4.5V8l2.6 1.8" /></svg>Exposure</a>
          <a [routerLink]="['/applications', app.id, 'planner']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M1.5 3H5v3.3h3.5v3.4H12V13h2.5" /></svg>Planner</a>
          <a [routerLink]="['/applications', app.id, 'fixes']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M6 1.5h4M7 1.5V6l-4.3 7.2c-.3.7 0 1.3.8 1.3h9c.8 0 1.1-.6.8-1.3L9 6V1.5M4.8 10h6.4" /></svg>Fix lab</a>
          <a [routerLink]="['/applications', app.id, 'history']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M2 14h12M3.500 11.500v-3M8 11.500v-6M12.500 11.500v-9" /></svg>History</a>
          <a [routerLink]="['/applications', app.id, 'coverage']" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M1.2 8C3 4.8 5.3 3.3 8 3.3S13 4.8 14.8 8C13 11.2 10.7 12.7 8 12.700S3 11.2 1.2 8M8 6a2 2 0 1 0 0 4 2 2 0 0 0 0-4" /></svg>Coverage</a>
        }
        <a routerLink="/activity" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M1.5 8H4.5L6.5 3l3 10 2-5h3" /></svg>Activity</a>
        <a routerLink="/team" routerLinkActive="here" ariaCurrentWhenActive="page"><svg viewBox="0 0 16 16" aria-hidden="true"><path d="M6 2.500a2.500 2.500 0 1 0 0 5 2.500 2.500 0 0 0 0-5M1.500 13.500c0-2.500 2-4 4.500-4s4.500 1.500 4.500 4M10.500 2.700a2.500 2.500 0 0 1 0 4.600M12.500 10c1.300.6 2 1.800 2 3.500" /></svg>Team</a>
      }
    </nav>
    <main #content id="content" tabindex="0">
      @if (state.unreachable()) {
        <p class="problem gone" role="alert">The Crypto Atlas server does not answer. Start it again and this page will carry on.</p>
      }
      @if (state.outside()) {
        <atlas-sign-in />
      } @else if (state.session()) {
        <router-outlet />
      }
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
      background: var(--frame);
    }
    nav a {
      display: flex;
      align-items: center;
      gap: 10px;
      padding: 8px 12px;
      border-radius: var(--radius);
      color: color-mix(in srgb, var(--on-frame) 78%, var(--frame));
      font-weight: 500;
      text-decoration: none;
    }
    nav a:hover {
      color: var(--on-frame);
    }
    nav a.here {
      background: var(--spot);
      color: var(--on-spot);
      font-weight: 600;
    }
    nav svg {
      flex: none;
      width: 16px;
      height: 16px;
      fill: none;
      stroke: currentColor;
      stroke-width: 1.6;
      stroke-linejoin: round;
      stroke-linecap: round;
    }
    nav a:hover svg {
      transform: rotate(-10deg) scale(1.18);
    }
    nav svg {
      transition: transform 0.25s cubic-bezier(0.3, 1.8, 0.5, 1);
    }
    nav a.brand {
      display: block;
      margin-bottom: 20px;
      color: var(--on-frame);
      font: 800 30px/0.9 var(--display);
      letter-spacing: -0.04em;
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
      background: var(--spot);
      color: var(--on-spot);
    }
    nav a:focus-visible {
      outline-color: var(--spot);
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
        align-items: center;
        padding: 8px;
        overflow-x: auto;
      }
      nav a.brand {
        margin: 0;
        font-size: 16px;
        line-height: 1.6;
        white-space: nowrap;
      }
      nav a.brand br,
      nav svg {
        display: none;
      }
      nav a {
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
