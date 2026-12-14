package com.fairshare.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record RecentActivityItem(
        String type,
        Long groupId,
        String groupName,
        String title,
        String subtitle,
        BigDecimal amount,
        LocalDate activityDate,
        Instant createdAt
) {
}
