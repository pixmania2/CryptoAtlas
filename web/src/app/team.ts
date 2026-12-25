import { DatePipe } from '@angular/common';
import { HttpClient, httpResource } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Hero } from './hero';
import { AccessToken, Account, Role } from './model';
import { AtlasState, explain } from './state';

const ROLES: { role: Role; name: string; may: string }[] = [
  { role: 'VIEWER', name: 'Viewer', may: 'sees everything and tries out plans, but changes nothing' },
  { role: 'EDITOR', name: 'Editor', may: 'also starts scans, tests fixes, and saves plans and assumptions' },
  { role: 'ADMIN', name: 'Administrator', may: 'also adds and removes applications and accounts' },
];

@Component({
  imports: [DatePipe, Hero],
  template: `
    @if (state.session(); as me) {
      <atlas-hero [field]="3">
        <h1>Team</h1>
        @if (me.team) {
          <p class="big">You are {{ me.name }}</p>
          <p class="lead">{{ roleName(me.role!) }}: {{ roles[at(me.role!)].may }}.</p>
          <button class="button out" type="button" (click)="run(leave)">Sign out</button>
        } @else {
          <p class="big">Only you, for now</p>
          <p class="lead">Without accounts, only this computer can use the atlas, and nobody has to sign in. The first account turns the login on.</p>
        }
      </atlas-hero>
      <div class="page">
        @if (problem()) {
          <p class="problem" role="alert">{{ problem() }}</p>
        }
        @if (done()) {
          <p class="good" role="status">{{ done() }}</p>
        }

        @if (state.may('ADMIN')) {
          <section aria-labelledby="accounts">
            <h2 id="accounts">{{ me.team ? 'Accounts' : 'Make the first account' }}</h2>
            <p class="quiet">{{ me.team ? 'Every action is written down with the name of whoever did it.' : 'It is yours, and it is an administrator. Then make one for everybody else.' }}</p>
            @if (accounts.hasValue() && accounts.value().length) {
              <div class="scroll panel" tabindex="0" role="region" aria-label="All accounts">
                <table>
                  <thead>
                    <tr><th scope="col">Name</th><th scope="col">Role</th><th scope="col">Since</th><th scope="col"><span class="hidden">Actions</span></th></tr>
                  </thead>
                  <tbody>
                    @for (a of accounts.value(); track a.id) {
                      <tr>
                        <th scope="row">{{ a.name }}</th>
                        <td>
                          <select class="input" [attr.aria-label]="'Role of ' + a.name" (change)="change(a, $any($event.target))">
                            @for (r of roles; track r.role) {
                              <option [value]="r.role" [selected]="r.role === a.role">{{ r.name }}</option>
                            }
                          </select>
                        </td>
                        <td class="number">{{ a.createdAt | date: 'd MMM y' }}</td>
                        <td class="right">
                          @if (a.name !== me.name) {
                            <button class="button plain" type="button" (click)="renewing.set(renewing() === a.id ? 0 : a.id)" [attr.aria-expanded]="renewing() === a.id">New password<span class="hidden"> for {{ a.name }}</span></button>
                          }
                          <button class="button plain" type="button" (click)="leaving.set(a)">Remove<span class="hidden"> {{ a.name }}</span></button>
                        </td>
                      </tr>
                      @if (renewing() === a.id) {
                        <tr>
                          <td colspan="4">
                            <form (submit)="renew($event, a, renewed)">
                              <label class="field">New password for {{ a.name }}<input #renewed type="password" required minlength="12" maxlength="200" autocomplete="new-password" /></label>
                              <button class="button primary" type="submit">Set it</button>
                              <p class="quiet">This ends every session of {{ a.name }}.</p>
                            </form>
                          </td>
                        </tr>
                      }
                    }
                  </tbody>
                </table>
              </div>
            }
            @if (leaving(); as a) {
              <div class="panel sure" role="alertdialog" aria-labelledby="sure-title">
                <p id="sure-title"><b>Remove {{ a.name }}?</b> {{ last() ? 'This is the last account, so the login is turned off, and only this computer can use the atlas.' : 'What they did stays in the log.' }}</p>
                <button class="button plain" type="button" (click)="leaving.set(null)">Keep it</button>
                <button class="button primary" type="button" (click)="remove(a)">Remove</button>
              </div>
            }
            <form class="panel" (submit)="add($event, name, password, role.value, me.team)">
              <label class="field">Name<input #name required maxlength="60" autocomplete="off" autocapitalize="off" spellcheck="false" /></label>
              <label class="field">Password, at least 12 characters<input #password type="password" required minlength="12" maxlength="200" autocomplete="new-password" /></label>
              <label class="field" [hidden]="!me.team">
                Role
                <select #role>
                  @for (r of roles; track r.role) {
                    <option [value]="r.role">{{ r.name }}</option>
                  }
                </select>
              </label>
              <button class="button primary" type="submit" [disabled]="busy()">{{ me.team ? 'Add the account' : 'Turn the login on' }}</button>
            </form>
            <ul class="quiet">
              @for (r of roles; track r.role) {
                <li><b>{{ r.name }}</b> {{ r.may }}</li>
              }
            </ul>
          </section>
        }

        @if (me.team) {
          <section aria-labelledby="own">
            <h2 id="own">Your password</h2>
            <form class="panel" (submit)="password($event, old, fresh)">
              <label class="field">Password now<input #old type="password" required autocomplete="current-password" /></label>
              <label class="field">New password, at least 12 characters<input #fresh type="password" required minlength="12" maxlength="200" autocomplete="new-password" /></label>
              <button class="button primary" type="submit" [disabled]="busy()">Change it</button>
            </form>
          </section>

          <section aria-labelledby="tokens">
            <h2 id="tokens">Access tokens</h2>
            <p class="quiet">A token lets a program, such as an AI assistant, read the atlas in your name. It can never change anything.</p>
            @if (made()) {
              <div class="panel made">
                <p><b>Copy the token now. It is not shown again.</b></p>
                <code tabindex="0">{{ made() }}</code>
              </div>
            }
            @if (tokens.hasValue() && tokens.value().length) {
              <ul class="panel tokens" aria-label="Access tokens">
                @for (t of tokens.value(); track t.id) {
                  <li>
                    <b>{{ t.name }}</b>
                    <span class="quiet">{{ t.usedAt ? 'Last used ' : 'Never used. Made ' }}{{ t.usedAt ?? t.createdAt | date: 'd MMM y, HH:mm' }}</span>
                    <button class="button plain" type="button" (click)="drop(t)">Remove<span class="hidden"> {{ t.name }}</span></button>
                  </li>
                }
              </ul>
            }
            <form class="panel" (submit)="token($event, label)">
              <label class="field">What is it for?<input #label required maxlength="60" autocomplete="off" placeholder="My assistant" /></label>
              <button class="button primary" type="submit" [disabled]="busy()">Make a token</button>
            </form>
          </section>
        }
      </div>
    }
  `,
  styles: `
    atlas-hero {
      min-height: 0;
    }
    .out {
      justify-self: start;
    }
    section {
      display: grid;
      gap: 12px;
    }
    h2 {
      font: 800 22px/1.15 var(--display);
      letter-spacing: -0.02em;
    }
    form {
      display: flex;
      flex-wrap: wrap;
      align-items: end;
      gap: 14px;
    }
    form.panel,
    .sure,
    .made {
      padding: 18px;
    }
    form .field {
      flex: 1 1 200px;
      max-width: 340px;
    }
    .sure {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 12px;
    }
    .made {
      display: grid;
      gap: 8px;
    }
    .made code {
      overflow-wrap: anywhere;
      user-select: all;
    }
    .good {
      padding: 10px 14px;
      border-radius: var(--radius);
      background: var(--ok-soft);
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
    }
    tbody tr:last-child > * {
      border-bottom: 0;
    }
    td.right {
      text-align: right;
      white-space: nowrap;
    }
    ul {
      margin: 0;
      padding-left: 18px;
    }
    .tokens {
      padding: 4px 18px;
      list-style: none;
    }
    .tokens li {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px 18px;
      padding: 7px 0;
    }
    .tokens .button {
      margin-left: auto;
    }
  `,
})
export class TeamPage {
  private readonly http = inject(HttpClient);
  protected readonly state = inject(AtlasState);
  protected readonly roles = ROLES;
  protected readonly accounts = httpResource<Account[]>(() => (this.state.may('ADMIN') ? '/api/accounts' : undefined));
  protected readonly tokens = httpResource<AccessToken[]>(() => (this.state.session()?.team ? '/api/tokens' : undefined));
  protected readonly last = computed(() => this.accounts.hasValue() && this.accounts.value().length === 1);
  protected readonly busy = signal(false);
  protected readonly problem = signal('');
  protected readonly done = signal('');
  protected readonly made = signal('');
  protected readonly renewing = signal(0);
  protected readonly leaving = signal<Account | null>(null);
  protected readonly leave = () => this.state.signOut();

