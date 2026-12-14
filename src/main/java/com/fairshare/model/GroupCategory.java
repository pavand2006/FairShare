package com.fairshare.model;

public enum GroupCategory {
    FRIENDS("Friends"),
    TRAVEL("Travel"),
    HOME("Home"),
    COUPLE("Couple"),
    OTHER("Other");

    private final String displayName;

    GroupCategory(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
