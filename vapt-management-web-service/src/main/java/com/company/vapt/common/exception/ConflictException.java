package com.company.vapt.common.exception;

import org.springframework.http.HttpStatus;

/** A request conflicts with an upload or version operation already in progress. */
public class ConflictException extends VaptException {
    public ConflictException(String errorCode, String message) {
        super(errorCode, message, HttpStatus.CONFLICT);
    }
}
