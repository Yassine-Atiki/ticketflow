package com.ticketflow.mcptoolserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ticketflow.security")
public class SecurityProperties {

    /**
     * Expected audience of tokens accepted by this MCP server.
     * Downstream services keep their own audiences; this value is never reused as theirs.
     */
    private String audience = "mcp-tool-server";

    public String getAudience() {
        return audience;
    }

    public void setAudience(String audience) {
        this.audience = audience;
    }
}
