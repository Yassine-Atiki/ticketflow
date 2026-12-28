package com.ticketflow.mcptoolserver.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ToolSchemas {

    private ToolSchemas() {
    }

    public static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("additionalProperties", false);
        if (required != null && !required.isEmpty()) {
            schema.put("required", List.copyOf(required));
        }
        return schema;
    }

    public static Map<String, Object> stringProperty(String description) {
        return Map.of("type", "string", "description", description);
    }

    public static Map<String, Object> stringProperty(String description, String pattern) {
        return Map.of("type", "string", "description", description, "pattern", pattern);
    }

    public static Map<String, Object> boundedString(String description, int minLength, int maxLength) {
        return Map.of(
                "type", "string",
                "description", description,
                "minLength", minLength,
                "maxLength", maxLength);
    }

    public static Map<String, Object> integerProperty(String description, int minimum, int maximum) {
        return Map.of(
                "type", "integer",
                "description", description,
                "minimum", minimum,
                "maximum", maximum);
    }

    public static Map<String, Object> longProperty(String description, long minimum, long maximum) {
        return Map.of(
                "type", "integer",
                "format", "int64",
                "description", description,
                "minimum", minimum,
                "maximum", maximum);
    }

    public static Map<String, Object> numberProperty(String description, double minimum) {
        return Map.of("type", "number", "description", description, "minimum", minimum);
    }

    public static Map<String, Object> booleanProperty(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    public static Map<String, Object> enumProperty(String description, List<String> values) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", "string");
        property.put("description", description);
        property.put("enum", List.copyOf(values));
        return property;
    }

    public static Map<String, Object> arrayProperty(String description, Map<String, Object> items) {
        return Map.of("type", "array", "description", description, "minItems", 1, "items", items);
    }

    public static Map<String, Object> properties(Object... keysAndValues) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return properties;
    }
}
