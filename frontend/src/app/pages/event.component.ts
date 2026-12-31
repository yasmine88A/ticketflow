import { Component, DestroyRef, ElementRef, ViewChild, computed, inject, signal } from '@angular/core';
import { CurrencyPipe, DatePipe } from '@angular/common';
import { catalogueDateLabel } from '../core/catalogue-time';
import { HttpErrorResponse } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, finalize, of, switchMap } from 'rxjs';
import { ApiService, Booking, EventItem, ReservationInput, errorMessage } from '../core/api.service';
import { AuthService } from '../core/auth.service';

interface PendingSubmission {
  key: string;
  input: ReservationInput;
}

@Component({
  imports: [CurrencyPipe, DatePipe, FormsModule, RouterLink],
  template: `
    <section class="container page detail-page">
      <a class="back-link" routerLink="/evenements" i18n>← Retour au catalogue</a>
      @if (loading()) { <div class="loading-state" role="status"><span class="spinner"></span> Chargement de l’événement…</div> }
      @else if (loadError()) { <div class="empty-state"><h1 i18n>Événement indisponible</h1><p class="notice notice-error" role="alert">{{ loadError() }}</p><button class="button button-outline" (click)="reload()" i18n>Réessayer</button></div> }
      @else if (event(); as item) {
      <div class="detail-layout">
        <div class="detail-visual" aria-hidden="true"><span class="detail-label">TICKETFLOW / ÉVÉNEMENT #{{ item.id }}</span><span class="detail-mark" i18n>tf.</span><div class="detail-rings"></div><span class="detail-bottom" i18n>DÉCOUVRIR. SE RETROUVER. PARTAGER.</span></div>
        <div class="detail-copy">
          <span class="eyebrow">{{ item.category || 'À DÉCOUVRIR SUR TICKETFLOW' }}</span>
          <h1>{{ item.name }}</h1>
          @if (item.description) { <p class="detail-intro event-description">{{ item.description }}</p> }
          <dl class="event-facts">
            @if (item.startsAtLocal) { <div><dt i18n>Date et heure au Maroc</dt><dd>{{ formatDate(item.startsAtLocal) }}</dd></div> }
            @if (item.endsAtLocal) { <div><dt i18n>Fin prévue au Maroc</dt><dd>{{ formatDate(item.endsAtLocal) }}</dd></div> }
            @if (item.venue) { <div><dt i18n>Lieu</dt><dd>{{ item.venue }}</dd></div> }
            @if (item.organizerName) { <div><dt i18n>Organisateur</dt><dd>{{ item.organizerName }}</dd></div> }
            @if (item.capacity !== null) { <div><dt i18n>Capacité de l’événement</dt><dd>{{ item.capacity }} personnes</dd></div> }
            <div><dt i18n>Référence de l’événement</dt><dd>#{{ item.id }}</dd></div>
          </dl>
          @if (item.attendanceNotes) { <h2 i18n>Modalités et accès</h2><p class="event-description">{{ item.attendanceNotes }}</p> }
          @if (reserveError()) { <p class="notice notice-error" role="alert">{{ reserveError() }}</p> }
          @if (booking(); as result) {
            <div class="notice notice-success" role="status">
              <strong>Places bloquées temporairement</strong>
              <p>Réservation n° {{ result.id }} · jusqu’au {{ result.expiresAt | date:'medium' }}</p>
              <p>Total enregistré {{ result.totalMad | currency:'MAD':'code' }}</p>
            </div>
            <a class="button button-full" routerLink="/mes-reservations">Voir mes réservations <span aria-hidden="true">↗</span></a>
          } @else if (pending()) {
            <p class="notice" role="status" i18n>Le résultat de cette demande reste à vérifier. Vous pouvez reprendre la même demande ou consulter vos réservations.</p>
            <button class="button button-full" [disabled]="saving()" (click)="reserve()" i18n>Vérifier ma demande</button>
            <a class="text-link" routerLink="/mes-reservations" i18n>Mes réservations ↗</a>
          } @else if (item.availability !== 'AVAILABLE') {
            <p class="notice" role="status">{{ item.availability === 'SOLD_OUT' ? 'Événement complet' : 'Réservation indisponible' }}</p>
            <button class="button button-outline" (click)="reload()" i18n>Actualiser la disponibilité</button>
            <a class="text-link" routerLink="/mes-reservations" i18n>Mes réservations ↗</a>
          } @else {
            <div class="reservation-choice">
              <div class="admin-field">
                <label for="ticket-tier" i18n>Catégorie tarifaire</label>
                <select id="ticket-tier" [ngModel]="tierId()" (ngModelChange)="selectTier($event)">
                  @for (offer of item.tiers; track offer.id) {
                    <option [ngValue]="offer.id" [disabled]="offer.available === 0">
                      {{ offer.label }} · {{ offer.unitPriceMad | currency:'MAD':'code' }} · {{ offer.available }} disponible(s)
                    </option>
                  }
                </select>
              </div>
              <div class="admin-field">
                <label for="ticket-quantity" i18n>Quantité</label>
                <input id="ticket-quantity" type="number" min="1" step="1" [max]="maxQuantity()"
                  [ngModel]="quantity()" (ngModelChange)="quantity.set($event)">
              </div>
              <p class="reservation-total">Total estimé <strong>{{ total() | currency:'MAD':'code' }}</strong></p>
            </div>
            @if (auth.connected()) {
              <button #reserveButton class="button button-large button-full" (click)="openConfirmation()" [disabled]="!validQuantity() || saving()">Réserver <span aria-hidden="true">↗</span></button>
            } @else {
              <a class="button button-large button-full" routerLink="/connexion" [queryParams]="{ retour: '/evenements/' + item.id }">Se connecter pour réserver <span aria-hidden="true">↗</span></a>
            }
          }
        </div>
      </div>
      <dialog #confirmation class="confirmation-dialog" aria-labelledby="reserve-title" (cancel)="onCancel($event)">
        <div class="dialog-content">
          <h2 id="reserve-title" i18n>Bloquer ces places ?</h2>
          <p>{{ quantity() }} place(s) · {{ tier()?.label }} · {{ total() | currency:'MAD':'code' }}</p>
          <p class="fine-print" i18n>Le serveur vérifiera le stock et calculera le total enregistré. Aucun paiement n’est effectué ici.</p>
          <div class="dialog-actions"><button class="button button-outline" [disabled]="saving()" (click)="closeConfirmation()" i18n>Annuler</button><button class="button" [disabled]="saving()" (click)="reserve()">{{ saving() ? 'Enregistrement…' : 'Confirmer la réservation' }}</button></div>
        </div>
      </dialog>
      }
    </section>`
})
export class EventComponent {
  readonly formatDate = catalogueDateLabel;
  private readonly api = inject(ApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);
  readonly auth = inject(AuthService);
  readonly event = signal<EventItem | null>(null);
  readonly booking = signal<Booking | null>(null);
  readonly pending = signal<PendingSubmission | null>(null);
  readonly loading = signal(true);
  readonly saving = signal(false);
  readonly loadError = signal('');
  readonly reserveError = signal('');
  readonly tierId = signal<number | null>(null);
  readonly quantity = signal<number | null>(1);
  readonly tier = computed(() => this.event()?.tiers.find(offer => offer.id === this.tierId()));
  readonly maxQuantity = computed(() => {
    const tier = this.tier();
    return tier ? Math.min(tier.available, tier.maxPerOrder) : 0;
  });
  readonly validQuantity = computed(() => {
    const quantity = this.quantity();
    return quantity !== null && Number.isInteger(quantity) && quantity >= 1 && quantity <= this.maxQuantity();
  });
  readonly total = computed(() => ((this.tier()?.unitPriceMad ?? 0) * (this.quantity() ?? 0)));
  @ViewChild('confirmation') dialog?: ElementRef<HTMLDialogElement>;
  @ViewChild('reserveButton') reserveButton?: ElementRef<HTMLButtonElement>;

