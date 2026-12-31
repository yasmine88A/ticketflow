import { Injectable, computed, inject, signal } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { HttpInterceptorFn } from '@angular/common/http';
import { from, switchMap } from 'rxjs';
import Keycloak from 'keycloak-js';

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly keycloak = new Keycloak({
    url: document.querySelector<HTMLMetaElement>('meta[name="ticketflow-oidc-url"]')?.content ?? 'http://localhost:8180',
    realm: 'ticketflow', clientId: 'ticketflow-web'
  });
  readonly connected = signal(false);
  readonly subject = signal('');
  readonly isAdmin = signal(false);
  private readonly isEventManager = signal(false);
  readonly canManageEvents = computed(() => this.isAdmin() || this.isEventManager());
  private readonly hasSupportRole = signal(false);
  readonly canSupport = computed(() => this.isAdmin() || this.hasSupportRole());
  readonly isCustomer = signal(false);
  readonly name = signal('');
  readonly error = signal('');
  readonly busy = signal(false);

  async init(): Promise<void> {
    this.keycloak.onAuthLogout = () => {
      this.connected.set(false);
      this.subject.set('');
      this.isAdmin.set(false);
      this.isEventManager.set(false);
      this.hasSupportRole.set(false);
      this.isCustomer.set(false);
      this.name.set('');
    };
    this.keycloak.onAuthSuccess = () => this.sync();
    this.keycloak.onAuthRefreshSuccess = () => this.sync();
    this.keycloak.onAuthRefreshError = () => this.expired();
    this.keycloak.onTokenExpired = () => { void this.token().catch(() => this.expired()); };
    try {
      await this.keycloak.init({
        onLoad: 'check-sso', pkceMethod: 'S256', flow: 'standard',
        checkLoginIframe: false, silentCheckSsoFallback: false,
        silentCheckSsoRedirectUri: location.origin + '/silent-check-sso.html',
        messageReceiveTimeout: 5000
      });
      this.sync();
    } catch {
      this.error.set('La connexion est momentanément indisponible. Vérifiez que Keycloak est démarré puis rechargez la page.');
    }
  }

  private sync(): void {
    this.connected.set(!!this.keycloak.authenticated);
    this.subject.set(this.keycloak.subject ?? '');
    this.isAdmin.set(this.connected() && this.keycloak.hasRealmRole('ADMIN'));
    this.isEventManager.set(this.connected() && this.keycloak.hasRealmRole('EVENT_MANAGER'));
    this.hasSupportRole.set(this.connected() && this.keycloak.hasRealmRole('SUPPORT'));
    this.isCustomer.set(this.connected() && this.keycloak.hasRealmRole('CUSTOMER'));
    this.name.set(this.keycloak.tokenParsed?.['given_name'] ?? this.keycloak.tokenParsed?.['preferred_username'] ?? '');
    this.error.set('');
  }
  private expired(): void {
    this.keycloak.clearToken();
    this.error.set('Votre session a expiré. Connectez-vous à nouveau pour continuer.');
  }
  async token(): Promise<string | undefined> {
    if (!this.keycloak.authenticated) return undefined;
    try {
      await this.keycloak.updateToken(30);
      return this.keycloak.token;
    } catch (error) { this.expired(); throw error; }
  }
  async login(path = '/'): Promise<void> {
    return this.authenticate(path, false);
  }
  async register(path = '/mes-reservations'): Promise<void> {
    return this.authenticate(path, true);
  }
  private async authenticate(path: string, registration: boolean): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true); this.error.set('');
    const safePath = path.startsWith('/') && !path.startsWith('//') ? path : '/';
    try {
      const options = { redirectUri: location.origin + safePath };
      if (registration) await this.keycloak.register(options);
      else await this.keycloak.login(options);
    } catch {
      this.error.set('Redirection impossible. Rechargez la page et vérifiez Keycloak.');
      this.busy.set(false);
    }
  }
  async logout(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try { await this.keycloak.logout({ redirectUri: location.origin + '/' }); }
    catch { this.error.set('Déconnexion impossible. Réessayez.'); this.busy.set(false); }
  }
}

export const authGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  return auth.connected() || inject(Router).createUrlTree(['/connexion'], { queryParams: { retour: state.url } });
};

export const customerGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (!auth.connected()) {
    return router.createUrlTree(['/connexion'], { queryParams: { retour: state.url } });
  }
  return auth.isCustomer() || router.createUrlTree(['/acces-refuse']);
};

export const managementGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (!auth.connected()) {
    return router.createUrlTree(['/connexion'], { queryParams: { retour: state.url } });
  }
  return auth.canManageEvents() || router.createUrlTree(['/acces-refuse']);
};

export const supportGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);
  if (!auth.connected()) return router.createUrlTree(['/connexion'], { queryParams: { retour: state.url } });
  return auth.canSupport() || router.createUrlTree(['/acces-refuse']);
};

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  if (!request.url.startsWith('/api/') || request.url.startsWith('/api/v1/assistant/')) return next(request);
  const auth = inject(AuthService);
  return from(auth.token()).pipe(switchMap(token =>
    next(token ? request.clone({ setHeaders: { Authorization: 'Bearer ' + token } }) : request)));
};
