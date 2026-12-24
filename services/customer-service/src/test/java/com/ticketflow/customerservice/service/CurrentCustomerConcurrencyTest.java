package com.ticketflow.customerservice.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest
class CurrentCustomerConcurrencyTest {

    @Autowired CurrentCustomerService current;
    @Autowired CustomerService customers;
    @Autowired JdbcTemplate jdbc;

    private static Jwt token(String email) {
        return Jwt.withTokenValue("test")
                .header("alg", "none")
                .subject(UUID.randomUUID().toString())
                .claim("email", email)
                .claim("email_verified", true)
                .claim("given_name", "Test")
                .claim("family_name", "User")
                .build();
    }

    @Test
    void concurrentUpdateNeverOverridesTheKeycloakEmail() throws Exception {
        for (int i = 0; i < 20; i++) {
            String email = UUID.randomUUID() + "@example.com";
            Long id = customers.create(new CustomerRequest("Test", "User", email, null)).getId();
            Jwt jwt = token(email);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            try {
                Future<CustomerResponse> link = pool.submit(() -> {
                    start.await();
                    return current.initialize(jwt);
                });
                Future<?> update = pool.submit(() -> {
                    start.await();
                    customers.update(id, new CustomerRequest("Test", "User", "other-" + email, null));
                    return null;
                });
                start.countDown();
                assertThat(link.get(10, TimeUnit.SECONDS).email()).isEqualTo(email);
                try {
                    update.get(10, TimeUnit.SECONDS);
                } catch (ExecutionException refused) {
                    assertThat(refused.getCause()).isInstanceOf(ResponseStatusException.class);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(jdbc.queryForObject("select c.email from customers c "
                            + "join customer_identities i on i.customer_id = c.id where i.subject = ?",
                    String.class, jwt.getSubject())).isEqualTo(email);
        }
    }

    private void callTwiceAtOnce(Jwt jwt) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<CustomerResponse>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return current.initialize(jwt);
                }));
            }
            start.countDown();
            assertThat(calls.get(0).get(10, TimeUnit.SECONDS).id())
                    .isEqualTo(calls.get(1).get(10, TimeUnit.SECONDS).id());
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from customer_identities where subject = ?",
                Integer.class, jwt.getSubject())).isEqualTo(1);
    }

    @Test
    void deletionDuringLinkingKeepsTheSubjectTrace() throws Exception {
        for (int i = 0; i < 20; i++) {
            String email = UUID.randomUUID() + "@example.com";
            Long id = customers.create(new CustomerRequest("Test", "User", email, null)).getId();
            Jwt jwt = token(email);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            boolean linked;
            try {
                Future<CustomerResponse> link = pool.submit(() -> {
                    start.await();
                    return current.initialize(jwt);
                });
                Future<?> deletion = pool.submit(() -> {
                    start.await();
                    customers.delete(id);
                    return null;
                });
                start.countDown();
                deletion.get(10, TimeUnit.SECONDS);
                try {
                    link.get(10, TimeUnit.SECONDS);
                    linked = true;
                } catch (ExecutionException refused) {
                    assertThat(refused.getCause()).isInstanceOf(ResponseStatusException.class);
                    linked = false;
                }
            } finally {
                pool.shutdownNow();
            }
            // Linked before the deletion: its subject must be traced.
            assertThat(jdbc.queryForObject("select count(*) from deleted_accounts where marker = ?",
                    Integer.class, "sub:" + jwt.getSubject())).isEqualTo(linked ? 1 : 0);
            assertThat(jdbc.queryForObject("select count(*) from customers where email = ?",
                    Integer.class, email)).isZero();
        }
    }

    @Test
    void concurrentFirstCallsCreateOneProfile() throws Exception {
        for (int i = 0; i < 10; i++) {
            callTwiceAtOnce(token(UUID.randomUUID() + "@example.com"));
        }
    }

    @Test
    void concurrentFirstCallsLinkAnExistingProfileOnce() throws Exception {
        for (int i = 0; i < 10; i++) {
            String email = UUID.randomUUID() + "@example.com";
            customers.create(new CustomerRequest("Test", "User", email, null));
            callTwiceAtOnce(token(email));
        }
    }
}
