package com.ticketflow.eventservice.controller;

import com.ticketflow.eventservice.dto.CreateCategoryRequest;
import com.ticketflow.eventservice.persistence.CategoryRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "EVENT_OUTBOX_IT", matches = "true")
@SpringBootTest(properties = {
        "spring.config.location=classpath:/application-test.properties",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.sql.init.mode=never",
        "spring.kafka.listener.auto-startup=false",
        "event.cancellation.enabled=false",
        "event.outbox.publisher.enabled=false"
})
@AutoConfigureMockMvc
class CategoryNameConflictIntegrationTest {
    private static final String SCHEMA =
            "category_conflict_it_" + UUID.randomUUID().toString().replace("-", "");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private CategoryRepository categoryRepository;

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry properties) {
        String jdbcUrl = requiredEnvironment("EVENT_IT_JDBC");
        String user = requiredEnvironment("EVENT_IT_USER");
        String password = requiredEnvironment("EVENT_IT_PASSWORD");
        String broker = requiredEnvironment("EVENT_IT_BROKER");
        String separator = jdbcUrl.contains("?") ? "&" : "?";

        try (var connection = DriverManager.getConnection(jdbcUrl, user, password);
             var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
        } catch (Exception error) {
            throw new IllegalStateException("Could not create isolated category integration schema.", error);
        }

        properties.add("spring.datasource.url", () -> jdbcUrl + separator + "currentSchema=" + SCHEMA);
        properties.add("spring.datasource.username", () -> user);
        properties.add("spring.datasource.password", () -> password);
        properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        properties.add("spring.flyway.schemas", () -> SCHEMA);
        properties.add("spring.kafka.bootstrap-servers", () -> broker);
    }

    @Test
    void updateLosingUniqueNameRaceReturnsConflictAndRollsBackWithoutAudit() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String targetName = "category-target-" + suffix;
        String competingName = "category-race-" + suffix;
        long targetId = createCategory(targetName, "before");
        var precheckPassed = new CountDownLatch(1);
        var allowUpdate = new CountDownLatch(1);
        var interceptedPrecheckResult = new AtomicReference<Boolean>();

        doAnswer(invocation -> {
            boolean alreadyTaken = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM category WHERE name = ? AND id <> ?)",
                    Boolean.class, competingName, targetId
            ));
            interceptedPrecheckResult.set(alreadyTaken);
            if (!alreadyTaken) {
                precheckPassed.countDown();
                if (!allowUpdate.await(20, TimeUnit.SECONDS)) {
                    throw new AssertionError("Category update race was not released.");
                }
            }
            return alreadyTaken;
        }).when(categoryRepository).existsByNameAndIdNot(competingName, targetId);

        var executor = Executors.newSingleThreadExecutor();
        try {
            var loser = executor.submit(() -> {
                var request = new CreateCategoryRequest(competingName, "after");
                return mockMvc.perform(put("/api/v1/categories/{id}", targetId)
                                .with(user("event-it-admin").roles("ADMIN"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(request)))
                        .andReturn();
            });

            if (!precheckPassed.await(10, TimeUnit.SECONDS)) {
                if (loser.isDone()) {
                    try {
                        MvcResult response = loser.get();
                        String resolved = response.getResolvedException() == null
                                ? "none"
                                : response.getResolvedException().getClass().getName()
                                + ": " + response.getResolvedException().getMessage();
                        throw new AssertionError(
                                "PUT completed before the repository precheck signal: HTTP "
                                        + response.getResponse().getStatus()
                                        + ", resolvedException=" + resolved
                                        + ", body=" + response.getResponse().getContentAsString()
                                        + ", interceptedPrecheck="
                                        + (interceptedPrecheckResult.get() != null)
                                        + ", precheckResult=" + interceptedPrecheckResult.get()
                        );
                    } catch (ExecutionException error) {
                        throw new AssertionError(
                                "PUT failed before the repository precheck signal; "
                                        + "interceptedPrecheck="
                                        + (interceptedPrecheckResult.get() != null),
                                error.getCause()
                        );
                    }
                }
                throw new AssertionError(
                        "PUT is still running, but the repository precheck spy was not reached."
                );
            }
            assertThat(interceptedPrecheckResult.get()).isFalse();
            verify(categoryRepository).existsByNameAndIdNot(competingName, targetId);

            createCategory(competingName, "winner");
            allowUpdate.countDown();

            assertThat(loser.get(20, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(409);
        } finally {
            allowUpdate.countDown();
            executor.shutdownNow();
        }

        assertThat(jdbc.queryForObject(
                "SELECT name || ':' || description FROM category WHERE id = ?",
                String.class, targetId
        )).isEqualTo(targetName + ":before");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM event_audit_log "
                        + "WHERE resource_id = ? AND action = 'CATEGORY_UPDATE'",
                Long.class, Long.toString(targetId)
        )).isZero();
    }

    private long createCategory(String name, String description) throws Exception {
        var request = new CreateCategoryRequest(name, description);
        String response = mockMvc.perform(post("/api/v1/categories")
                        .with(user("event-it-admin").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return mapper.readTree(response).get("id").asLong();
    }

    @AfterAll
    static void dropIsolatedSchema() {
        String jdbcUrl = requiredEnvironment("EVENT_IT_JDBC");
        String user = requiredEnvironment("EVENT_IT_USER");
        String password = requiredEnvironment("EVENT_IT_PASSWORD");
        try (var connection = DriverManager.getConnection(jdbcUrl, user, password);
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        } catch (Exception error) {
            throw new IllegalStateException("Could not drop isolated category integration schema.", error);
        }
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing required test environment variable: " + name);
        }
        return value;
    }
}