  protected at(role: Role): number {
    return ROLES.findIndex((r) => r.role === role);
  }

  protected roleName(role: Role): string {
    return ROLES[this.at(role)].name;
  }

  protected add(event: Event, name: HTMLInputElement, password: HTMLInputElement, role: string, team: boolean): Promise<void> {
    event.preventDefault();
    return this.run(async () => {
      await this.send('post', '/api/accounts', { name: name.value, password: password.value, role: team ? role : 'ADMIN' });
      this.done.set(team ? `${name.value} can sign in now. Tell them the password yourself.` : 'The login is on, and you are signed in.');
      name.value = password.value = '';
    });
  }

  protected change(account: Account, field: HTMLSelectElement): Promise<void> {
    return this.run(async () => {
      try {
        await this.send('put', `/api/accounts/${account.id}`, { role: field.value });
        this.done.set(`${account.name} is now ${field.value === 'VIEWER' ? 'a' : 'an'} ${this.roleName(field.value as Role).toLowerCase()}.`);
      } catch (e) {
        field.value = account.role;
        throw e;
      }
    });
  }

  protected renew(event: Event, account: Account, password: HTMLInputElement): Promise<void> {
    event.preventDefault();
    return this.run(async () => {
      await this.send('put', `/api/accounts/${account.id}`, { password: password.value });
      this.renewing.set(0);
      this.done.set(`${account.name} has a new password. Tell it to them yourself.`);
    });
  }

