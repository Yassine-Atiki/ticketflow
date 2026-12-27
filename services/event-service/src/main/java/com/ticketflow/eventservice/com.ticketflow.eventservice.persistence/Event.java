package com.ticketflow.eventservice.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "event")
public class Event {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "venue_id", nullable = false)
    private Venue venue;

    @Column(name = "start_date", nullable = false)
    private Instant startDate;

    @Column(name = "end_date", nullable = false)
    private Instant endDate;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "event_version", nullable = false)
    private long eventVersion;

    @Column(name = "schedule_version", nullable = false)
    private long scheduleVersion;

    @Column(name = "image_url", columnDefinition = "text")
    private String imageUrl;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Event() {
        // Constructeur utilisé par JPA.
    }

    public Event(
            String title,
            String description,
            Category category,
            Venue venue,
            Instant startDate,
            Instant endDate,
            String imageUrl,
            String createdBy
    ) {
        Instant now = Instant.now();

        this.id = UUID.randomUUID();
        this.title = title;
        this.description = description;
        this.category = category;
        this.venue = venue;
        this.startDate = startDate;
        this.endDate = endDate;
        this.status = "DRAFT";
        this.imageUrl = imageUrl;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getStatus() {
        return status;
    }

    public long getEventVersion() {
        return eventVersion;
    }

    public long getScheduleVersion() {
        return scheduleVersion;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void publish() {
        if (!"DRAFT".equals(status)) {
            throw new IllegalStateException(
                    "Seul un événement en brouillon peut être publié."
            );
        }

        status = "PUBLISHED";
        markBusinessChange();
    }

    public void close() {
        if (!"PUBLISHED".equals(status)) {
            throw new IllegalStateException(
                    "Seul un événement publié peut être fermé."
            );
        }

        status = "CLOSED";
        markBusinessChange();
    }

    public void cancel() {
        if (!"PUBLISHED".equals(status)) {
            throw new IllegalStateException(
                    "Seul un événement publié peut être annulé."
            );
        }

        status = "CANCELLED";
        markBusinessChange();
    }

    public void updateSchedule(Instant startDate, Instant endDate, Venue venue) {
        this.startDate = startDate;
        this.endDate = endDate;
        this.venue = venue;
        scheduleVersion++;
        markBusinessChange();
    }

    private void markBusinessChange() {
        eventVersion++;
        updatedAt = Instant.now();
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public Category getCategory() {
        return category;
    }

    public Venue getVenue() {
        return venue;
    }

    public Instant getStartDate() {
        return startDate;
    }

    public Instant getEndDate() {
        return endDate;
    }

    public String getImageUrl() {
        return imageUrl;
    }
}