import { test, expect, Page, APIRequestContext, Browser } from '@playwright/test';
import { execFileSync, spawnSync } from 'node:child_process';
import { openSync, closeSync, readFileSync, writeFileSync, unlinkSync } from 'node:fs';
import path from 'node:path';
import { randomUUID } from 'node:crypto';
import type { AssistantTurn } from '../src/app/core/api.service';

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

test('catalogue public, recherche, détail, mise en page mobile et erreurs', async ({ page, request, browser }) => {
  const event = await createReservableEvent(request, browser);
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
  await page.getByRole('searchbox').fill(event.name);
  await page.getByRole('button', { name: /Rechercher/ }).click();
  await expect(page.getByRole('link', { name: new RegExp(event.name) })).toBeVisible();
  await page.getByRole('link', { name: new RegExp(event.name) }).click();
  await expect(page.getByRole('link', { name: /Se connecter pour réserver/ })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  await page.screenshot({ path: 'test-results/detail-mobile.png', fullPage: true });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
  await page.goto('/evenements/999999999');
  await expect(page.getByRole('alert')).toContainText('introuvable');
  expect(consoleErrors).toEqual([]);
});

test('catalogue filtres paginés, brouillon exclu et audit corrélé', async ({ page, request, browser }) => {
  test.setTimeout(150000);
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const prefix = `Filtre rendu ${Date.now()}`;
  const day = new Date(Date.now() + 2 * 86400000).toISOString().slice(0, 10);
  let auditId = '';
  try {
    for (let index = 1; index <= 15; index++) {
      const create = await request.post(gateway + '/api/v1/admin/events', {
        headers: { ...admin.headers, 'X-Request-Id': 'forged' },
        data: { name: `${prefix} ${index}`, description: 'Recette des filtres du catalogue.',
          startsAtLocal: day + 'T19:00', city: index === 14 ? 'Rabat' : 'Casablanca', venue: 'Salle de recette',
          category: 'Atelier', capacity: 2, tiers: [{ label: 'Standard', unitPriceMad: 60, capacity: 2, maxPerOrder: 2 }] }
      });
      expect(create.status(), await create.text()).toBe(201);
      auditId = create.headers()['x-request-id'];
      expect(auditId).toMatch(/^[0-9a-f-]{36}$/);
      const event = (await create.json()).event;
      if (index !== 15) expect((await request.post(`${gateway}/api/v1/admin/events/${event.id}/publish`,
        { headers: admin.headers })).status()).toBe(200);
    }
    await page.goto('/evenements');
    await page.getByText('Filtres', { exact: true }).click();
    await page.getByRole('searchbox').fill(prefix);
    await page.getByLabel('Ville', { exact: true }).fill('Casablanca');
    await page.getByLabel('Catégorie', { exact: true }).fill('Atelier');
    await page.getByLabel('Du', { exact: true }).fill(day);
    await page.getByLabel('Au', { exact: true }).fill(day);
    await page.getByLabel('Prix inférieur à (MAD)').fill('100');
    await page.getByRole('button', { name: /Rechercher/ }).click();
    const cards = page.locator('.event-card');
    await expect(cards).toHaveCount(12);
    await expect(cards.first().getByRole('heading')).toHaveText(`${prefix} 13`);
    await page.getByRole('button', { name: /Suivant/ }).click();
    await expect(cards).toHaveCount(1);
    await expect(cards.first().getByRole('heading')).toHaveText(`${prefix} 1`);
    await expect(page.getByRole('button', { name: /Suivant/ })).toBeDisabled();
    await expect(page.getByLabel('Ville', { exact: true })).toHaveValue('Casablanca');
    const log = path.resolve(__dirname, '../../.local-run/gateway.log');
    await expect.poll(() => readFileSync(log, 'utf8').split('\n').find(line => line.includes(auditId)))
      .toContain('method=POST resource=/api/v1/admin/events status=201');
  } finally { await admin.context.close(); }
});

test('connexion PKCE, confirmation, réservation, isolation Alice/Bob et déconnexion', async ({ page, request, browser }) => {
  const event = await createReservableEvent(request, browser);
  await page.goto('/evenements?q=' + encodeURIComponent(event.name));
  await page.getByRole('link', { name: new RegExp(event.name) }).click();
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

const gateway = 'http://localhost:8080';

async function demoSession(browser: Browser, username: string, path: string, endpoint: string, password = demoPassword(username)) {
  const context = await browser.newContext();
  const page = await context.newPage();
  try {
    await page.goto('http://localhost:4200' + path);
    const authenticated = page.waitForRequest(req =>
      new URL(req.url()).pathname === endpoint && !!req.headers()['authorization']);
    await login(page, username, password);
    return { context, page, headers: { Authorization: (await authenticated).headers()['authorization'] } };
  } catch (error) {
    await context.close();
    throw error;
  }
}

async function publishedEvent(
  request: APIRequestContext, headers: { Authorization: string }, startsAt: Date, unitPriceMad = 12.50,
  name = 'DÉMO paiement ' + Date.now()
) {
  const created = await request.post(gateway + '/api/v1/admin/events', {
    headers, data: {
      name, description: 'Recette TicketFlow', startsAt: startsAt.toISOString(),
      venue: 'Salle Horizon', category: 'Atelier', capacity: 2,
      tiers: [{ label: 'Standard', unitPriceMad, capacity: 2, maxPerOrder: 2 }]
    }
  });
  expect(created.status(), await created.text()).toBe(201);
  const event = (await created.json()).event;
  expect((await request.post(gateway + '/api/v1/admin/events/' + event.id + '/publish', { headers })).status()).toBe(200);
  return event;
}

async function createReservableEvent(request: APIRequestContext, browser: Browser) {
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  try {
    return await publishedEvent(request, admin.headers, new Date(Date.now() + 86_400_000));
  } finally {
    await admin.context.close();
  }
}

test('FR015 assistant public, brouillon invisible, catalogue inaccessible et reprise', async ({ page, request, browser }) => {
  const dataDirectory = process.env['TICKETFLOW_FR015_DATA_DIR'];
  test.skip(!dataDirectory, 'Activer la pile de démonstration dédiée à FR-015.');
  if (!dataDirectory) throw new Error('Dossier de recette manquant.');
  test.setTimeout(120000);
  const suffix = 'FR015 atelier ' + Date.now();
  const publicName = suffix + ' publié';
  const draftName = suffix + ' brouillon';
  const privateFixture = 'fixture-privee@example.invalid';
  const startsAt = new Date(Date.now() + 86_400_000).toISOString();
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  let publicId: number;
  let draftId: number;
  try {
    const create = async (name: string) => {
      const result = await request.post(gateway + '/api/v1/admin/events', { headers: admin.headers, data: {
        name, startsAt, description: privateFixture, venue: 'Salle Horizon', category: 'Atelier', capacity: 2,
        tiers: [{ label: 'Standard', unitPriceMad: 60, capacity: 2, maxPerOrder: 2 }]
      } });
      expect(result.status(), await result.text()).toBe(201);
      return (await result.json()).event.id as number;
    };
    publicId = await create(publicName);
    draftId = await create(draftName);
    expect((await request.post(gateway + '/api/v1/admin/events/' + publicId + '/publish', { headers: admin.headers })).status()).toBe(200);
    expect((await request.post(gateway + '/api/v1/assistant/events', { headers: admin.headers, data: {} })).status()).toBe(404);
  } finally { await admin.context.close(); }

  const assistantPath = '/api/v1/assistant/events';
  await page.goto('/');
  await expect(assistantLauncher(page)).toHaveCount(0);
  await expect(page.getByRole('navigation', { name: 'Navigation principale' }).getByRole('link', { name: 'Assistant', exact: true })).toHaveCount(0);
  await page.goto('/connexion');
  await login(page, 'alice', demoPassword('alice'));
  await page.setViewportSize({ width: 320, height: 640 });
  await assistantLauncher(page).focus();
  await page.keyboard.press('Enter');
  const panel = assistantPanel(page);
  await expect(panel.getByRole('textbox', { name: 'Votre message' })).toBeFocused();
  const bounds = await panel.boundingBox();
  expect(bounds).not.toBeNull();
  expect(bounds!.x).toBeGreaterThanOrEqual(0);
  expect(bounds!.x + bounds!.width).toBeLessThanOrEqual(320);
  expect(bounds!.y).toBeGreaterThanOrEqual(0);
  expect(bounds!.y + bounds!.height).toBeLessThanOrEqual(640);
  await page.keyboard.press('Escape');
  await expect(panel).toHaveCount(0);
  await expect(assistantLauncher(page)).toBeFocused();
  await assistantLauncher(page).click();
  console.log('Chat absent en visiteur, ouvert au clavier après connexion, panneau contenu sur mobile, Échap et retour du focus vérifiés.');
  const search = (query: string) => askAssistant(page, query);
  let response = await askAssistant(page, 'Je cherche ' + suffix, true);
  expect(response.status()).toBe(200);
  expect(response.request().headers()['authorization']).toBeUndefined();
  expect((await response.json() as AssistantTurn).events.map(item => item.id)).toEqual([publicId]);
  await expect(page.getByText(draftName, { exact: true })).not.toBeVisible();
  const detailResponse = page.waitForResponse(item => new URL(item.url()).pathname === assistantPath + '/' + publicId);
  await page.getByRole('button', { name: 'Voir la fiche de ' + publicName }).click();
  const detail = await detailResponse;
  expect(detail.status()).toBe(200);
  expect(await detail.json()).toEqual({
    id: publicId, name: publicName, startsAt: expect.any(String), venue: 'Salle Horizon',
    category: 'Atelier', priceMad: 60, availability: 'AVAILABLE', city: null, startsAtLocal: expect.any(String)
  });
  await expect(page.getByRole('heading', { level: 3, name: publicName }).last()).toBeVisible();
  await expect(page.getByRole('region', { name: publicName }).getByText('À partir de 60 MAD')).toBeVisible();
  await expect(page.getByText(privateFixture)).not.toBeVisible();
  expect((await request.get(gateway + assistantPath + '/' + draftId)).status()).toBe(404);
  console.log(`Fiche publique ${publicId} et prix 60 MAD affichés. Brouillon ${draftId} absent et fiche HTTP 404.`);

  response = await search('introuvable-' + randomUUID());
  expect(response.status()).toBe(200);
  expect((await response.json() as AssistantTurn).events).toEqual([]);
  await expect(lastAssistantReply(page)).toContainText('Aucun événement publié ne correspond');
  console.log('Recherche inconnue, HTTP 200 et message sans résultat.');

  const bindUrl = 'http://127.0.0.1:8087/mcp';
  const headers = { Accept: 'application/json, text/event-stream', 'Content-Type': 'application/json',
    'MCP-Protocol-Version': '2025-11-25' };
  const listTools = { jsonrpc: '2.0', id: 1, method: 'tools/list' };
  expect((await request.post(bindUrl, { headers, data: listTools })).status()).toBe(401);
  expect((await request.post(gateway + '/mcp', { headers, data: listTools })).status()).toBe(401);
  const token = readFileSync(path.join(dataDirectory, 'mcp-token'), 'utf8').trim();
  const mcpHeaders = { ...headers, Authorization: 'Bearer ' + token };
  expect((await fetch(bindUrl, { method: 'POST', headers: { ...mcpHeaders, Origin: 'http://localhost:4200' },
    body: JSON.stringify(listTools) })).status).toBe(403);
  const toolsResponse = await fetch(bindUrl, { method: 'POST', headers: mcpHeaders, body: JSON.stringify(listTools) });
  expect(toolsResponse.status).toBe(200);
  const tools = (await toolsResponse.json()).result.tools;
  expect(tools.map((tool: { name: string }) => tool.name).sort()).toEqual(['get_public_event', 'search_public_events']);
  const rejected = await fetch(bindUrl, { method: 'POST', headers: mcpHeaders, body: JSON.stringify({
    jsonrpc: '2.0', id: 2, method: 'tools/call', params: { name: 'search_public_events', arguments: { ownerSubject: 'fixture' } }
  }) });
  const rejectedCall = await rejected.json();
  expect(rejectedCall.error !== undefined || rejectedCall.result?.isError === true).toBe(true);
  console.log('MCP privé, accès anonyme et origine navigateur refusés, deux outils et schéma fermé vérifiés.');

  const outage = path.join(dataDirectory, 'catalogue.offline');
  writeFileSync(outage, '', { flag: 'wx' });
  try {
    response = await search(suffix);
    expect(response.status()).toBe(503);
    await expect(lastAssistantReply(page)).toContainText('Le catalogue est momentanément indisponible');
    expect((await request.get('http://localhost:8082/actuator/health')).status()).toBe(200);
    console.log('Lien MCP–catalogue interrompu, HTTP 503 et message de panne dans Brave. Event Service reste démarré.');
  } finally { unlinkSync(outage); }
  response = await search(suffix);
  expect(response.status()).toBe(200);
  expect((await response.json() as AssistantTurn).events.map(item => item.id)).toEqual([publicId]);
  await expect(lastAssistantReply(page).getByRole('button', { name: 'Voir la fiche de ' + publicName })).toBeVisible();
  console.log('Retrait de la panne, même événement public retrouvé dans Brave.');
});

async function askAssistant(page: Page, question: string, keyboard = false) {
  const panel = assistantPanel(page);
  const input = panel.getByRole('textbox', { name: 'Votre message' });
  await input.fill(question);
  const pending = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/assistant/search');
  if (keyboard) await input.press('Enter');
  else await panel.getByRole('button', { name: 'Envoyer', exact: true }).click();
  return pending;
}

function assistantLauncher(page: Page) { return page.getByRole('button', { name: 'Assistant du catalogue', exact: true }); }
function assistantPanel(page: Page) { return page.getByRole('dialog', { name: 'Assistant du catalogue' }); }
function lastAssistantReply(page: Page) {
  return assistantPanel(page).getByRole('group', { name: 'Réponse de l’assistant' }).last();
}

const morocco = 'Africa/Casablanca';

function publicDemoWeekend() {
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: morocco, dateStyle: 'short' }).format(new Date());
  const saturday = new Date(today + 'T12:00:00Z');
  const todayWeekday = saturday.getUTCDay();
  saturday.setUTCDate(saturday.getUTCDate() + (todayWeekday === 0 ? -1 : 6 - todayWeekday));
  const day = (days: number) => {
    const date = new Date(saturday);
    date.setUTCDate(date.getUTCDate() + days);
    return date.toISOString().slice(0, 10);
  };
  return { saturday: day(0), sunday: day(1), monday: day(2) };
}

test('FR015 filtres combinés à Casablanca et suivi strict après 18 h', async ({ page, request, browser }) => {
  test.skip(!process.env['TICKETFLOW_FR015_DATA_DIR'], 'Activer la pile de démonstration dédiée à FR-015.');
  test.setTimeout(160000);
  const dataset = publicDemoWeekend();
  const { saturday, sunday, monday } = dataset;
  const prefix = 'FR015 filtres ' + saturday + ' — ';
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const fixtures = [
    { label: 'Samedi à 16 h', day: saturday, time: '16:00', price: 60, match: true },
    { label: 'Limite à 18 h', day: sunday, time: '18:00', price: 70, match: true },
    { label: 'Dimanche à 19 h', day: sunday, time: '19:00', price: 80, match: true },
    { label: 'Budget à 100 DH', day: sunday, time: '19:00', price: 100 },
    { label: 'Ville de Rabat', day: sunday, time: '19:00', price: 80, city: 'Rabat' },
    { label: 'Hors du week-end', day: monday, time: '19:00', price: 80 },
    { label: 'Catégorie concert', day: sunday, time: '19:00', price: 80, category: 'Concert' },
    { label: 'Brouillon', day: sunday, time: '19:00', price: 80, draft: true },
    { label: 'Ville inconnue', day: sunday, time: '19:00', price: 80, city: '' }
  ];
  const ids = new Map<string, number>();
  try {
    const listing = await request.get(gateway + '/api/v1/admin/events?size=100', { headers: admin.headers });
    expect(listing.status()).toBe(200);
    const existing: { event: { id: number; name: string }; status: string }[] = (await listing.json()).items;
    for (const fixture of fixtures) {
      const name = prefix + fixture.label;
      const same = existing.find(candidate => candidate.event.name === name);
      let id = same?.event.id;
      if (id === undefined) {
        const created = await request.post(gateway + '/api/v1/admin/events', { headers: admin.headers, data: {
          name, description: 'Événement synthétique pour FR-015.', venue: 'Salle de recette',
          city: fixture.city ?? 'Casablanca', category: fixture.category ?? 'Atelier',
          startsAtLocal: fixture.day + 'T' + fixture.time, capacity: 10,
          tiers: [{ label: 'Standard', unitPriceMad: fixture.price, capacity: 10, maxPerOrder: 2 }]
        } });
        expect(created.status(), await created.text()).toBe(201);
        id = (await created.json()).event.id as number;
      }
      if (!fixture.draft && same?.status !== 'PUBLISHED') {
        expect((await request.post(gateway + '/api/v1/admin/events/' + id + '/publish', { headers: admin.headers })).status()).toBe(200);
      }
      ids.set(fixture.label, id);
    }
  } finally { await admin.context.close(); }

  const requiredModel = process.env['TICKETFLOW_FR015_MODEL_REQUIRED'] === '1';
  await page.goto('/connexion');
  await login(page, 'alice', demoPassword('alice'));
  const launcher = assistantLauncher(page);
  const panel = assistantPanel(page);
  await launcher.click();
  const firstQuestion = 'Je cherche un atelier à Casablanca ce week-end, à moins de 100 DH';
  const firstResponse = await askAssistant(page, firstQuestion);
  expect(firstResponse.status()).toBe(200);
  const first = await firstResponse.json() as AssistantTurn;
  expect(first.criteria).toMatchObject({ category: 'Atelier', city: 'Casablanca', from: saturday, to: sunday, priceBelowMad: 100 });
  expect(first.events.map(event => event.id).sort()).toEqual(fixtures.filter(fixture => fixture.match)
    .map(fixture => ids.get(fixture.label)).sort());
  for (const fixture of fixtures) {
    const heading = page.getByRole('heading', { name: prefix + fixture.label, exact: true });
    if (fixture.match) await expect(heading).toBeVisible();
    else await expect(heading).toHaveCount(0);
  }
  await expect(lastAssistantReply(page)).toContainText('je n’ai pas pu vérifier la ville');
  if (requiredModel) expect(first.interpretation).toBe('LLM');

  await panel.getByRole('button', { name: 'Fermer', exact: true }).click();
  await page.getByRole('navigation', { name: 'Navigation principale' }).getByRole('link', { name: 'Les événements' }).click();
  await expect(page).toHaveURL('http://localhost:4200/evenements');
  await launcher.click();
  await expect(panel.getByRole('log')).toContainText(firstQuestion);
  await expect(lastAssistantReply(page).getByRole('group', { name: 'Critères appliqués' })).toContainText('Moins de 100 DH');
  const followUpResponse = await askAssistant(page, 'Et parmi ceux-là, lesquels commencent après 18 h ?');
  expect(followUpResponse.status()).toBe(200);
  const followUp = await followUpResponse.json() as AssistantTurn;
  expect(followUp.conversationId).toBe(first.conversationId);
  expect(followUp.criteria).toEqual({ ...first.criteria, startsAfter: '18:00:00' });
  expect(followUp.events.map(event => event.id)).toEqual([ids.get('Dimanche à 19 h')]);
  expect(followUp.events[0].startsAtLocal).toBe(sunday + 'T19:00');
  const eveningName = prefix + 'Dimanche à 19 h';
  const latest = lastAssistantReply(page);
  const card = latest.getByRole('article').filter({ has: page.getByRole('heading', { name: eveningName }) });
  await expect(card.locator('time')).toHaveText(/19:00$/);
  await card.getByRole('button', { name: 'Voir la fiche de ' + eveningName }).click();
  await expect(page.getByRole('region', { name: eveningName }).locator('time')).toHaveText(/19:00$/);
  await expect(latest.getByRole('heading', { name: prefix + 'Limite à 18 h' })).toHaveCount(0);
  await expect(latest.getByRole('group', { name: 'Critères appliqués' })).toContainText('Après 18:00');
  await panel.getByRole('link', { name: 'Ouvrir la page de l’événement' }).click();
  await expect(page).toHaveURL(new RegExp('/evenements/' + ids.get('Dimanche à 19 h') + '$'));
  await expect(page.getByRole('main').getByText(/19:00$/)).toBeVisible();
  await expect(panel.getByRole('log')).toContainText(firstQuestion);
  if (requiredModel) expect(followUp.interpretation).toBe('LLM');
  console.log(`Week-end ${saturday}–${sunday}, résultats ${first.events.map(event => event.id).join(', ')} (${first.interpretation}), suivi ${followUp.events[0].id} (${followUp.interpretation}).`);
  const variant = await askAssistant(page, 'Montre-moi les ateliers à Casa ce weekend, sous les 100 dirhams.');
  expect((await variant.json() as AssistantTurn).events.map(event => event.id)).toEqual(first.events.map(event => event.id));
  const variantFollowUp = await askAssistant(page, 'Dans ces résultats, lesquels débutent après 18h30 ?');
  expect((await variantFollowUp.json() as AssistantTurn).events.map(event => event.id)).toEqual([ids.get('Dimanche à 19 h')]);
  console.log(`Heure stockée ${followUp.events[0].startsAt}, carte et fiche à 19:00, variantes de recherche et suivi validées.`);

  const unsupported = await askAssistant(page, 'Je cherche un atelier à Casablanca ce week-end, à moins de 100 USD');
  expect((await unsupported.json() as AssistantTurn).events).toEqual([]);
  await expect(lastAssistantReply(page)).toContainText('Je ne peux pas vérifier tous les critères');
  const cityMissing = await askAssistant(page, 'Je cherche un atelier à Marrakech ce week-end, à moins de 100 DH');
  expect((await cityMissing.json() as AssistantTurn).events).toEqual([]);
  await expect(lastAssistantReply(page)).toContainText('Je n’ai pas pu vérifier la ville');
  await page.getByRole('button', { name: /Déconnexion/ }).click();
  await expect(page).toHaveURL('http://localhost:4200/');
  await expect(launcher).toHaveCount(0);
  await expect(panel).toHaveCount(0);
  await page.goto('/connexion');
  await login(page, 'bob', demoPassword('bob'));
  await launcher.click();
  await expect(panel.getByRole('log')).not.toContainText(firstQuestion);
  const orphan = await askAssistant(page, 'Et parmi ceux-là, lesquels commencent après 18 h ?');
  expect((await orphan.json() as AssistantTurn).events).toEqual([]);
  await expect(lastAssistantReply(page)).toContainText('Je n’ai plus la recherche de départ');
  expect((await request.get(gateway + '/api/v1/assistant/events/' + ids.get('Brouillon'))).status()).toBe(404);
  console.log('Historique conservé après fermeture et navigation, effacé à la déconnexion et absent chez Bob.');
});

async function openCheckout(page: Page, eventId: number, quantity: number) {
  await page.goto('http://localhost:4200/evenements/' + eventId);
  if (quantity > 1) await page.getByLabel('Quantité', { exact: true }).fill(String(quantity));
  await page.getByRole('button', { name: 'Réserver', exact: true }).click();
  const created = page.waitForResponse(res => res.url().endsWith('/api/v1/bookings') && res.request().method() === 'POST');
  await page.getByRole('button', { name: 'Confirmer la réservation' }).click();
  const reservation = await created;
  expect(reservation.status()).toBe(201);
  const booking = await reservation.json();
  await page.getByRole('link', { name: /Voir mes réservations/ }).click();
  const row = page.locator('.booking-row').filter({
    has: page.getByText('RÉSERVATION N° ' + booking.id, { exact: true })
  });
  await expect(row.getByRole('link', { name: 'Paiement · Simulation' })).toBeVisible();
  await row.getByRole('link', { name: 'Paiement · Simulation' }).click();
  await expect(page.getByRole('heading', { name: /Paiement · Simulation/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Simuler une réussite' })).toBeEnabled();
  return booking;
}

const confirmedTopic = 'ticketflow.booking.confirmed.v1';
const kafkaCompose = ['compose', '-p', process.env['TICKETFLOW_KAFKA_TEST_PROJECT'] ?? 'ticketflow-kafka', '-f',
  path.resolve(__dirname, '../../infra/compose.kafka.yml')];

function bookingConfirmation(bookingId: number): Record<string, unknown> | undefined {
  const result = spawnSync('docker.exe', [...kafkaCompose, 'exec', '-T', 'kafka',
    '/opt/kafka/bin/kafka-console-consumer.sh', '--bootstrap-server', 'kafka:9092',
    '--topic', confirmedTopic, '--from-beginning', '--timeout-ms', '8500',
    '--property', 'print.key=true'], { encoding: 'utf8', timeout: 80000 });
  if (result.error) throw result.error;
  if (result.status !== 0 && !result.stderr.includes('TimeoutException')) throw new Error(result.stderr);
  const prefix = bookingId + '\t';
  const line = result.stdout.split(/\r?\n/).find(value => value.startsWith(prefix));
  return line ? JSON.parse(line.substring(prefix.length)) : undefined;
}

test('FR014-outbox confirme pendant la panne et publie après le retour de Kafka', async ({ request, browser }) => {
  test.skip(!process.env['TICKETFLOW_NOTIFICATION_OUTAGE_FILE'], 'Activer le laboratoire Kafka dédié à FR-014.');
  test.setTimeout(150000);
  const event = await createReservableEvent(request, browser);
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  try {
    const booking = await openCheckout(alice.page, event.id, 1);
    const docker = (...args: string[]) => execFileSync('docker.exe', [...kafkaCompose, ...args],
      { encoding: 'utf8', timeout: 55000, stdio: ['ignore', 'pipe', 'pipe'] });
    const broker = docker('ps', '-q', 'kafka').trim();
    expect(broker).toBeTruthy();
    try {
      docker('stop', 'kafka');
      expect(execFileSync('docker.exe', ['inspect', '--format', '{{.State.Status}}', broker], { encoding: 'utf8' }).trim())
        .toBe('exited');
      await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
      await expect(alice.page.getByText('Paiement simulé réussi', { exact: true })).toBeVisible();
      const status = await request.get(gateway + '/api/v1/bookings/' + booking.id, { headers: alice.headers });
      expect((await status.json()).status).toBe('CONFIRMED');
      console.log(`Kafka arrêté, réservation ${booking.id} confirmée et paiement réussi.`);
    } finally {
      docker('up', '-d', '--wait', 'kafka');
    }
    let observed: Record<string, unknown> | undefined;
    await expect.poll(() => {
      observed = bookingConfirmation(booking.id);
      return observed;
    }, { timeout: 65000 }).toMatchObject({
      type: 'BookingConfirmed', schemaVersion: 1, aggregateId: String(booking.id),
      payload: { eventId: event.id }, id: expect.any(String), correlationId: expect.any(String)
    });
    console.log(`Kafka relancé, réservation ${booking.id}, message ${observed?.['id']} trouvé sur ${confirmedTopic}.`);
  } finally { await alice.context.close(); }
});

test('FR014-notifications respecte les préférences, les doublons et une panne du canal', async ({ request, browser }) => {
  test.setTimeout(260000);
  const outage = process.env['TICKETFLOW_NOTIFICATION_OUTAGE_FILE'];
  test.skip(!outage, 'Activer le laboratoire Kafka dédié à FR-014.');
  if (!outage) throw new Error('Définissez le marqueur de panne dans le dossier de données de recette.');
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const bob = await demoSession(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
  const noticesPath = '/api/v1/me/notifications';
  const preferencesPath = '/api/v1/me/notification-preferences';
  type Notice = { bookingId: number; status: string; attempts: number };
  async function ownNotice(bookingId: number) {
    const response = await request.get(gateway + noticesPath, { headers: alice.headers });
    expect(response.status()).toBe(200);
    return (await response.json() as Notice[]).filter(row => row.bookingId === bookingId);
  }
  async function preferences(enabled: boolean) {
    await alice.page.getByRole('link', { name: 'Notifications', exact: true }).click();
    await alice.page.getByRole('checkbox', { name: /Recevoir les confirmations/ }).setChecked(enabled);
    await alice.page.getByRole('button', { name: 'Enregistrer mes préférences' }).click();
    await expect(alice.page.getByRole('status')).toContainText('Préférences enregistrées.');
  }
  async function pay() {
    const event = await createReservableEvent(request, browser);
    const booking = await openCheckout(alice.page, event.id, 1);
    await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
    await expect(alice.page.getByText('Paiement simulé réussi', { exact: true })).toBeVisible();
    return booking.id as number;
  }
  const initial = await (await request.get(gateway + preferencesPath, { headers: alice.headers })).json();
  try {
    await preferences(true);
    const delivered = await pay();
    await expect.poll(() => ownNotice(delivered), { timeout: 30000 })
      .toEqual([expect.objectContaining({ status: 'SIMULATED', attempts: 1 })]);
    const original = bookingConfirmation(delivered);
    expect(original).toBeDefined();
    execFileSync('docker.exe', [...kafkaCompose, 'exec', '-T', 'kafka',
      '/opt/kafka/bin/kafka-console-producer.sh', '--bootstrap-server', 'kafka:9092',
      '--topic', confirmedTopic, '--property', 'parse.key=true', '--sync'],
      { input: delivered + '\t' + JSON.stringify(original) + '\n', encoding: 'utf8', timeout: 80000 });
    const serviceLog = path.resolve(__dirname, '../../.local-run/notification-service.log');
    await expect.poll(() => readFileSync(serviceLog, 'utf8'), { timeout: 25000 })
      .toContain('Confirmation Kafka déjà enregistrée ' + original?.['id']);
    expect(await ownNotice(delivered)).toEqual([expect.objectContaining({ status: 'SIMULATED', attempts: 1 })]);
    console.log(`Réservation ${delivered}, doublon ${original?.['id']} traité, une simulation.`);

    await preferences(false);
    const skipped = await pay();
    await expect.poll(() => ownNotice(skipped), { timeout: 30000 })
      .toEqual([expect.objectContaining({ status: 'SKIPPED', attempts: 0 })]);
    console.log(`Réservation ${skipped}, préférence désactivée, aucune tentative.`);

    await preferences(true);
    writeFileSync(outage, '', { flag: 'wx' });
    try {
      const failed = await pay();
      await expect.poll(() => ownNotice(failed), { timeout: 35000 })
        .toEqual([expect.objectContaining({ status: 'FAILED', attempts: 3 })]);
      const reservation = await request.get(gateway + '/api/v1/bookings/' + failed, { headers: alice.headers });
      expect((await reservation.json()).status).toBe('CONFIRMED');
      const payments = await request.get(gateway + '/api/v1/payments/' + failed, { headers: alice.headers });
      expect(await payments.json()).toEqual([expect.objectContaining({ status: 'SUCCEEDED' })]);
      await alice.page.getByRole('link', { name: 'Notifications', exact: true }).click();
      await expect(alice.page.getByText('Simulation en échec', { exact: false }).first()).toBeVisible();
      await alice.page.screenshot({ path: 'test-results/fr014-notifications.png', fullPage: true });
      const bobHistory = await request.get(gateway + noticesPath + '?ownerSubject=alice', { headers: bob.headers });
      expect(bobHistory.status()).toBe(200);
      expect((await bobHistory.json() as Notice[]).some(row => [delivered, skipped, failed].includes(row.bookingId))).toBe(false);
      expect((await request.get(gateway + noticesPath)).status()).toBe(401);
      expect((await request.get('http://localhost:8083/internal/notifications/bookings/' + failed,
        { headers: alice.headers })).status()).toBe(401);
      console.log(`Réservation ${failed}, trois tentatives en échec, réservation confirmée, paiement réussi, historique isolé.`);
    } finally { unlinkSync(outage); }
  } finally {
    await request.put(gateway + preferencesPath, { headers: alice.headers, data: initial });
    await alice.context.close();
    await bob.context.close();
  }
});

function ticketProcess(action: 'Start' | 'Stop') {
  const log = openSync(path.resolve(__dirname, '../../.local-run/ticket-' + action.toLowerCase() + '-check.log'), 'w');
  try {
    const data = process.env['TICKETFLOW_E2E_DATA_DIR'];
    execFileSync('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass',
      '-File', path.resolve(__dirname, '../../scripts/Set-DemoTicketService.ps1'), '-Action', action,
      ...(data ? ['-DataDirectory', data] : [])], {
      timeout: 100000, stdio: ['ignore', log, log]
    });
  } finally { closeSync(log); }
}

test('FR014-programmation rappel et changements par canal, rejeu et panne', async ({ request, browser }) => {
  const outage = process.env['TICKETFLOW_NOTIFICATION_OUTAGE_FILE'];
  test.skip(!outage, 'Activer le laboratoire de notifications.');
  if (!outage) throw new Error('Marqueur de panne manquant.');
  test.setTimeout(170000);
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const bob = await demoSession(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const prefsUrl = gateway + '/api/v1/me/notification-preferences';
  const noticesUrl = gateway + '/api/v1/me/notifications';
  type Delivery = { id: string; bookingId: number; kind: string; channel: string; status: string; attempts: number };
  const original = await (await request.get(prefsUrl, { headers: alice.headers })).json();
  try {
    await alice.page.goto('/mes-notifications');
    await alice.page.getByLabel(/Recevoir les confirmations de réservation/).check();
    await alice.page.getByLabel('Rappel · Dans TicketFlow').check();
    await alice.page.getByLabel('Rappel · E-mail', { exact: true }).uncheck();
    await alice.page.getByLabel('Changement important · E-mail', { exact: true }).check();
    await alice.page.getByLabel('Changement important · Dans TicketFlow').uncheck();
    await alice.page.getByRole('button', { name: 'Enregistrer mes préférences' }).click();
    await expect(alice.page.getByRole('status')).toContainText('Préférences enregistrées.');
    const event = await publishedEvent(request, admin.headers, new Date(Date.now() + 3 * 3_600_000), 60, 'FR014 rappel ' + Date.now());
    const booking = await openCheckout(alice.page, event.id, 1);
    await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
    await expect(alice.page.getByText('Paiement simulé réussi', { exact: true })).toBeVisible();
    const own = async () => {
      const response = await request.get(noticesUrl, { headers: alice.headers });
      expect(response.status()).toBe(200);
      return ((await response.json()) as Delivery[]).filter(row => row.bookingId === booking.id);
    };
    const ofKind = async (kind: string) => (await own()).filter(row => row.kind === kind);
    await expect.poll(() => ofKind('REMINDER'), { timeout: 30000 }).toEqual([
      expect.objectContaining({ channel: 'IN_APP', status: 'SIMULATED', attempts: 1 })
    ]);
    const unpublish = await request.post(gateway + '/api/v1/admin/events/' + event.id + '/unpublish', { headers: admin.headers });
    expect(unpublish.status()).toBe(200);
    await expect.poll(() => ofKind('CHANGE'), { timeout: 30000 }).toEqual([
      expect.objectContaining({ channel: 'EMAIL', status: 'SIMULATED', attempts: 1 })
    ]);
    writeFileSync(outage, '', { flag: 'wx' });
    try {
      expect((await request.post(gateway + '/api/v1/admin/events/' + event.id + '/publish', { headers: admin.headers })).status()).toBe(200);
      await expect.poll(() => ofKind('CHANGE'), { timeout: 38000 }).toEqual([
        expect.objectContaining({ channel: 'EMAIL', status: 'FAILED', attempts: 3 }),
        expect.objectContaining({ channel: 'EMAIL', status: 'SIMULATED', attempts: 1 })
      ]);
    } finally { unlinkSync(outage); }
    await expect.poll(() => ofKind('CONFIRMATION'), { timeout: 15000 }).toEqual([
      expect.objectContaining({ channel: 'IN_APP', status: 'SIMULATED', attempts: 1 })
    ]);
    expect(await ofKind('REMINDER')).toHaveLength(1);
    expect(await ofKind('CHANGE')).toHaveLength(2);
    const others = await request.get(noticesUrl, { headers: bob.headers });
    expect(others.status()).toBe(200);
    expect(((await others.json()) as Delivery[]).some(row => row.bookingId === booking.id)).toBe(false);
    const bookingState = await request.get(gateway + '/api/v1/bookings/' + booking.id, { headers: alice.headers });
    expect((await bookingState.json()).status).toBe('CONFIRMED');
    console.log(`FR014 réservation ${booking.id} : rappel unique dans TicketFlow, retrait par e-mail simulé, republication en échec après trois tentatives, réservation toujours confirmée.`);
  } finally {
    await request.put(prefsUrl, { headers: alice.headers, data: original });
    await alice.context.close();
    await bob.context.close();
    await admin.context.close();
  }
});

test('FR019 Telegram lie Alice et Bob et limite la lecture à leurs réservations', async ({ request, browser }) => {
  const data = process.env['TICKETFLOW_TELEGRAM_DEMO_DATA_DIR'];
  test.skip(!data, 'Démarrer avec -TelegramDemo et indiquer le dossier de données de recette.');
  if (!data) return;
  test.setTimeout(150000);
  const secret = readFileSync(path.join(data, 'telegramwebhook-token'), 'utf8').trim();
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const bob = await demoSession(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
  const url = gateway + '/api/v1/me/telegram';
  let updateId = Date.now() * 100;
  const aliceChat = updateId + 30;
  const bobChat = updateId + 31;
  const buildUpdate = (chat: number, text: string, delaySeconds = 0) => ({
    update_id: ++updateId,
    message: { chat: { id: chat, type: 'private' }, from: { id: chat, is_bot: false },
      date: Math.floor(Date.now() / 1000) - delaySeconds, text }
  });
  const webhook = (update: unknown, key = secret) => fetch(gateway + '/webhooks/telegram', {
    method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Telegram-Bot-Api-Secret-Token': key },
    body: JSON.stringify(update)
  });
  const reply = async (chat: number, text: string) => {
    const response = await webhook(buildUpdate(chat, text));
    expect(response.status).toBe(200);
    return (await response.json() as { reply: string }).reply;
  };
  try {
    expect((await request.post(url + '/link-code')).status()).toBe(401);
    const event = await createReservableEvent(request, browser);
    const booking = await openCheckout(alice.page, event.id, 1);
    await alice.page.goto('/mes-reservations');
    await alice.page.getByRole('link', { name: 'Lier Telegram' }).click();
    await expect(alice.page.getByText(/Mode démo/)).toBeVisible();
    await alice.page.getByRole('button', { name: 'Générer un code' }).click();
    const code = alice.page.locator('.link-code');
    await expect(code).toBeVisible();
    const command = (await code.textContent())!.trim();
    const linkUpdate = buildUpdate(aliceChat, command);
    expect((await webhook(linkUpdate, 'incorrect')).status).toBe(401);
    const linked = await webhook(linkUpdate);
    expect((await linked.json()).reply).toContain('Compte TicketFlow lié');
    expect(await (await webhook(linkUpdate)).text()).toBe('');
    expect(await reply(bobChat, command)).toContain('invalide');
    await alice.page.getByRole('button', { name: 'Vérifier la liaison' }).click();
    await expect(alice.page.getByText('Votre compte est lié.')).toBeVisible();
    expect(await reply(aliceChat, '/reservations')).toContain(`Réservation n° ${booking.id}`);
    expect(await reply(aliceChat, `/reservation ${booking.id}`)).toContain(event.name);
    const bobCode = await (await request.post(url + '/link-code', { headers: bob.headers })).json();
    expect(await reply(bobChat, '/start ' + bobCode.value)).toContain('Compte TicketFlow lié');
    expect(await reply(bobChat, `/reservation ${booking.id}`)).toBe('Réservation introuvable dans votre compte.');
    expect(await reply(bobChat, '/reservation 999999999999999999')).toBe('Réservation introuvable dans votre compte.');
    expect(await reply(aliceChat, `annule la réservation ${booking.id}`)).toContain('en lecture seule');
    expect((await (await request.get(gateway + '/api/v1/bookings/' + booking.id, { headers: alice.headers })).json()).status)
      .toBe('TEMPORARY');
    expect(await reply(aliceChat, 'x'.repeat(300))).toContain('256 caractères');
    expect((await webhook(buildUpdate(aliceChat, 'x'.repeat(17000)))).status).toBe(413);
    expect(await (await webhook(buildUpdate(aliceChat, '/reservations', 700))).text()).toBe('');
    await alice.page.getByRole('button', { name: 'Révoquer la liaison et le code' }).click();
    await expect(alice.page.getByText('Votre compte n’est pas lié.')).toBeVisible();
    expect(await reply(aliceChat, '/reservations')).toContain('Liez votre compte');
    expect((await request.get('http://localhost:8083/internal/assistant/bookings', { headers: alice.headers })).status()).toBe(401);
    console.log(`FR019 réservation ${booking.id} : lecture Alice, réponse générique Bob, rejeu ignoré et révocation effective.`);
  } finally {
    await request.delete(url, { headers: alice.headers });
    await request.delete(url, { headers: bob.headers });
    await alice.context.close();
    await bob.context.close();
  }
});

test('simulation refusée et annulée, réussite, reprise des billets et isolation Alice/Bob', async ({ request, browser }) => {
  test.setTimeout(270000);
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  try {
    const event = await publishedEvent(request, admin.headers, new Date(Date.now() + 86_400_000), 60);
    const booking = await openCheckout(alice.page, event.id, 2);
    expect(booking.totalMad).toBe(120);
    await expect(alice.page.getByText(/Total.*120.*MAD/)).toBeVisible();
    await expect(alice.page.locator('input')).toHaveCount(0);
    const ticketsPath = '/api/v1/me/tickets?bookingId=' + booking.id;
    const attemptsPath = '/api/v1/payments/' + booking.id;
    const simulationPath = attemptsPath + '/simulate';
    for (const [action, result] of [
      ['Simuler un échec', 'Paiement simulé refusé'],
      ['Annuler la tentative', 'Tentative annulée']
    ]) {
      await alice.page.getByRole('button', { name: action }).click();
      await expect(alice.page.getByText(result, { exact: true })).toBeVisible();
      expect(await (await request.get(gateway + ticketsPath, { headers: alice.headers })).json()).toEqual([]);
      expect((await (await request.get(gateway + '/api/v1/bookings/' + booking.id, { headers: alice.headers })).json()).status)
        .toBe('TEMPORARY');
    }
    ticketProcess('Stop');
    let attempt: { id: string; status: string };
    try {
      const successful = alice.page.waitForResponse(res => res.url().endsWith(simulationPath) && res.request().method() === 'POST');
      await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
      const response = await successful;
      expect(response.status()).toBe(201);
      attempt = await response.json();
      expect(attempt.status).toBe('SUCCEEDED');
      await expect(alice.page.getByText('Réservation confirmée', { exact: true })).toBeVisible();
      await expect(alice.page.getByText('Émission des billets en cours.')).toBeVisible();
      const key = response.request().headers()['idempotency-key'];
      const replay = await request.post(gateway + simulationPath, {
        headers: { ...alice.headers, 'Idempotency-Key': key }, data: { scenario: 'SUCCESS' }
      });
      expect(replay.status()).toBe(200);
      expect((await replay.json()).id).toBe(attempt.id);
    } finally { ticketProcess('Start'); }
    await alice.page.getByRole('link', { name: 'Voir les billets' }).click({ timeout: 50000 });
    const codes = alice.page.locator('.ticket-code');
    await expect(codes).toHaveCount(2);
    const original = await codes.allTextContents();
    expect(new Set(original).size).toBe(2);
    await alice.page.reload();
    await expect(codes).toHaveCount(2);
    expect(await codes.allTextContents()).toEqual(original);
    const ownPayments = await request.get(gateway + attemptsPath, { headers: alice.headers });
    const history = await ownPayments.json();
    expect(history.map((item: { status: string }) => item.status).sort()).toEqual(['CANCELLED', 'FAILED', 'SUCCEEDED']);
    expect((await (await request.get(gateway + '/api/v1/events/' + event.id)).json()).tiers[0].available).toBe(0);

    const bob = await demoSession(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
    try {
      await bob.page.goto('http://localhost:4200/paiement/' + booking.id);
      await expect(bob.page.getByRole('alert')).toContainText('introuvable');
      await bob.page.goto('http://localhost:4200/mes-billets?reservation=' + booking.id);
      await expect(bob.page.getByText('Aucun billet disponible.')).toBeVisible();
      for (const endpoint of [gateway, 'http://localhost:8084']) {
        expect((await request.get(endpoint + '/api/v1/payments/attempts/' + attempt.id, { headers: bob.headers })).status()).toBe(404);
        expect(await (await request.get(endpoint + attemptsPath, { headers: bob.headers })).json()).toEqual([]);
        expect((await request.post(endpoint + simulationPath, {
          headers: { ...bob.headers, 'Idempotency-Key': randomUUID() }, data: { scenario: 'SUCCESS' }
        })).status()).toBe(404);
      }
      for (const endpoint of [gateway, 'http://localhost:8085']) {
        expect((await request.get(endpoint + '/api/v1/me/tickets/' + original[0], { headers: bob.headers })).status()).toBe(404);
      }
    } finally { await bob.context.close(); }

    const adminEvent = await publishedEvent(request, admin.headers, new Date(Date.now() + 86_400_000), 60);
    const adminBooking = await openCheckout(admin.page, adminEvent.id, 1);
    expect(adminBooking.totalMad).toBe(60);
    await expect(admin.page.getByText(/Total.*60.*MAD/)).toBeVisible();
    await admin.page.getByRole('button', { name: 'Simuler une réussite' }).click();
    await expect(admin.page.getByText('Paiement simulé réussi', { exact: true })).toBeVisible();
    await admin.page.getByRole('link', { name: 'Voir les billets' }).click();
    await expect(admin.page.locator('.ticket-code')).toHaveCount(1);
    expect((await request.get(gateway + '/api/v1/payments/attempts/' + attempt.id, { headers: admin.headers })).status()).toBe(404);
    expect((await request.get(gateway + '/api/v1/me/tickets/' + original[0], { headers: admin.headers })).status()).toBe(404);
  } finally {
    await alice.context.close();
    await admin.context.close();
  }
});

test('expiration réelle de la réservation avant paiement, aucun billet', async ({ request, browser }) => {
  test.setTimeout(155000);
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  try {
    const event = await publishedEvent(request, admin.headers, new Date(Date.now() + 55000));
    const booking = await openCheckout(alice.page, event.id, 1);
    await expect(alice.page.getByText('Réservation expirée', { exact: true })).toBeVisible({ timeout: 75000 });
    await expect(alice.page.getByRole('button', { name: 'Simuler une réussite' })).toHaveCount(0);
    const denied = await request.post(gateway + '/api/v1/payments/' + booking.id + '/simulate', {
      headers: { ...alice.headers, 'Idempotency-Key': randomUUID() }, data: { scenario: 'SUCCESS' }
    });
    expect(denied.status()).toBe(410);
    expect((await denied.json()).detail).toBe('La réservation a expiré.');
    const tickets = await request.get(gateway + '/api/v1/me/tickets?bookingId=' + booking.id, { headers: alice.headers });
    expect(await tickets.json()).toEqual([]);
  } finally {
    await alice.context.close();
    await admin.context.close();
  }
});

async function fillRegistration(page: Page, username: string, email: string, password: string) {
  await page.locator('#firstName').fill('Client');
  await page.locator('#lastName').fill('Recette');
  await page.locator('#email').fill(email);
  await page.locator('#username').fill(username);
  await page.locator('#password').fill(password);
  await page.locator('#password-confirm').fill(password);
  await page.locator('input[type="submit"]').click();
}

test('FR-005 inscription Keycloak, validation, profil unique et accès client', async ({ page, request }) => {
  test.setTimeout(120000);
  const username = 'recette-client-' + Date.now();
  const password = 'Recette-' + randomUUID();
  const loginPath = '/connexion?retour=%2Fmes-reservations';
  await page.goto(loginPath);
  await page.getByRole('button', { name: 'Se connecter avec Keycloak' }).click();
  await page.locator('#kc-registration a').click();
  await fillRegistration(page, username, username + '@example.test', 'court');
  await expect(page.locator('#input-error-password')).toBeVisible();
  await fillRegistration(page, username, 'alice@example.test', password);
  await expect(page.locator('#input-error-email')).toBeVisible();
  await fillRegistration(page, 'alice', username + '@example.test', password);
  await expect(page.locator('#input-error-username')).toBeVisible();

  await page.goto(loginPath);
  await page.getByRole('button', { name: 'Créer un compte' }).click();
  await expect(page).toHaveURL(/localhost:8180/);
  const authorization = new URL(page.url());
  expect(authorization.searchParams.get('response_type')).toBe('code');
  expect(authorization.searchParams.get('code_challenge_method')).toBe('S256');
  const createdProfile = page.waitForResponse(res => res.url().endsWith('/api/v1/me/profile') && res.request().method() === 'PUT');
  await fillRegistration(page, username, username + '@example.test', password);
  await expect(page).toHaveURL(/localhost:4200\/mes-reservations$/);
  const profileResponse = await createdProfile;
  expect(profileResponse.status()).toBe(200);
  const profile = await profileResponse.json();
  expect(profile.emailVerified).toBe(false);
  expect(profile.firstName).toBe('Client');
  const headers = { Authorization: profileResponse.request().headers()['authorization'] };
  const claims = JSON.parse(Buffer.from(headers.Authorization.split('.')[1], 'base64url').toString());
  expect(claims.realm_access.roles).toContain('CUSTOMER');
  expect(claims.realm_access.roles).not.toContain('ADMIN');
  await expect(page.getByRole('link', { name: 'Administration', exact: true })).toHaveCount(0);
  for (const endpoint of [gateway, 'http://localhost:8082']) {
    expect((await request.get(endpoint + '/api/v1/admin/events', { headers })).status()).toBe(403);
  }
  await page.getByRole('button', { name: /Déconnexion/ }).click();
  await expect(page).toHaveURL('http://localhost:4200/');
  await page.goto(loginPath);
  const restored = page.waitForResponse(res => res.url().endsWith('/api/v1/me/profile') && res.request().method() === 'PUT');
  await login(page, username, password);
  await expect(page).toHaveURL(/mes-reservations$/);
  const response = await restored;
  expect(response.status()).toBe(200);
  expect((await response.json()).createdAt).toBe(profile.createdAt);
});

async function requestCancellation(page: Page, bookingId: number) {
  await page.goto('http://localhost:4200/mes-reservations');
  const row = page.locator('.booking-row').filter({
    has: page.getByText('RÉSERVATION N° ' + bookingId, { exact: true })
  });
  await row.getByRole('button', { name: 'Annuler la réservation' }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
  const accepted = page.waitForResponse(res =>
    res.url().endsWith('/api/v1/bookings/' + bookingId + '/cancellation') && res.request().method() === 'PUT');
  await page.getByRole('button', { name: 'Confirmer l’annulation' }).click();
  return { response: await accepted, row };
}

test('FR-012 annulation non payée et payée, isolation, reprise et restitution', async ({ request, browser }) => {
  test.setTimeout(270000);
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const bob = await demoSession(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
  try {
    const event = await publishedEvent(request, admin.headers, new Date(Date.now() + 86_400_000), 60);
    const withheld = await openCheckout(alice.page, event.id, 2);
    const cancellationPath = (id: number) => '/api/v1/bookings/' + id + '/cancellation';
    for (const other of [bob, admin]) {
      for (const base of [gateway, 'http://localhost:8083']) {
        expect((await request.put(base + cancellationPath(withheld.id), { headers: other.headers })).status()).toBe(404);
      }
    }
    const available = async () => (await (await request.get(gateway + '/api/v1/events/' + event.id)).json()).tiers[0].available;
    expect(await available()).toBe(0);
    const cancelledHold = await requestCancellation(alice.page, withheld.id);
    expect(cancelledHold.response.status()).toBe(202);
    await expect(cancelledHold.row.getByText('Réservation annulée', { exact: true })).toBeVisible();
    expect(await available()).toBe(2);
    expect((await request.put(gateway + cancellationPath(withheld.id), { headers: alice.headers })).status()).toBe(200);
    const latePayment = await request.post(gateway + '/api/v1/payments/' + withheld.id + '/simulate', {
      headers: { ...alice.headers, 'Idempotency-Key': randomUUID() }, data: { scenario: 'SUCCESS' }
    });
    expect(latePayment.status()).toBe(409);
    expect(await available()).toBe(2);

    const paid = await openCheckout(alice.page, event.id, 2);
    await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
    await alice.page.getByRole('link', { name: 'Voir les billets' }).click();
    await expect(alice.page.locator('.ticket-code')).toHaveCount(2);
    const original = await alice.page.locator('.ticket-code').allTextContents();
    ticketProcess('Stop');
    try {
      const cancellation = await requestCancellation(alice.page, paid.id);
      expect(cancellation.response.status()).toBe(202);
      await expect(cancellation.row.getByText('Annulation en cours', { exact: true })).toBeVisible();
      await expect(cancellation.row.getByText('Invalidation des billets en cours.')).toBeVisible();
      expect(await available()).toBe(0);
    } finally { ticketProcess('Start'); }

    const paidRow = alice.page.locator('.booking-row').filter({
      has: alice.page.getByText('RÉSERVATION N° ' + paid.id, { exact: true })
    });
    await expect(paidRow.getByText('Réservation annulée', { exact: true })).toBeVisible({ timeout: 50000 });
    await expect(paidRow.getByText(/Remboursement simulé.*120.*MAD/)).toBeVisible();
    expect(await available()).toBe(2);
    const replay = await request.put(gateway + cancellationPath(paid.id), { headers: alice.headers });
    expect(replay.status()).toBe(200);
    expect((await replay.json()).refundAmountMad).toBe(120);
    await alice.page.reload();
    await paidRow.getByRole('link', { name: 'Voir les billets' }).click();
    await expect(alice.page.getByText(/Billet invalidé/)).toHaveCount(2);
    expect(await alice.page.locator('.ticket-code').allTextContents()).toEqual(original);
    expect(await available()).toBe(2);
    console.log(`FR-012 réservation ${paid.id} : mêmes deux billets invalidés après reprise, remboursement de 120 MAD et deux places disponibles.`);
  } finally {
    await bob.context.close();
    await alice.context.close();
    await admin.context.close();
  }
});

test('FR-012 billet et vente conservés si l’événement a commencé', async ({ request, browser }) => {
  test.setTimeout(165000);
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  try {
    const starts = Date.now() + 48000;
    const event = await publishedEvent(request, admin.headers, new Date(starts));
    const booking = await openCheckout(alice.page, event.id, 1);
    await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
    await expect(alice.page.getByRole('link', { name: 'Voir les billets' })).toBeVisible();
    await expect.poll(() => Date.now() >= starts, { timeout: 65000 }).toBe(true);
    const denied = await requestCancellation(alice.page, booking.id);
    expect(denied.response.status()).toBe(409);
    await expect(alice.page.getByRole('alert')).toContainText('délai d’annulation');
    await expect(denied.row.getByText('Réservation confirmée', { exact: true })).toBeVisible();
    await denied.row.getByRole('link', { name: 'Voir les billets' }).click();
    await expect(alice.page.getByText(/Billet actif/)).toBeVisible();
  } finally {
    await alice.context.close();
    await admin.context.close();
  }
});

test('FR-023 synthèse de la vente puis du remboursement et périmètre gestionnaire', async ({ request, browser }) => {
  test.setTimeout(240000);
  const admin = await demoSession(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await demoSession(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const signup = await browser.newContext();
  const managerName = 'recette-gestion-' + Date.now();
  const password = 'Recette-' + randomUUID();
  let manager: Awaited<ReturnType<typeof demoSession>> | undefined;
  const adminEvents = '/api/v1/admin/events';
  const name = 'DÉMO FR-023 ' + Date.now();
  try {
    const registration = await signup.newPage();
    await registration.goto('http://localhost:4200/connexion');
    await registration.getByRole('button', { name: 'Créer un compte' }).click();
    await fillRegistration(registration, managerName, managerName + '@example.test', password);
    await expect(registration.getByRole('button', { name: /Déconnexion/ })).toBeVisible();
    execFileSync('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass',
      '-File', path.resolve(__dirname, '../../scripts/Update-DemoRealm.ps1'), '-ManagerUsername', managerName],
    { stdio: 'pipe', timeout: 30000 });
    manager = await demoSession(browser, managerName, '/administration', adminEvents, password);
    const claims = JSON.parse(Buffer.from(manager.headers.Authorization.split('.')[1], 'base64url').toString());
    expect(claims.realm_access.roles).toContain('EVENT_MANAGER');
    expect(claims.realm_access.roles).not.toContain('ADMIN');
    await expect(manager.page.getByText('Aucun événement ne vous est affecté.')).toBeVisible();

    const startsAt = new Date(Date.now() + 86_400_000);
    const event = await publishedEvent(request, admin.headers, startsAt, 60, name);
    const outside = await request.post(gateway + adminEvents, {
      headers: admin.headers, data: { name: name + ' hors périmètre', description: 'Brouillon de contrôle FR-023',
        startsAt: startsAt.toISOString(), venue: 'Salle Horizon', category: 'Atelier', capacity: 2,
        tiers: [{ label: 'Standard', unitPriceMad: 60, capacity: 2, maxPerOrder: 2 }] }
    });
    expect(outside.status()).toBe(201);
    const outsideId = (await outside.json()).event.id;
    const summaryPath = adminEvents + '/' + event.id + '/summary';
    const outsidePath = adminEvents + '/' + outsideId + '/summary';
    const summaryUrl = 'http://localhost:4200/administration/' + event.id + '/synthese';
    const field = (page: Page, label: string) => page.locator('dl > div')
      .filter({ has: page.getByText(label, { exact: true }) }).locator('dd');
    const read = async () => {
      const response = await request.get(gateway + summaryPath, { headers: admin.headers });
      expect(response.status()).toBe(200);
      return response.json();
    };
    await admin.page.reload();
    const eventRow = admin.page.getByRole('listitem').filter({ has: admin.page.getByRole('heading', { name, exact: true }) });
    await eventRow.getByRole('link', { name: 'Voir la synthèse' }).click();
    await expect(admin.page).toHaveURL(summaryUrl);
    await expect(field(admin.page, 'Places disponibles')).toHaveText('2');
    await expect(field(admin.page, 'Montant net')).toHaveText(/^0[.,]00\s+MAD$/);
    const initial = await read();
    expect(initial).toMatchObject({
      inventory: { capacity: 2, available: 2, blocked: 0, confirmed: 0 },
      grossMad: 0, refundedMad: 0, netMad: 0
    });
    expect(initial.reservationsByStatus).toEqual({});
    await admin.page.getByLabel('Identifiant Keycloak du gestionnaire').fill(claims.sub);
    const assignment = admin.page.waitForResponse(response =>
      response.url().endsWith(adminEvents + '/' + event.id + '/manager') && response.request().method() === 'PUT');
    await admin.page.getByRole('button', { name: 'Enregistrer l’affectation' }).click();
    expect((await assignment).status()).toBe(204);
    await expect(admin.page.getByText('Affectation enregistrée.')).toBeVisible();

    const booking = await openCheckout(alice.page, event.id, 1);
    expect(booking.totalMad).toBe(60);
    expect(await read()).toMatchObject({
      inventory: { capacity: 2, available: 1, blocked: 1, confirmed: 0 }, reservationsByStatus: { TEMPORARY: 1 }
    });
    await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
    await expect(alice.page.getByText('Paiement simulé réussi', { exact: true })).toBeVisible();
    const ticketPath = `${gateway}/api/v1/me/tickets?bookingId=${booking.id}`;
    const ownTickets = async () => {
      const response = await request.get(ticketPath, { headers: alice.headers });
      expect(response.status()).toBe(200);
      return response.json();
    };
    await expect.poll(ownTickets).toEqual([expect.objectContaining({ status: 'ACTIVE' })]);
    const issued = await ownTickets() as { code: string }[];
    await expect.poll(read).toMatchObject({
      inventory: { available: 1, blocked: 0, confirmed: 1 },
      reservationsByStatus: { CONFIRMED: 1 }, grossMad: 60, refundedMad: 0, netMad: 60
    });
    await admin.page.getByRole('button', { name: 'Actualiser', exact: true }).click();
    await expect(field(admin.page, 'Places disponibles')).toHaveText('1');
    await expect(field(admin.page, 'Places confirmées')).toHaveText('1');
    await expect(field(admin.page, 'Montant net')).toHaveText(/60.*MAD/);

    const cancelled = await requestCancellation(alice.page, booking.id);
    expect(cancelled.response.status()).toBe(202);
    await expect(cancelled.row.getByText('Réservation annulée', { exact: true })).toBeVisible({ timeout: 45000 });
    const final = await read();
    expect(final).toMatchObject({
      inventory: { capacity: 2, available: 2, blocked: 0, confirmed: 0 },
      reservationsByStatus: { CANCELLED: 1 }, grossMad: 60, refundedMad: 60, netMad: 0
    });
    expect(final.reservationsByStatus).toEqual({ CANCELLED: 1 });
    expect(Number.isFinite(Date.parse(final.calculatedAt))).toBe(true);
    expect(await ownTickets()).toEqual([expect.objectContaining({ code: issued[0].code, status: 'INVALIDATED' })]);
    await cancelled.row.getByRole('link', { name: 'Voir les billets' }).click();
    await expect(alice.page.getByText(/Billet invalidé/)).toHaveCount(1);
    await expect(alice.page.locator('.ticket-code')).toHaveText(issued[0].code);

    await manager.page.reload();
    await expect(manager.page.getByRole('link', { name: 'Voir la synthèse' })).toHaveCount(1);
    await manager.page.getByRole('link', { name: 'Voir la synthèse' }).click();
    await expect(manager.page).toHaveURL(summaryUrl);
    await expect(field(manager.page, 'Places disponibles')).toHaveText('2');
    await expect(field(manager.page, 'Annulées')).toHaveText('1');
    await expect(field(manager.page, 'Ventes brutes')).toHaveText(/60.*MAD/);
    await expect(field(manager.page, 'Remboursements')).toHaveText(/60.*MAD/);
    await expect(field(manager.page, 'Montant net')).toHaveText(/^0[.,]00\s+MAD$/);
    await expect(manager.page.locator('time')).toBeVisible();
    await expect(manager.page.getByRole('button', { name: 'Enregistrer l’affectation' })).toHaveCount(0);
    const scoped = await request.get(gateway + summaryPath, { headers: manager.headers });
    expect(scoped.status()).toBe(200);
    expect(Object.keys(await scoped.json()).sort()).toEqual(
      ['calculatedAt', 'eventId', 'eventName', 'grossMad', 'inventory', 'netMad', 'refundedMad', 'reservationsByStatus']);

    await manager.page.screenshot({ path: 'test-results/fr023-synthese-brave.png', fullPage: true });
    for (const endpoint of [gateway, 'http://localhost:8082']) {
      expect((await request.get(endpoint + outsidePath, { headers: manager.headers })).status()).toBe(404);
      expect((await request.get(endpoint + summaryPath, { headers: alice.headers })).status()).toBe(403);
      expect((await request.put(endpoint + adminEvents + '/' + event.id + '/manager', {
        headers: manager.headers, data: { managerSubject: null }
      })).status()).toBe(403);
    }
    await manager.page.goto('http://localhost:4200/administration/' + outsideId + '/synthese');
    await expect(manager.page.getByRole('alert')).toContainText('n’est pas accessible');
    console.log(`FR-023 événement ${event.id}, réservation ${booking.id}, synthèse ${summaryUrl}`);
  } finally {
    await manager?.context.close();
    await signup.close();
    await alice.context.close();
    await admin.context.close();
  }
});