  protected remove(account: Account): Promise<void> {
    this.leaving.set(null);
    return this.run(() => this.send('delete', `/api/accounts/${account.id}`));
  }

  protected password(event: Event, old: HTMLInputElement, fresh: HTMLInputElement): Promise<void> {
    event.preventDefault();
    return this.run(async () => {
      await this.send('put', '/api/session/password', { old: old.value, fresh: fresh.value });
      old.value = fresh.value = '';
      this.done.set('Your password is changed. Other browsers you were signed in on have to sign in again.');
    });
  }

  protected token(event: Event, label: HTMLInputElement): Promise<void> {
    event.preventDefault();
    return this.run(async () => {
      const { token } = await firstValueFrom(this.http.post<{ token: string }>('/api/tokens', { name: label.value }));
      this.made.set(token);
      label.value = '';
    });
  }

  protected drop(token: AccessToken): Promise<void> {
    return this.run(() => this.send('delete', `/api/tokens/${token.id}`));
  }

  /** Does one thing, says what went wrong, and reads everything again, because a change can concern the person who made it. */
  protected async run(action: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.problem.set('');
    this.done.set('');
    this.made.set('');
    try {
      await action();
    } catch (e) {
      this.problem.set(explain(e));
    } finally {
      this.busy.set(false);
      this.state.look();
      this.accounts.reload();
      this.tokens.reload();
    }
  }

  private async send(method: 'post' | 'put' | 'delete', address: string, body?: object): Promise<void> {
    await firstValueFrom(this.http.request(method, address, { body }));
  }
}
