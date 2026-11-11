package com.ticketflow.bookingservice.services;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import com.ticketflow.bookingservice.clients.EventClient;
import com.ticketflow.bookingservice.dto.EventResponse;
import com.ticketflow.bookingservice.entities.Booking;
import com.ticketflow.bookingservice.repositories.BookingRepository;
import feign.FeignException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class BookingService {

    private final EventClient eventClient;
    private final BookingRepository repository;

    public BookingService(EventClient eventClient,
                          BookingRepository repository) {
        this.eventClient = eventClient;
        this.repository = repository;
    }

    public Booking create(Long eventId) {
        if (eventId == null || eventId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Un identifiant d'événement positif est obligatoire"
            );
        }

        EventResponse event;


        try {
            event = eventClient.getById(eventId);

        } catch (NoFallbackAvailableException
                 | FeignException
                 | CallNotPermittedException exception) {

            Throwable cause = exception;

            while (cause != null) {
                if (cause instanceof CallNotPermittedException) {
                    System.getLogger(BookingService.class.getName()).log(
                            System.Logger.Level.INFO,
                            "Circuit OPEN : appel vers Event Service bloque"
                    );
                }
                if (cause instanceof FeignException.NotFound) {
                    throw new ResponseStatusException(
                            HttpStatus.NOT_FOUND,
                            "Événement introuvable : " + eventId,
                            exception
                    );
                }

                if (cause instanceof FeignException.BadRequest) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Requête refusée par Event Service",
                            exception
                    );
                }

                cause = cause.getCause();
            }

            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Event Service indisponible : réservation non créée",
                    exception
            );
        }

        if (event == null || !eventId.equals(event.id())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Réponse invalide d'Event Service"
            );
        }

        return repository.save(new Booking(event.id()));
    }

    public List<Booking> getAll() {
        return repository.findAll();
    }
}