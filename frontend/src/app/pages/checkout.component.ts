import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { finalize, forkJoin, interval, of } from 'rxjs';
import { ApiService, Booking, bookingStatus, errorMessage, PaymentAttempt, SimulationScenario } from '../core/api.service';
import { AuthService } from '../core/auth.service';

interface PendingSimulation { scenario: SimulationScenario; key: string; }

@Component({
  imports: [CurrencyPipe, DatePipe, RouterLink],
  template: `
    <section class="container page">
      <a class="text-link" routerLink="/mes-reservations" i18n>← Mes réservations</a>
      <div class="section-heading"><h1>Paiement · Simulation<span class="red">.</span></h1></div>
      <p class="page-description" i18n>Aucun débit et aucune donnée bancaire demandée.</p>
      @if (loading()) { <p role="status" i18n>Chargement de la réservation…</p> }
      @if (error()) {
        <p class="notice notice-error" role="alert">{{ error() }}</p>
        <button class="button button-outline button-small" type="button" (click)="refresh()" i18n>Actualiser</button>
      }
      @if (booking(); as item) {
        <div class="bookings-list">
          <article class="booking-row">
            <span class="booking-icon" aria-hidden="true">↗</span>
            <div class="booking-main">
              <span class="eyebrow">RÉSERVATION N° {{ item.id }}</span>
              <h2>{{ item.eventName || 'Événement #' + item.eventId }}</h2>
              <p class="booking-status" role="status">{{ bookingLabels[item.status] }}</p>
              @if (item.quantity) { <p>{{ item.quantity }} place(s) · {{ item.tierLabel }}</p> }
              @if (item.totalMad !== null) { <p>Total {{ item.totalMad | currency:'MAD':'code' }}</p> }
              @if (item.expiresAt && item.status !== 'CONFIRMED') {
                <p>Échéance {{ item.expiresAt | date:'medium' }}</p>
              }
              @if (item.status === 'CONFIRMED') {
                @if (item.ticketsIssued) {
                  <a class="button button-small" routerLink="/mes-billets" [queryParams]="{ reservation: item.id }" i18n>Voir les billets</a>
                } @else {
                  <p role="status" i18n>Émission des billets en cours.</p>
                }
              }
            </div>
          </article>
        </div>
        @if (item.status === 'TEMPORARY' && !processing()) {
          @if (enabled() === true) {
            <div class="booking-actions checkout-actions" i18n-aria-label aria-label="Résultat simulé">
              @for (action of actions; track action.scenario) {
                <button class="button button-small" type="button" [class.button-outline]="action.scenario !== 'SUCCESS'"
                  [disabled]="submitting() || (pending() !== null && pending()?.scenario !== action.scenario)"
                  (click)="submit(action.scenario)">{{ action.label }}</button>
              }
            </div>
          } @else if (enabled() === false) {
            <p class="notice" role="status" i18n>La simulation est désactivée sur cet environnement.</p>
          }
        }
        @if (paymentError()) { <p class="notice notice-error" role="alert">{{ paymentError() }}</p> }
        @if (historyError()) {
          <p class="notice notice-error" role="alert">{{ historyError() }}</p>
          <button class="button button-outline button-small" type="button" (click)="refresh()" i18n>Actualiser le paiement</button>
        }
        @if (submitting()) { <p role="status" i18n>Envoi de la simulation…</p> }
        @if (payments().length) {
          <section class="checkout-history" i18n-aria-label aria-label="Tentatives de paiement">
            <h2 i18n>Tentatives de paiement</h2>
            <ul aria-live="polite">
              @for (payment of payments(); track payment.id) {
                <li><strong>{{ paymentLabels[payment.status] }}</strong> · {{ payment.createdAt | date:'medium' }}
                  · {{ payment.amountMad | currency:'MAD':'code' }}</li>
              }
            </ul>
          </section>
        }
      }
    </section>
  `
})
export class CheckoutComponent {
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly id = Number(inject(ActivatedRoute).snapshot.paramMap.get('id'));
  private readonly pendingKey = 'ticketflow-payment:' + inject(AuthService).subject() + ':' + this.id;
  private refreshing = false;
  readonly booking = signal<Booking | null>(null);
  readonly loading = signal(true);
  readonly error = signal('');
  readonly paymentError = signal('');
  readonly historyError = signal('');
  readonly enabled = signal<boolean | null>(null);
  readonly payments = signal<PaymentAttempt[]>([]);
  readonly submitting = signal(false);
  readonly processing = signal(false);
  readonly pending = signal<PendingSimulation | null>(this.readPending());
  readonly bookingLabels = bookingStatus;
  readonly paymentLabels: Record<PaymentAttempt['status'], string> = {
    PROCESSING: 'Paiement en cours de vérification',
    SUCCEEDED: 'Paiement simulé réussi',
    FAILED: 'Paiement simulé refusé',
    CANCELLED: 'Tentative annulée',
    EXPIRED: 'Paiement expiré',
    REJECTED: 'Simulation refusée par le service de réservation'
  };
  readonly actions: { label: string; scenario: SimulationScenario }[] = [
    { scenario: 'SUCCESS', label: 'Simuler une réussite' },
    { scenario: 'FAILURE', label: 'Simuler un échec' },
    { scenario: 'CANCELLED', label: 'Annuler la tentative' }
  ];

