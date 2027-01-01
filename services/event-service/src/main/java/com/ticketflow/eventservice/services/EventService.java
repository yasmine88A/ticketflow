package com.ticketflow.eventservice.services;

import com.ticketflow.eventservice.dto.EventDetails;
import com.ticketflow.eventservice.dto.EventResponse;
import com.ticketflow.eventservice.dto.TierInput;
import com.ticketflow.eventservice.entities.Event;
import com.ticketflow.eventservice.entities.EventStatus;
import com.ticketflow.eventservice.repositories.EventRepository;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import java.util.List;
import java.util.Objects;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.math.BigDecimal;

@Service
public class EventService {

    private final EventRepository repository;
    private final InventoryService inventory;
    private final EventChanges changes;
    private final Clock clock;

    public EventService(EventRepository repository, InventoryService inventory, EventChanges changes, Clock clock) {
        this.repository = repository;
        this.inventory = inventory;
        this.changes = changes;
        this.clock = clock;
    }

    public List<Event> list(String q, int page, int size) {
        if (q.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Recherche limitée à 100 caractères");
        }
        return repository.findByNameContainingIgnoreCaseAndStatus(q.trim(), EventStatus.PUBLISHED,
                pagination(page, size, Sort.by("id").descending())).getContent();
    }

    public Event get(Long id) {
        return repository.findByIdAndStatus(id, EventStatus.PUBLISHED).orElseThrow(() -> notFound(id));
    }

