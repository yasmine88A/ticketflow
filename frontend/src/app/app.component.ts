import { Component, effect, inject, signal } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth.service';
import { ApiService } from './core/api.service';
import { AssistantChatComponent } from './assistant/assistant-chat.component';
import { timeout } from 'rxjs';

@Component({
  selector: 'app-root', imports: [RouterLink, RouterLinkActive, RouterOutlet, AssistantChatComponent],
  template: `
    <a class="skip-link" href="#contenu" (click)="skipToContent($event, content)" i18n>Aller au contenu</a>
    <header class="site-header"><div class="container nav">
      <a class="brand" routerLink="/" i18n-aria-label aria-label="TicketFlow, accueil"><span class="brand-icon" aria-hidden="true">t<span>f</span></span>Ticket<span>Flow</span><span class="brand-dot">®</span></a>
      <nav i18n-aria-label aria-label="Navigation principale">
        <a routerLink="/evenements" routerLinkActive="active" ariaCurrentWhenActive="page" i18n>Les événements</a>
        @if (!auth.connected() || auth.isCustomer()) {
          <a routerLink="/mes-reservations" routerLinkActive="active" ariaCurrentWhenActive="page" i18n>Mes réservations</a>
        }
        @if (auth.isCustomer()) {
          <a routerLink="/mes-billets" routerLinkActive="active" ariaCurrentWhenActive="page" i18n>Mes billets</a>
          <a routerLink="/mes-notifications" routerLinkActive="active" ariaCurrentWhenActive="page" i18n>Notifications</a>
          <a routerLink="/mon-profil" routerLinkActive="active" ariaCurrentWhenActive="page" i18n>Mon profil</a>
        }
        @if (auth.canManageEvents()) {
          <a routerLink="/administration" routerLinkActive="active" ariaCurrentWhenActive="page">
            @if (auth.isAdmin()) { <ng-container i18n>Administration</ng-container> }
            @else { <ng-container i18n>Gestion des événements</ng-container> }
          </a>
        }
        @if (auth.canSupport()) {
          <a routerLink="/support" routerLinkActive="active" ariaCurrentWhenActive="page" i18n>Support</a>
        }
      </nav>
      <div class="account">
      @if (auth.connected()) {
        <span class="user-name" i18n>Bonjour {{ auth.name() }}</span>
        <button class="button button-small button-outline" [disabled]="auth.busy()" (click)="auth.logout()" i18n>Déconnexion <span aria-hidden="true">↗</span></button>
      } @else {
        <a class="button button-small" routerLink="/connexion" i18n>Connexion <span aria-hidden="true">↗</span></a>
      }
      </div>
    </div></header>
    @if (auth.error()) { <div class="container"><p class="notice notice-error" role="alert">{{ auth.error() }}</p></div> }
    @if (profileUnavailable()) {
      <div class="container"><p class="notice notice-error" role="alert">Votre profil est momentanément indisponible.
        <button class="button button-outline button-small" (click)="retryProfile()" i18n>Réessayer</button></p></div>
    }
    <main #content id="contenu" tabindex="-1"><router-outlet /></main>
    @for (subject of auth.connected() && auth.subject() ? [auth.subject()] : []; track subject) {
      <app-assistant-chat />
    }
    <footer class="site-footer"><div class="container footer-inner">
      <a class="brand footer-brand" routerLink="/">Ticket<span>Flow</span><span class="brand-dot">®</span></a>
      <p i18n>Les découvertes commencent ici.</p><span class="footer-note" i18n>Première version · Démonstration</span>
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

  skipToContent(event: MouseEvent, content: HTMLElement): void {
    event.preventDefault();
    content.focus({ preventScroll: true });
    content.scrollIntoView({ block: 'start' });
  }
}