  constructor() {
    this.route.paramMap.pipe(switchMap(params => {
      this.loading.set(true);
      this.loadError.set('');
      this.booking.set(null);
      this.reserveError.set('');
      const id = Number(params.get('id'));
      if (!Number.isSafeInteger(id) || id <= 0) {
        this.loadError.set('Cet événement est introuvable.');
        return of(null);
      }
      return this.api.event(id).pipe(catchError(error => { this.loadError.set(errorMessage(error)); return of(null); }));
    }), takeUntilDestroyed(this.destroyRef)).subscribe(item => {
      this.event.set(item);
      this.selectTier(item?.tiers.find(offer => offer.available > 0)?.id ?? null);
      this.pending.set(item ? this.readPending(item.id) : null);
      this.loading.set(false);
    });
  }

  selectTier(id: number | null): void {
    this.tierId.set(id);
    this.quantity.set(1);
  }

  reload(): void { location.reload(); }
  openConfirmation(): void { this.dialog?.nativeElement.showModal(); }
  closeConfirmation(): void { this.dialog?.nativeElement.close(); this.reserveButton?.nativeElement.focus(); }
  onCancel(event: Event): void { if (this.saving()) event.preventDefault(); }

  reserve(): void {
    const item = this.event();
    if (!item || this.saving() || !this.auth.connected()) return;
    let submission = this.pending();
    const tierId = this.tierId();
    const quantity = this.quantity();
    if (!submission) {
      if (tierId === null || quantity === null || !this.validQuantity()) return;
      submission = { key: crypto.randomUUID(), input: { eventId: item.id, tierId, quantity } };
      this.remember(item.id, submission);
    }
    this.saving.set(true);
    this.reserveError.set('');
    this.api.reserve(submission.input, submission.key).pipe(
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.saving.set(false))
    ).subscribe({
      next: result => {
        this.closeConfirmation();
        if (result.status === 'TEMPORARY') {
          this.remember(item.id, null);
          this.booking.set(result);
        }
      },
      error: error => {
        this.closeConfirmation();
        if (error instanceof HttpErrorResponse && [400, 404, 409, 410].includes(error.status)) {
          this.remember(item.id, null);
          this.api.event(item.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: fresh => {
              this.event.set(fresh);
              this.selectTier(fresh.tiers.find(offer => offer.available > 0)?.id ?? null);
            },
            error: () => this.selectTier(null)
          });
        }
        this.reserveError.set(errorMessage(error));
      }
    });
  }

  private storageKey(eventId: number): string {
    return 'ticketflow-pending:' + this.auth.subject() + ':' + eventId;
  }

  private readPending(eventId: number): PendingSubmission | null {
    if (!this.auth.connected()) return null;
    try {
      const raw = sessionStorage.getItem(this.storageKey(eventId));
      const data: PendingSubmission | null = raw ? JSON.parse(raw) : null;
      return data?.input.eventId === eventId && typeof data.key === 'string' ? data : null;
    } catch { return null; }
  }

  private remember(eventId: number, submission: PendingSubmission | null): void {
    this.pending.set(submission);
    try {
      const key = this.storageKey(eventId);
      if (submission) sessionStorage.setItem(key, JSON.stringify(submission));
      else sessionStorage.removeItem(key);
    } catch { /* In-memory retry remains available. */ }
  }
}
