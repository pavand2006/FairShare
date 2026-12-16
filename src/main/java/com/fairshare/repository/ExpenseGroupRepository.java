package com.fairshare.repository;

import com.fairshare.model.ExpenseGroup;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExpenseGroupRepository extends JpaRepository<ExpenseGroup, Long> {

    Optional<ExpenseGroup> findByIdAndDeletedFalse(Long id);

    Optional<ExpenseGroup> findByInviteCodeAndDeletedFalse(String inviteCode);

    boolean existsByInviteCode(String inviteCode);

    boolean existsByIdAndDeletedFalse(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM ExpenseGroup g WHERE g.id = :groupId AND g.deleted = false")
    Optional<ExpenseGroup> findActiveByIdForUpdate(@Param("groupId") Long groupId);

    @Query("SELECT g FROM ExpenseGroup g JOIN GroupMember m ON g.id = m.groupId "
            + "WHERE m.userId = :userId AND m.status = com.fairshare.model.MembershipStatus.ACTIVE AND g.deleted = false "
            + "ORDER BY g.createdAt DESC")
    List<ExpenseGroup> findAllByMemberUserIdOrderByCreatedAtDesc(@Param("userId") Long userId);

    List<ExpenseGroup> findByIdInAndDeletedFalse(Collection<Long> ids);
}
