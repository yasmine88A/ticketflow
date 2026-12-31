import { CurrencyPipe, DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { ApiService, Booking, EventSummary, errorMessage } from '../core/api.service';
import { AuthService } from '../core/auth.service';

@Component({
  imports: [CurrencyPipe, DatePipe, ReactiveFormsModule, RouterLink],
  template: `
    <section class="container page admin-page">
      <a class="back-link" routerLink="/administration" i18n>← Gestion des événements</a>
      <div class="section-heading admin-heading">
        <h1>Synthèse de l’événement<span class="red">.</span></h1>
        <button class="button button-outline" type="button" (click)="load()" [disabled]="loading() || assigning()" i18n>Actualiser</button>
      </div>
      @if (loading()) { <p role="status" i18n>Calcul de la synthèse…</p> }
      @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
      @if (report(); as item) {
        <h2>{{ item.eventName }}</h2>
        <p>Calculé le <time [attr.datetime]="item.calculatedAt">{{ item.calculatedAt | date:'medium' }}</time></p>
        <div class="event-report-grid">
          <section>
            <h3 i18n>Capacité et places</h3>
            <dl>
              <div><dt i18n>Capacité</dt><dd>{{ item.inventory.capacity ?? 'Non configurée' }}</dd></div>
              <div><dt i18n>Places disponibles</dt><dd>{{ item.inventory.available }}</dd></div>
              <div><dt i18n>Places bloquées</dt><dd>{{ item.inventory.blocked }}</dd></div>
              <div><dt i18n>Places confirmées</dt><dd>{{ item.inventory.confirmed }}</dd></div>
            </dl>
          </section>
          <section>
            <h3 i18n>Ventes simulées</h3>
            <dl>
              <div><dt i18n>Ventes brutes</dt><dd>{{ item.grossMad | currency:'MAD':'code' }}</dd></div>
              <div><dt i18n>Remboursements</dt><dd>{{ item.refundedMad | currency:'MAD':'code' }}</dd></div>
              <div><dt i18n>Montant net</dt><dd>{{ item.netMad | currency:'MAD':'code' }}</dd></div>
            </dl>
          </section>
          <section>
            <h3 i18n>Réservations par statut</h3>
            <dl>
              @for (status of statuses; track status.code) {
                <div><dt>{{ status.label }}</dt><dd>{{ item.reservationsByStatus[status.code] ?? 0 }}</dd></div>
              }
            </dl>
          </section>
        </div>
        @if (auth.isAdmin()) {
          <form class="catalogue-form" (submit)="assign($event)">
            <h3 i18n>Périmètre de gestion</h3>
            <div class="admin-field">
              <label for="event-manager-subject" i18n>Identifiant Keycloak du gestionnaire</label>
              <input id="event-manager-subject" [formControl]="managerSubject" maxlength="255" aria-describedby="manager-hint">
              <p id="manager-hint" i18n>Indiquez le sujet du compte titulaire du rôle EVENT_MANAGER. Laissez vide pour retirer l’affectation.</p>
            </div>
            <button class="button button-outline button-small" type="submit" [disabled]="assigning() || loading()" i18n>Enregistrer l’affectation</button>
            @if (assignmentMessage()) { <p class="notice notice-success" role="status">{{ assignmentMessage() }}</p> }
            @if (assignmentError()) { <p class="notice notice-error" role="alert">{{ assignmentError() }}</p> }
          </form>
        }
      }
    </section>
  `
})
export class EventSummaryComponent {
  readonly auth = inject(AuthService);
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly id = Number(inject(ActivatedRoute).snapshot.paramMap.get('id'));
  readonly report = signal<EventSummary | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly managerSubject = new FormControl('', { nonNullable: true });
  readonly assigning = signal(false);
  readonly assignmentMessage = signal('');
  readonly assignmentError = signal('');
  readonly statuses: { code: Booking['status']; label: string }[] = [
    { code: 'PENDING', label: 'En vérification' }, { code: 'TEMPORARY', label: 'Temporaires' },
    { code: 'CONFIRMING', label: 'En confirmation' }, { code: 'CONFIRMED', label: 'Confirmées' },
    { code: 'CANCELLING', label: 'En annulation' }, { code: 'CANCELLED', label: 'Annulées' },
    { code: 'EXPIRED', label: 'Expirées' }, { code: 'REJECTED', label: 'Demandes refusées' },
    { code: 'HISTORICAL', label: 'Historiques' }
  ];

  constructor() { this.load(); }

  load(): void {
    if (!Number.isSafeInteger(this.id) || this.id < 1) {
      this.error.set('Cet événement est introuvable.');
      return;
    }
    this.loading.set(true);
    this.error.set('');
    this.report.set(null);
    this.api.eventSummary(this.id).pipe(takeUntilDestroyed(this.destroyRef),
      finalize(() => this.loading.set(false))).subscribe({
      next: summary => {
        this.report.set(summary);
        this.managerSubject.setValue(summary.managerSubject ?? '');
      },
      error: error => this.error.set(error instanceof HttpErrorResponse && error.status === 404
        ? 'Cet événement n’est pas accessible à ce compte.' : errorMessage(error))
    });
  }

  assign(event: Event): void {
    event.preventDefault();
    if (this.assigning() || !this.auth.isAdmin()) return;
    this.assigning.set(true);
    this.assignmentMessage.set('');
    this.assignmentError.set('');
    this.api.assignEventManager(this.id, this.managerSubject.value.trim() || null)
      .pipe(takeUntilDestroyed(this.destroyRef), finalize(() => this.assigning.set(false))).subscribe({
        next: () => this.assignmentMessage.set('Affectation enregistrée.'),
        error: error => this.assignmentError.set(errorMessage(error))
      });
  }
}
