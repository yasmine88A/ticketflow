import { Component, DestroyRef, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { finalize, interval } from 'rxjs';
import { ApiService, Booking, bookingRejection, bookingStatus, errorMessage } from '../core/api.service';
import { formatEventDate } from '../core/event-date';
@Component({
  imports: [CurrencyPipe, DatePipe, RouterLink],
  template: `<section class="container page bookings-page">
    <span class="eyebrow" i18n>VOTRE ESPACE PERSONNEL</span><div class="section-heading"><h1>Mes réservations<span class="red">.</span></h1><a class="text-link" routerLink="/evenements" i18n>Explorer le catalogue ↗</a></div>
    <p class="page-description" i18n>Vos prochaines découvertes, au même endroit.</p>
    <p><a class="text-link" routerLink="/mes-reservations/telegram" i18n>Lier Telegram ↗</a></p>
    @if (cancelError()) { <p class="notice notice-error" role="alert">{{ cancelError() }}</p> }
    @if (loading()) { <div class="loading-state" role="status"><span class="spinner"></span> Chargement de vos réservations…</div> }
    @else if (error()) { <div class="empty-state"><p class="notice notice-error" role="alert">{{ error() }}</p><button class="button button-outline" (click)="load()" i18n>Réessayer</button></div> }
    @else if (bookings().length === 0) { <div class="empty-state"><span class="empty-symbol" aria-hidden="true">✳</span><h2 i18n>La suite reste à écrire.</h2><p i18n>Vous n’avez pas encore de réservation. Une découverte vous attend peut-être.</p><a class="button" routerLink="/evenements" i18n>Découvrir les événements ↗</a></div> }
    @else { <div class="bookings-list">@for (booking of bookings(); track booking.id) {
      <article class="booking-row">
        <span class="booking-icon" aria-hidden="true">↗</span>
        <div class="booking-main">
          <span class="eyebrow">RÉSERVATION N° {{ booking.id }}</span>
          <h2>{{ booking.eventName || 'Événement #' + booking.eventId }}</h2>
          <span class="booking-status">{{ labels[booking.status] }}</span>
          @if (booking.tierLabel) { <p>{{ booking.quantity }} place(s) · {{ booking.tierLabel }} · {{ booking.totalMad | currency:'MAD':'code' }}</p> }
          @if (booking.expiresAt && (booking.status === 'TEMPORARY' || booking.status === 'EXPIRED')) { <p>Échéance {{ booking.expiresAt | date:'medium' }}</p> }
          @if (booking.confirmedAt) { <p>Confirmée le {{ booking.confirmedAt | date:'medium' }}</p> }
          @if (booking.eventStartsAt) { <p>Début de l’événement {{ eventDate(booking.eventStartsAt) }}</p> }
          @if (booking.eventVenue) { <p>Lieu {{ booking.eventVenue }}</p> }
          @if (booking.attendanceNotes) { <p>Consignes {{ booking.attendanceNotes }}</p> }
          @if (booking.rejectionCode) { <p>{{ reasons[booking.rejectionCode] }}</p> }
          @if (booking.status === 'CANCELLING' && booking.cancellationStage) {
            <p role="status">{{ phase[booking.cancellationStage] }}</p>
          }
          @if (booking.cancellationRefusal) { <p>{{ cancellationReasons[booking.cancellationRefusal] }}</p> }
          @if (booking.cancelledAt) { <p>Annulée le {{ booking.cancelledAt | date:'medium' }}</p> }
          @if (booking.status === 'CANCELLED' && booking.refundAmountMad !== null) {
            <p>Remboursement simulé {{ booking.refundAmountMad | currency:'MAD':'code' }}</p>
          }
        </div>
        <div class="booking-actions">
          @if (booking.status === 'TEMPORARY') {
            <a class="button button-small" [routerLink]="['/paiement', booking.id]" i18n>Paiement · Simulation</a>
          } @else if (booking.status === 'CONFIRMING' || booking.status === 'CONFIRMED' || booking.status === 'EXPIRED'
              || booking.status === 'CANCELLING' || (booking.status === 'CANCELLED' && booking.confirmedAt)) {
            <a class="button button-outline button-small" [routerLink]="['/paiement', booking.id]" i18n>Voir le paiement</a>
          }
          @if (booking.ticketsIssued && (booking.status === 'CONFIRMED' || booking.status === 'CANCELLED')) {
            <a class="button button-small" routerLink="/mes-billets" [queryParams]="{ reservation: booking.id }" i18n>Voir les billets</a>
          }
          @if (booking.canCancel) {
            <button type="button" class="button button-outline button-small" [disabled]="cancelling()"
                    (click)="openCancellation(booking, cancellationDialog)" i18n>Annuler la réservation</button>
          }
          <a class="button button-outline button-small" [routerLink]="['/evenements', booking.eventId]" i18n>Voir l’événement ↗</a>
        </div>
      </article>
    }</div> }
    <dialog #cancellationDialog class="confirmation-dialog" aria-labelledby="cancel-title" (cancel)="onDialogCancel($event)">
      @if (selected(); as booking) {
        <div class="dialog-content">
          <h2 id="cancel-title" i18n>Annuler cette réservation ?</h2>
          <p>{{ booking.eventName }} · {{ booking.quantity }} place(s)</p>
          @if (booking.status === 'CONFIRMED') {
            <p i18n>Les billets seront invalidés. Si le délai d’annulation est respecté, le montant total sera remboursé en simulation et les places remises en vente.</p>
          } @else {
            <p i18n>Les places retenues seront libérées et cette réservation ne pourra plus être payée.</p>
          }
          <div class="dialog-actions">
            <button type="button" class="button button-outline" [disabled]="cancelling()" (click)="cancellationDialog.close()" i18n>Garder mes places</button>
            <button type="button" class="button" [disabled]="cancelling()" (click)="confirmCancellation(cancellationDialog)">
              {{ cancelling() ? 'Envoi…' : 'Confirmer l’annulation' }}
            </button>
          </div>
        </div>
      }
    </dialog>
  </section>`
})
export class BookingsComponent {
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  private requesting = false;
  readonly labels = bookingStatus;
  readonly eventDate = formatEventDate;
  readonly reasons = bookingRejection;
  readonly phase: Record<NonNullable<Booking['cancellationStage']>, string> = {
    REQUESTED: 'Vérification du délai d’annulation.',
    INVALIDATING: 'Invalidation des billets en cours.',
    REFUNDING: 'Remboursement simulé en cours.',
    RELEASING: 'Libération des places en cours.',
    CANCELLED: '',
    REFUSED: ''
  };
  readonly cancellationReasons: Record<string, string> = {
    EXPIRED: 'Cette réservation a expiré avant l’annulation.',
    CUTOFF_PASSED: 'Le délai d’annulation est dépassé.',
    CONFLICT: 'L’inventaire ne permet pas cette annulation.'
  };
  readonly selected = signal<Booking | null>(null);
  readonly cancelling = signal(false);
  readonly cancelError = signal('');
  readonly bookings = signal<Booking[]>([]); readonly loading = signal(true); readonly error = signal('');
  constructor() {
    this.load();
    interval(5000).pipe(takeUntilDestroyed()).subscribe(() => {
      if (this.bookings().some(item => item.status === 'PENDING' || item.status === 'TEMPORARY'
          || item.status === 'CONFIRMING' || item.status === 'CANCELLING'
          || (item.status === 'CONFIRMED' && !item.ticketsIssued))) this.load(false);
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

  openCancellation(booking: Booking, dialog: HTMLDialogElement): void {
    this.cancelError.set('');
    this.selected.set(booking);
    dialog.showModal();
  }

  onDialogCancel(event: Event): void {
    if (this.cancelling()) event.preventDefault();
  }

  confirmCancellation(dialog: HTMLDialogElement): void {
    const booking = this.selected();
    if (!booking || this.cancelling()) return;
    this.cancelling.set(true);
    this.api.cancelBooking(booking.id).pipe(takeUntilDestroyed(this.destroyRef),
      finalize(() => this.cancelling.set(false))).subscribe({
      next: updated => {
        this.bookings.update(items => items.map(item => item.id === updated.id ? updated : item));
        dialog.close();
      },
      error: error => {
        this.cancelError.set(errorMessage(error));
        dialog.close();
        this.load(false);
      }
    });
  }
}
