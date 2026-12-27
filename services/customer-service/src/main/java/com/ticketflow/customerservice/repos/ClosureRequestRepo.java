package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.ClosureRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ClosureRequestRepo extends JpaRepository<ClosureRequest, Long> {

    Optional<ClosureRequest> findByCustomerId(Long customerId);

    boolean existsByCustomerId(Long customerId);

    @Query(value = "select r from ClosureRequest r join fetch r.customer",
           countQuery = "select count(r) from ClosureRequest r")
    Page<ClosureRequest> findAllWithCustomer(Pageable pageable);

    @Query("select r.customer.id from ClosureRequest r where r.id = :id")
    Optional<Long> findCustomerIdByRequestId(@Param("id") Long id);
}
