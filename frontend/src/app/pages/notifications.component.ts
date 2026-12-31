import { DatePipe } from '@angular/common';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { finalize, forkJoin } from 'rxjs';
import { ApiService, BookingNotice, ChannelPreference, NotificationKind, errorMessage } from '../core/api.service';

@Component({
  imports: [DatePipe],
  template: `
    <section class="container page">
      <div class="section-heading"><h1>Mes notifications<span class="red">.</span></h1></div>
      <p i18n>Choisissez les notifications et leurs canaux. En démonstration, les envois sont simulés.</p>
      @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
      @if (message()) { <p class="notice" role="status">{{ message() }}</p> }
      @if (loaded()) {
        <p><label><input #confirmation type="checkbox" [checked]="enabled()" [disabled]="busy()"
          (change)="enabled.set(confirmation.checked)"> Recevoir les confirmations de réservation (simulation)</label></p>
        <fieldset>
          <legend i18n>Rappels, changements et e-mails</legend>
          @for (preference of channels(); track preference.kind + preference.channel) {
            <p><label><input #optIn type="checkbox" [checked]="preference.enabled" [disabled]="busy()"
              (change)="setPreference(preference, optIn.checked)"> {{ kinds[preference.kind] }} · {{ preference.channel === 'EMAIL' ? 'E-mail' : 'Dans TicketFlow' }}</label></p>
          }
        </fieldset>
        <button class="button button-small" type="button" [disabled]="busy()" (click)="save()" i18n>Enregistrer mes préférences</button>
      }
      <div class="section-heading">
        <h2 i18n>Historique</h2>
        <button class="button button-outline button-small" type="button" [disabled]="busy()" (click)="load()" i18n>Actualiser</button>
      </div>
      @if (loaded() && !items().length) { <p class="notice" i18n>Aucune notification pour le moment.</p> }
      <div class="bookings-list">
        @for (item of items(); track item.id) {
          <article class="booking-row">
            <div class="booking-main">
              <h3>Réservation n° {{ item.bookingId }}</h3>
              <p>{{ item.kind === 'CONFIRMATION' && item.channel === 'IN_APP' && item.status === 'SIMULATED'
                ? 'Confirmation simulée' : kinds[item.kind] + ' · ' + labels[item.status] }}
                · {{ item.channel === 'EMAIL' ? 'E-mail' : 'Dans TicketFlow' }} · {{ item.updatedAt | date:'medium' }}</p>
              @if (item.message) { <p>{{ item.message }}</p> }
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
  readonly channels = signal<ChannelPreference[]>([]);
  readonly error = signal('');
  readonly message = signal('');
  readonly labels: Record<BookingNotice['status'], string> = {
    PENDING: 'Nouvelle tentative en attente',
    SIMULATED: 'Envoi simulé',
    DELIVERED: 'Envoyée',
    SKIPPED: 'Ignorée',
    FAILED: 'Simulation en échec'
  };
  readonly kinds: Record<NotificationKind, string> = {
    CONFIRMATION: 'Confirmation', REMINDER: 'Rappel', CHANGE: 'Changement important'
  };
  private readonly defaults: ChannelPreference[] = [
    { kind: 'CONFIRMATION', channel: 'EMAIL', enabled: false },
    { kind: 'REMINDER', channel: 'IN_APP', enabled: false },
    { kind: 'REMINDER', channel: 'EMAIL', enabled: false },
    { kind: 'CHANGE', channel: 'IN_APP', enabled: false },
    { kind: 'CHANGE', channel: 'EMAIL', enabled: false }
  ];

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
          this.channels.set(this.defaults.map(item => preferences.channels.find(p => p.kind === item.kind && p.channel === item.channel) ?? item));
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
    this.api.saveNotificationPreferences({ confirmationsEnabled: this.enabled(), channels: this.channels() })
      .pipe(takeUntilDestroyed(this.destroy), finalize(() => this.busy.set(false)))
      .subscribe({
        next: preferences => {
          this.enabled.set(preferences.confirmationsEnabled);
          this.message.set('Préférences enregistrées.');
        },
        error: error => this.error.set(errorMessage(error))
      });
  }

  setPreference(preference: ChannelPreference, enabled: boolean): void {
    this.channels.update(items => items.map(item => item === preference ? { ...item, enabled } : item));
  }
}
