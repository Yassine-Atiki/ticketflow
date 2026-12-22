package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.entities.DeletedAccount;
import com.ticketflow.customerservice.repos.DeletedAccountRepo;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Remembers deleted customers so that their profile is not created again automatically. */
@Component
public class DeletedAccounts {

    private final DeletedAccountRepo repo;

    public DeletedAccounts(DeletedAccountRepo repo) {
        this.repo = repo;
    }

    public void remember(String email, Optional<String> subject) {
        add(emailMarker(email));
        subject.ifPresent(s -> add("sub:" + s));
    }

    public boolean contains(String email, String subject) {
        return repo.existsByMarker("sub:" + subject) || repo.existsByMarker(emailMarker(email));
    }

    private void add(String marker) {
        if (!repo.existsByMarker(marker)) {
            repo.save(new DeletedAccount(marker));
        }
    }

    private static String emailMarker(String email) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(email.getBytes(StandardCharsets.UTF_8));
            return "email:" + HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
