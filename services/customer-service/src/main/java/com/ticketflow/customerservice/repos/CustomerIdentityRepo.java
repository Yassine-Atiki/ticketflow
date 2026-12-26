package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.CustomerIdentity;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerIdentityRepo extends JpaRepository<CustomerIdentity, Long> {

    @Query("select count(i) > 0 from CustomerIdentity i "
            + "where i.subject = :subject and i.customer.id = :customerId")
    boolean isLinked(@Param("subject") String subject, @Param("customerId") Long customerId);

    @Query("select c from CustomerIdentity i join i.customer c where i.subject = :subject")
    Optional<Customer> findCustomerBySubject(@Param("subject") String subject);

    @Query("select i.customer.id from CustomerIdentity i where i.subject = :subject")
    Optional<Long> findCustomerIdBySubject(@Param("subject") String subject);

    @Query("select count(i) > 0 from CustomerIdentity i where i.customer.id = :customerId")
    boolean isCustomerLinked(@Param("customerId") Long customerId);

    @Query("select i.subject from CustomerIdentity i where i.customer.id = :customerId")
    Optional<String> findSubjectByCustomerId(@Param("customerId") Long customerId);
}
