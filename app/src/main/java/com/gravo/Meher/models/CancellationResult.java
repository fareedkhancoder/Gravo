package com.gravo.Meher.models;

import androidx.annotation.Keep;
@Keep
public class CancellationResult {
    public CancellationResult() {
        this.success = false;
        this.message = null;
    }

    private final boolean success;
    private final String message;

    public CancellationResult(boolean success, String message) {
        this.success = success;
        this.message = message;
    }

    public boolean isSuccess() { return success; }
    public String getMessage() { return message; }
}