    public Event createLegacyDraft(String name) {
        if (name == null || name.isBlank() || name.length() > 255) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Le nom de l'événement est obligatoire"
            );
        }

        return repository.save(new Event(name.trim()));
    }

    public Page<Event> listForManagement(int page, int size, boolean admin, String subject) {
        var request = pagination(page, size, Sort.by("id").descending());
        return admin ? repository.findAll(request) : repository.findByManagerSubject(subject, request);
    }

    public Event getForAdmin(Long id) {
        return repository.findById(id).orElseThrow(() -> notFound(id));
    }

    public Event getForManagement(Long id, ManagementScope scope) {
        return scope.administrator() ? getForAdmin(id)
                : repository.findByIdAndManagerSubject(id, scope.subject()).orElseThrow(() -> notFound(id));
    }

    public record ManagementScope(boolean administrator, String subject) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportInventory reportInventory(long id, boolean admin, String subject, Instant asOf) {
        var event = admin ? getForAdmin(id) :
                repository.findByIdAndManagerSubject(id, subject).orElseThrow(() -> notFound(id));
        return new ReportInventory(event.getName(), inventory.summary(event, asOf),
                admin ? event.getManagerSubject() : null);
    }

    @Transactional
    public void assignManager(long id, String subject) {
        var event = repository.findForUpdate(id).orElseThrow(() -> notFound(id));
        event.assignManager(subject == null || subject.isBlank() ? null : subject.trim());
    }

    public record ReportInventory(String eventName, InventoryService.Stock stock, String managerSubject) {}

    @Transactional
    public Event createDraft(EventDetails details, ManagementScope scope) {
        var event = new Event(details.name().trim());
        if (!scope.administrator()) event.assignManager(scope.subject());
        applyDetails(event, details);
        repository.save(event);
        inventory.replaceTiers(event.getId(), details.tiers());
        return event;
    }

    @Transactional
    public Event updateDraft(Long id, EventDetails details, ManagementScope scope) {
        Event event = lockManaged(id, scope);
        if (event.getStatus() != EventStatus.DRAFT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dépubliez cet événement avant de le modifier.");
        }
        if (inventory.activeQuantity(id, clock.instant()) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Des places sont retenues ou vendues pour cet événement.");
        }
        var previous = Programme.of(event);
        applyDetails(event, details);
        inventory.replaceTiers(id, details.tiers());
        if (!Objects.equals(previous, Programme.of(event))) {
            changes.append(id, "PROGRAMME_CHANGED", clock.instant());
        }
        return event;
    }

    @Transactional
    public Event changeStatus(Long id, EventStatus status, ManagementScope scope) {
        Event event = lockManaged(id, scope);
        if (event.getStatus() == status) {
            return event;
        }
        if (status == EventStatus.ARCHIVED) {
            var stock = inventory.summary(event, clock.instant());
            if (event.getStatus() == EventStatus.PUBLISHED || stock.blocked() > 0
                    || (event.getStatus() == EventStatus.DRAFT && stock.confirmed() > 0)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Archivez un brouillon sans vente ou un événement fermé, après la fin des réservations temporaires.");
            }
            event.setStatus(status);
            changes.append(id, status.name(), clock.instant());
            return event;
        }
        if (event.getStatus() == EventStatus.ARCHIVED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Un événement archivé ne peut pas être réactivé.");
        }
        if (event.getStatus() == EventStatus.CLOSED || (status == EventStatus.CLOSED && event.getStatus() != EventStatus.PUBLISHED)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La fermeture est définitive et s’applique aux événements publiés.");
        }
        if (status == EventStatus.PUBLISHED && (!isComplete(event) || inventory.offers(event, clock.instant()).isEmpty())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Renseignez toutes les informations avant de publier.");
        }
        event.setStatus(status);
        changes.append(id, status.name(), clock.instant());
        return event;
    }

    private record Programme(Instant begins, Instant ends, String venue, String city, String notes) {
        static Programme of(Event event) {
            return new Programme(event.getStartsAt() == null ? null : event.getStartsAt().toInstant(),
                    event.getEndsAt() == null ? null : event.getEndsAt().toInstant(),
                    event.getVenue(), event.getCity(), event.getAttendanceNotes());
        }
    }

    private Event lockManaged(Long id, ManagementScope scope) {
        var event = repository.findForUpdate(id).orElseThrow(() -> notFound(id));
        if (!scope.administrator() && !scope.subject().equals(event.getManagerSubject())) throw notFound(id);
        return event;
    }

    private static void applyDetails(Event event, EventDetails details) {
        if (details.tiers().stream().anyMatch(tier -> tier.maxPerOrder().compareTo(tier.capacity()) > 0)
                || details.tiers().stream().mapToLong(tier -> tier.capacity().longValue()).sum() > details.capacity().longValue()
                || details.tiers().stream().map(tier -> tier.label().trim().toLowerCase(java.util.Locale.ROOT)).distinct().count() != details.tiers().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Utilisez des catégories distinctes, dans la limite de la capacité de l’événement, et une limite par commande adaptée.");
        }
        BigDecimal startingPrice = details.tiers().stream().map(TierInput::unitPriceMad).min(BigDecimal::compareTo).orElseThrow();
        event.updateDetails(details.name().trim(), details.description().trim(), CatalogueTime.resolve(details.startsAt(), details.startsAtLocal()),
                details.venue().trim(), details.category().trim(), startingPrice, details.capacity().intValueExact());
        if (details.city() != null) {
            event.setCity(details.city().isBlank() ? null : details.city().strip());
        }
        if (details.organizerName() != null) event.setOrganizerName(optionalText(details.organizerName()));
        if (details.attendanceNotes() != null) event.setAttendanceNotes(optionalText(details.attendanceNotes()));
        if (details.endsAtLocal() != null) {
            try {
                event.setEndsAt(details.endsAtLocal().isBlank() ? null
                        : CatalogueTime.resolve(null, LocalDateTime.parse(details.endsAtLocal())));
            } catch (DateTimeParseException invalid) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "L’horaire de fin est invalide.");
            }
        }
        if (event.getEndsAt() != null && !event.getEndsAt().isAfter(event.getStartsAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "L’horaire de fin doit suivre le début.");
        }
    }

    private static String optionalText(String text) { return text.isBlank() ? null : text.strip(); }

    public EventResponse response(Event event) {
        var now = clock.instant();
        var offers = inventory.offers(event, now);
        String availability = "UNAVAILABLE";
        if (!offers.isEmpty() && InventoryService.salesOpen(event, now)) {
            availability = offers.stream().anyMatch(tier -> tier.available() > 0) ? "AVAILABLE" : "SOLD_OUT";
        }
        return EventResponse.from(event, offers, availability);
    }

    private static boolean isComplete(Event event) {
        return event.getDescription() != null && event.getStartsAt() != null && event.getVenue() != null
                && event.getCategory() != null && event.getPriceMad() != null && event.getCapacity() != null;
    }

    private static PageRequest pagination(int page, int size, Sort sort) {
        if (page < 0 || page > 10000 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page entre 0 et 10000, taille entre 1 et 100");
        }
        return PageRequest.of(page, size, sort);
    }

    private static ResponseStatusException notFound(Long id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Événement introuvable : " + id);
    }
}
