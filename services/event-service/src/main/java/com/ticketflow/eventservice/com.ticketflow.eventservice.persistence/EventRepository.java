package com.ticketflow.eventservice.persistence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface EventRepository
        extends JpaRepository<Event, UUID>, JpaSpecificationExecutor<Event> {

    Page<Event> findByStatus(String status, Pageable pageable);
    Page<Event> findByCreatedBy(String createdBy, Pageable pageable);

}