  constructor() {
    this.refresh();
    interval(3000).pipe(takeUntilDestroyed()).subscribe(() => {
      const item = this.booking();
      if (item && (item.status === 'TEMPORARY' || item.status === 'CONFIRMING' || item.status === 'CANCELLING' || this.processing()
          || (item.status === 'CONFIRMED' && !item.ticketsIssued))) this.refresh();
    });
  }

  refresh(): void {
    if (this.refreshing || this.submitting()) return;
    this.refreshing = true;
    this.api.booking(this.id).pipe(takeUntilDestroyed(this.destroyRef), finalize(() => {
      this.refreshing = false;
      this.loading.set(false);
    })).subscribe({
      next: item => {
        if (this.submitting()) return;
        this.booking.set(item);
        this.error.set('');
        this.loadPayments(item);
      },
      error: error => this.error.set(errorMessage(error))
    });
  }

  private loadPayments(item: Booking): void {
    const enabled = this.enabled();
    forkJoin({
      attempts: this.api.payments(item.id),
      simulation: enabled === null ? this.api.simulation() : of({ enabled })
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: ({ attempts, simulation }) => {
        if (this.submitting()) return;
        this.historyError.set('');
        this.enabled.set(simulation.enabled);
        this.payments.set(attempts);
        this.processing.set(attempts.some(attempt => attempt.status === 'PROCESSING'));
        if (item.status !== 'TEMPORARY' || this.processing()) this.savePending(null);
      },
      error: error => this.historyError.set(errorMessage(error))
    });
  }

  submit(scenario: SimulationScenario): void {
    if (this.submitting() || this.booking()?.status !== 'TEMPORARY' || !this.enabled() || this.processing()) return;
    const pending = this.pending() ?? { scenario, key: crypto.randomUUID() };
    if (pending.scenario !== scenario) return;
    this.savePending(pending);
    this.submitting.set(true);
    this.paymentError.set('');
    this.api.simulate(this.id, scenario, pending.key).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: attempt => {
        this.savePending(null);
        this.payments.update(items => [attempt, ...items.filter(item => item.id !== attempt.id)]);
        this.processing.set(attempt.status === 'PROCESSING');
        this.submitting.set(false);
        this.refresh();
      },
      error: error => {
        if (error instanceof HttpErrorResponse && [400, 403, 404, 409, 410].includes(error.status)) this.savePending(null);
        this.paymentError.set(errorMessage(error));
        this.submitting.set(false);
        this.refresh();
      }
    });
  }

  private readPending(): PendingSimulation | null {
    try { return JSON.parse(sessionStorage.getItem(this.pendingKey) ?? 'null'); }
    catch { return null; }
  }

  private savePending(value: PendingSimulation | null): void {
    this.pending.set(value);
    try {
      if (value === null) sessionStorage.removeItem(this.pendingKey);
      else sessionStorage.setItem(this.pendingKey, JSON.stringify(value));
    } catch { /* The current component still retains the idempotency key. */ }
  }
}
