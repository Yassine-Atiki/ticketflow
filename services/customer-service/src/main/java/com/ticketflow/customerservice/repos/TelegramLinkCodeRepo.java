package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.TelegramLinkCode;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TelegramLinkCodeRepo extends JpaRepository<TelegramLinkCode, Long> {

    Optional<TelegramLinkCode> findByCustomerId(Long customerId);
}
