package com.opssphere.idempotency;

/** Lifecycle of an idempotency record. */
public enum IdempotencyStatus {
    /** Inserted by the winner; work still running. */
    PROCESSING,
    /** Work finished; stored response is replayable. */
    COMPLETED
}
