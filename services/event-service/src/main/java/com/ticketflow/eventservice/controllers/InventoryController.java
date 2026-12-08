package com.ticketflow.eventservice.controllers;

import com.ticketflow.eventservice.dto.HoldDecision;
import com.ticketflow.eventservice.dto.HoldRequest;
import com.ticketflow.eventservice.services.InventoryService;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/inventory/holds")
public class InventoryController {
    private final InventoryService inventory;
    private final byte[] credential;

    public InventoryController(InventoryService inventory,
                               @Value("${TICKETFLOW_INVENTORY_TOKEN:}") String credential) {
        this.inventory = inventory;
        this.credential = credential.getBytes(StandardCharsets.UTF_8);
    }

    @PutMapping("/{operation}")
    public HoldDecision hold(@PathVariable UUID operation,
                             @RequestHeader(value = "X-TicketFlow-Inventory-Token", defaultValue = "") String token,
                             @Valid @RequestBody HoldRequest request) {
        if (credential.length < 32 || !MessageDigest.isEqual(credential, token.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identité de service requise.");
        }
        return inventory.hold(operation, request);
    }
}
