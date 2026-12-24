package com.ticketflow.customerservice.repos;

import com.ticketflow.customerservice.entities.DeletedAccount;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeletedAccountRepo extends JpaRepository<DeletedAccount, Long> {

    boolean existsByMarker(String marker);

    void deleteByMarkerOrEmailMarker(String marker, String emailMarker);
}
