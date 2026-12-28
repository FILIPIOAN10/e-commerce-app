package com.ecommerce.project.exception;

/** The provider signed someone in, but not in a way that identifies an account here. */
public class SocialLoginException extends RuntimeException {
    public SocialLoginException(String message) {
        super(message);
    }
}
