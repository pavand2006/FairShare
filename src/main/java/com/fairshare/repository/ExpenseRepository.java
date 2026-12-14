package com.fairshare.repository;

import com.fairshare.model.Expense;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    List<Expense> findByGroupIdOrderByExpenseDateDescCreatedAtDesc(Long groupId);

    Optional<Expense> findByIdAndGroupId(Long id, Long groupId);
}
