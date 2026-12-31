import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormArray, FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { finalize } from 'rxjs';
import { ApiService, TierDetails, errorMessage } from '../core/api.service';

@Component({
  imports: [ReactiveFormsModule, RouterLink],
  template: `
    <section class="container page admin-page">
      <a class="back-link" routerLink="/administration" i18n>← Administration du catalogue</a>
      <h1>{{ editing ? 'Modifier le brouillon' : 'Nouvel événement' }}<span class="red">.</span></h1>
      @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
      @if (loading()) {
        <div class="loading-state" role="status"><span class="spinner"></span> Chargement de l’événement…</div>
      } @else if (ready()) {
        @if (published()) {
          <p class="notice" i18n>La modification est réservée aux brouillons.</p>
        }
        <form class="catalogue-form" [formGroup]="form" (ngSubmit)="save()">
          <fieldset [disabled]="saving() || published()">
            <legend class="sr-only" i18n>Informations de l’événement</legend>
            <div class="admin-field admin-field-wide">
              <label for="event-name" i18n>Nom</label>
              <input id="event-name" formControlName="name" required maxlength="255">
            </div>
            <div class="admin-field admin-field-wide">
              <label for="event-description" i18n>Description</label>
              <textarea id="event-description" formControlName="description" required maxlength="4000" rows="4"></textarea>
            </div>
            <div class="admin-field">
              <label for="event-start" i18n>Date et heure locales (Maroc)</label>
              <input id="event-start" type="datetime-local" formControlName="startsAt" required>
              <label for="event-end" i18n>Fin prévue (heure du Maroc)</label>
              <input id="event-end" type="datetime-local" formControlName="endsAtLocal">
            </div>
            <div class="admin-field">
              <label for="event-venue" i18n>Lieu</label>
              <input id="event-venue" formControlName="venue" required maxlength="255">
              <label for="event-city" i18n>Ville</label>
              <input id="event-city" formControlName="city" maxlength="100" autocomplete="address-level2">
            </div>
            <div class="admin-field admin-field-wide">
              <label for="event-category" i18n>Catégorie</label>
              <input id="event-category" formControlName="category" required maxlength="100">
            </div>
            <div class="admin-field admin-field-wide">
              <label for="event-organizer" i18n>Nom public de l’organisateur</label>
              <input id="event-organizer" formControlName="organizerName" maxlength="160">
              <label for="event-notes" i18n>Modalités et consignes d’accès</label>
              <textarea id="event-notes" formControlName="attendanceNotes" maxlength="1600" rows="3"></textarea>
            </div>
            <div class="admin-field">
              <label for="event-capacity" i18n>Capacité de l’événement</label>
              <input id="event-capacity" type="number" formControlName="capacity" required min="1" max="2147483647" step="1">
              <small i18n>La somme des places par catégorie doit respecter cette capacité.</small>
            </div>
            <div class="admin-field admin-field-wide ticket-tiers" formArrayName="tiers">
              <h2 i18n>Catégories tarifaires</h2>
              @for (tier of tiers.controls; track tier; let i = $index) {
                <div class="ticket-tier-fields" [formGroupName]="i">
                  <div class="admin-field">
                    <label [for]="'tier-label-' + i">Nom du tarif {{ i + 1 }}</label>
                    <input [id]="'tier-label-' + i" formControlName="label" maxlength="100" required>
                  </div>
                  <div class="admin-field">
                    <label [for]="'tier-price-' + i">Prix en MAD {{ i + 1 }}</label>
                    <input [id]="'tier-price-' + i" type="number" formControlName="unitPriceMad" min="0" max="99999999.99" step="0.01" required>
                  </div>
                  <div class="admin-field">
                    <label [for]="'tier-capacity-' + i">Places {{ i + 1 }}</label>
                    <input [id]="'tier-capacity-' + i" type="number" formControlName="capacity" min="1" step="1" required>
                  </div>
                  <div class="admin-field">
                    <label [for]="'tier-limit-' + i">Limite par commande {{ i + 1 }}</label>
                    <input [id]="'tier-limit-' + i" type="number" formControlName="maxPerOrder" min="1" max="100" step="1" required>
                  </div>
                  @if (tiers.length > 1 && !published()) {
                    <button type="button" class="button button-small button-outline" (click)="tiers.removeAt(i)">Retirer le tarif {{ i + 1 }}</button>
                  }
                </div>
              }
              @if (!published()) {
                <button type="button" class="button button-small button-outline" [disabled]="tiers.length >= 12" (click)="addTier()" i18n>Ajouter un tarif</button>
              }
            </div>
          </fieldset>
          <div class="admin-form-actions">
            <a class="button button-outline" routerLink="/administration">{{ published() ? 'Retour' : 'Annuler' }}</a>
            @if (!published()) {
              <button class="button" type="submit" [disabled]="saving()">
                {{ saving() ? 'Enregistrement…' : 'Enregistrer le brouillon' }}
              </button>
            }
          </div>
        </form>
      }
    </section>
  `
})
export class AdminEventFormComponent {
  private readonly api = inject(ApiService);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id');
  readonly editing = this.id !== null;
  readonly loading = signal(this.editing);
  readonly ready = signal(!this.editing);
  readonly published = signal(false);
  readonly saving = signal(false);
  readonly error = signal('');
  readonly form = new FormGroup({
    name: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(255)] }),
    description: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(4000)] }),
    startsAt: new FormControl('', { nonNullable: true, validators: Validators.required }),
    endsAtLocal: new FormControl('', { nonNullable: true }),
    venue: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(255)] }),
    city: new FormControl('', { nonNullable: true, validators: Validators.maxLength(100) }),
    organizerName: new FormControl('', { nonNullable: true, validators: Validators.maxLength(160) }),
    attendanceNotes: new FormControl('', { nonNullable: true, validators: Validators.maxLength(1600) }),
    category: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(100)] }),
    capacity: new FormControl<number | null>(null, [Validators.required, Validators.min(1), Validators.max(2147483647)]),
    tiers: new FormArray([this.createTier()])
  });
  readonly tiers = this.form.controls.tiers;

  constructor() {
    if (!this.editing) return;
    const id = Number(this.id);
    if (!Number.isSafeInteger(id) || id < 1) {
      this.error.set('Cet événement est introuvable.');
      this.loading.set(false);
      return;
    }
    this.api.adminEvent(id).pipe(
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.loading.set(false))
    ).subscribe({
      next: ({ event, status }) => {
        this.form.patchValue({
          name: event.name,
          description: event.description ?? '',
          startsAt: event.startsAtLocal?.slice(0, 16) ?? '',
          endsAtLocal: event.endsAtLocal?.slice(0, 16) ?? '',
          venue: event.venue ?? '',
          city: event.city ?? '',
          organizerName: event.organizerName ?? '',
          attendanceNotes: event.attendanceNotes ?? '',
          category: event.category ?? '',
          capacity: event.capacity
        });
        this.tiers.clear();
        for (const offer of event.tiers) this.tiers.push(this.createTier(offer));
        if (!this.tiers.length && status === 'DRAFT') this.addTier();
        this.published.set(status !== 'DRAFT');
        this.ready.set(true);
      },
      error: error => this.error.set(errorMessage(error))
    });
  }

  save(): void {
    if (this.saving() || this.published()) return;
    const value = this.form.getRawValue();
    const { capacity } = value;
    const { startsAt, ...inputs } = value;
    const textFields = [value.name, value.description, value.venue, value.category];
    if (this.form.invalid || textFields.some(field => !field.trim())
        || capacity === null || !Number.isInteger(capacity)) {
      this.error.set('Renseignez tous les champs et indiquez une capacité entière positive.');
      return;
    }
    const tiers: TierDetails[] = [];
    for (const tier of value.tiers) {
      const { label, unitPriceMad, capacity: places, maxPerOrder } = tier;
      if (!label.trim() || unitPriceMad === null || !/^\d+(\.\d{1,2})?$/.test(String(unitPriceMad))
          || places === null || !Number.isInteger(places) || maxPerOrder === null || !Number.isInteger(maxPerOrder)
          || maxPerOrder > places) {
        this.error.set('Vérifiez le prix, les places et la limite de chaque catégorie.');
        return;
      }
      tiers.push({ label, unitPriceMad, capacity: places, maxPerOrder });
    }
    if (!tiers.length || tiers.reduce((sum, tier) => sum + tier.capacity, 0) > capacity) {
      this.error.set('Ajoutez au moins un tarif et respectez la capacité de l’événement.');
      return;
    }

    this.error.set('');
    this.saving.set(true);
    const details = { ...inputs, startsAtLocal: startsAt, capacity, tiers };
    const request = this.editing ? this.api.updateEvent(Number(this.id), details) : this.api.createEvent(details);
    request.pipe(
      takeUntilDestroyed(this.destroyRef),
      finalize(() => this.saving.set(false))
    ).subscribe({
      next: () => { void this.router.navigate(['/administration']); },
      error: error => this.error.set(errorMessage(error))
    });
  }

  addTier(): void {
    this.tiers.push(this.createTier());
  }

  private createTier(offer?: TierDetails) {
    return new FormGroup({
      label: new FormControl(offer?.label ?? (offer ? '' : 'Standard'), { nonNullable: true, validators: Validators.required }),
      unitPriceMad: new FormControl<number | null>(offer?.unitPriceMad ?? null, [
        Validators.required, Validators.min(0), Validators.max(99999999.99)
      ]),
      capacity: new FormControl<number | null>(offer?.capacity ?? null, [Validators.required, Validators.min(1)]),
      maxPerOrder: new FormControl<number | null>(offer?.maxPerOrder ?? 1, [
        Validators.required, Validators.min(1), Validators.max(100)
      ])
    });
  }

}
