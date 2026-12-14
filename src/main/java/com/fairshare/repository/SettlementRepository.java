package com.fairshare.repository;

import com.fairshare.model.Settlement;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SettlementRepository extends JpaRepository<Settlement, Long> {

    List<Settlement> findByGroupIdOrderByPaymentDateDescCreatedAtDesc(Long groupId);

    Optional<Settlement> findByIdAndGroupId(Long id, Long groupId);
}
