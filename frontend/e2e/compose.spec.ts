import { expect, test, APIRequestContext, APIResponse, Browser, Page, Response } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { request as httpsRequest } from 'node:https';
import path from 'node:path';

const app = process.env.TICKETFLOW_COMPOSE_WEB;
const identity = process.env.TICKETFLOW_COMPOSE_IDENTITY ?? 'http://localhost:18180';
const realm = JSON.parse(readFileSync(path.resolve(__dirname, '../../infra/keycloak/ticketflow-realm.json'), 'utf8'));
type DemoUser = { username: string; credentials: { value: string }[] };

async function signIn(browser: Browser, username: string, pagePath: string, apiPath: string) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
  const page = await context.newPage();
  try {
    await page.goto(`${app}/connexion?retour=${encodeURIComponent(pagePath)}`);
    const session = page.waitForRequest(request => new URL(request.url()).pathname === apiPath && !!request.headers().authorization);
    await page.getByRole('button', { name: 'Se connecter avec Keycloak' }).click();
    await expect(page).toHaveURL(url => url.origin === identity);
    const auth = new URL(page.url());
    expect(auth.searchParams.get('code_challenge_method')).toBe('S256');
    const account = (realm.users as DemoUser[]).find(user => user.username === username)!;
    await page.locator('#username').fill(username);
    await page.locator('#password').fill(account.credentials[0].value);
    await page.locator('#kc-login').click();
    await expect(page.getByRole('button', { name: /Déconnexion/ })).toBeVisible();
    return { context, page, headers: { Authorization: (await session).headers().authorization } };
  } catch (error) {
    await context.close();
    throw error;
  }
}

function bookingRow(page: Page, id: number) {
  return page.locator('.booking-row').filter({ has: page.getByText(`RÉSERVATION N° ${id}`, { exact: true }) });
}

async function heldBooking(request: APIRequestContext, response: APIResponse | Response, headers: { Authorization: string }) {
  expect([201, 202]).toContain(response.status());
  const booking = await response.json();
  const read = async () => {
    const current = await request.get(`${app}/api/v1/bookings/${booking.id}`, { headers });
    expect(current.status()).toBe(200);
    return current.json();
  };
  await expect.poll(read, { timeout: 75000 }).toMatchObject({ status: 'TEMPORARY' });
  return read();
}

function syntheticEvent() {
  return { name: 'Atelier TicketFlow ' + Date.now(), description: 'Atelier de démonstration.',
    startsAt: new Date(Date.now() + 3_600_000).toISOString(),
    organizerName: 'Collectif Horizon', attendanceNotes: 'Présentez votre billet à l’entrée.',
    venue: 'Salle Horizon', city: 'Casablanca', category: 'Atelier', capacity: 2,
    tiers: [{ label: 'Standard', capacity: 2, maxPerOrder: 2, unitPriceMad: 60 }] };
}

