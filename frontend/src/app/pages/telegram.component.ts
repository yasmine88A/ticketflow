import { DatePipe } from '@angular/common';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { errorMessage } from '../core/api.service';

interface LinkStatus { linked: boolean; demo: boolean; }
interface LinkCode { value: string; expiresAt: string; }

@Component({
  imports: [DatePipe, RouterLink],
  template: `<section class="container page">
    <a class="text-link" routerLink="/mes-reservations" i18n>← Mes réservations</a>
    <h1>Telegram<span class="red">.</span></h1>
    <p i18n>Consultez vos réservations en lecture seule dans une conversation privée avec le bot TicketFlow.</p>
    @if (status()?.demo) { <p class="notice" i18n>Mode démo · Les réponses sont simulées localement.</p> }
    @if (problem()) { <p class="notice notice-error" role="alert">{{ problem() }}</p> }
    @if (status(); as current) {
      <p role="status">{{ current.linked ? 'Votre compte est lié.' : 'Votre compte n’est pas lié.' }}</p>
      <div class="actions">
        <button class="button" [disabled]="busy()" (click)="generate()" i18n>Générer un code</button>
        <button class="button button-outline" [disabled]="busy()" (click)="refresh()" i18n>Vérifier la liaison</button>
        @if (current.linked || code()) {
          <button class="button button-outline" [disabled]="busy()" (click)="revoke()" i18n>Révoquer la liaison et le code</button>
        }
      </div>
      @if (code(); as generated) {
        <p>Envoyez cette commande au bot TicketFlow avant {{ generated.expiresAt | date:'shortTime' }}.</p>
        <p><code class="link-code">/start {{ generated.value }}</code></p>
        <p i18n>Ce code est à usage unique. Gardez-le privé.</p>
      }
    }
  </section>`,
  styles: [`.actions { display: flex; flex-wrap: wrap; gap: .75rem; } .link-code { overflow-wrap: anywhere; user-select: all; }`]
})
export class TelegramComponent {
  private readonly http = inject(HttpClient);
  private readonly endpoint = '/api/v1/me/telegram';
  readonly status = signal<LinkStatus | null>(null);
  readonly code = signal<LinkCode | null>(null);
  readonly busy = signal(false);
  readonly problem = signal('');

  constructor() { void this.refresh(); }

  refresh() {
    return this.perform(async () => {
      const current = await firstValueFrom(this.http.get<LinkStatus>(this.endpoint));
      this.status.set(current);
      if (current.linked) this.code.set(null);
    });
  }

  generate() {
    return this.perform(async () => {
      this.code.set(await firstValueFrom(this.http.post<LinkCode>(this.endpoint + '/link-code', null)));
    });
  }

  revoke() {
    return this.perform(async () => {
      await firstValueFrom(this.http.delete<void>(this.endpoint));
      this.code.set(null);
      this.status.update(current => current && { ...current, linked: false });
    });
  }

  private async perform(action: () => Promise<void>) {
    this.busy.set(true);
    this.problem.set('');
    try { await action(); }
    catch (error) {
      this.problem.set(error instanceof HttpErrorResponse && error.status === 404
        ? 'La liaison Telegram est désactivée sur cette instance.' : errorMessage(error));
    } finally { this.busy.set(false); }
  }
}
