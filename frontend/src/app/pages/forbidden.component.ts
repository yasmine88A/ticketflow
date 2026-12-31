import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  imports: [RouterLink],
  template: `
    <section class="container page">
      <div class="empty-state">
        <h1 i18n>Accès refusé</h1>
        <p i18n>Ce compte ne dispose pas des droits d’administration du catalogue.</p>
        <a class="button" routerLink="/evenements" i18n>Retour au catalogue</a>
      </div>
    </section>
  `
})
export class ForbiddenComponent {}
