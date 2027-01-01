/// <reference types="@angular/localize" />
import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';

export interface EventDetails {
  name: string;
  description: string;
  startsAt?: string;
  startsAtLocal?: string;
  venue: string;
  city?: string;
  organizerName?: string;
  endsAtLocal?: string;
  attendanceNotes?: string;
  category: string;
  capacity: number;
  tiers: TierDetails[];
}
export interface TierDetails {
  label: string;
  unitPriceMad: number;
  capacity: number;
  maxPerOrder: number;
}
export interface TicketOffer extends TierDetails {
  id: number;
  available: number;
}
export interface EventItem {
  id: number;
  name: string;
  description: string | null;
  startsAt: string | null;
  startsAtLocal: string | null;
  venue: string | null;
  city?: string | null;
  organizerName?: string | null;
  endsAtLocal?: string | null;
  attendanceNotes?: string | null;
  category: string | null;
  priceMad: number | null;
  capacity: number | null;
  tiers: TicketOffer[];
  availability: 'AVAILABLE' | 'SOLD_OUT' | 'UNAVAILABLE';
}
export interface CatalogueFilters { q: string; city: string; category: string; from: string; to: string; priceBelowMad: string; }
export interface CataloguePage { events: EventItem[]; hasMore: boolean; unverifiedCriteria: string[]; }
export interface AdminEvent {
  event: EventItem;
  status: 'DRAFT' | 'PUBLISHED' | 'CLOSED' | 'ARCHIVED';
}
export interface CustomerProfile {
  firstName: string | null;
  lastName: string | null;
  email: string | null;
  emailVerified: boolean;
  closureRequestedAt: string | null;
}
export interface AdminEventPage {
  items: AdminEvent[];
  hasNext: boolean;
}
export interface EventSummary {
  eventId: number;
  eventName: string;
  calculatedAt: string;
  inventory: { capacity: number | null; available: number; blocked: number; confirmed: number };
  reservationsByStatus: Partial<Record<Booking['status'], number>>;
  grossMad: number;
  refundedMad: number;
  netMad: number;
  managerSubject?: string;
}
export interface Booking {
  id: number;
  eventId: number;
  eventName: string | null;
  eventStartsAt?: string | null;
  eventVenue?: string | null;
  attendanceNotes?: string | null;
  status: 'HISTORICAL' | 'PENDING' | 'TEMPORARY' | 'CONFIRMING' | 'CONFIRMED' | 'EXPIRED' | 'REJECTED' | 'CANCELLING' | 'CANCELLED';
  tierLabel: string | null;
  quantity: number | null;
  unitPriceMad: number | null;
  totalMad: number | null;
  expiresAt: string | null;
  rejectionCode: string | null;
  confirmedAt: string | null;
  ticketsIssued: boolean;
  canCancel: boolean;
  cancellationStage: 'REQUESTED' | 'INVALIDATING' | 'REFUNDING' | 'RELEASING' | 'CANCELLED' | 'REFUSED' | null;
  cancellationRefusal: string | null;
  cancelledAt: string | null;
  refundAmountMad: number | null;
}
export type SimulationScenario = 'SUCCESS' | 'FAILURE' | 'CANCELLED';
export interface PaymentAttempt {
  id: string;
  bookingId: number;
  status: 'PROCESSING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'EXPIRED' | 'REJECTED';
  amountMad: number;
  createdAt: string;
}
export interface Ticket {
  code: string;
  bookingId: number;
  ordinal: number;
  status: 'ACTIVE' | 'INVALIDATED';
  issuedAt: string;
  eventId: number;
  eventName: string;
  tierLabel: string;
  confirmedAt: string;
  eventStartsAt: string | null;
  venue: string | null;
}
export interface ReservationInput {
  eventId: number;
  tierId: number;
  quantity: number;
}

export type AssistantEvent = Pick<EventItem, 'id' | 'name' | 'startsAt' | 'startsAtLocal' | 'venue' | 'city' | 'category' | 'priceMad' | 'availability'>;

