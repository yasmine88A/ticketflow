import { Component, inject } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from '../core/auth.service';
@Component({
  imports: [RouterLink],
  template: `<section class="container login-page"><div class="login-art" aria-hidden="true"><span>VOTRE<br>PROCHAINE<br><span class="red" i18n>DÉCOUVERTE.</span></span><span class="login-star">✳</span></div><div class="login-copy"><span class="eyebrow" i18n>BIENVENUE SUR TICKETFLOW</span><h1>On se retrouve<br>de l’autre côté.</h1><p i18n>Connectez-vous à votre compte pour réserver et retrouver vos événements.</p>
    @if (auth.connected()) { <a class="button button-large" [routerLink]="returnPath" i18n>Continuer ↗</a> }
    @else {
      <div class="booking-actions">
        <button class="button button-large" [disabled]="auth.busy()" (click)="auth.login(returnPath)">{{ auth.busy() ? 'Redirection…' : 'Se connecter avec Keycloak' }} <span aria-hidden="true">↗</span></button>
        <button class="button button-outline" [disabled]="auth.busy()" (click)="auth.register(returnPath)" i18n>Créer un compte</button>
      </div>
    }
    <p class="fine-print" i18n>Vous allez être redirigé vers notre service de connexion sécurisé.</p><a class="back-link" routerLink="/evenements" i18n>← Continuer à explorer le catalogue</a></div></section>`
})
export class LoginComponent {
  readonly auth = inject(AuthService);
  private readonly requested = inject(ActivatedRoute).snapshot.queryParamMap.get('retour') ?? '/mes-reservations';
  readonly returnPath = this.requested.startsWith('/') && !this.requested.startsWith('//') && !this.requested.startsWith('/connexion') ? this.requested : '/mes-reservations';
}
