package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.NotificationSnapshot;
import com.ticketflow.eventservice.service.EventService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class NotificationSnapshotController {

    private final EventService eventService;

    public NotificationSnapshotController(EventService eventService) {
        this.eventService = eventService;
    }

    @GetMapping("/api/v1/internal/events/{eventId}/notification-snapshot")
    public NotificationSnapshot getSnapshot(@PathVariable("eventId") UUID eventId) {
        return eventService.getNotificationSnapshot(eventId);
    }
}