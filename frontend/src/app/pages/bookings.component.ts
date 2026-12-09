import { Component, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { finalize, interval } from 'rxjs';
import { ApiService, Booking, bookingRejection, bookingStatus, errorMessage } from '../core/api.service';
@Component({
  imports: [CurrencyPipe, DatePipe, RouterLink],
  template: `<section class="container page bookings-page">
    <span class="eyebrow">VOTRE ESPACE PERSONNEL</span><div class="section-heading"><h1>Mes réservations<span class="red">.</span></h1><a class="text-link" routerLink="/evenements">Explorer le catalogue ↗</a></div>
    <p class="page-description">Vos prochaines découvertes, au même endroit.</p>
    @if (loading()) { <div class="loading-state" role="status"><span class="spinner"></span> Chargement de vos réservations…</div> }
    @else if (error()) { <div class="empty-state"><p class="notice notice-error" role="alert">{{ error() }}</p><button class="button button-outline" (click)="load()">Réessayer</button></div> }
    @else if (bookings().length === 0) { <div class="empty-state"><span class="empty-symbol" aria-hidden="true">✳</span><h2>La suite reste à écrire.</h2><p>Vous n’avez pas encore de réservation. Une découverte vous attend peut-être.</p><a class="button" routerLink="/evenements">Découvrir les événements ↗</a></div> }
    @else { <div class="bookings-list">@for (booking of bookings(); track booking.id) {
      <article class="booking-row">
        <span class="booking-icon" aria-hidden="true">↗</span>
        <div class="booking-main">
          <span class="eyebrow">RÉSERVATION N° {{ booking.id }}</span>
          <h2>{{ booking.eventName || 'Événement #' + booking.eventId }}</h2>
          <span class="booking-status">{{ labels[booking.status] }}</span>
          @if (booking.tierLabel) { <p>{{ booking.quantity }} place(s) · {{ booking.tierLabel }} · {{ booking.totalMad | currency:'MAD':'code' }}</p> }
          @if (booking.expiresAt && booking.status !== 'CONFIRMED') { <p>Échéance {{ booking.expiresAt | date:'medium' }}</p> }
          @if (booking.confirmedAt) { <p>Confirmée le {{ booking.confirmedAt | date:'medium' }}</p> }
          @if (booking.rejectionCode) { <p>{{ reasons[booking.rejectionCode] }}</p> }
        </div>
        <div class="booking-actions">
          @if (booking.status === 'TEMPORARY') {
            <a class="button button-small" [routerLink]="['/paiement', booking.id]">Paiement · Simulation</a>
          } @else if (booking.status === 'CONFIRMING' || booking.status === 'CONFIRMED' || booking.status === 'EXPIRED') {
            <a class="button button-outline button-small" [routerLink]="['/paiement', booking.id]">Voir le paiement</a>
          }
          @if (booking.status === 'CONFIRMED' && booking.ticketsIssued) {
            <a class="button button-small" routerLink="/mes-billets" [queryParams]="{ reservation: booking.id }">Voir les billets</a>
          }
          <a class="button button-outline button-small" [routerLink]="['/evenements', booking.eventId]">Voir l’événement ↗</a>
        </div>
      </article>
    }</div> }
  </section>`
})
export class BookingsComponent {
  private readonly api = inject(ApiService);
  private requesting = false;
  readonly labels = bookingStatus;
  readonly reasons = bookingRejection;
  readonly bookings = signal<Booking[]>([]); readonly loading = signal(true); readonly error = signal('');
  constructor() {
    this.load();
    interval(5000).pipe(takeUntilDestroyed()).subscribe(() => {
      if (this.bookings().some(item => item.status === 'PENDING' || item.status === 'TEMPORARY'
          || item.status === 'CONFIRMING' || (item.status === 'CONFIRMED' && !item.ticketsIssued))) this.load(false);
    });
  }
  load(showSpinner = true): void {
    if (this.requesting) return;
    this.requesting = true;
    if (showSpinner) this.loading.set(true);
    this.api.mine().pipe(finalize(() => {
      this.requesting = false;
      this.loading.set(false);
    })).subscribe({
      next: items => { this.bookings.set(items); this.error.set(''); },
      error: error => this.error.set(errorMessage(error))
    });
  }
}
