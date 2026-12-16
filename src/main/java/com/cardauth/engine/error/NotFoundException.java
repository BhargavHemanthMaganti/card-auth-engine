package com.cardauth.engine.error;

import java.util.UUID;
import org.springframework.http.HttpStatus;

public class NotFoundException extends ApiException {

    public NotFoundException(String thing, UUID id) {
        super(HttpStatus.NOT_FOUND, thing + "_not_found", "No " + thing + " with id " + id);
    }
}
