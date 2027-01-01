import { Routes } from '@angular/router';
import { customerGuard, managementGuard, supportGuard } from './core/auth.service';
import { HomeComponent } from './pages/home.component';
import { CatalogueComponent } from './pages/catalogue.component';
import { EventComponent } from './pages/event.component';
import { BookingsComponent } from './pages/bookings.component';
import { LoginComponent } from './pages/login.component';
import { AdminCatalogueComponent } from './pages/admin-catalogue.component';
import { AdminEventFormComponent } from './pages/admin-event-form.component';
import { EventSummaryComponent } from './pages/event-summary.component';
import { ForbiddenComponent } from './pages/forbidden.component';
import { CheckoutComponent } from './pages/checkout.component';
import { TicketsComponent } from './pages/tickets.component';
import { NotificationsComponent } from './pages/notifications.component';
import { TelegramComponent } from './pages/telegram.component';
import { ProfileComponent } from './pages/profile.component';
import { SupportComponent } from './pages/support.component';

export const routes: Routes = [
  { path: '', component: HomeComponent, title: 'TicketFlow — À vous de découvrir' },
  { path: 'evenements', component: CatalogueComponent, title: 'Le catalogue — TicketFlow' },
  { path: 'evenements/:id', component: EventComponent, title: 'Événement — TicketFlow' },
  { path: 'mes-reservations/telegram', component: TelegramComponent, canActivate: [customerGuard], title: 'Telegram — TicketFlow' },
  { path: 'mes-reservations', component: BookingsComponent, canActivate: [customerGuard], title: 'Mes réservations — TicketFlow' },
  { path: 'paiement/:id', component: CheckoutComponent, canActivate: [customerGuard], title: 'Paiement — TicketFlow' },
  { path: 'mes-billets', component: TicketsComponent, canActivate: [customerGuard], title: 'Mes billets — TicketFlow' },
  { path: 'mes-notifications', component: NotificationsComponent, canActivate: [customerGuard], title: 'Mes notifications — TicketFlow' },
  { path: 'mon-profil', component: ProfileComponent, canActivate: [customerGuard], title: 'Mon profil — TicketFlow' },
  { path: 'support', component: SupportComponent, canActivate: [supportGuard], title: 'Support — TicketFlow' },
  { path: 'connexion', component: LoginComponent, title: 'Connexion — TicketFlow' },
  { path: 'administration', component: AdminCatalogueComponent, canActivate: [managementGuard], title: 'Gestion des événements — TicketFlow' },
  { path: 'administration/nouveau', component: AdminEventFormComponent, canActivate: [managementGuard], title: 'Nouvel événement — TicketFlow' },
  { path: 'administration/:id/synthese', component: EventSummaryComponent, canActivate: [managementGuard], title: 'Synthèse de l’événement — TicketFlow' },
  { path: 'administration/:id', component: AdminEventFormComponent, canActivate: [managementGuard], title: 'Modifier un événement — TicketFlow' },
  { path: 'acces-refuse', component: ForbiddenComponent, title: 'Accès refusé — TicketFlow' },
  { path: '**', redirectTo: '' }
];
