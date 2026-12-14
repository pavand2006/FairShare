package com.fairshare.repository;

import com.fairshare.model.Settlement;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SettlementRepository extends JpaRepository<Settlement, Long> {

    List<Settlement> findByGroupIdOrderByPaymentDateDescCreatedAtDesc(Long groupId);

    List<Settlement> findTop10ByGroupIdInOrderByPaymentDateDescCreatedAtDesc(Collection<Long> groupIds);

    Optional<Settlement> findByIdAndGroupId(Long id, Long groupId);

    Optional<Settlement> findByGroupIdAndFromUserIdAndIdempotencyKey(Long groupId, Long fromUserId, String idempotencyKey);
}
