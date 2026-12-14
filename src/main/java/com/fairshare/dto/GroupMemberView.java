package com.fairshare.dto;

import com.fairshare.model.GroupRole;
import java.time.Instant;

public record GroupMemberView(
        Long userId,
        String name,
        String email,
        GroupRole role,
        Instant joinedAt
) {
}
