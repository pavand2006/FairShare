package com.fairshare.dto;

import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.SplitMethod;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record ExpenseView(
        Long id,
        String description,
        BigDecimal amount,
        ExpenseCategory category,
        SplitMethod splitMethod,
        Long paidBy,
        String paidByName,
        Long createdBy,
        LocalDate expenseDate,
        boolean canModify,
        List<ExpenseSplitView> splits
) {
}
