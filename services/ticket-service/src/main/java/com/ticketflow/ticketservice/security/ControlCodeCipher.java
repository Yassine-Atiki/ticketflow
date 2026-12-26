package com.ticketflow.ticketservice.security;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/** Chiffre un code de billet avec une clé AES fournie par l'environnement. */
public class ControlCodeCipher {
    private static final String KEY_VERSION = "v1:";
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public ControlCodeCipher(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length != 32) {
            throw new IllegalArgumentException("La clé AES doit contenir 32 octets");
        }
        this.key = new SecretKeySpec(keyBytes.clone(), "AES");
    }

    public String newCode() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return "tkt_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String encrypt(String code) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            byte[] encrypted = cipher.doFinal(code.getBytes(StandardCharsets.UTF_8));
            byte[] result = Arrays.copyOf(nonce, nonce.length + encrypted.length);
            System.arraycopy(encrypted, 0, result, nonce.length, encrypted.length);
            return KEY_VERSION + Base64.getEncoder().encodeToString(result);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Impossible de chiffrer le code", e);
        }
    }

    public String decrypt(String value) {
        try {
            if (!value.startsWith(KEY_VERSION)) {
                throw new IllegalArgumentException("Version de clé inconnue");
            }
            byte[] data = Base64.getDecoder().decode(value.substring(KEY_VERSION.length()));
            if (data.length < 28) {
                throw new IllegalArgumentException("Code chiffré invalide");
            }
            byte[] nonce = Arrays.copyOfRange(data, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            return new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Impossible de déchiffrer le code", e);
        }
    }
}
