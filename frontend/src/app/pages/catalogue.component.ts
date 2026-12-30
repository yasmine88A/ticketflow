import { Component, DestroyRef, inject, signal } from '@angular/core';
import { catalogueDateLabel } from '../core/catalogue-time';
import { RouterLink, ActivatedRoute, Router } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiService, EventItem, errorMessage } from '../core/api.service';
import { catchError, of, switchMap } from 'rxjs';

@Component({
  imports: [RouterLink, FormsModule],
  template: `
  <section class="container page">
    <div class="page-heading"><div><span class="eyebrow">LE CATALOGUE TICKETFLOW</span><h1>Trouvez votre<br><span class="red">prochaine découverte.</span></h1></div><span class="outline-star" aria-hidden="true">✳</span></div>
    <form class="search-bar" (ngSubmit)="search()"><span aria-hidden="true">⌕</span><label class="sr-only" for="recherche">Rechercher un événement</label><input id="recherche" name="q" [(ngModel)]="query" maxlength="100" placeholder="Un nom, une envie…" type="search"><button class="button" type="submit" [disabled]="loading()">Rechercher <span aria-hidden="true">↗</span></button></form>
    <div class="results-heading"><h2>Les événements</h2><span>Page {{ page() + 1 }}</span></div>
    @if (loading()) { <div class="loading-state" role="status"><span class="spinner"></span> Chargement du catalogue…</div> }
    @else if (error()) { <div class="empty-state"><p class="notice notice-error" role="alert">{{ error() }}</p><button class="button button-outline" (click)="loadAgain()">Réessayer</button></div> }
    @else if (events().length === 0) { <div class="empty-state"><span class="empty-symbol" aria-hidden="true">↗</span><h3>Aucun événement pour le moment.</h3><p>{{ query ? 'Essayez un autre nom ou effacez votre recherche.' : 'Les événements publiés apparaîtront ici.' }}</p>@if (query || page() > 0) { <button class="button button-outline" (click)="reset()">Revenir au catalogue</button> }</div> }
    @else {
      <div class="event-grid">@for (event of events(); track event.id; let i = $index) {
        <a class="event-card" [routerLink]="['/evenements', event.id]">
          <div class="event-art" [class.event-art-dark]="i % 3 === 1" [class.event-art-light]="i % 3 === 2" aria-hidden="true"><span class="card-watermark">tf.</span><span class="card-orbit"></span><span class="card-index">#{{ event.id.toString().padStart(3, '0') }}</span><span class="card-arrow">↗</span></div>
          <div class="event-card-copy">
            <span class="eyebrow">{{ event.category || 'ÉVÉNEMENT' }}</span>
            <h3>{{ event.name }}</h3>
            @if (event.startsAt || event.venue) {
              <p class="event-card-meta">
                @if (event.startsAtLocal) { {{ formatDate(event.startsAtLocal) }} }
                @if (event.startsAtLocal && event.venue) { · }
                {{ event.venue }}
              </p>
            }
            <p class="event-card-meta">{{ event.availability === 'AVAILABLE' ? 'Places disponibles' : event.availability === 'SOLD_OUT' ? 'Complet' : 'Réservation indisponible' }}</p>
            <span class="text-link">Découvrir l’événement <span aria-hidden="true">↗</span></span>
          </div>
        </a>
      }</div>
    }
    <nav class="pagination" aria-label="Pagination du catalogue"><button class="button button-outline" [disabled]="page() === 0 || loading()" (click)="changePage(-1)">← Précédent</button><button class="button button-outline" [disabled]="events().length < 12 || loading() || !!error()" (click)="changePage(1)">Suivant →</button></nav>
  </section>`
})
export class CatalogueComponent {
  readonly formatDate = catalogueDateLabel;
  private readonly api = inject(ApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly events = signal<EventItem[]>([]);
  readonly loading = signal(true);
  readonly error = signal('');
  readonly page = signal(0);
  query = '';
  constructor() {
    this.route.queryParamMap.pipe(
      switchMap(params => {
        this.query = params.get('q') ?? '';
        const p = Number(params.get('page') ?? '0');
        this.page.set(Number.isInteger(p) && p >= 0 && p <= 10000 ? p : 0);
        this.loading.set(true); this.error.set('');
        return this.api.events(this.query, this.page()).pipe(catchError(error => { this.error.set(errorMessage(error)); return of([]); }));
      }), takeUntilDestroyed(inject(DestroyRef))
    ).subscribe(items => { this.events.set(items); this.loading.set(false); });
  }
  search(): void { void this.router.navigate([], { queryParams: { q: this.query.trim() || null, page: 0 } }); }
  reset(): void { this.query = ''; void this.router.navigate([], { queryParams: {} }); }
  changePage(delta: number): void { void this.router.navigate([], { queryParams: { q: this.query || null, page: this.page() + delta } }); }
  loadAgain(): void { this.loading.set(true); this.error.set(''); this.api.events(this.query, this.page()).subscribe({ next: items => { this.events.set(items); this.loading.set(false); }, error: error => { this.error.set(errorMessage(error)); this.loading.set(false); } }); }
}
