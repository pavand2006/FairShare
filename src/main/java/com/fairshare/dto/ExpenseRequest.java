package com.fairshare.dto;

import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.SplitMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;

public class ExpenseRequest {

    @NotBlank(message = "Description is required.")
    @Size(min = 2, max = 200, message = "Description must be between 2 and 200 characters.")
    private String description;

    @NotNull(message = "Amount is required.")
    @DecimalMin(value = "0.01", message = "Amount must be greater than ₹0.00.")
    @Digits(integer = 10, fraction = 2, message = "Amount can have at most 2 decimal places.")
    private BigDecimal amount;

    @NotNull(message = "Please select a category.")
    private ExpenseCategory category = ExpenseCategory.OTHER;

    @NotNull(message = "Please select a split method.")
    private SplitMethod splitMethod = SplitMethod.EQUAL;

    @NotNull(message = "Please select who paid.")
    private Long paidBy;

    @NotNull(message = "Expense date is required.")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate expenseDate = LocalDate.now();

    @NotEmpty(message = "Select at least one participant.")
    private List<Long> participantIds = new ArrayList<>();

    private Map<Long, BigDecimal> customShares = new LinkedHashMap<>();

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description == null ? null : description.trim();
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public ExpenseCategory getCategory() {
        return category;
    }

    public void setCategory(ExpenseCategory category) {
        this.category = category;
    }

    public Long getPaidBy() {
        return paidBy;
    }

    public void setPaidBy(Long paidBy) {
        this.paidBy = paidBy;
    }

    public LocalDate getExpenseDate() {
        return expenseDate;
    }

    public void setExpenseDate(LocalDate expenseDate) {
        this.expenseDate = expenseDate;
    }

    public List<Long> getParticipantIds() {
        return participantIds;
    }

    public void setParticipantIds(List<Long> participantIds) {
        this.participantIds = participantIds == null ? new ArrayList<>() : participantIds;
    }

    public SplitMethod getSplitMethod() {
        return splitMethod;
    }

    public void setSplitMethod(SplitMethod splitMethod) {
        this.splitMethod = splitMethod == null ? SplitMethod.EQUAL : splitMethod;
    }

    public Map<Long, BigDecimal> getCustomShares() {
        return customShares;
    }

    public void setCustomShares(Map<Long, BigDecimal> customShares) {
        this.customShares = customShares == null ? new LinkedHashMap<>() : customShares;
    }
}
