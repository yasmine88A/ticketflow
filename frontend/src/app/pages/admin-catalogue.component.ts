import { DatePipe } from '@angular/common';
import { Component, DestroyRef, ElementRef, inject, signal, ViewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { AdminEvent, ApiService, errorMessage } from '../core/api.service';
import { AuthService } from '../core/auth.service';

@Component({
  imports: [DatePipe, RouterLink],
  template: `
    <section class="container page admin-page">
      <div class="section-heading admin-heading">
        <h1>{{ auth.isAdmin() ? 'Administration du catalogue' : 'Gestion des événements' }}<span class="red">.</span></h1>
        <a class="button" routerLink="/administration/nouveau">Nouvel événement <span aria-hidden="true">↗</span></a>
      </div>
      @if (notice()) { <p class="notice notice-success" role="status">{{ notice() }}</p> }
      @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
      @if (loading()) {
        <div class="loading-state" role="status"><span class="spinner"></span> Chargement des événements…</div>
      } @else if (loadFailed()) {
        <button class="button button-outline" (click)="load()" i18n>Réessayer</button>
      } @else {
        @if (!items().length) {
          <div class="empty-state"><h2 i18n>Aucun événement</h2>
            <p>{{ auth.isAdmin() ? 'Créez un brouillon pour commencer à préparer le catalogue.' : 'Aucun événement ne vous est affecté.' }}</p>
          </div>
        }
        <ul class="catalogue-admin-list" i18n-aria-label aria-label="Événements du catalogue">
          @for (item of items(); track item.event.id) {
            <li class="catalogue-admin-row">
              <div class="admin-event-summary">
                <span class="event-status" [class.event-status-published]="item.status === 'PUBLISHED'">
                  {{ labels[item.status] }}
                </span>
                <h2>{{ item.event.name }}</h2>
                @if (item.event.startsAt || item.event.venue) {
                  <p>
                    @if (item.event.startsAt) { {{ item.event.startsAt | date:'medium' }} }
                    @if (item.event.startsAt && item.event.venue) { · }
                    {{ item.event.venue }}
                  </p>
                }
              </div>
              <div class="admin-row-actions">
                <a class="button button-small button-outline" [routerLink]="['/administration', item.event.id, 'synthese']" i18n>Voir la synthèse</a>
                @if (item.status === 'DRAFT') {
                  <a class="button button-small button-outline" [routerLink]="['/administration', item.event.id]" i18n>Modifier</a>
                  <button class="button button-small" [disabled]="busy()" (click)="changePublication(item, 'publish')" i18n>Publier</button>
                } @else if (item.status === 'PUBLISHED') {
                  <a class="button button-small button-outline" [routerLink]="['/evenements', item.event.id]" i18n>Voir la fiche</a>
                  <button class="button button-small button-outline" [disabled]="busy()" (click)="askToChange(item, 'unpublish', $event)" i18n>Dépublier</button>
                  <button class="button button-small button-outline" [disabled]="busy()" (click)="askToChange(item, 'close', $event)" i18n>Fermer</button>
                }
                @if (item.status === 'DRAFT' || item.status === 'CLOSED') {
                  <button class="button button-small button-outline" [disabled]="busy()" (click)="askToChange(item, 'archive', $event)" i18n>Archiver</button>
                }
              </div>
            </li>
          }
        </ul>
        @if (page() > 0 || hasNext()) {
          <nav class="pagination" i18n-aria-label aria-label="Pagination administrative">
            <button class="button button-outline" [disabled]="page() === 0 || busy()" (click)="load(page() - 1)" i18n>← Précédent</button>
            <button class="button button-outline" [disabled]="!hasNext() || busy()" (click)="load(page() + 1)" i18n>Suivant →</button>
          </nav>
        }
      }
      <dialog #confirmation class="confirmation-dialog" aria-labelledby="unpublish-title" (close)="restoreFocus()">
        <div class="dialog-content">
          <h2 id="unpublish-title">{{ headings[pendingAction()] }}</h2>
          <p><strong>{{ pending()?.event?.name }}</strong> disparaîtra du catalogue. Les réservations enregistrées resteront dans l’espace de leurs propriétaires.</p>
          <div class="dialog-actions">
            <button class="button button-outline" (click)="confirmation.close()" autofocus i18n>Annuler</button>
            <button class="button" (click)="confirmChange()">{{ confirmations[pendingAction()] }}</button>
          </div>
        </div>
      </dialog>
    </section>
  `
})
export class AdminCatalogueComponent {
  readonly auth = inject(AuthService);
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  private opener?: HTMLButtonElement;
  @ViewChild('confirmation') confirmation?: ElementRef<HTMLDialogElement>;

  readonly items = signal<AdminEvent[]>([]);
  readonly page = signal(0);
  readonly hasNext = signal(false);
  readonly loading = signal(true);
  readonly loadFailed = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly notice = signal('');
  readonly pending = signal<AdminEvent | null>(null);
  readonly pendingAction = signal<'unpublish' | 'close' | 'archive'>('unpublish');
  readonly labels = { DRAFT: 'Brouillon', PUBLISHED: 'Publié', CLOSED: 'Fermé', ARCHIVED: 'Archivé' };
  readonly headings = { unpublish: 'Dépublier cet événement ?', close: 'Fermer définitivement cet événement ?', archive: 'Archiver cet événement ?' };
  readonly confirmations = { unpublish: 'Confirmer la dépublication', close: 'Confirmer la fermeture', archive: 'Confirmer l’archivage' };
  private readonly notices = { publish: 'Événement publié.', unpublish: 'Événement dépublié.', close: 'Événement fermé.', archive: 'Événement archivé.' };

  constructor() {
    this.load();
  }

  load(page = this.page()): void {
    this.loading.set(true);
    this.loadFailed.set(false);
    this.error.set('');
    this.api.adminEvents(page).pipe(
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.loading.set(false))
    ).subscribe({
      next: result => {
        this.items.set(result.items);
        this.page.set(page);
        this.hasNext.set(result.hasNext);
      },
      error: error => {
        this.loadFailed.set(true);
        this.error.set(errorMessage(error));
      }
    });
  }

  askToChange(item: AdminEvent, action: 'unpublish' | 'close' | 'archive', event: MouseEvent): void {
    this.opener = event.currentTarget as HTMLButtonElement;
    this.pending.set(item);
    this.pendingAction.set(action);
    this.confirmation?.nativeElement.showModal();
  }

  restoreFocus(): void {
    this.opener?.focus();
    this.opener = undefined;
    this.pending.set(null);
  }

  confirmChange(): void {
    const item = this.pending();
    this.confirmation?.nativeElement.close();
    if (item) this.changePublication(item, this.pendingAction());
  }

  changePublication(item: AdminEvent, action: 'publish' | 'unpublish' | 'close' | 'archive'): void {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.notice.set('');
    this.api.setPublication(item.event.id, action).pipe(
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.busy.set(false))
    ).subscribe({
      next: updated => {
        this.items.update(items => items.map(value => value.event.id === updated.event.id ? updated : value));
        this.notice.set(this.notices[action]);
      },
      error: error => this.error.set(errorMessage(error))
    });
  }
}
