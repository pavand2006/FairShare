package com.fairshare.repository;

import com.fairshare.model.ExpenseSplit;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExpenseSplitRepository extends JpaRepository<ExpenseSplit, Long> {

    List<ExpenseSplit> findByExpenseId(Long expenseId);

    List<ExpenseSplit> findByExpenseIdIn(Collection<Long> expenseIds);

    void deleteByExpenseId(Long expenseId);
}
