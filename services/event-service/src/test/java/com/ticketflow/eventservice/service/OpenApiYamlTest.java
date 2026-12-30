package com.ticketflow.eventservice.service;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiYamlTest {
    @Test
    void parsesWithoutDuplicateKeysAndKeepsPathsNested() throws Exception {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (InputStream in = getClass().getResourceAsStream("/static/openapi.yml")) {
            assertThat(in).isNotNull();
            Map<?, ?> root = new Yaml(new SafeConstructor(options)).load(in);
            assertThat(root.get("paths")).isInstanceOf(Map.class);
            Map<?, ?> paths = (Map<?, ?>) root.get("paths");
            assertThat(paths.get("/api/v1/organizer/events")).isInstanceOf(Map.class);
            assertThat(paths.get("/api/v1/organizer/events/{id}")).isInstanceOf(Map.class);
            Map<?, ?> organizerDetail = (Map<?, ?>) paths.get("/api/v1/organizer/events/{id}");
            assertThat(organizerDetail.containsKey("get")).isTrue();
            assertThat(organizerDetail.containsKey("put")).isTrue();
            assertThat(paths.get("/api/v1/categories")).isInstanceOf(Map.class);
            Map<?, ?> categories = (Map<?, ?>) paths.get("/api/v1/categories");
            assertThat(categories.containsKey("get")).isTrue();
            assertThat(categories.containsKey("post")).isTrue();
            assertThat(paths.get("/api/v1/events/{id}/tiers/{tierId}")).isInstanceOf(Map.class);
            assertThat(((Map<?, ?>) paths.get("/api/v1/events/{id}/tiers/{tierId}")).containsKey("put")).isTrue();
        }
    }
}
