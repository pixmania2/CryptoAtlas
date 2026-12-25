import { Component, inject, signal } from '@angular/core';
import { Hero } from './hero';
import { AtlasState, explain } from './state';

@Component({
  selector: 'atlas-sign-in',
  imports: [Hero],
  template: `
    <atlas-hero [field]="3">
      <h1>Sign in</h1>
      <p class="big">This atlas belongs to a team</p>
      <p class="lead">Use the account that an administrator made for you.</p>
      <form (submit)="signIn($event, name.value, password)">
        <label class="field">Name<input #name name="username" required autocomplete="username" autocapitalize="off" spellcheck="false" /></label>
        <label class="field">Password<input #password name="password" type="password" required autocomplete="current-password" /></label>
        <button class="button primary" type="submit" [disabled]="busy()">Sign in</button>
        @if (problem()) {
          <p class="problem" role="alert">{{ problem() }}</p>
        }
      </form>
    </atlas-hero>
  `,
  styles: `
    :host,
    atlas-hero {
      min-height: 100%;
    }
    :host {
      display: grid;
    }
    form {
      display: grid;
      gap: 14px;
      width: min(340px, 100%);
      margin-top: 18px;
    }
    .button {
      justify-self: start;
    }
  `,
})
export class SignIn {
  private readonly state = inject(AtlasState);
  protected readonly busy = signal(false);
  protected readonly problem = signal('');

  protected async signIn(event: Event, name: string, password: HTMLInputElement): Promise<void> {
    event.preventDefault();
    this.busy.set(true);
    this.problem.set('');
    try {
      await this.state.signIn(name, password.value);
    } catch (e) {
      this.problem.set(explain(e));
      password.select();
    } finally {
      this.busy.set(false);
    }
  }
}
