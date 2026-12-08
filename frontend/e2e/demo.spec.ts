import { test, expect, Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { openSync, closeSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { randomUUID } from 'node:crypto';

function demoPassword(username: string): string {
  // Test runner only: credentials live with the local realm, never in browser code.
  const realm = JSON.parse(readFileSync(path.resolve(__dirname, '../../infra/keycloak/ticketflow-realm.json'), 'utf8'));
  const value = realm.users.find((user: { username: string }) => user.username === username)?.credentials[0]?.value;
  if (!value) throw new Error('Compte de démonstration absent du realm');
  return value;
}

async function login(page: Page, username: string, password: string) {
  await page.getByRole('button', { name: 'Se connecter avec Keycloak' }).click();
  await expect(page).toHaveURL(/localhost:8180/);
  const authorization = new URL(page.url());
  expect(authorization.searchParams.get('response_type')).toBe('code');
  expect(authorization.searchParams.get('code_challenge_method')).toBe('S256');
  expect(authorization.searchParams.get('code_challenge')?.length).toBeGreaterThanOrEqual(43);
  // These are exclusively local synthetic demonstration credentials.
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(password);
  await page.locator('#kc-login').click();
  await expect(page).toHaveURL(/localhost:4200/);
  await expect(page.getByRole('button', { name: /Déconnexion/ })).toBeVisible();
}

test('catalogue public, recherche, détail, mise en page mobile et erreurs', async ({ page, request }) => {
  const consoleErrors: string[] = [];
  page.on('pageerror', error => consoleErrors.push(error.message));
  await page.goto('/');
  await expect(page.getByRole('heading', { name: /La prochaine/ })).toBeVisible();
  await page.screenshot({ path: 'test-results/accueil-bureau.png', fullPage: true });
  await page.getByRole('link', { name: /Explorer les événements/ }).click();
  await expect(page.locator('.event-card').first()).toBeVisible();
  const api = await request.get('http://localhost:8080/api/v1/events');
  expect(api.status()).toBe(200);
  const events = await api.json();
  expect(events.length).toBeGreaterThan(0);
  await page.getByRole('searchbox').fill('introuvable-xyz-987');
  await page.getByRole('button', { name: /Rechercher/ }).click();
  await expect(page.getByText('Aucun événement pour le moment.')).toBeVisible();
  await page.getByRole('button', { name: 'Revenir au catalogue' }).click();
  await expect(page.locator('.event-card').first()).toBeVisible();
  await page.locator('.event-card').first().click();
  await expect(page.getByRole('link', { name: /Se connecter pour réserver/ })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.screenshot({ path: 'test-results/detail-mobile.png', fullPage: true });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  await page.goto('/evenements/999999999');
  await expect(page.getByRole('alert')).toContainText('introuvable');
  expect(consoleErrors).toEqual([]);
});

test('connexion PKCE, confirmation, réservation, isolation Alice/Bob et déconnexion', async ({ page, request, browser }) => {
  await page.goto('/evenements');
  await page.locator('.event-card').first().click();
  const eventPath = new URL(page.url()).pathname;
  await page.getByRole('link', { name: /Se connecter pour réserver/ }).click();
  await login(page, 'alice', demoPassword('alice'));
  await expect(page).toHaveURL(new RegExp(eventPath + '$'));
  await page.getByRole('button', { name: 'Réserver', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
  await page.getByRole('button', { name: 'Annuler', exact: true }).click();
  await expect(page.getByRole('dialog')).not.toBeVisible();
  await page.getByRole('button', { name: 'Réserver', exact: true }).click();
  const createRequest = page.waitForRequest(req => req.url().endsWith('/api/v1/bookings') && req.method() === 'POST');
  const createResponse = page.waitForResponse(res => res.url().endsWith('/api/v1/bookings') && res.request().method() === 'POST');
  await page.getByRole('button', { name: 'Confirmer la réservation' }).click();
  const created = await createResponse;
  expect(created.status()).toBe(201);
  const booking = await created.json();
  const aliceAuth = (await createRequest).headers()['authorization'];
  expect(aliceAuth).toMatch(/^Bearer /);
  await expect(page.getByText('Places bloquées temporairement', { exact: true })).toBeVisible();
  const repeated = await request.post('http://localhost:8080/api/v1/bookings', {
    headers: { Authorization: aliceAuth, 'Idempotency-Key': (await createRequest).headers()['idempotency-key'] },
    data: { eventId: booking.eventId, tierId: booking.tierId, quantity: booking.quantity }
  });
  expect(repeated.status()).toBe(200);
  expect((await repeated.json()).id).toBe(booking.id);
  await page.getByRole('link', { name: /Voir mes réservations/ }).click();
  await expect(page.getByText('RÉSERVATION N° ' + booking.id, { exact: true })).toBeVisible();
  await page.screenshot({ path: 'test-results/reservations-alice.png', fullPage: true });
  // The service itself rejects unauthenticated traffic, independently of Gateway.
  for (const base of ['http://localhost:8080', 'http://localhost:8083']) {
    expect((await request.post(base + '/api/v1/bookings', { data: { eventId: booking.eventId } })).status()).toBe(401);
    const absent = await request.post(base + '/api/v1/bookings', {
      headers: { Authorization: aliceAuth, 'Idempotency-Key': randomUUID() },
      data: { eventId: 999999999, tierId: booking.tierId, quantity: 1 }
    });
    expect(absent.status()).toBe(404);
  }
  await page.getByRole('button', { name: /Déconnexion/ }).click();
  await expect(page).toHaveURL('http://localhost:4200/');
  await expect(page.getByRole('link', { name: /Connexion/ })).toBeVisible();
  // A separate context ensures Bob does not inherit Alice's session or cache.
  const bobContext = await browser.newContext();
  const bobPage = await bobContext.newPage();
  await bobPage.goto('http://localhost:4200/mes-reservations');
  await expect(bobPage).toHaveURL(/connexion/);
  const mineRequest = bobPage.waitForRequest(req => req.url().endsWith('/api/v1/me/bookings') && !!req.headers()['authorization']);
  await login(bobPage, 'bob', demoPassword('bob'));
  await expect(bobPage).toHaveURL(/mes-reservations/);
  const bobAuth = (await mineRequest).headers()['authorization'];
  await expect(bobPage.getByText('RÉSERVATION N° ' + booking.id, { exact: true })).not.toBeVisible();
  for (const base of ['http://localhost:8080', 'http://localhost:8083']) {
    const other = await request.get(base + '/api/v1/bookings/' + booking.id, { headers: { Authorization: bobAuth } });
    expect(other.status()).toBe(404);
    const mine = await request.get(base + '/api/v1/me/bookings?ownerSubject=alice', { headers: { Authorization: bobAuth } });
    expect((await mine.json()).some((item: { id: number }) => item.id === booking.id)).toBe(false);
  }
  expect((await request.post('http://localhost:8082/api/v1/events', {
    headers: { Authorization: bobAuth }, data: { name: 'Interdit' }
  })).status()).toBe(403);
  // Stop only this demo's services and verify persisted recovery after both restarts.
  test.setTimeout(240000);
  const outageLogPath = path.resolve(__dirname, '../../.local-run/outage-check.log');
  const outageLog = openSync(outageLogPath, 'w');
  try {
    // Direct file handles avoid retaining child-process pipes when Java restarts on Windows.
    execFileSync('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass',
      '-File', path.resolve(__dirname, '../../scripts/Test-EventOutage.ps1')], {
      env: { ...process.env, TICKETFLOW_TEST_TOKEN: bobAuth },
      timeout: 180000, stdio: ['ignore', outageLog, outageLog]
    });
  } finally { closeSync(outageLog); }
  expect(readFileSync(outageLogPath, 'utf8')).toContain('HTTP 202');
  await bobPage.getByRole('button', { name: /Déconnexion/ }).click();
  await expect(bobPage).toHaveURL('http://localhost:4200/');
  await bobContext.close();
});

// Test with real Keycloak accounts, Gateway routes and persisted H2 data.
test('administration du catalogue, publication, réservation et dépublication', async ({ page, request, browser }) => {
  test.setTimeout(150000);
  const label = 'DÉMO administration ' + Date.now();
  const finalName = label + ' finale';
  await page.goto('/administration');
  await expect(page).toHaveURL(/connexion/);
  await login(page, 'catalogue-admin', demoPassword('catalogue-admin'));
  await expect(page).toHaveURL(/\/administration$/);
  await expect(page.getByRole('link', { name: 'Administration', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Nouvel événement' }).click();
  await page.getByLabel('Nom', { exact: true }).fill(label);
  await page.getByLabel('Description', { exact: true }).fill('Concert et rencontres avec les artistes.');
  await page.getByLabel('Date et heure locales').fill('2027-06-20T18:30');
  await page.getByLabel('Lieu', { exact: true }).fill('Salle Horizon');
  await page.getByLabel('Catégorie', { exact: true }).fill('Musique');
  await page.getByLabel('Capacité de l’événement').fill('160');
  await page.getByLabel('Prix en MAD 1').fill('120.50');
  await page.getByLabel('Places 1', { exact: true }).fill('1');
  const create = page.waitForResponse(response =>
    response.url().endsWith('/api/v1/admin/events') && response.request().method() === 'POST');
  await page.getByRole('button', { name: 'Enregistrer le brouillon' }).click();
  const created = await create;
  expect(created.status()).toBe(201);
  const id = (await created.json()).event.id as number;
  const row = () => page.getByRole('listitem').filter({ hasText: label });
  await expect(row()).toContainText('Brouillon');
  for (const port of [8080, 8082]) {
    expect((await request.get('http://localhost:' + port + '/api/v1/events/' + id)).status()).toBe(404);
    expect((await request.get('http://localhost:' + port + '/api/events/' + id)).status()).toBe(404);
  }

  await row().getByRole('link', { name: 'Modifier' }).click();
  await expect(page.getByLabel('Date et heure locales')).toHaveValue('2027-06-20T18:30');
  await expect(page.getByLabel('Prix en MAD 1')).toHaveValue('120.5');
  await page.getByLabel('Nom', { exact: true }).fill(finalName);
  await page.getByLabel('Lieu', { exact: true }).fill('Grande Salle Horizon');
  await page.getByRole('button', { name: 'Enregistrer le brouillon' }).click();
  await expect(row()).toContainText(finalName);
  await expect(row()).toContainText('Grande Salle Horizon');
  await row().getByRole('button', { name: 'Publier', exact: true }).click();
  await expect(row()).toContainText('Publié');
  await page.screenshot({ path: 'test-results/administration-catalogue.png', fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  await page.screenshot({ path: 'test-results/administration-mobile.png', fullPage: true });
  await page.setViewportSize({ width: 1440, height: 1000 });

  const sessions = [];
  try {
    for (const username of ['alice', 'bob']) {
      const context = await browser.newContext();
      const customer = await context.newPage();
      sessions.push({ context, customer });
      await customer.goto('http://localhost:4200/mes-reservations');
      const mineRequest = customer.waitForRequest(req =>
        req.url().endsWith('/api/v1/me/bookings') && !!req.headers()['authorization']);
      await login(customer, username, demoPassword(username));
      const headers = { Authorization: (await mineRequest).headers()['authorization'] };
      await expect(customer.getByRole('link', { name: 'Administration', exact: true })).toHaveCount(0);
      await customer.goto('http://localhost:4200/administration');
      await expect(customer.getByRole('heading', { name: 'Accès refusé' })).toBeVisible();
      const ops = [
        { method: 'GET', path: '' }, { method: 'GET', path: '/' + id },
        { method: 'POST', path: '' }, { method: 'PUT', path: '/' + id },
        { method: 'POST', path: '/' + id + '/publish' }, { method: 'POST', path: '/' + id + '/unpublish' },
        { method: 'POST', path: '/' + id + '/close' }
      ];
      for (const port of [8080, 8082]) {
        const base = 'http://localhost:' + port + '/api/v1/admin/events';
        for (const op of ops) {
          const denied = await request.fetch(base + op.path, { method: op.method, headers });
          expect(denied.status(), username + ' port ' + port + ' ' + op.method + ' ' + op.path).toBe(403);
        }
      }
      if (username === 'bob') continue;
      await customer.goto('http://localhost:4200/evenements?q=' + encodeURIComponent(finalName));
      await customer.getByRole('link', { name: new RegExp(finalName) }).click();
      await expect(customer.getByRole('heading', { name: finalName })).toBeVisible();
      await expect(customer.getByText('Grande Salle Horizon')).toBeVisible();
      await expect(customer.getByText('160 personnes')).toBeVisible();
      await customer.getByRole('button', { name: 'Réserver', exact: true }).click();
      const reserved = customer.waitForResponse(res =>
        res.url().endsWith('/api/v1/bookings') && res.request().method() === 'POST');
      await customer.getByRole('button', { name: 'Confirmer la réservation' }).click();
      const reservation = await reserved;
      expect(reservation.status()).toBe(201);
      const held = await reservation.json();
      const bookingId = held.id;
      expect(held.totalMad).toBe(120.5);
      await customer.getByRole('link', { name: /Voir mes réservations/ }).click();
      await expect(customer.getByText('RÉSERVATION N° ' + bookingId, { exact: true })).toBeVisible();
      await customer.goto('http://localhost:4200/evenements/' + id);
      await expect(customer.getByText('Événement complet', { exact: true })).toBeVisible();

      await row().getByRole('button', { name: 'Dépublier' }).click();
      await page.getByRole('button', { name: 'Confirmer la dépublication' }).click();
      await expect(row()).toContainText('Brouillon');
      await customer.goto('http://localhost:4200/evenements?q=' + encodeURIComponent(finalName));
      await expect(customer.getByText('Aucun événement pour le moment.')).toBeVisible();
      await customer.goto('http://localhost:4200/evenements/' + id);
      await expect(customer.getByRole('heading', { name: 'Événement indisponible' })).toBeVisible();
      for (const port of [8080, 8083]) {
        const base = 'http://localhost:' + port + '/api/v1/bookings';
        expect((await request.post(base, {
          headers: { ...headers, 'Idempotency-Key': randomUUID() },
          data: { eventId: id, tierId: held.tierId, quantity: 1 }
        })).status()).toBe(404);
        expect((await request.get(base + '/' + bookingId, { headers })).status()).toBe(200);
      }
      const after = await (await request.get('http://localhost:8083/api/v1/me/bookings', { headers })).json();
      expect(after.filter((item: { eventId: number, status: string }) =>
        item.eventId === id && item.status === 'TEMPORARY')).toHaveLength(1);
      await customer.goto('http://localhost:4200/mes-reservations');
      await expect(customer.getByText('RÉSERVATION N° ' + bookingId, { exact: true })).toBeVisible();
    }
  } finally {
    for (const { context } of sessions) await context.close();
  }
});
