package com.jio.productinventory.exception;

public class PauseLimitExceededException extends RuntimeException {

    public PauseLimitExceededException(int max) {
        super("Pause limit reached: at most " + max
                + " pauses are allowed in any rolling 12-month period.");
    }
}
