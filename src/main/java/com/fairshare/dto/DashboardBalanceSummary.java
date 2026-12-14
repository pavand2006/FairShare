package com.fairshare.dto;

import java.math.BigDecimal;
import java.util.Map;

public record DashboardBalanceSummary(
        BigDecimal totalBalance,
        BigDecimal amountOwed,
        BigDecimal amountReceivable,
        Map<Long, BigDecimal> netBalanceByGroupId
) {
}
