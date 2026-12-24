import { HttpClient, HttpErrorResponse, httpResource } from '@angular/common/http';
import { Injectable, computed, effect, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Application, Scan, ScanOptions } from './model';

const REMEMBERED = 'atlas.application';

/** The applications and the scans that are running, shared by every page. */
@Injectable({ providedIn: 'root' })
export class AtlasState {
  private readonly http = inject(HttpClient);
  private readonly list = httpResource<Application[]>(() => '/api/applications');
  private readonly chosen = signal<number | null>(Number(localStorage.getItem(REMEMBERED)) || null);

  readonly applications = computed(() => (this.list.hasValue() ? this.list.value() : []));
  readonly loaded = computed(() => this.list.hasValue());
  readonly unreachable = computed(() => this.list.status() === 'error');
  /** The application last looked at, or the first one. */
  readonly current = computed(() => {
    const all = this.applications();
    return all.find((a) => a.id === this.chosen()) ?? all.find((a) => a.latest) ?? all[0] ?? null;
  });

  constructor() {
    effect((onCleanup) => {
      const busy = this.applications().some((a) => a.current && isActive(a.current));
      // The slow pace notices scans that were started in another tab, or a server that is back.
      const timer = setInterval(() => this.list.reload(), busy ? 700 : 15000);
      onCleanup(() => clearInterval(timer));
    });
  }

  choose(id: number): void {
    this.chosen.set(id);
    localStorage.setItem(REMEMBERED, String(id));
  }

  async add(folder: string, name: string): Promise<Application> {
    const added = await firstValueFrom(this.http.post<Application>('/api/applications', { folder, name }));
    this.choose(added.id);
    this.list.reload();
    return added;
  }

  async remove(id: number): Promise<void> {
    await firstValueFrom(this.http.delete(`/api/applications/${id}`));
    this.list.reload();
  }

  async scan(id: number, options: ScanOptions): Promise<void> {
    await firstValueFrom(this.http.post(`/api/applications/${id}/scans`, options));
    this.list.reload();
  }

  async cancel(scan: Scan): Promise<void> {
    await firstValueFrom(this.http.post(`/api/scans/${scan.id}/cancel`, null));
    this.list.reload();
  }
}

export function isActive(scan: Scan): boolean {
  return scan.status === 'QUEUED' || scan.status === 'RUNNING';
}

/** The server's own explanation when it gave one. */
export function explain(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    return error.status === 0
      ? 'The Crypto Atlas server does not answer. Check that it is still running.'
      : (error.error?.detail ?? `The server answered with error ${error.status}.`);
  }
  return String(error);
}
