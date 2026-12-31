package com.ticketflow.assistant;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/assistant")
class PublicAssistant {
    private static final Pattern SEARCH_QUESTION = Pattern.compile(
            "^(?:je cherche|recherche(?:r)?|trouve(?:-moi)?)\\s+(?:(?:un|une|des)\\s+)?(.+)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private final CatalogueMcpClient catalogue;
    private final ConversationSearch conversation;

    PublicAssistant(CatalogueMcpClient catalogue, ConversationSearch conversation) {
        this.catalogue = catalogue;
        this.conversation = conversation;
    }

    @GetMapping("/events")
    ResponseEntity<List<CatalogueMcpClient.PublicEvent>> search(@RequestParam(defaultValue = "") String q) {
        if (q.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Limitez la recherche à 100 caractères.");
        }
        String query = q.strip();
        var question = SEARCH_QUESTION.matcher(query);
        if (question.matches()) {
            query = question.group(1).strip();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(catalogue.search(query));
    }

    @PostMapping("/search")
    ResponseEntity<ConversationSearch.Turn> turn(@RequestBody SearchTurn form) {
        if (form.message() == null || form.message().length() > 250) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Limitez la demande à 250 caractères.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(conversation.answer(form.message(), form.conversationId()));
    }

    @DeleteMapping("/conversations/{id}")
    ResponseEntity<Void> clear(@PathVariable UUID id) {
        conversation.clear(id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/events/{id}")
    ResponseEntity<CatalogueMcpClient.PublicEvent> detail(@PathVariable long id) {
        if (id < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "L’identifiant de l’événement doit être positif.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(catalogue.detail(id));
    }

    record SearchTurn(String message, UUID conversationId) {}
}
