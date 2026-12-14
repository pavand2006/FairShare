package com.fairshare.model;

public enum SplitMethod {
    EQUAL("Equal"),
    CUSTOM("Custom");

    private final String displayName;

    SplitMethod(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
