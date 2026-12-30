import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';
import { ApiService, AssistantEvent, AssistantTurn } from '../core/api.service';
import { catalogueDateLabel } from '../core/catalogue-time';

@Component({
  imports: [FormsModule],
  template: `
    <section class="container page">
      <div class="section-heading"><h1>Assistant du catalogue<span class="red">.</span></h1></div>
      <p>Cherchez par nom, catégorie, ville, date ou prix. Vous pouvez préciser ensuite « Et parmi ceux-là, lesquels commencent après 18 h ? ».</p>
      <form class="search-bar" (ngSubmit)="search()">
        <span aria-hidden="true">⌕</span>
        <label for="assistant-query" class="sr-only">Votre recherche d’événement</label>
        <input type="search" id="assistant-query" name="q" [(ngModel)]="query" maxlength="250"
          placeholder="Je cherche…" autocomplete="off">
        <button class="button" type="submit" [disabled]="loading()">Chercher</button>
      </form>
      @if (loading()) {
        <p class="loading-state" role="status">Consultation du catalogue…</p>
      }
      @if (error()) {
        <p class="notice notice-error" role="alert">{{ error() }}</p>
      }
      @if (!loading() && message()) {
        <p class="notice" role="status">{{ message() }}</p>
      }
      @if (criteria(); as filters) {
        <p aria-label="Critères appliqués">
          @if (filters.category) { {{ filters.category }} · }
          @if (filters.city) { {{ filters.city }} · }
          @if (filters.from && filters.to) { Du {{ filters.from }} au {{ filters.to }} · }
          @if (filters.priceBelowMad != null) { Moins de {{ filters.priceBelowMad }} DH · }
          @if (filters.startsAfter) { Après {{ filters.startsAfter.slice(0, 5) }} · }
          Heure du Maroc
        </p>
      }
      @if (detail(); as event) {
        <section class="empty-state" aria-labelledby="assistant-event-title">
          <p>Fiche de l’événement</p>
          <h2 id="assistant-event-title">{{ event.name }}</h2>
          @if (event.category) { <p>{{ event.category }}</p> }
          @if (event.startsAtLocal) { <p><time [attr.datetime]="event.startsAt">{{ formatDate(event.startsAtLocal) }}</time> (heure du Maroc)</p> }
          @if (event.venue || event.city) { <p>{{ event.venue }}{{ event.venue && event.city ? ', ' : '' }}{{ event.city }}</p> }
          @if (event.priceMad !== null) { <p>À partir de {{ event.priceMad }} MAD</p> }
          <p>{{ availability[event.availability] }}</p>
          <button class="button button-outline button-small" type="button" (click)="detail.set(null)">Fermer la fiche</button>
        </section>
      }
      @if (events().length) {
        <div class="results-heading"><h2>Événements trouvés</h2></div>
        <div class="bookings-list">
          @for (event of events(); track event.id) {
            <article class="booking-row">
              <div class="booking-main">
                <h3>{{ event.name }}</h3>
                @if (event.startsAtLocal) { <p><time [attr.datetime]="event.startsAt">{{ formatDate(event.startsAtLocal) }}</time> (heure du Maroc)</p> }
                @if (event.venue || event.city) { <p>{{ event.venue }}{{ event.venue && event.city ? ', ' : '' }}{{ event.city }}</p> }
                @if (event.priceMad !== null) { <p>À partir de {{ event.priceMad }} MAD</p> }
              </div>
              <button class="button button-outline button-small" type="button" [disabled]="loading()"
                [attr.aria-label]="'Voir la fiche de ' + event.name" (click)="open(event.id)">Voir la fiche</button>
            </article>
          }
        </div>
      }
    </section>
  `
})
export class AssistantComponent {
  private readonly api = inject(ApiService);
  private readonly destroy = inject(DestroyRef);
  private conversationId: string | null = null;
  query = '';
  readonly events = signal<AssistantEvent[]>([]);
  readonly detail = signal<AssistantEvent | null>(null);
  readonly loading = signal(false);
  readonly message = signal('');
  readonly criteria = signal<AssistantTurn['criteria']>(null);
  readonly error = signal('');
  readonly availability: Record<AssistantEvent['availability'], string> = {
    AVAILABLE: 'Places disponibles',
    SOLD_OUT: 'Événement complet',
    UNAVAILABLE: 'Réservation indisponible'
  };

  search(): void {
    this.loading.set(true);
    this.error.set('');
    this.detail.set(null);
    this.events.set([]);
    this.message.set('');
    this.api.assistantTurn(this.query.trim(), this.conversationId).pipe(
      takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))
    ).subscribe({
      next: response => {
        this.conversationId = response.conversationId;
        this.events.set(response.events);
        this.message.set(response.message);
        this.criteria.set(response.criteria);
      },
      error: error => this.showError(error)
    });
  }

  readonly formatDate = catalogueDateLabel;

  open(id: number): void {
    this.loading.set(true);
    this.error.set('');
    this.detail.set(null);
    this.api.assistantEvent(id).pipe(
      takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))
    ).subscribe({
      next: event => this.detail.set(event),
      error: error => {
        if (error instanceof HttpErrorResponse && error.status === 404) {
          this.events.update(events => events.filter(event => event.id !== id));
          this.error.set('Cet événement public est introuvable.');
        } else {
          this.showError(error);
        }
      }
    });
  }

  private showError(error: unknown): void {
    this.error.set(error instanceof HttpErrorResponse && error.status === 400
      ? 'Limitez la recherche à 250 caractères.'
      : 'Le catalogue est momentanément indisponible. Réessayez dans quelques instants.');
  }
}
