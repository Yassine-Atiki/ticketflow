package com.ticketflow.customerservice.service;

import com.ticketflow.customerservice.dto.TelegramLinkCodeResponse;
import com.ticketflow.customerservice.entities.Customer;
import com.ticketflow.customerservice.entities.TelegramLinkCode;
import com.ticketflow.customerservice.repos.CustomerIdentityRepo;
import com.ticketflow.customerservice.repos.CustomerRepo;
import com.ticketflow.customerservice.repos.TelegramLinkCodeRepo;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Customer side of the Telegram link (FR-017): issue and revoke a short-lived code. */
@Service
@Transactional
public class TelegramLinkService {

    private static final Duration VALIDITY = Duration.ofMinutes(10);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TelegramLinkCodeRepo codes;
    private final CustomerIdentityRepo identities;
    private final CustomerRepo customers;

    public TelegramLinkService(TelegramLinkCodeRepo codes, CustomerIdentityRepo identities,
                               CustomerRepo customers) {
        this.codes = codes;
        this.identities = identities;
        this.customers = customers;
    }

    public TelegramLinkCodeResponse issue(String subject) {
        Customer customer = lockedCustomer(subject);
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = Instant.now().plus(VALIDITY).truncatedTo(ChronoUnit.MICROS);

        TelegramLinkCode entry = codes.findByCustomerId(customer.getId())
                .orElseGet(() -> new TelegramLinkCode(customer));
        entry.renew(hash(code), expiresAt);
        codes.save(entry);
        return new TelegramLinkCodeResponse(code, expiresAt);
    }

    public void revoke(String subject) {
        codes.findByCustomerId(lockedCustomer(subject).getId()).ifPresent(codes::delete);
    }

    private Customer lockedCustomer(String subject) {
        return identities.findCustomerIdBySubject(subject)
                .flatMap(customers::findByIdForUpdate)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Profile not initialized"));
    }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
