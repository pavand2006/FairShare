package com.fairshare.service;

import com.fairshare.dto.SettlementRequest;
import com.fairshare.dto.SettlementSuggestion;
import com.fairshare.dto.SettlementView;
import com.fairshare.model.GroupMember;
import com.fairshare.model.MembershipStatus;
import com.fairshare.model.Settlement;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.SettlementRepository;
import com.fairshare.repository.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettlementService {

    private static final BigDecimal ONE_PAISA = new BigDecimal("0.01");

    private final SettlementRepository settlementRepository;
    private final ExpenseGroupRepository expenseGroupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final DebtSimplificationService debtSimplificationService;
    private final BalanceService balanceService;

    public SettlementService(
            SettlementRepository settlementRepository,
            ExpenseGroupRepository expenseGroupRepository,
            GroupMemberRepository groupMemberRepository,
            UserRepository userRepository,
            DebtSimplificationService debtSimplificationService,
            BalanceService balanceService) {
        this.settlementRepository = settlementRepository;
        this.expenseGroupRepository = expenseGroupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.debtSimplificationService = debtSimplificationService;
        this.balanceService = balanceService;
    }

    @Transactional
    public Settlement recordSettlement(Long groupId, Long authenticatedUserId, SettlementRequest request) {
        expenseGroupRepository.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        if (!groupMemberRepository.existsByGroupIdAndUserIdAndStatus(groupId, authenticatedUserId, MembershipStatus.ACTIVE)) {
            throw new GroupAccessDeniedException("You are not a member of this group.");
        }

        String idempotencyKey = normalizeIdempotencyKey(request.getSubmissionToken());
        if (idempotencyKey != null && settlementRepository
                .findByGroupIdAndFromUserIdAndIdempotencyKey(groupId, authenticatedUserId, idempotencyKey)
                .isPresent()) {
            throw new InvalidSettlementException("amount", "This payment has already been recorded.");
        }

        Long toUserId = request.getToUserId();
        if (toUserId == null || !groupMemberRepository.existsByGroupIdAndUserIdAndStatus(groupId, toUserId, MembershipStatus.ACTIVE)) {
            throw new InvalidSettlementException("toUserId", "Recipient must be an active member of this group.");
        }
        if (authenticatedUserId.equals(toUserId)) {
            throw new InvalidSettlementException("toUserId", "Sender and recipient must be different members.");
        }

        if (request.getAmount() == null || request.getAmount().compareTo(ONE_PAISA) < 0) {
            throw new InvalidSettlementException("amount", "Payment amount must be greater than ₹0.00.");
        }
        if (request.getAmount().stripTrailingZeros().scale() > 2) {
            throw new InvalidSettlementException("amount", "Payment amount can have at most 2 decimal places.");
        }
        BigDecimal normalizedAmount = request.getAmount().setScale(2, RoundingMode.UNNECESSARY);

        List<SettlementSuggestion> activeSuggestions = debtSimplificationService.suggestSettlements(groupId, authenticatedUserId);
        SettlementSuggestion matchingSuggestion = activeSuggestions.stream()
                .filter(s -> s.fromUserId().equals(authenticatedUserId) && s.toUserId().equals(toUserId))
                .findFirst()
                .orElseThrow(() -> new InvalidSettlementException(
                        "amount",
                        "No active settlement suggestion exists from you to this recipient."));

        if (normalizedAmount.compareTo(matchingSuggestion.amount()) > 0) {
            throw new InvalidSettlementException(
                    "amount",
                    "Payment amount (₹" + normalizedAmount + ") cannot exceed the suggested ₹" + matchingSuggestion.amount() + ".");
        }

        String note = (request.getNote() == null || request.getNote().isBlank())
                ? null
                : request.getNote().trim();

        Settlement settlement = new Settlement(
                groupId,
                authenticatedUserId,
                toUserId,
                normalizedAmount,
                request.getPaymentMethod(),
                request.getPaymentDate(),
                note,
                idempotencyKey,
                authenticatedUserId
        );
        try {
            return settlementRepository.saveAndFlush(settlement);
        } catch (DataIntegrityViolationException ex) {
            throw new InvalidSettlementException("amount", "This payment has already been recorded.");
        }
    }

    private String normalizeIdempotencyKey(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String trimmed = token.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    @Transactional
    public void undoSettlement(Long groupId, Long settlementId, Long authenticatedUserId) {
        expenseGroupRepository.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));

        if (!groupMemberRepository.existsByGroupIdAndUserIdAndStatus(groupId, authenticatedUserId, MembershipStatus.ACTIVE)) {
            throw new GroupAccessDeniedException("You are not a member of this group.");
        }

        Settlement settlement = settlementRepository.findByIdAndGroupId(settlementId, groupId)
                .orElseThrow(() -> new SettlementNotFoundException("Settlement record not found."));

        if (!settlement.getCreatedBy().equals(authenticatedUserId)) {
            throw new SettlementAccessDeniedException("Only the member who recorded this payment can undo it.");
        }

        settlementRepository.delete(settlement);
        settlementRepository.flush();
        balanceService.assertNoInactiveMemberBalances(groupId);
    }

    @Transactional(readOnly = true)
    public List<SettlementView> getGroupSettlements(Long groupId, Long authenticatedUserId) {
        if (!expenseGroupRepository.existsByIdAndDeletedFalse(groupId)) {
            throw new GroupNotFoundException("Group not found.");
        }
        if (!groupMemberRepository.existsByGroupIdAndUserIdAndStatus(groupId, authenticatedUserId, MembershipStatus.ACTIVE)) {
            throw new GroupAccessDeniedException("You are not a member of this group.");
        }

        List<Settlement> settlements = settlementRepository.findByGroupIdOrderByPaymentDateDescCreatedAtDesc(groupId);
        if (settlements.isEmpty()) {
            return List.of();
        }

        List<Long> memberUserIds = groupMemberRepository.findByGroupIdOrderByJoinedAtAsc(groupId).stream()
                .map(GroupMember::getUserId)
                .toList();
        Map<Long, User> usersById = userRepository.findAllById(memberUserIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        return settlements.stream()
                .map(s -> {
                    User fromUser = usersById.get(s.getFromUserId());
                    User toUser = usersById.get(s.getToUserId());
                    String fromName = fromUser != null ? fromUser.getName() : "Member";
                    String toName = toUser != null ? toUser.getName() : "Member";
                    boolean canUndo = s.getCreatedBy().equals(authenticatedUserId);

                    return new SettlementView(
                            s.getId(),
                            s.getFromUserId(),
                            fromName,
                            s.getToUserId(),
                            toName,
                            s.getAmount(),
                            s.getPaymentMethod(),
                            s.getPaymentDate(),
                            s.getNote(),
                            s.getCreatedBy(),
                            canUndo
                    );
                })
                .toList();
    }
}
