import { expect, test, APIRequestContext, APIResponse, Browser, Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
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

async function heldBooking(request: APIRequestContext, response: APIResponse, headers: { Authorization: string }) {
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
