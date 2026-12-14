package com.fairshare.dto;

import java.math.BigDecimal;

public record SettlementSuggestion(
        Long fromUserId,
        String fromUserName,
        Long toUserId,
        String toUserName,
        BigDecimal amount
) {
}
