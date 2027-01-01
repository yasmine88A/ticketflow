import { DatePipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { firstValueFrom } from 'rxjs';
import { ApiService, CustomerProfile, errorMessage } from '../core/api.service';

@Component({
  imports: [DatePipe, ReactiveFormsModule],
  template: `<section class="container page admin-page">
    <h1>Mon profil<span class="red">.</span></h1>
    @if (error()) { <p class="notice notice-error" role="alert">{{ error() }}</p> }
    @if (message()) { <p class="notice notice-success" role="status">{{ message() }}</p> }
    @if (profile(); as current) {
      @if (current.email) { <p>E-mail de connexion {{ current.email }}<br>{{ current.emailVerified ? 'Adresse vérifiée' : 'Adresse à vérifier' }}</p> }
      <form class="catalogue-form" [formGroup]="form" (ngSubmit)="save()">
        <fieldset [disabled]="busy()">
          <legend i18n>Nom affiché dans votre profil</legend>
          <div class="admin-field"><label for="profile-first" i18n>Prénom</label><input id="profile-first" formControlName="first" maxlength="80" autocomplete="given-name" required></div>
          <div class="admin-field"><label for="profile-last" i18n>Nom</label><input id="profile-last" formControlName="last" maxlength="80" autocomplete="family-name" required></div>
          <button class="button" [disabled]="form.invalid || busy()" i18n>Enregistrer mon profil</button>
        </fieldset>
      </form>
      <h2 i18n>Fermeture du compte</h2>
      @if (current.closureRequestedAt) {
        <p role="status">Demande enregistrée le {{ current.closureRequestedAt | date:'medium' }}. Les réservations et les billets restent consultables pendant son traitement.</p>
      } @else {
        <p i18n>La demande est enregistrée pour traitement. Les réservations et les justificatifs restent soumis aux règles de conservation.</p>
        <button class="button button-outline" [disabled]="busy()" (click)="confirm.showModal()" i18n>Demander la fermeture du compte</button>
      }
    } @else if (busy()) { <p role="status" i18n>Chargement de votre profil…</p> }
    @else { <button class="button button-outline" (click)="load()" i18n>Réessayer</button> }
    <dialog #confirm class="confirmation-dialog" aria-labelledby="closure-title"><div class="dialog-content">
      <h2 id="closure-title" i18n>Demander la fermeture du compte ?</h2>
      <div class="dialog-actions"><button class="button button-outline" autofocus (click)="confirm.close()" i18n>Retour</button>
        <button class="button" (click)="confirm.close(); requestClosure()" i18n>Confirmer la demande</button></div>
    </div></dialog>
  </section>`
})
export class ProfileComponent {
  private readonly api = inject(ApiService);
  readonly profile = signal<CustomerProfile | null>(null);
  readonly busy = signal(false);
  readonly message = signal('');
  readonly error = signal('');
  readonly form = new FormGroup({
    first: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(80)] }),
    last: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(80)] })
  });

  constructor() { void this.load(); }

  load() { return this.run(async () => {
    const current = await firstValueFrom(this.api.initializeProfile());
    this.profile.set(current);
    this.form.setValue({ first: current.firstName ?? '', last: current.lastName ?? '' });
  }); }

  save() { return this.run(async () => {
    if (this.form.invalid) return;
    const { first, last } = this.form.getRawValue();
    this.profile.set(await firstValueFrom(this.api.updateProfile(first, last)));
    this.message.set('Profil enregistré.');
  }); }

  requestClosure() { return this.run(async () => {
    this.profile.set(await firstValueFrom(this.api.requestProfileClosure()));
  }); }

  private async run(action: () => Promise<void>) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.message.set('');
    try { await action(); }
    catch (error) { this.error.set(errorMessage(error)); }
    finally { this.busy.set(false); }
  }
}
