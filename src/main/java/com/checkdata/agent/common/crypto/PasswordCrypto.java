package com.checkdata.agent.common.crypto;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

public final class PasswordCrypto {

    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(10);

    private PasswordCrypto() {}

    public static String encode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("password must not be blank");
        }
        return ENCODER.encode(raw);
    }

    public static boolean matches(String raw, String stored) {
        if (raw == null || stored == null) {
            return false;
        }
        if (isEncoded(stored)) {
            return ENCODER.matches(raw, stored);
        }
        return raw.equals(stored);
    }

    public static boolean isEncoded(String password) {
        return password != null && password.startsWith("$2a$") && password.length() == 60;
    }

    public static String encodeIfNeeded(String password) {
        if (password == null || password.isBlank()) {
            return password;
        }
        return isEncoded(password) ? password : encode(password);
    }
}