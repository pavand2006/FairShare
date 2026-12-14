package com.fairshare.dto;

import java.math.BigDecimal;
import java.util.List;

public record GroupBalanceSummary(
        Long groupId,
        List<MemberBalanceView> memberBalances,
        BigDecimal currentUserNetBalance
) {
}
