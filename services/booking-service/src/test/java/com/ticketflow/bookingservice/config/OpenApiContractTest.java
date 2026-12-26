package com.ticketflow.bookingservice.config;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiContractTest {

    private static final Path SOURCE =
            Path.of("openapi.yml");

    private static final Path STATIC =
            Path.of("src/main/resources/static/openapi.yml");

    private static final String CANCELLATION_PATH =
            "/api/v1/internal/events/{eventId}/cancellations/{cancellationId}/recipients";

    private Map<?, ?> map(Object value) {
        return assertInstanceOf(Map.class, value);
    }

    private Map<?, ?> document() throws Exception {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);

        var yaml = new Yaml(new SafeConstructor(options));

        try (var reader = Files.newBufferedReader(SOURCE)) {
            return map(yaml.load(reader));
        }
    }

    @Test
    void bothOpenApiFilesAreIdentical() throws Exception {
        assertEquals(-1L, Files.mismatch(SOURCE, STATIC));
    }

    @Test
    void bookingCreationResponsesAreCorrectlyStructured()
            throws Exception {

        var root = document();

        assertEquals("3.0.3", root.get("openapi"));

        var paths = map(root.get("paths"));
        var bookings = map(paths.get("/api/v1/bookings"));
        var post = map(bookings.get("post"));
        var responses = map(post.get("responses"));

        assertTrue(responses.containsKey("409"));
        assertTrue(responses.containsKey("422"));
        assertTrue(responses.containsKey("503"));

        var conflict = map(responses.get("409"));
        var content = map(conflict.get("content"));
        var json = map(content.get("application/json"));
        var examples = map(json.get("examples"));

        assertFalse(examples.containsKey("422"));

        var components = map(root.get("components"));
        var sharedResponses = map(components.get("responses"));

        assertTrue(sharedResponses.containsKey("ServiceUnavailable"));

        validateReferences(root, root);
    }

    @Test
    void cancellationRecipientsEndpointIsDocumented()
            throws Exception {

        var root = document();
        var paths = map(root.get("paths"));
        var endpoint = map(paths.get(CANCELLATION_PATH));
        var get = map(endpoint.get("get"));

        assertEquals(
                "listCancellationRecipients",
                get.get("operationId")
        );

        var responses = map(get.get("responses"));

        assertTrue(responses.keySet().containsAll(
                Set.of("200", "400", "401", "403", "404", "409")
        ));

        var components = map(root.get("components"));
        var schemas = map(components.get("schemas"));

        var recipient = map(schemas.get("CancellationRecipient"));
        var recipientProperties = map(recipient.get("properties"));

        assertEquals(
                Set.of("bookingId", "customerId"),
                recipientProperties.keySet()
        );

        var page = map(schemas.get("CancellationRecipientsPage"));
        var pageProperties = map(page.get("properties"));

        assertEquals(
                Set.of(
                        "cancellationId",
                        "eventId",
                        "content",
                        "page",
                        "size",
                        "totalElements",
                        "totalPages"
                ),
                pageProperties.keySet()
        );

        String description = get.get("description").toString();

        assertTrue(description.contains("notification-service-m2m"));
        assertTrue(description.contains("booking-api"));
        assertTrue(description.contains("booking-service"));
        assertTrue(description.contains("booking:notification:read"));

        assertNotNull(get.get("security"));
    }

    private void validateReferences(
            Object node,
            Map<?, ?> root
    ) {
        if (node instanceof Map<?, ?> values) {

            Object reference = values.get("$ref");

            if (reference instanceof String ref
                    && ref.startsWith("#/")) {

                Object target = root;

                for (String segment : ref.substring(2).split("/")) {
                    String key = segment
                            .replace("~1", "/")
                            .replace("~0", "~");

                    target = map(target).get(key);
                    assertNotNull(target, "Invalid reference: " + ref);
                }
            }

            values.values().forEach(
                    child -> validateReferences(child, root)
            );

        } else if (node instanceof List<?> items) {

            items.forEach(
                    child -> validateReferences(child, root)
            );
        }
    }
}