export interface AssistantTurn {
  events: AssistantEvent[];
  message: string;
  conversationId: string | null;
  criteria: { q?: string; category?: string; city?: string; from?: string; to?: string; priceBelowMad?: number; startsAfter?: string } | null;
  interpretation: 'LLM' | 'RULES';
}

export interface BookingNotice {
  id: string;
  bookingId: number;
  status: 'PENDING' | 'SIMULATED' | 'DELIVERED' | 'SKIPPED' | 'FAILED';
  attempts: number;
  updatedAt: string;
  kind: NotificationKind;
  channel: NotificationChannel;
  message: string;
}

export type NotificationKind = 'CONFIRMATION' | 'REMINDER' | 'CHANGE';
export type NotificationChannel = 'IN_APP' | 'EMAIL';

export interface ChannelPreference {
  kind: NotificationKind;
  channel: NotificationChannel;
  enabled: boolean;
}

export interface NotificationPreferences {
  confirmationsEnabled: boolean;
  channels: ChannelPreference[];
}

export const bookingStatus: Record<Booking['status'], string> = {
  HISTORICAL: $localize`Réservation historique`,
  PENDING: $localize`Vérification en cours`,
  TEMPORARY: $localize`Places bloquées temporairement`,
  CONFIRMING: $localize`Confirmation en cours`,
  CONFIRMED: $localize`Réservation confirmée`,
  CANCELLING: $localize`Annulation en cours`,
  CANCELLED: $localize`Réservation annulée`,
  EXPIRED: $localize`Réservation expirée`,
  REJECTED: $localize`Demande refusée`
};
export const bookingRejection: Record<string, string> = {
  SOLD_OUT: $localize`Complet pour la quantité demandée.`,
  SALES_CLOSED: $localize`Les réservations ne sont pas ouvertes.`,
  NOT_FOUND: $localize`Cet événement est introuvable ou dépublié.`,
  UNKNOWN_TIER: $localize`Cette catégorie n’est plus proposée.`,
  ORDER_LIMIT: $localize`La limite de places par commande est dépassée.`,
  EXPIRED: $localize`Cette demande a expiré.`,
  CHECKOUT_CONFLICT: $localize`La réservation n’a pas pu être confirmée.`
};

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly http = inject(HttpClient);
  private readonly adminPath = '/api/v1/admin/events';
  events(q = '', page = 0) { return this.http.get<EventItem[]>('/api/v1/events', { params: { q, page, size: 12 } }); }
  filterEvents(filters: CatalogueFilters, page: number) {
    const criteria = Object.fromEntries(Object.entries(filters).filter(([, value]) => value !== ''));
    return this.http.get<CataloguePage>('/api/v1/events/search', { params: { ...criteria, page, size: 12 } });
  }
  event(id: number) { return this.http.get<EventItem>('/api/v1/events/' + id); }
  assistantTurn(message: string, conversationId: string | null) {
    return this.http.post<AssistantTurn>('/api/v1/assistant/search', { message, conversationId });
  }
  assistantEvent(id: number) { return this.http.get<AssistantEvent>('/api/v1/assistant/events/' + id); }
  clearAssistant(conversationId: string) {
    return this.http.delete<void>('/api/v1/assistant/conversations/' + encodeURIComponent(conversationId));
  }
  reserve(input: ReservationInput, key: string) {
    return this.http.post<Booking>('/api/v1/bookings', input, { headers: { 'Idempotency-Key': key } });
  }
  mine() { return this.http.get<Booking[]>('/api/v1/me/bookings'); }
  initializeProfile() { return this.http.put<CustomerProfile>('/api/v1/me/profile', null); }
  updateProfile(firstName: string, lastName: string) {
    return this.http.patch<CustomerProfile>('/api/v1/me/profile', { firstName, lastName });
  }
  requestProfileClosure() { return this.http.put<CustomerProfile>('/api/v1/me/profile/closure-request', null); }
  supportHealth() {
    return this.http.get<{ services: Record<string, boolean>; gatewayServerErrors: number }>('/api/v1/support/health');
  }
  supportBooking(id: number) {
    return this.http.get<Pick<Booking, 'id' | 'status' | 'cancellationStage' | 'ticketsIssued'>>('/api/v1/support/bookings/' + id);
  }
  booking(id: number) { return this.http.get<Booking>('/api/v1/bookings/' + id); }
  cancelBooking(id: number) { return this.http.put<Booking>('/api/v1/bookings/' + id + '/cancellation', null); }
  simulation() { return this.http.get<{ enabled: boolean }>('/api/v1/payments/simulation'); }
  payments(bookingId: number) { return this.http.get<PaymentAttempt[]>('/api/v1/payments/' + bookingId); }
  simulate(bookingId: number, scenario: SimulationScenario, key: string) {
    return this.http.post<PaymentAttempt>('/api/v1/payments/' + bookingId + '/simulate', { scenario },
      { headers: { 'Idempotency-Key': key } });
  }
  tickets(bookingId: number | null) {
    return this.http.get<Ticket[]>('/api/v1/me/tickets', { params: bookingId === null ? {} : { bookingId } });
  }
  bookingNotifications() { return this.http.get<BookingNotice[]>('/api/v1/me/notifications'); }
  notificationPreferences() { return this.http.get<NotificationPreferences>('/api/v1/me/notification-preferences'); }
  saveNotificationPreferences(preferences: NotificationPreferences) {
    return this.http.put<NotificationPreferences>('/api/v1/me/notification-preferences', preferences);
  }
  adminEvents(page: number) {
    return this.http.get<AdminEventPage>(this.adminPath, { params: { page } });
  }
  adminEvent(id: number) { return this.http.get<AdminEvent>(this.adminPath + '/' + id); }
  eventSummary(id: number) { return this.http.get<EventSummary>(this.adminPath + '/' + id + '/summary'); }
  assignEventManager(id: number, managerSubject: string | null) {
    return this.http.put<void>(this.adminPath + '/' + id + '/manager', { managerSubject });
  }
  createEvent(details: EventDetails) { return this.http.post<AdminEvent>(this.adminPath, details); }
  updateEvent(id: number, details: EventDetails) {
    return this.http.put<AdminEvent>(this.adminPath + '/' + id, details);
  }
  setPublication(id: number, action: 'publish' | 'unpublish' | 'close' | 'archive') {
    return this.http.post<AdminEvent>(this.adminPath + '/' + id + '/' + action, null);
  }
}

export function errorMessage(error: unknown): string {
  if (!(error instanceof HttpErrorResponse)) return 'Votre session est indisponible. Veuillez vous reconnecter.';
  const messages: Record<number, string> = {
    0: 'Le serveur est injoignable. Vérifiez que les services sont démarrés.',
    400: error.error?.detail ?? 'La demande est invalide. Vérifiez les informations et réessayez.',
    401: 'Une connexion valide est nécessaire. Connectez-vous à nouveau.',
    403: 'Votre compte ne dispose pas des droits nécessaires.',
    404: 'Cet événement ou cette réservation est introuvable.',
    409: error.error?.detail ?? 'L’état de cet événement ne permet pas cette action.',
    410: 'Cette demande a expiré. Les places ne sont plus retenues pour cette réservation.',
    500: 'Le service a rencontré une erreur. Réessayez dans quelques instants.',
    502: 'Un service a renvoyé une réponse invalide. Réessayez plus tard.',
    503: 'Le service est temporairement indisponible. Réessayez dans quelques instants.',
    504: 'Le service met trop de temps à répondre. Réessayez dans quelques instants.'
  };
  return messages[error.status] ?? 'Une erreur est survenue. Veuillez réessayer.';
}
