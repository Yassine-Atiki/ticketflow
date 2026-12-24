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
        String key = emailMarker(email);
        add(key, key);
        subject.ifPresent(s -> add("sub:" + s, key));
    }

    /** Explicit reactivation by an ADMIN: the traces of this email are no longer needed. */
    public void forget(String email) {
        String key = emailMarker(email);
        repo.deleteByMarkerOrEmailMarker(key, key);
    }

    public boolean contains(String email, String subject) {
        return repo.existsByMarker("sub:" + subject) || repo.existsByMarker(emailMarker(email));
    }

    private void add(String marker, String key) {
        if (!repo.existsByMarker(marker)) {
            repo.save(new DeletedAccount(marker, key));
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
