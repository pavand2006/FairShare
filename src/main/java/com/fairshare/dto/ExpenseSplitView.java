package com.fairshare.dto;

import java.math.BigDecimal;

public record ExpenseSplitView(
        Long userId,
        String userName,
        BigDecimal shareAmount
) {
}
