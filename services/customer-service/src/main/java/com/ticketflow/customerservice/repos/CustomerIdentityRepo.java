package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.CustomerIdentity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerIdentityRepo extends JpaRepository<CustomerIdentity, Long> {

    @Query("select count(i) > 0 from CustomerIdentity i "
            + "where i.subject = :subject and i.customer.id = :customerId")
    boolean isLinked(@Param("subject") String subject, @Param("customerId") Long customerId);
}