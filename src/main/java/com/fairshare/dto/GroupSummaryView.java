package com.fairshare.dto;

import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupRole;
import java.time.Instant;

public record GroupSummaryView(
        Long id,
        String name,
        String description,
        GroupCategory category,
        String inviteCode,
        GroupRole userRole,
        long memberCount,
        Instant createdAt
) {
}
