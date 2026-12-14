package com.fairshare.repository;

import com.fairshare.model.ExpenseGroup;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExpenseGroupRepository extends JpaRepository<ExpenseGroup, Long> {

    Optional<ExpenseGroup> findByInviteCode(String inviteCode);

    boolean existsByInviteCode(String inviteCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM ExpenseGroup g WHERE g.id = :groupId")
    Optional<ExpenseGroup> findByIdForUpdate(@Param("groupId") Long groupId);

    @Query("SELECT g FROM ExpenseGroup g JOIN GroupMember m ON g.id = m.groupId WHERE m.userId = :userId ORDER BY g.createdAt DESC")
    List<ExpenseGroup> findAllByMemberUserIdOrderByCreatedAtDesc(@Param("userId") Long userId);
}
