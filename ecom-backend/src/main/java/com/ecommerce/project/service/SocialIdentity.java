package com.ecommerce.project.service;

import com.ecommerce.project.exception.SocialLoginException;

import java.util.Map;

/**
 * Who a provider says has just signed in, reduced to what may be relied on.
 *
 * @param email an address the provider has verified, or {@code null}. Never a
 *              guess: accounts are matched on it.
 */
public record SocialIdentity(String provider, String providerId, String email, String displayName) {

    public static SocialIdentity from(String provider, Map<String, Object> attributes) {
        if ("github".equals(provider)) {
            // Only an address the user has verified can be made the public one,
            // which is the one GitHub sends; a private one arrives as null.
            return new SocialIdentity(provider, required(attributes, "id"),
                    text(attributes, "email"), text(attributes, "login"));
        }
        boolean emailVerified = Boolean.parseBoolean(text(attributes, "email_verified"));
        String name = text(attributes, "name") != null ? text(attributes, "name") : text(attributes, "given_name");
        return new SocialIdentity(provider, required(attributes, "sub"),
                emailVerified ? text(attributes, "email") : null, name);
    }

    private static String required(Map<String, Object> attributes, String key) {
        String value = text(attributes, key);
        if (value == null) {
            throw new SocialLoginException("The provider sent no " + key);
        }
        return value;
    }

    private static String text(Map<String, Object> attributes, String key) {
        Object value = attributes.get(key);
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
