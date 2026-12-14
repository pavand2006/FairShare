package com.fairshare.dto;

import com.fairshare.model.ExpenseCategory;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record ExpenseView(
        Long id,
        String description,
        BigDecimal amount,
        ExpenseCategory category,
        Long paidBy,
        String paidByName,
        Long createdBy,
        LocalDate expenseDate,
        boolean canModify,
        List<ExpenseSplitView> splits
) {
}
