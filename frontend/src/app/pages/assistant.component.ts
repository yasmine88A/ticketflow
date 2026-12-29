import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { finalize } from 'rxjs';
import { ApiService, AssistantEvent } from '../core/api.service';

@Component({
  imports: [DatePipe, FormsModule],
  template: `
    <section class="container page">
      <div class="section-heading"><h1>Assistant du catalogue<span class="red">.</span></h1></div>
      <p>Saisissez un nom d’événement ou formulez une demande simple, par exemple « Je cherche Atelier ».</p>
      <form class="search-bar" (ngSubmit)="search()">
        <span aria-hidden="true">⌕</span>
        <label for="assistant-query" class="sr-only">Votre recherche d’événement</label>
        <input type="search" id="assistant-query" name="q" [(ngModel)]="query" maxlength="100"
          placeholder="Je cherche…" autocomplete="off">
        <button class="button" type="submit" [disabled]="loading()">Chercher</button>
      </form>
      @if (loading()) {
        <p class="loading-state" role="status">Consultation du catalogue…</p>
      }
      @if (error()) {
        <p class="notice notice-error" role="alert">{{ error() }}</p>
      }
      @if (searched() && !events().length && !loading() && !error()) {
        <p class="notice" role="status">Aucun événement publié ne correspond. Essayez un autre nom.</p>
      }
      @if (detail(); as event) {
        <section class="empty-state" aria-labelledby="assistant-event-title">
          <p>Fiche de l’événement</p>
          <h2 id="assistant-event-title">{{ event.name }}</h2>
          @if (event.category) { <p>{{ event.category }}</p> }
          @if (event.startsAt) { <p>{{ event.startsAt | date:'medium' }}</p> }
          @if (event.venue) { <p>{{ event.venue }}</p> }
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
                @if (event.startsAt) { <p>{{ event.startsAt | date:'mediumDate' }}</p> }
                @if (event.venue) { <p>{{ event.venue }}</p> }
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
  query = '';
  readonly events = signal<AssistantEvent[]>([]);
  readonly detail = signal<AssistantEvent | null>(null);
  readonly loading = signal(false);
  readonly searched = signal(false);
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
    this.api.assistantSearch(this.query.trim()).pipe(
      takeUntilDestroyed(this.destroy), finalize(() => this.loading.set(false))
    ).subscribe({
      next: events => {
        this.events.set(events);
        this.searched.set(true);
      },
      error: error => this.showError(error)
    });
  }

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
      ? 'Limitez la recherche à 100 caractères.'
      : 'Le catalogue est momentanément indisponible. Réessayez dans quelques instants.');
  }
}
