package com.jio.productinventory.exception;

public class PauseLimitExceededException extends RuntimeException {
    public PauseLimitExceededException(int max) {
        super("Subscription pause limit reached: at most " + max + " pauses per rolling 12 months");
    }
}
