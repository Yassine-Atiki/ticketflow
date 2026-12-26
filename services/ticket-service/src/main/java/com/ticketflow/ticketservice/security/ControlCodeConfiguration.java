package com.ticketflow.ticketservice.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Base64;

@Configuration
class ControlCodeConfiguration {
    @Bean
    ControlCodeCipher controlCodeCipher(@Value("${TICKET_CONTROL_CODE_KEY:}") String encodedKey) {
        try {
            return new ControlCodeCipher(Base64.getDecoder().decode(encodedKey));
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("TICKET_CONTROL_CODE_KEY doit contenir une clé de 32 octets encodée en Base64");
        }
    }
}
