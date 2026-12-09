import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { AuthService } from './core/auth.service';

@Component({
  selector: 'app-root', imports: [RouterLink, RouterLinkActive, RouterOutlet],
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
        @if (auth.isAdmin()) {
          <a routerLink="/administration" routerLinkActive="active">Administration</a>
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
    <main id="contenu"><router-outlet /></main>
    <footer class="site-footer"><div class="container footer-inner">
      <a class="brand footer-brand" routerLink="/">Ticket<span>Flow</span><span class="brand-dot">®</span></a>
      <p>Les découvertes commencent ici.</p><span class="footer-note">Première version · Démonstration</span>
    </div></footer>
  `
})
export class AppComponent { readonly auth = inject(AuthService); }
