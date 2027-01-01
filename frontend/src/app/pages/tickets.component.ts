import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { catchError, map, of, Subject, switchMap, tap } from 'rxjs';
import { ApiService, errorMessage, Ticket } from '../core/api.service';
import { formatEventDate } from '../core/event-date';

@Component({
  imports: [RouterLink],
  template: `
    <section class="container page">
      <div class="section-heading"><h1>Mes billets<span class="red">.</span></h1>
        <a class="text-link" routerLink="/mes-reservations" i18n>Mes réservations ↗</a>
      </div>
      @if (bookingId() !== null) { <p>Réservation n° {{ bookingId() }}</p> }
      @if (loading()) {
        <p role="status" i18n>Chargement de vos billets…</p>
      } @else if (error()) {
        <p class="notice notice-error" role="alert">{{ error() }}</p>
        <button class="button button-outline button-small" type="button" (click)="load()" i18n>Réessayer</button>
      } @else if (!tickets().length) {
        <p class="notice" role="status" i18n>Aucun billet disponible.</p>
      } @else {
        <div class="bookings-list">
          @for (ticket of tickets(); track ticket.code) {
            <article class="booking-row">
              <span class="booking-icon" aria-hidden="true">↗</span>
              <div class="booking-main">
                <span class="eyebrow">RÉSERVATION N° {{ ticket.bookingId }} · PLACE {{ ticket.ordinal }}</span>
                <h2>{{ ticket.eventName }}</h2>
                <p>{{ ticket.tierLabel }} · {{ ticket.status === 'INVALIDATED' ? 'Billet invalidé' : 'Billet actif' }}</p>
                @if (ticket.eventStartsAt) { <p>{{ eventDate(ticket.eventStartsAt) }}</p> }
                @if (ticket.venue) { <p>{{ ticket.venue }}</p> }
                <p>Code du billet <code class="ticket-code">{{ ticket.code }}</code></p>
              </div>
            </article>
          }
        </div>
      }
    </section>
  `
})
export class TicketsComponent {
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly refresh = new Subject<number | null>();
  readonly bookingId = signal<number | null>(null);
  readonly loading = signal(true);
  readonly eventDate = formatEventDate;
  readonly tickets = signal<Ticket[]>([]);
  readonly error = signal('');

  constructor() {
    this.refresh.pipe(switchMap(id => {
      this.loading.set(true);
      this.error.set('');
      if (id !== null && (!Number.isSafeInteger(id) || id <= 0)) {
        this.error.set('Cette référence de réservation est invalide.');
        return of([]);
      }
      return this.api.tickets(id).pipe(catchError(error => {
        this.error.set(errorMessage(error));
        return of([]);
      }));
    }), takeUntilDestroyed(this.destroyRef)).subscribe(items => {
      this.tickets.set(items);
      this.loading.set(false);
    });
    inject(ActivatedRoute).queryParamMap.pipe(
      map(params => params.has('reservation') ? Number(params.get('reservation')) : null),
      tap(id => this.bookingId.set(id)),
      takeUntilDestroyed()
    ).subscribe(id => this.refresh.next(id));
  }

  load(): void { this.refresh.next(this.bookingId()); }
}
