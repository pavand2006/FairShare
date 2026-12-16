package com.fairshare.repository;

import com.fairshare.model.GroupMember;
import com.fairshare.model.MembershipStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GroupMemberRepository extends JpaRepository<GroupMember, Long> {

    boolean existsByGroupIdAndUserIdAndStatus(Long groupId, Long userId, MembershipStatus status);

    Optional<GroupMember> findByGroupIdAndUserId(Long groupId, Long userId);

    Optional<GroupMember> findByGroupIdAndUserIdAndStatus(Long groupId, Long userId, MembershipStatus status);

    List<GroupMember> findByGroupIdOrderByJoinedAtAsc(Long groupId);

    List<GroupMember> findByGroupIdAndStatusOrderByJoinedAtAsc(Long groupId, MembershipStatus status);

    List<GroupMember> findByUserIdAndStatus(Long userId, MembershipStatus status);

    long countByGroupId(Long groupId);

    long countByGroupIdAndStatus(Long groupId, MembershipStatus status);
}
