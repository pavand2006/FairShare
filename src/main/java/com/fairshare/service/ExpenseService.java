package com.fairshare.service;

import com.fairshare.dto.ExpenseRequest;
import com.fairshare.dto.ExpenseSplitView;
import com.fairshare.dto.ExpenseView;
import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseSplit;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.MembershipStatus;
import com.fairshare.model.SplitMethod;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExpenseService {

    private static final BigDecimal ONE_PAISA = new BigDecimal("0.01");

    private final ExpenseRepository expenseRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final ExpenseGroupRepository expenseGroupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final BalanceService balanceService;

    public ExpenseService(
            ExpenseRepository expenseRepository,
            ExpenseSplitRepository expenseSplitRepository,
            ExpenseGroupRepository expenseGroupRepository,
            GroupMemberRepository groupMemberRepository,
            UserRepository userRepository,
            BalanceService balanceService) {
        this.expenseRepository = expenseRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.expenseGroupRepository = expenseGroupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.balanceService = balanceService;
    }

    @Transactional
    public Expense createExpense(Long groupId, Long currentUserId, ExpenseRequest request) {
        lockGroupAndRequireMembership(groupId, currentUserId);
        ValidatedExpenseInput validated = validateAndPrepareInput(groupId, request);

        Expense expense = new Expense(
                groupId,
                request.getDescription().trim(),
                validated.amount(),
                request.getCategory(),
                validated.splitMethod(),
                request.getPaidBy(),
                currentUserId,
                request.getExpenseDate()
        );
        Expense saved = expenseRepository.save(expense);
        saveSplits(saved.getId(), validated.sharesByUserId());
        return saved;
    }

    @Transactional(readOnly = true)
    public List<ExpenseView> getGroupExpenses(Long groupId, Long currentUserId) {
        GroupMember currentMember = requireGroupMembership(groupId, currentUserId);
        List<Expense> expenses = expenseRepository.findByGroupIdOrderByExpenseDateDescCreatedAtDesc(groupId);
        if (expenses.isEmpty()) {
            return List.of();
        }

        List<Long> expenseIds = expenses.stream().map(Expense::getId).toList();
        Map<Long, List<ExpenseSplit>> splitsByExpenseId = expenseSplitRepository.findByExpenseIdIn(expenseIds).stream()
                .collect(Collectors.groupingBy(ExpenseSplit::getExpenseId));

        List<GroupMember> members = groupMemberRepository.findByGroupIdOrderByJoinedAtAsc(groupId);
        List<Long> memberUserIds = members.stream().map(GroupMember::getUserId).toList();
        Map<Long, User> usersById = userRepository.findAllById(memberUserIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        boolean isGroupOwner = currentMember.getRole() == GroupRole.OWNER;

        return expenses.stream()
                .map(expense -> {
                    User payer = usersById.get(expense.getPaidBy());
                    String payerName = payer != null ? payer.getName() : "Member";
                    boolean canModify = isGroupOwner || expense.getCreatedBy().equals(currentUserId);

                    List<ExpenseSplitView> splitViews = splitsByExpenseId
                            .getOrDefault(expense.getId(), List.of())
                            .stream()
                            .sorted(Comparator.comparing(ExpenseSplit::getUserId))
                            .map(split -> {
                                User participant = usersById.get(split.getUserId());
                                String participantName = participant != null ? participant.getName() : "Member";
                                return new ExpenseSplitView(split.getUserId(), participantName, split.getShareAmount());
                            })
                            .toList();

                    return new ExpenseView(
                            expense.getId(),
                            expense.getDescription(),
                            expense.getAmount(),
                            expense.getCategory(),
                            expense.getSplitMethod(),
                            expense.getPaidBy(),
                            payerName,
                            expense.getCreatedBy(),
                            expense.getExpenseDate(),
                            canModify,
                            splitViews
                    );
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public ExpenseRequest getExpenseForEdit(Long groupId, Long expenseId, Long currentUserId) {
        GroupMember currentMember = requireGroupMembership(groupId, currentUserId);
        Expense expense = requireExpenseInGroup(groupId, expenseId);
        requireModifyPermission(expense, currentMember);

        List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseId(expenseId).stream()
                .sorted(Comparator.comparing(ExpenseSplit::getUserId))
                .toList();

        List<Long> participantIds = splits.stream()
                .map(ExpenseSplit::getUserId)
                .toList();

        Map<Long, BigDecimal> customShares = new LinkedHashMap<>();
        for (ExpenseSplit split : splits) {
            customShares.put(split.getUserId(), split.getShareAmount());
        }

        ExpenseRequest request = new ExpenseRequest();
        request.setDescription(expense.getDescription());
        request.setAmount(expense.getAmount());
        request.setCategory(expense.getCategory());
        request.setSplitMethod(expense.getSplitMethod());
        request.setPaidBy(expense.getPaidBy());
        request.setExpenseDate(expense.getExpenseDate());
        request.setParticipantIds(participantIds);
        request.setCustomShares(customShares);
        return request;
    }

    @Transactional
    public Expense updateExpense(Long groupId, Long expenseId, Long currentUserId, ExpenseRequest request) {
        GroupMember currentMember = lockGroupAndRequireMembership(groupId, currentUserId);
        Expense expense = requireExpenseInGroup(groupId, expenseId);
        requireModifyPermission(expense, currentMember);

        ValidatedExpenseInput validated = validateAndPrepareInput(groupId, request);

        expense.setDescription(request.getDescription().trim());
        expense.setAmount(validated.amount());
        expense.setCategory(request.getCategory());
        expense.setSplitMethod(validated.splitMethod());
        expense.setPaidBy(request.getPaidBy());
        expense.setExpenseDate(request.getExpenseDate());
        Expense saved = expenseRepository.save(expense);

        expenseSplitRepository.deleteByExpenseId(expenseId);
        expenseSplitRepository.flush();
        saveSplits(expenseId, validated.sharesByUserId());
        expenseSplitRepository.flush();
        balanceService.assertNoInactiveMemberBalances(groupId);

        return saved;
    }

    @Transactional
    public void deleteExpense(Long groupId, Long expenseId, Long currentUserId) {
        GroupMember currentMember = lockGroupAndRequireMembership(groupId, currentUserId);
        Expense expense = requireExpenseInGroup(groupId, expenseId);
        requireModifyPermission(expense, currentMember);

        expenseSplitRepository.deleteByExpenseId(expenseId);
        expenseRepository.delete(expense);
        expenseRepository.flush();
        balanceService.assertNoInactiveMemberBalances(groupId);
    }

    /**
     * Computes deterministic equal shares in BigDecimal with scale 2.
     * Any rounding remainder paise are distributed 1 paisa at a time in ascending userId order.
     */
    public List<BigDecimal> calculateEqualShares(BigDecimal totalAmount, int participantCount) {
        if (totalAmount == null || totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Amount must be positive.");
        }
        if (participantCount <= 0) {
            throw new IllegalArgumentException("At least one participant is required.");
        }

        BigDecimal scaledTotal = totalAmount.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal count = BigDecimal.valueOf(participantCount);
        BigDecimal baseShare = scaledTotal.divide(count, 2, RoundingMode.DOWN);
        BigDecimal remainder = scaledTotal.subtract(baseShare.multiply(count));
        int remainderPaise = remainder.movePointRight(2).intValueExact();

        List<BigDecimal> shares = new ArrayList<>(participantCount);
        for (int i = 0; i < participantCount; i++) {
            BigDecimal share = i < remainderPaise ? baseShare.add(ONE_PAISA) : baseShare;
            shares.add(share);
        }
        return shares;
    }

    private void saveSplits(Long expenseId, Map<Long, BigDecimal> sharesByUserId) {
        List<ExpenseSplit> splits = sharesByUserId.entrySet().stream()
                .map(entry -> new ExpenseSplit(expenseId, entry.getKey(), entry.getValue()))
                .toList();
        expenseSplitRepository.saveAll(splits);
    }

    private GroupMember requireGroupMembership(Long groupId, Long userId) {
        if (!expenseGroupRepository.existsByIdAndDeletedFalse(groupId)) {
            throw new GroupNotFoundException("Group not found.");
        }
        return groupMemberRepository.findByGroupIdAndUserIdAndStatus(groupId, userId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));
    }

    private GroupMember lockGroupAndRequireMembership(Long groupId, Long userId) {
        expenseGroupRepository.findActiveByIdForUpdate(groupId)
                .orElseThrow(() -> new GroupNotFoundException("Group not found."));
        return groupMemberRepository.findByGroupIdAndUserIdAndStatus(groupId, userId, MembershipStatus.ACTIVE)
                .orElseThrow(() -> new GroupAccessDeniedException("You are not a member of this group."));
    }

    private Expense requireExpenseInGroup(Long groupId, Long expenseId) {
        return expenseRepository.findByIdAndGroupId(expenseId, groupId)
                .orElseThrow(() -> new ExpenseNotFoundException("Expense not found."));
    }

    private void requireModifyPermission(Expense expense, GroupMember currentMember) {
        boolean isCreator = expense.getCreatedBy().equals(currentMember.getUserId());
        boolean isOwner = currentMember.getRole() == GroupRole.OWNER;
        if (!isCreator && !isOwner) {
            throw new ExpenseAccessDeniedException("Only the expense creator or group owner can modify this expense.");
        }
    }

    private ValidatedExpenseInput validateAndPrepareInput(Long groupId, ExpenseRequest request) {
        if (request.getAmount() == null || request.getAmount().compareTo(ONE_PAISA) < 0) {
            throw new InvalidExpenseException("amount", "Amount must be greater than ₹0.00.");
        }
        if (request.getAmount().stripTrailingZeros().scale() > 2) {
            throw new InvalidExpenseException("amount", "Amount can have at most 2 decimal places.");
        }
        BigDecimal normalizedAmount = request.getAmount().setScale(2, RoundingMode.UNNECESSARY);

        Set<Long> memberIds = groupMemberRepository
                .findByGroupIdAndStatusOrderByJoinedAtAsc(groupId, MembershipStatus.ACTIVE).stream()
                .map(GroupMember::getUserId)
                .collect(Collectors.toSet());

        if (!memberIds.contains(request.getPaidBy())) {
            throw new InvalidExpenseException("paidBy", "Payer must be a member of this group.");
        }

        List<Long> rawParticipants = request.getParticipantIds() == null
                ? List.of()
                : request.getParticipantIds().stream().filter(id -> id != null).toList();

        if (rawParticipants.isEmpty()) {
            throw new InvalidExpenseException("participantIds", "Select at least one participant.");
        }

        Set<Long> uniqueCheck = new HashSet<>(rawParticipants);
        if (uniqueCheck.size() != rawParticipants.size()) {
            throw new InvalidExpenseException("participantIds", "Duplicate participants are not allowed.");
        }

        List<Long> sortedParticipants = rawParticipants.stream().sorted().toList();
        for (Long participantId : sortedParticipants) {
            if (!memberIds.contains(participantId)) {
                throw new InvalidExpenseException("participantIds", "All participants must be members of this group.");
            }
        }

        SplitMethod splitMethod = request.getSplitMethod() != null ? request.getSplitMethod() : SplitMethod.EQUAL;
        Map<Long, BigDecimal> sharesByUserId = new LinkedHashMap<>();

        if (splitMethod == SplitMethod.EQUAL) {
            List<BigDecimal> equalShares = calculateEqualShares(normalizedAmount, sortedParticipants.size());
            for (int i = 0; i < sortedParticipants.size(); i++) {
                sharesByUserId.put(sortedParticipants.get(i), equalShares.get(i));
            }
        } else {
            Map<Long, BigDecimal> customShares = request.getCustomShares() != null ? request.getCustomShares() : Map.of();
            BigDecimal totalCustom = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

            for (Long participantId : sortedParticipants) {
                BigDecimal rawShare = customShares.get(participantId);
                if (rawShare == null) {
                    throw new InvalidExpenseException("customShares", "Enter a custom share for every selected participant.");
                }
                if (rawShare.compareTo(BigDecimal.ZERO) < 0) {
                    throw new InvalidExpenseException("customShares", "Custom shares cannot be negative.");
                }
                if (rawShare.stripTrailingZeros().scale() > 2) {
                    throw new InvalidExpenseException("customShares", "Custom shares can have at most 2 decimal places.");
                }
                BigDecimal scaledShare = rawShare.setScale(2, RoundingMode.UNNECESSARY);
                sharesByUserId.put(participantId, scaledShare);
                totalCustom = totalCustom.add(scaledShare);
            }

            if (totalCustom.compareTo(normalizedAmount) != 0) {
                throw new InvalidExpenseException(
                        "customShares",
                        "Custom shares (₹" + totalCustom + ") must sum exactly to the expense amount (₹" + normalizedAmount + ").");
            }
        }

        return new ValidatedExpenseInput(normalizedAmount, splitMethod, sharesByUserId);
    }

    private record ValidatedExpenseInput(
            BigDecimal amount,
            SplitMethod splitMethod,
            Map<Long, BigDecimal> sharesByUserId) {
    }
}
