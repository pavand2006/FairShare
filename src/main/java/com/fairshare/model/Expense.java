package com.fairshare.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "expenses")
public class Expense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false)
    private Long groupId;

    @Column(nullable = false, length = 200)
    private String description;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 25)
    private ExpenseCategory category;

    @Enumerated(EnumType.STRING)
    @Column(name = "split_method", length = 20)
    private SplitMethod splitMethod = SplitMethod.EQUAL;

    @Column(name = "paid_by", nullable = false)
    private Long paidBy;

    @Column(name = "created_by", nullable = false)
    private Long createdBy;

    @Column(name = "expense_date", nullable = false)
    private LocalDate expenseDate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Expense() {
    }

    public Expense(
            Long groupId,
            String description,
            BigDecimal amount,
            ExpenseCategory category,
            Long paidBy,
            Long createdBy,
            LocalDate expenseDate) {
        this(groupId, description, amount, category, SplitMethod.EQUAL, paidBy, createdBy, expenseDate);
    }

    public Expense(
            Long groupId,
            String description,
            BigDecimal amount,
            ExpenseCategory category,
            SplitMethod splitMethod,
            Long paidBy,
            Long createdBy,
            LocalDate expenseDate) {
        this.groupId = groupId;
        this.description = description;
        this.amount = amount;
        this.category = category;
        this.splitMethod = splitMethod != null ? splitMethod : SplitMethod.EQUAL;
        this.paidBy = paidBy;
        this.createdBy = createdBy;
        this.expenseDate = expenseDate;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.splitMethod == null) {
            this.splitMethod = SplitMethod.EQUAL;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getGroupId() {
        return groupId;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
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

    public SplitMethod getSplitMethod() {
        return splitMethod != null ? splitMethod : SplitMethod.EQUAL;
    }

    public void setSplitMethod(SplitMethod splitMethod) {
        this.splitMethod = splitMethod != null ? splitMethod : SplitMethod.EQUAL;
    }

    public Long getPaidBy() {
        return paidBy;
    }

    public void setPaidBy(Long paidBy) {
        this.paidBy = paidBy;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public LocalDate getExpenseDate() {
        return expenseDate;
    }

    public void setExpenseDate(LocalDate expenseDate) {
        this.expenseDate = expenseDate;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