for (const crash of [false, true]) {
  test(crash ? 'Compose PostgreSQL · annulation et reprise après arrêt de Ticket' :
    'Compose PostgreSQL · réservation, paiement, billet et remboursement', async ({ browser, request }, info) => {
    test.skip(!app, 'Activez la pile PostgreSQL isolée.');
    test.skip(crash && !process.env.TICKETFLOW_TEST_TICKET_CRASH, 'Autorisez la panne isolée de Ticket.');
    test.setTimeout(240000);
    const admin = await signIn(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
    const alice = await signIn(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
    const bob = await signIn(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
    try {
      const name = 'Atelier de démonstration PostgreSQL ' + Date.now();
      const adminUrl = `${app}/api/v1/admin/events`;
      const created = await request.post(adminUrl, { headers: admin.headers, data: {
        name, description: 'Atelier de découverte TicketFlow.', startsAt: new Date(Date.now() + 86_400_000).toISOString(),
        venue: 'Salle Horizon', city: 'Casablanca', category: 'Atelier', capacity: 2,
        attendanceNotes: 'Présentez votre billet à l’entrée.',
        tiers: [{ label: 'Standard', capacity: 2, maxPerOrder: 2, unitPriceMad: 60 }]
      } });
      expect(created.status(), await created.text()).toBe(201);
      const { event } = await created.json();
      expect((await request.post(`${adminUrl}/${event.id}/publish`, { headers: admin.headers })).status()).toBe(200);

      await alice.page.goto(`${app}/evenements/${event.id}`);
      await alice.page.getByRole('button', { name: 'Réserver', exact: true }).click();
      const createdBooking = alice.page.waitForResponse(response => response.url().endsWith('/api/v1/bookings') && response.request().method() === 'POST');
      await alice.page.getByRole('button', { name: 'Confirmer la réservation' }).click();
      const reserved = await createdBooking;
      const booking = await heldBooking(request, reserved, alice.headers);
      expect(booking).toMatchObject({ status: 'TEMPORARY', totalMad: 60 });
      await alice.page.goto(`${app}/mes-reservations`);
      const row = bookingRow(alice.page, booking.id);
      await row.getByRole('link', { name: 'Paiement · Simulation' }).click();
      await alice.page.getByRole('button', { name: 'Simuler une réussite' }).click();
      await expect(alice.page.getByText('Paiement simulé réussi', { exact: true })).toBeVisible({ timeout: 55000 });
      await alice.page.getByRole('link', { name: 'Voir les billets' }).click();
      const code = alice.page.locator('.ticket-code');
      await expect(code).toHaveCount(1);
      const original = await code.textContent();
      const bobTickets = await request.get(`${app}/api/v1/me/tickets?bookingId=${booking.id}`, { headers: bob.headers });
      expect(await bobTickets.json()).toEqual([]);

      await alice.page.goto(`${app}/mes-reservations`);
      await expect(row.getByText('Consignes Présentez votre billet à l’entrée.')).toBeVisible();
      const ticketContainer = 'ticketflow-rendu-ticket-service-1';
      if (crash) execFileSync('docker.exe', ['kill', '--signal', 'KILL', ticketContainer],
        { stdio: ['ignore', 'pipe', 'pipe'], timeout: 20000 });
      try {
        await row.getByRole('button', { name: 'Annuler la réservation' }).click();
        await alice.page.getByRole('button', { name: 'Confirmer l’annulation' }).click();
        if (crash) {
          await expect(row.getByText('Invalidation des billets en cours.')).toBeVisible();
        }
      } finally {
        if (crash) execFileSync('docker.exe', ['start', ticketContainer], { stdio: ['ignore', 'pipe', 'pipe'], timeout: 20000 });
      }
      await expect(row.getByText(/Remboursement simulé.*60.*MAD/)).toBeVisible({ timeout: 95000 });
      await row.getByRole('link', { name: 'Voir les billets' }).click();
      await expect(alice.page.getByText(/Billet invalidé/)).toHaveCount(1);
      await expect(code).toHaveText(original!);
      const summary = await request.get(`${adminUrl}/${event.id}/summary`, { headers: admin.headers });
      expect(summary.status()).toBe(200);
      expect(await summary.json()).toMatchObject({ grossMad: 60, refundedMad: 60, netMad: 0,
        inventory: { available: 2, confirmed: 0 }, reservationsByStatus: { CANCELLED: 1 } });
      await admin.page.goto(`${app}/administration/${event.id}/synthese`);
      await expect(admin.page.getByText('Montant net')).toBeVisible();
      await admin.page.screenshot({ path: info.outputPath('synthese-postgresql.png'), fullPage: true });
      console.log(`PostgreSQL${crash ? ' après arrêt brutal de Ticket' : ''} · événement ${event.id}, réservation ${booking.id} · remboursement 60 MAD, même billet invalidé, deux places disponibles.`);
    } finally {
      await Promise.all([admin.context.close(), alice.context.close(), bob.context.close()]);
    }
  });
}

test('Compose rôles · profil, organisateur, support et audit corrélé', async ({ browser, request }, info) => {
  test.skip(!app, 'Activez la pile PostgreSQL isolée.');
  test.setTimeout(260000);
  const admin = await signIn(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const manager = await signIn(browser, 'organisateur-demo', '/administration', '/api/v1/admin/events');
  const support = await signIn(browser, 'support-demo', '/support', '/api/v1/support/health');
  const alice = await signIn(browser, 'alice', '/mon-profil', '/api/v1/me/profile');
  const bob = await signIn(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
  try {
    const adminEvents = `${app}/api/v1/admin/events`;
    const profile = `${app}/api/v1/me/profile`;
    const outside = await request.post(adminEvents, { headers: admin.headers, data: syntheticEvent() });
    expect(outside.status()).toBe(201);
    const outsideId = (await outside.json()).event.id;
    expect((await request.put(`${adminEvents}/${outsideId}`, { headers: manager.headers, data: syntheticEvent() })).status()).toBe(404);
    expect((await request.post(`${adminEvents}/${outsideId}/publish`, { headers: manager.headers })).status()).toBe(404);
    expect((await request.get(`${adminEvents}/${outsideId}/summary`, { headers: manager.headers })).status()).toBe(404);
    expect((await request.post(adminEvents, { headers: alice.headers, data: syntheticEvent() })).status()).toBe(403);
    const own = await request.post(adminEvents, {
      headers: { ...manager.headers, 'X-Request-Id': 'client-supplied' }, data: syntheticEvent()
    });
    expect(own.status()).toBe(201);
    const ownId = (await own.json()).event.id;
    const receipt = own.headers()['x-request-id'];
    expect(receipt).toMatch(/^[0-9a-f-]{36}$/);
    expect((await request.put(`${adminEvents}/${ownId}/manager`, { headers: manager.headers, data: { managerSubject: null } })).status()).toBe(403);
    expect((await request.put(`${adminEvents}/${ownId}`, { headers: manager.headers, data: syntheticEvent() })).status()).toBe(200);
    expect((await request.post(`${adminEvents}/${ownId}/publish`, { headers: manager.headers })).status()).toBe(200);
    expect((await request.get(`${adminEvents}/${ownId}/summary`, { headers: manager.headers })).status()).toBe(200);
    expect((await request.post(`${adminEvents}/${ownId}/archive`, { headers: manager.headers })).status()).toBe(409);
    const event = await (await request.get(`${app}/api/v1/events/${ownId}`)).json();
    expect(event.organizerName).toBe('Collectif Horizon');
    const reserve = await request.post(`${app}/api/v1/bookings`, { headers: { ...alice.headers, 'Idempotency-Key': randomUUID() },
      data: { eventId: ownId, tierId: event.tiers[0].id, quantity: 1 }
    });
    const id = (await heldBooking(request, reserve, alice.headers)).id;
    const supportPath = `${app}/api/v1/support/bookings/${id}`;
    const diagnostic = await request.get(supportPath, { headers: support.headers });
    expect(diagnostic.status()).toBe(200);
    expect(await diagnostic.json()).toEqual({ id, status: 'TEMPORARY', cancellationStage: null, ticketsIssued: false });
    expect((await request.get(supportPath, { headers: bob.headers })).status()).toBe(403);
    expect((await request.get(supportPath, { headers: manager.headers })).status()).toBe(403);
    expect((await request.get(supportPath, { headers: admin.headers })).status()).toBe(200);
    expect((await request.get(`${app}/api/v1/bookings/${id}`, { headers: support.headers })).status()).toBe(403);
    expect((await request.put(`${adminEvents}/${ownId}`, { headers: support.headers, data: syntheticEvent() })).status()).toBe(403);
    expect((await request.get(profile, { headers: support.headers })).status()).toBe(403);
    const health = await request.get(`${app}/api/v1/support/health`, { headers: support.headers });
    expect(health.status()).toBe(200);
    expect(await health.json()).toMatchObject({ services: { 'keycloak': true, 'booking-service': true,
      'config-server': true, 'discovery-server': true }, gatewayServerErrors: expect.any(Number) });
    await support.page.getByLabel('Référence de réservation').fill(String(id));
    await support.page.getByRole('button', { name: 'Consulter l’état' }).click();
    await expect(support.page.getByText('Places bloquées temporairement')).toBeVisible();
    await support.page.getByRole('button', { name: 'Actualiser les services' }).click();
    await expect(support.page.getByText('discovery-server · Disponible', { exact: true })).toBeVisible();
    await support.page.screenshot({ path: info.outputPath('support-postgresql.png'), fullPage: true });

    const initialProfile = await (await request.get(profile, { headers: alice.headers })).json();
    await alice.page.getByLabel('Prénom', { exact: true }).fill('Alice Démonstration');
    await alice.page.getByRole('button', { name: 'Enregistrer mon profil' }).click();
    await expect(alice.page.getByText('Profil enregistré.')).toBeVisible();
    const edited = await (await request.get(profile, { headers: alice.headers })).json();
    expect(edited).toMatchObject({ firstName: 'Alice Démonstration', email: initialProfile.email });
    const mineBob = await (await request.put(profile, { headers: bob.headers })).json();
    expect(mineBob.firstName).not.toBe(edited.firstName);
    if (!edited.closureRequestedAt) {
      await alice.page.getByRole('button', { name: 'Demander la fermeture du compte' }).click();
      await alice.page.getByRole('button', { name: 'Confirmer la demande' }).click();
      await expect(alice.page.getByText(/Demande enregistrée le/)).toBeVisible();
    }
    const first = await request.put(`${profile}/closure-request`, { headers: alice.headers });
    expect(first.status()).toBe(202);
    const repeat = await request.put(`${profile}/closure-request`, { headers: alice.headers });
    expect(await repeat.json()).toEqual(await first.json());
    expect((await (await request.get(profile, { headers: bob.headers })).json()).closureRequestedAt).toBeNull();
    await request.patch(profile, { headers: alice.headers, data: { firstName: initialProfile.firstName, lastName: initialProfile.lastName } });

    const cancelled = await request.put(`${app}/api/v1/bookings/${id}/cancellation`, { headers: alice.headers });
    expect(cancelled.status()).toBe(202);
    await expect.poll(async () => (await (await request.get(supportPath, { headers: support.headers })).json()).status).toBe('CANCELLED');
    expect((await request.post(`${adminEvents}/${ownId}/close`, { headers: manager.headers })).status()).toBe(200);
    expect((await request.post(`${adminEvents}/${ownId}/archive`, { headers: manager.headers })).status()).toBe(200);
    expect((await request.post(`${adminEvents}/${ownId}/publish`, { headers: manager.headers })).status()).toBe(409);
    expect((await request.get(`${app}/api/v1/events/${ownId}`)).status()).toBe(404);
    await expect.poll(() => execFileSync('docker.exe', ['logs', '--tail', '200', 'ticketflow-rendu-gateway-1'],
      { encoding: 'utf8', stdio: ['ignore','pipe','pipe'], timeout: 20000 })
      .split('\n').find(line => line.includes(receipt))).toContain(`status=201 target=/api/v1/admin/events/${ownId}`);
    console.log(`Rôles · événement ${ownId}, réservation ${id} · périmètre, support, profil et journal corrélé validés.`);
  } finally {
    await Promise.all([admin.context.close(), manager.context.close(), support.context.close(), alice.context.close(), bob.context.close()]);
  }
});

test('Compose accessibilité · navigation au clavier sur mobile', async ({ page }) => {
  test.skip(!app, 'Activez la pile isolée.');
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(`${app}/evenements`);
  await expect(page.getByRole('main')).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Aller au contenu' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
  await expect(page).toHaveURL(`${app}/evenements`);
  await expect(page.getByRole('link', { name: 'Les événements' })).toHaveAttribute('aria-current', 'page');
  await expect(page.locator('html')).toHaveAttribute('lang', 'fr');
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
});

test('Compose identité · inscription et adresse vérifiée via Mailpit', async ({ page, request }) => {
  const mailbox = process.env.TICKETFLOW_TEST_MAILBOX;
  test.skip(!app || !mailbox || !process.env.TICKETFLOW_TEST_VERIFY_EMAIL, 'Démarrez avec -MailTest -VerifyEmail.');
  test.setTimeout(140000);
  const account = 'recette-adresse-' + Date.now();
  const email = account + '@example.test';
  const password = 'Recette-' + randomUUID();
  await page.goto(`${app}/connexion?retour=%2Fmon-profil`);
  await page.getByRole('button', { name: 'Créer un compte' }).click();
  await expect(page).toHaveURL(url => url.origin === identity);
  await page.locator('#firstName').fill('Compte');
  await page.locator('#lastName').fill('Recette');
  await page.locator('#email').fill(email);
  await page.locator('#username').fill(account);
  await page.locator('#password').fill(password);
  await page.locator('#password-confirm').fill(password);
  await page.locator('form#kc-register-form input[type=submit]').click();

  let messageId: string | undefined;
  await expect.poll(async () => {
    const response = await request.get(`${mailbox}/api/v1/messages`);
    expect(response.status()).toBe(200);
    const result = await response.json() as { messages: { ID: string; To: { Address: string }[] }[] };
    messageId = result.messages.find(message => message.To.some(to => to.Address === email))?.ID;
    return Boolean(messageId);
  }, { timeout: 35000 }).toBe(true);
  const received = await request.get(`${mailbox}/api/v1/message/${messageId}`);
  expect(received.status()).toBe(200);
  const mail = await received.json() as { Text: string; HTML: string };
  const link = mail.HTML.match(/href="([^"]+\/login-actions\/action-token\?[^"]+)"/)?.[1]?.replaceAll('&amp;', '&')
    ?? mail.Text.match(/https?:\/\/[^\s<>]+\/login-actions\/action-token\?[^\s<>]+/)?.[0];
  if (!link || new URL(link).origin !== identity) throw new Error('Lien local de vérification absent.');
  await page.goto(link);
  const continueLink = page.locator('#kc-info-message a').filter({ hasText: /cliquer|cliquez|click|continuer|continue/i });
  if (await continueLink.isVisible()) await continueLink.click();
  if (new URL(page.url()).origin === identity) {
    await page.goto(`${app}/connexion?retour=%2Fmon-profil`);
    await page.getByRole('button', { name: 'Se connecter avec Keycloak' }).click();
    if (await page.locator('#kc-login').isVisible()) {
      await page.locator('#username').fill(account);
      await page.locator('#password').fill(password);
      await page.locator('#kc-login').click();
    }
  }
  await expect(page.getByText(/Adresse vérifiée$/)).toBeVisible();
  await expect(page.getByRole('navigation').getByRole('link', { name: 'Administration' })).toHaveCount(0);
  console.log('Keycloak · lien local Mailpit utilisé, profil client et adresse vérifiée.');
});

test('Compose SMTP · confirmation reçue dans Mailpit sans doublon au rejeu', async ({ browser, request }) => {
  const mailbox = process.env.TICKETFLOW_TEST_MAILBOX;
  test.skip(!app || !mailbox, 'Activez le profil Mailpit local.');
  test.setTimeout(220000);
  const admin = await signIn(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await signIn(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const prefs = `${app}/api/v1/me/notification-preferences`;
  const original = await (await request.get(prefs, { headers: alice.headers })).json();
  try {
    expect((await request.put(prefs, { headers: alice.headers, data: {
      confirmationsEnabled: original.confirmationsEnabled,
      channels: [{ kind: 'CONFIRMATION', channel: 'EMAIL', enabled: true }]
    } })).status()).toBe(200);
    const created = await request.post(`${app}/api/v1/admin/events`, { headers: admin.headers, data: syntheticEvent() });
    expect(created.status()).toBe(201);
    const eventId = (await created.json()).event.id;
    const published = await request.post(`${app}/api/v1/admin/events/${eventId}/publish`, { headers: admin.headers });
    expect(published.status()).toBe(200);
    const event = (await published.json()).event;
    const reserve = await request.post(`${app}/api/v1/bookings`, { headers: { ...alice.headers, 'Idempotency-Key': randomUUID() },
      data: { eventId, tierId: event.tiers[0].id, quantity: 1 } });
    const id = (await heldBooking(request, reserve, alice.headers)).id;
    const payment = () => request.post(`${app}/api/v1/payments/${id}/simulate`,
      { headers: { ...alice.headers, 'Idempotency-Key': key }, data: { scenario: 'SUCCESS' } });
    const key = randomUUID();
    const paid = await payment();
    expect(paid.status()).toBe(201);
    const messages = async () => {
      const response = await request.get(`${mailbox}/api/v1/messages`);
      expect(response.status()).toBe(200);
      const list = await response.json() as { messages: { Subject: string; To: { Address: string }[] }[] };
      return list.messages.filter(message => message.Subject === `TicketFlow · Réservation n° ${id}`);
    };
    await expect.poll(messages, { timeout: 45000 }).toEqual([
      expect.objectContaining({ To: [expect.objectContaining({ Address: 'alice@example.test' })] })
    ]);
    expect([200, 201]).toContain((await payment()).status());
    await expect.poll(async () => {
      const notices = await request.get(`${app}/api/v1/me/notifications`, { headers: alice.headers });
      expect(notices.status()).toBe(200);
      return (await notices.json()).filter((notice: { bookingId: number; channel: string }) =>
        notice.bookingId === id && notice.channel === 'EMAIL');
    }).toEqual([expect.objectContaining({ status: 'DELIVERED', attempts: 1 })]);
    expect(await messages()).toHaveLength(1);
    console.log(`Mailpit · réservation ${id} · une confirmation reçue, livraison enregistrée, rejeu sans deuxième message.`);
  } finally {
    await request.put(prefs, { headers: alice.headers, data: original });
    await Promise.all([admin.context.close(), alice.context.close()]);
  }
});

test('Compose notifications · deux changements pendant l’arrêt du service', async ({ browser, request }) => {
  test.skip(!app, 'Activez la pile PostgreSQL isolée.');
  test.setTimeout(260000);
  const admin = await signIn(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await signIn(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const prefs = `${app}/api/v1/me/notification-preferences`;
  const original = await (await request.get(prefs, { headers: alice.headers })).json();
  const notification = 'ticketflow-rendu-notification-service-1';
  const docker = (action: 'start' | 'stop') => execFileSync('docker.exe', [action, notification],
    { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 30000 });
  try {
    const enabled = await request.put(prefs, { headers: alice.headers, data: {
      confirmationsEnabled: true,
      channels: [{ kind: 'CHANGE', channel: 'IN_APP', enabled: true }, { kind: 'CHANGE', channel: 'EMAIL', enabled: false }]
    } });
    expect(enabled.status()).toBe(200);
    const adminEvents = `${app}/api/v1/admin/events`;
    const created = await request.post(adminEvents, { headers: admin.headers, data: syntheticEvent() });
    expect(created.status()).toBe(201);
    const eventId = (await created.json()).event.id;
    const change = (action: string) => request.post(`${adminEvents}/${eventId}/${action}`, { headers: admin.headers });
    const publication = await change('publish');
    expect(publication.status()).toBe(200);
    const tierId = (await publication.json()).event.tiers[0].id;
    const reserve = await request.post(`${app}/api/v1/bookings`, { headers: { ...alice.headers, 'Idempotency-Key': randomUUID() },
      data: { eventId, tierId, quantity: 1 } });
    const id = (await heldBooking(request, reserve, alice.headers)).id;
    const paid = await request.post(`${app}/api/v1/payments/${id}/simulate`,
      { headers: { ...alice.headers, 'Idempotency-Key': randomUUID() }, data: { scenario: 'SUCCESS' } });
    expect(paid.status()).toBe(201);
    await expect.poll(async () => {
      const result = await request.get(`${app}/api/v1/bookings/${id}`, { headers: alice.headers });
      return (await result.json()).status;
    }, { timeout: 55000 }).toBe('CONFIRMED');
    docker('stop');
    try {
      expect((await change('unpublish')).status()).toBe(200);
      expect((await change('publish')).status()).toBe(200);
      expect((await change('publish')).status()).toBe(200);
    } finally {
      docker('start');
    }
    const notices = async () => {
      const result = await request.get(`${app}/api/v1/me/notifications`, { headers: alice.headers });
      if (result.status() !== 200) return [];
      return (await result.json()).filter((notice: { bookingId: number; kind: string }) => notice.bookingId === id && notice.kind === 'CHANGE');
    };
    await expect.poll(notices, { timeout: 105000 }).toEqual(expect.arrayContaining([
      expect.objectContaining({ message: 'L’événement a été retiré du catalogue.', channel: 'IN_APP', status: 'SIMULATED' }),
      expect.objectContaining({ message: 'L’événement est de nouveau publié.', channel: 'IN_APP', status: 'SIMULATED' })
    ]));
    expect(await notices()).toHaveLength(2);
    expect((await (await request.get(`${app}/api/v1/bookings/${id}`, { headers: alice.headers })).json()).status).toBe('CONFIRMED');
    console.log(`Notifications · réservation ${id} · deux changements rejoués, sans doublon ni rupture de confirmation.`);
  } finally {
    await request.put(prefs, { headers: alice.headers, data: original });
    await Promise.all([admin.context.close(), alice.context.close()]);
  }
});

test('Compose HTTPS · webhook Telegram et cloisonnement des comptes', async ({ browser, request }) => {
  const endpoint = process.env.TICKETFLOW_TEST_TELEGRAM;
  test.skip(!app || !endpoint, 'Activez le point d’entrée HTTPS de recette.');
  test.setTimeout(220000);
  const lab = path.resolve(__dirname, '../../.local-run/compose-rendu');
  const ca = readFileSync(path.join(lab, 'tls/certificate.pem'));
  const secret = readFileSync(path.join(lab, 'runtime.env'), 'utf8').match(/^TF_TELEGRAMWEBHOOK=([0-9a-f]+)\r?$/m)?.[1];
  const admin = await signIn(browser, 'catalogue-admin', '/administration', '/api/v1/admin/events');
  const alice = await signIn(browser, 'alice', '/mes-reservations', '/api/v1/me/bookings');
  const bob = await signIn(browser, 'bob', '/mes-reservations', '/api/v1/me/bookings');
  const account = `${app}/api/v1/me/telegram`;
  let updateId = Date.now() * 100;
  const aliceChat = updateId + 50;
  const bobChat = updateId + 51;
  const send = (chat: number, text: string, key = secret ?? '', id = ++updateId) => new Promise<{status: number; reply?: string}>((resolve, reject) => {
    const body = JSON.stringify({ update_id: id, message: { text, date: Math.floor(Date.now() / 1000),
      chat: { id: chat, type: 'private' }, from: { id: chat, is_bot: false } } });
    const call = httpsRequest(endpoint!, { method: 'POST', ca, timeout: 8000, headers: { 'Content-Type': 'application/json',
      'Content-Length': Buffer.byteLength(body), 'X-Telegram-Bot-Api-Secret-Token': key } }, response => {
      let reply = '';
      response.setEncoding('utf8');
      response.on('data', chunk => { reply += chunk; });
      response.on('end', () => {
        if (response.statusCode !== 200 || !reply) {
          resolve({ status: response.statusCode ?? 0 });
          return;
        }
        try {
          resolve({ status: 200, reply: JSON.parse(reply).reply });
        } catch {
          reject(new Error('Le webhook a renvoyé un corps non JSON.'));
        }
      });
    });
    call.on('error', reject);
    call.on('timeout', () => call.destroy(new Error('Délai du webhook dépassé.')));
    call.end(body);
  });
  try {
    expect(secret).toBeTruthy();
    const event = await request.post(`${app}/api/v1/admin/events`, { headers: admin.headers, data: syntheticEvent() });
    expect(event.status()).toBe(201);
    const eventId = (await event.json()).event.id;
    const published = await request.post(`${app}/api/v1/admin/events/${eventId}/publish`, { headers: admin.headers });
    expect(published.status()).toBe(200);
    const tierId = (await published.json()).event.tiers[0].id;
    const hold = await request.post(`${app}/api/v1/bookings`, { headers: { ...alice.headers, 'Idempotency-Key': randomUUID() },
      data: { eventId, tierId, quantity: 1 } });
    const id = (await heldBooking(request, hold, alice.headers)).id;
    const aliceCode = (await (await request.post(account + '/link-code', { headers: alice.headers })).json()).value;
    const bobCode = (await (await request.post(account + '/link-code', { headers: bob.headers })).json()).value;
    expect((await send(aliceChat, '/start ' + aliceCode, 'faux-secret')).status).toBe(401);
    const linkId = ++updateId;
    expect((await send(aliceChat, '/start ' + aliceCode, secret, linkId)).reply).toContain('Compte TicketFlow lié');
    expect(await send(aliceChat, '/start ' + aliceCode, secret, linkId)).toEqual({ status: 200 });
    expect((await send(bobChat, '/start ' + bobCode)).reply).toContain('Compte TicketFlow lié');
    expect((await send(aliceChat, 'Montre-moi mes réservations')).reply).toContain(`Réservation n° ${id}`);
    expect((await send(aliceChat, '/reservation ' + id)).reply).toContain(`Réservation n° ${id}`);
    expect((await send(bobChat, 'Quel est le statut de la réservation n° ' + id + ' ?')).reply)
      .toBe('Réservation introuvable dans votre compte.');
    expect((await send(aliceChat, 'Annule ma réservation n° ' + id)).reply).toContain('lecture seule');
    console.log(`Webhook HTTPS et outils MCP personnels · réservation ${id} visible pour Alice et refusée pour Bob.`);
  } finally {
    await request.delete(account, { headers: alice.headers });
    await request.delete(account, { headers: bob.headers });
    await Promise.all([admin.context.close(), alice.context.close(), bob.context.close()]);
  }
});

test('MCP personnel · identité distincte et schémas stricts', async () => {
  test.skip(!app || !process.env.TICKETFLOW_TEST_TELEGRAM, 'Activez la recette Telegram sur Compose.');
  const rpc = (endpoint: string, credential: 'public' | 'personal', method: string, params: object) => {
    const payload = Buffer.from(JSON.stringify({ jsonrpc: '2.0', id: 1, method, params })).toString('base64');
    const script = [
      'body=$(printf %s "$3" | base64 -d)',
      'token=$TICKETFLOW_MCP_TOKEN',
      '[ "$2" != personal ] || token=$TICKETFLOW_MCPPERSONAL_TOKEN',
      'exec 3<>/dev/tcp/mcp-tool-server/8087',
      'printf "POST %s HTTP/1.0\r\nHost: mcp-tool-server\r\nAccept: application/json, text/event-stream\r\nContent-Type: application/json\r\nAuthorization: Bearer %s\r\nX-TicketFlow-Owner: dossier-fictif\r\nContent-Length: %s\r\n\r\n%s" "$1" "$token" "${#body}" "$body" >&3',
      'cat <&3'
    ].join('\n');
    const wire = execFileSync('docker.exe', ['exec', 'ticketflow-rendu-assistant-service-1', 'bash', '-ec',
      script, 'rpc', endpoint, credential, payload], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 15000 });
    const [headers, content] = wire.split('\r\n\r\n', 2);
    return { status: Number(headers.split(' ')[1]), json: content ? JSON.parse(content) : null };
  };
  expect(rpc('/mcp/personal', 'public', 'tools/list', {}).status).toBe(401);
  const discovery = rpc('/mcp/personal', 'personal', 'tools/list', {});
  expect(discovery.status).toBe(200);
  expect(discovery.json.result.tools.map((tool: { name: string }) => tool.name).sort())
    .toEqual(['get_booking_status', 'get_my_bookings']);
  const rejected = rpc('/mcp/personal', 'personal', 'tools/call', {
    name: 'get_booking_status', arguments: { id: 1, ownerSubject: 'alice' }
  });
  expect(rejected.json.result.isError).toBe(true);
  const publicDiscovery = rpc('/mcp', 'public', 'tools/list', {});
  expect(publicDiscovery.json.result.tools.map((tool: { name: string }) => tool.name).sort())
    .toEqual(['get_public_event', 'search_public_events']);
});

test('Compose assistant · effacement du contexte de recherche', async ({ request }) => {
  test.skip(!app, 'Activez la pile PostgreSQL isolée.');
  const search = `${app}/api/v1/assistant/search`;
  const initial = await request.post(search, { data: { message: 'Je cherche un atelier à Casablanca ce week-end' } });
  expect(initial.status()).toBe(200);
  const conversationId = (await initial.json()).conversationId;
  expect(conversationId).toBeTruthy();
  expect((await request.delete(`${app}/api/v1/assistant/conversations/${conversationId}`)).status()).toBe(204);
  const followUp = await request.post(search, { data: { conversationId, message: 'Et parmi ceux-là, lesquels commencent après 18 h ?' } });
  expect((await followUp.json()).message).toContain('Je n’ai plus la recherche de départ');
});
