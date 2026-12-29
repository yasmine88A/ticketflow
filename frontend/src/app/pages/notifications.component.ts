import { DatePipe } from '@angular/common';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize, forkJoin } from 'rxjs';
import { ApiService, BookingNotice, errorMessage } from '../core/api.service';

@Component({
  imports: [DatePipe],
  template: `
    <section class="container page">
      <div class="section-heading"><h1>Mes notifications<span class="red">.</span></h1></div>
      <p>Les confirmations sont simulées dans TicketFlow. Aucun message externe n’est envoyé.</p>
      @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
      @if (message()) { <p class="notice" role="status">{{ message() }}</p> }
      @if (loaded()) {
        <p><label><input #confirmation type="checkbox" [checked]="enabled()" [disabled]="busy()"
          (change)="enabled.set(confirmation.checked)"> Recevoir les confirmations de réservation (simulation)</label></p>
        <button class="button button-small" type="button" [disabled]="busy()" (click)="save()">Enregistrer mes préférences</button>
      }
      <div class="section-heading">
        <h2>Historique</h2>
        <button class="button button-outline button-small" type="button" [disabled]="busy()" (click)="load()">Actualiser</button>
      </div>
      @if (loaded() && !items().length) { <p class="notice">Aucune notification pour le moment.</p> }
      <div class="bookings-list">
        @for (item of items(); track item.bookingId) {
          <article class="booking-row">
            <div class="booking-main">
              <h3>Réservation n° {{ item.bookingId }}</h3>
              <p>{{ labels[item.status] }} · {{ item.updatedAt | date:'medium' }}</p>
            </div>
          </article>
        }
      </div>
    </section>
  `
})
export class NotificationsComponent {
  private readonly api = inject(ApiService);
  private readonly destroy = inject(DestroyRef);
  readonly items = signal<BookingNotice[]>([]);
  readonly loaded = signal(false);
  readonly busy = signal(false);
  readonly enabled = signal(false);
  readonly error = signal('');
  readonly message = signal('');
  readonly labels: Record<BookingNotice['status'], string> = {
    PENDING: 'Nouvelle tentative en attente',
    SIMULATED: 'Confirmation simulée',
    SKIPPED: 'Confirmation désactivée selon vos préférences',
    FAILED: 'Simulation en échec'
  };

  constructor() { this.load(); }

  load(): void {
    this.busy.set(true);
    this.error.set('');
    this.message.set('');
    forkJoin({ preferences: this.api.notificationPreferences(), items: this.api.bookingNotifications() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({
        next: ({ preferences, items }) => {
          this.enabled.set(preferences.confirmationsEnabled);
          this.items.set(items);
          this.loaded.set(true);
        },
        error: error => this.error.set(errorMessage(error))
      });
  }

  save(): void {
    this.busy.set(true);
    this.error.set('');
    this.message.set('');
    this.api.saveNotificationPreferences(this.enabled())
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({
        next: preferences => {
          this.enabled.set(preferences.confirmationsEnabled);
          this.message.set('Préférences enregistrées.');
        },
        error: error => this.error.set(errorMessage(error))
      });
  }
}
