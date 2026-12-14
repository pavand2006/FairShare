package com.fairshare.dto;

import com.fairshare.model.GroupRole;
import java.math.BigDecimal;

public record MemberBalanceView(
        Long userId,
        String userName,
        String userEmail,
        GroupRole role,
        BigDecimal totalPaid,
        BigDecimal totalShare,
        BigDecimal netBalance
) {
}
