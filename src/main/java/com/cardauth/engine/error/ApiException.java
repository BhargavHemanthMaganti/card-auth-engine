package com.cardauth.engine.error;

import org.springframework.http.HttpStatus;

/**
 * An error the API reports to the caller as
 * {@code { "error": { "code": "...", "message": "..." } }}.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
