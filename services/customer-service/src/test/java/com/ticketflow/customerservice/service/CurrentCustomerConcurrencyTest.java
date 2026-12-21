package com.ticketflow.customerservice.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketflow.customerservice.dto.CustomerRequest;
import com.ticketflow.customerservice.dto.CustomerResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;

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

    private void callTwiceAtOnce(Jwt jwt) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<CustomerResponse>> calls = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return current.getOrCreate(jwt);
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
