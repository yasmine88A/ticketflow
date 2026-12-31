import { expect, test, APIRequestContext, APIResponse, Browser, Page, Response } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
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

test('Compose PostgreSQL · réservation, paiement, billet et remboursement', async ({ browser, request }, info) => {
  test.skip(!app, 'Activez la pile PostgreSQL isolée.');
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
    await row.getByRole('button', { name: 'Annuler la réservation' }).click();
    await alice.page.getByRole('button', { name: 'Confirmer l’annulation' }).click();
    await expect(row.getByText(/Remboursement simulé.*60.*MAD/)).toBeVisible();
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
    console.log(`PostgreSQL · événement ${event.id}, réservation ${booking.id} · remboursement 60 MAD, même billet invalidé, deux places disponibles.`);
  } finally {
    await Promise.all([admin.context.close(), alice.context.close(), bob.context.close()]);
  }
});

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
    await support.page.getByLabel('Référence de réservation').fill(String(id));
    await support.page.getByRole('button', { name: 'Consulter l’état' }).click();
    await expect(support.page.getByText('Places bloquées temporairement')).toBeVisible();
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
