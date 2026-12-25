package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.ClosureRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ClosureRequestRepo extends JpaRepository<ClosureRequest, Long> {

    Optional<ClosureRequest> findByCustomerId(Long customerId);

    boolean existsByCustomerId(Long customerId);

    @Query("select r from ClosureRequest r join fetch r.customer order by r.requestedAt")
    List<ClosureRequest> findAllWithCustomer();
}
