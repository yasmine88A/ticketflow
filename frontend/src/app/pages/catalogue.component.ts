import { Component, DestroyRef, inject, signal } from '@angular/core';
import { CurrencyPipe } from '@angular/common';
import { catalogueDateLabel } from '../core/catalogue-time';
import { RouterLink, ActivatedRoute, Router } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ApiService, CatalogueFilters, CataloguePage, EventItem, errorMessage } from '../core/api.service';
import { Subject, catchError, combineLatest, of, startWith, switchMap } from 'rxjs';

const emptyFilters = (): CatalogueFilters => ({ q: '', city: '', category: '', from: '', to: '', priceBelowMad: '' });

@Component({
  imports: [RouterLink, FormsModule, CurrencyPipe],
  template: `
  <section class="container page">
    <div class="page-heading"><div><span class="eyebrow" i18n>LE CATALOGUE TICKETFLOW</span><h1>Trouvez votre<br><span class="red" i18n>prochaine découverte.</span></h1></div><span class="outline-star" aria-hidden="true">✳</span></div>
    <form (ngSubmit)="search()">
      <div class="search-bar"><span aria-hidden="true">⌕</span><label class="sr-only" for="recherche" i18n>Rechercher un événement</label><input id="recherche" name="q" [(ngModel)]="filters.q" maxlength="100" i18n-placeholder placeholder="Un nom, une envie…" type="search"><button class="button" type="submit" [disabled]="loading()">Rechercher <span aria-hidden="true">↗</span></button></div>
      <details [open]="hasAdvancedFilters()">
        <summary i18n>Filtres</summary>
        <div class="catalogue-filters">
          <label>Ville <input name="city" [(ngModel)]="filters.city" maxlength="100"></label>
          <label>Catégorie <input name="category" [(ngModel)]="filters.category" maxlength="100"></label>
          <label>Du <input type="date" name="from" [(ngModel)]="filters.from"></label>
          <label>Au <input type="date" name="to" [(ngModel)]="filters.to"></label>
          <label>Prix inférieur à (MAD) <input name="priceBelowMad" [ngModel]="filters.priceBelowMad" (ngModelChange)="filters.priceBelowMad = $event === null ? '' : String($event)" type="number" min="0" step="0.01"></label>
        </div>
      </details>
    </form>
    <div class="results-heading"><h2 i18n>Les événements</h2><span>Page {{ page() + 1 }}</span></div>
    @if (loading()) { <div class="loading-state" role="status"><span class="spinner"></span> Chargement du catalogue…</div> }
    @else if (error()) { <div class="empty-state"><p class="notice notice-error" role="alert">{{ error() }}</p><button class="button button-outline" (click)="loadAgain()" i18n>Réessayer</button></div> }
    @else if (events().length === 0) { <div class="empty-state"><span class="empty-symbol" aria-hidden="true">↗</span><h3 i18n>Aucun événement pour le moment.</h3><p>{{ activeSearch() ? 'Modifiez les filtres ou effacez votre recherche.' : 'Les événements publiés apparaîtront ici.' }}</p>@if (activeSearch() || page() > 0) { <button class="button button-outline" (click)="reset()" i18n>Revenir au catalogue</button> }</div> }
    @else {
      <div class="event-grid">@for (event of events(); track event.id; let i = $index) {
        <a class="event-card" [routerLink]="['/evenements', event.id]">
          <div class="event-art" [class.event-art-dark]="i % 3 === 1" [class.event-art-light]="i % 3 === 2" aria-hidden="true"><span class="card-watermark" i18n>tf.</span><span class="card-orbit"></span><span class="card-index">#{{ event.id.toString().padStart(3, '0') }}</span><span class="card-arrow">↗</span></div>
          <div class="event-card-copy">
            <span class="eyebrow">{{ event.category || 'ÉVÉNEMENT' }}</span>
            <h3>{{ event.name }}</h3>
            @if (event.description) { <p class="event-card-meta card-summary">{{ event.description }}</p> }
            @if (event.startsAt || event.venue) {
              <p class="event-card-meta">
                @if (event.startsAtLocal) { {{ formatDate(event.startsAtLocal) }} }
                @if (event.startsAtLocal && event.venue) { · }
                {{ event.venue }}
              </p>
            }
            <p class="event-card-meta">{{ event.availability === 'AVAILABLE' ? 'Places disponibles' : event.availability === 'SOLD_OUT' ? 'Complet' : 'Réservation indisponible' }}</p>
            @if (event.priceMad !== null) { <p class="event-card-meta">Dès {{ event.priceMad | currency:'MAD':'code' }}</p> }
            <span class="text-link">Découvrir l’événement <span aria-hidden="true">↗</span></span>
          </div>
        </a>
      }</div>
    }
    @if (unverified()) { <p role="status" i18n>Certaines fiches ne renseignent pas tous les critères choisis.</p> }
    <nav class="pagination" i18n-aria-label aria-label="Pagination du catalogue"><button class="button button-outline" [disabled]="page() === 0 || loading()" (click)="changePage(-1)" i18n>← Précédent</button><button class="button button-outline" [disabled]="!hasMore() || loading() || !!error()" (click)="changePage(1)" i18n>Suivant →</button></nav>
  </section>`,
  styles: [`.catalogue-filters { display: grid; grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr)); gap: .75rem; margin: 1rem 0; } .catalogue-filters input { display: block; width: 100%; } .card-summary { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }`]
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
  readonly hasMore = signal(false);
  readonly unverified = signal(false);
  readonly activeSearch = signal(false);
  private readonly retry = new Subject<void>();
  private applied = emptyFilters();
  filters = emptyFilters();
  protected readonly String = String;
  constructor() {
    combineLatest([this.route.queryParamMap, this.retry.pipe(startWith(undefined))]).pipe(
      switchMap(([params]) => {
        this.applied = emptyFilters();
        for (const key of Object.keys(this.applied) as (keyof CatalogueFilters)[]) this.applied[key] = params.get(key) ?? '';
        this.filters = { ...this.applied };
        this.activeSearch.set(Object.values(this.applied).some(Boolean));
        const p = Number(params.get('page') ?? '0');
        this.page.set(Number.isInteger(p) && p >= 0 && p <= 10000 ? p : 0);
        this.loading.set(true); this.error.set('');
        return this.api.filterEvents(this.applied, this.page()).pipe(catchError(error => {
          this.error.set(errorMessage(error));
          return of<CataloguePage>({ events: [], hasMore: false, unverifiedCriteria: [] });
        }));
      }), takeUntilDestroyed(inject(DestroyRef))
    ).subscribe(result => {
      this.events.set(result.events);
      this.hasMore.set(result.hasMore);
      this.unverified.set(result.unverifiedCriteria.length > 0);
      this.loading.set(false);
    });
  }
  hasAdvancedFilters(): boolean { return Object.entries(this.applied).some(([key, value]) => key !== 'q' && !!value); }
  private navigate(filters: CatalogueFilters, page: number): void {
    const values = Object.fromEntries(Object.entries(filters).filter(([, value]) => value.trim()).map(([key, value]) => [key, value.trim()]));
    void this.router.navigate([], { queryParams: { ...values, page } });
  }
  search(): void { this.navigate(this.filters, 0); }
  reset(): void { void this.router.navigate([], { queryParams: {} }); }
  changePage(delta: number): void { this.navigate(this.applied, this.page() + delta); }
  loadAgain(): void { this.retry.next(); }
}
