package com.ticketflow.ticketservice.repository;

import com.ticketflow.ticketservice.entity.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID> {

    List<Ticket> findByOwnerSubject(String ownerSubject);

    List<Ticket> findByBookingId(UUID bookingId);
}