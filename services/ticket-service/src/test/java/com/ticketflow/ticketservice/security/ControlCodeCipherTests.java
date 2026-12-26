package com.ticketflow.ticketservice.security;

import org.junit.jupiter.api.Test;
import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class ControlCodeCipherTests {
    @Test
    void codeCanBeReadAndTamperingIsRejected() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        ControlCodeCipher cipher = new ControlCodeCipher(key);
        String code = cipher.newCode();
        String encrypted = cipher.encrypt(code);

        assertEquals(code, cipher.decrypt(encrypted));
        assertNotEquals(encrypted, cipher.encrypt(code));
        byte[] changed = Base64.getDecoder().decode(encrypted.substring("v1:".length()));
        changed[changed.length - 1] ^= 1;
        assertThrows(IllegalStateException.class,
                () -> cipher.decrypt("v1:" + Base64.getEncoder().encodeToString(changed)));
    }

    @Test
    void rejectsInvalidKey() {
        assertThrows(IllegalArgumentException.class, () -> new ControlCodeCipher(new byte[16]));
    }
}
