package com.company.vapt.common.logging;

/** A stack trace without exception messages or causes that may contain user data. */
public final class SanitizedLogException extends Exception {
    private SanitizedLogException(Throwable failure) {
        super(failure.getClass().getSimpleName(), null, false, true);
        setStackTrace(failure.getStackTrace());
    }

    public static SanitizedLogException from(Throwable failure) {
        return new SanitizedLogException(failure);
    }
}

