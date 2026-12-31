import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { ApiService, Booking, bookingStatus, errorMessage } from '../core/api.service';

@Component({
  imports: [FormsModule],
  template: `<section class="container page admin-page">
    <h1>Support<span class="red">.</span></h1>
    <h2 i18n>Disponibilité des services et dépendances</h2>
    @if (healthError()) { <p class="notice notice-error" role="alert">{{ healthError() }}</p> }
    @if (gatewayServerErrors() !== null) {
      <p>Erreurs serveur depuis le démarrage de la Gateway : {{ gatewayServerErrors() }}</p>
    }
    <ul>@for (entry of services(); track entry[0]) { <li>{{ entry[0] }} · {{ entry[1] ? 'Disponible' : 'Indisponible' }}</li> }</ul>
    <button class="button button-outline" (click)="refresh()" i18n>Actualiser les services</button>
    <h2 i18n>Diagnostic d’une réservation</h2>
    <form class="catalogue-form" (ngSubmit)="lookup()">
      <label for="support-booking" i18n>Référence de réservation</label>
      <input id="support-booking" type="number" min="1" step="1" name="reference" [(ngModel)]="reference" required>
      <button class="button" [disabled]="busy()" i18n>Consulter l’état</button>
    </form>
    @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
    @if (result(); as booking) {
      <dl><dt i18n>État</dt><dd>{{ status[booking.status] }}</dd>
        <dt i18n>Billets émis</dt><dd>{{ booking.ticketsIssued ? 'Oui' : 'Non' }}</dd>
        @if (booking.cancellationStage) { <dt i18n>Annulation</dt><dd>{{ booking.cancellationStage }}</dd> }
      </dl>
    }
  </section>`
})
export class SupportComponent {
  private readonly api = inject(ApiService);
  readonly services = signal<[string, boolean][]>([]);
  readonly gatewayServerErrors = signal<number | null>(null);
  readonly result = signal<Pick<Booking, 'id' | 'status' | 'cancellationStage' | 'ticketsIssued'> | null>(null);
  readonly error = signal('');
  readonly healthError = signal('');
  readonly busy = signal(false);
  readonly status = bookingStatus;
  reference: number | null = null;

  constructor() { void this.refresh(); }

  async refresh() {
    this.healthError.set('');
    try {
      const result = await firstValueFrom(this.api.supportHealth());
      this.services.set(Object.entries(result.services).sort(([left], [right]) => left.localeCompare(right)));
      this.gatewayServerErrors.set(result.gatewayServerErrors);
    }
    catch (error) { this.healthError.set(errorMessage(error)); }
  }

  async lookup() {
    if (this.reference === null || !Number.isSafeInteger(this.reference) || this.reference < 1 || this.busy()) return;
    this.error.set('');
    this.result.set(null);
    this.busy.set(true);
    try { this.result.set(await firstValueFrom(this.api.supportBooking(this.reference))); }
    catch (error) { this.error.set(errorMessage(error)); }
    finally { this.busy.set(false); }
  }
}
