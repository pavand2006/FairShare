package com.fairshare.dto;

import com.fairshare.model.PaymentMethod;
import java.math.BigDecimal;
import java.time.LocalDate;

public record SettlementView(
        Long id,
        Long fromUserId,
        String fromUserName,
        Long toUserId,
        String toUserName,
        BigDecimal amount,
        PaymentMethod paymentMethod,
        LocalDate paymentDate,
        String note,
        Long createdBy,
        boolean canUndo
) {
}
