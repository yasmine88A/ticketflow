import { Component, effect, inject, signal } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth.service';
import { ApiService } from './core/api.service';
import { AssistantChatComponent } from './assistant/assistant-chat.component';
import { timeout } from 'rxjs';

@Component({
  selector: 'app-root', imports: [RouterLink, RouterLinkActive, RouterOutlet, AssistantChatComponent],
  template: `
    <a class="skip-link" href="#contenu">Aller au contenu</a>
    <header class="site-header"><div class="container nav">
      <a class="brand" routerLink="/" aria-label="TicketFlow, accueil"><span class="brand-icon" aria-hidden="true">t<span>f</span></span>Ticket<span>Flow</span><span class="brand-dot">®</span></a>
      <nav aria-label="Navigation principale">
        <a routerLink="/evenements" routerLinkActive="active">Les événements</a>
        <a routerLink="/mes-reservations" routerLinkActive="active">Mes réservations</a>
        @if (auth.connected()) {
          <a routerLink="/mes-billets" routerLinkActive="active">Mes billets</a>
        }
        @if (auth.isCustomer()) {
          <a routerLink="/mes-notifications" routerLinkActive="active">Notifications</a>
          <a routerLink="/mon-profil" routerLinkActive="active">Mon profil</a>
        }
        @if (auth.canManageEvents()) {
          <a routerLink="/administration" routerLinkActive="active">{{ auth.isAdmin() ? 'Administration' : 'Gestion des événements' }}</a>
        }
        @if (auth.canSupport()) {
          <a routerLink="/support" routerLinkActive="active">Support</a>
        }
      </nav>
      <div class="account">
      @if (auth.connected()) {
        <span class="user-name">Bonjour {{ auth.name() }}</span>
        <button class="button button-small button-outline" [disabled]="auth.busy()" (click)="auth.logout()">Déconnexion <span aria-hidden="true">↗</span></button>
      } @else {
        <a class="button button-small" routerLink="/connexion">Connexion <span aria-hidden="true">↗</span></a>
      }
      </div>
    </div></header>
    @if (auth.error()) { <div class="container"><p class="notice notice-error" role="alert">{{ auth.error() }}</p></div> }
    @if (profileUnavailable()) {
      <div class="container"><p class="notice notice-error" role="alert">Votre profil est momentanément indisponible.
        <button class="button button-outline button-small" (click)="retryProfile()">Réessayer</button></p></div>
    }
    <main id="contenu"><router-outlet /></main>
    @for (subject of auth.connected() && auth.subject() ? [auth.subject()] : []; track subject) {
      <app-assistant-chat />
    }
    <footer class="site-footer"><div class="container footer-inner">
      <a class="brand footer-brand" routerLink="/">Ticket<span>Flow</span><span class="brand-dot">®</span></a>
      <p>Les découvertes commencent ici.</p><span class="footer-note">Première version · Démonstration</span>
    </div></footer>
  `
})
export class AppComponent {
  readonly auth = inject(AuthService);
  private readonly api = inject(ApiService);
  private readonly profileAttempt = signal(0);
  readonly profileUnavailable = signal(false);

  constructor() {
    effect(onCleanup => {
      this.profileAttempt();
      this.profileUnavailable.set(false);
      if (!this.auth.isCustomer() || !this.auth.subject()) return;
      const request = this.api.initializeProfile().pipe(timeout(8000)).subscribe({
        error: () => this.profileUnavailable.set(true)
      });
      onCleanup(() => request.unsubscribe());
    });
  }

  retryProfile(): void { this.profileAttempt.update(number => number + 1); }
}
