package com.fairshare.service;

import com.fairshare.dto.RecentActivityItem;
import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupMember;
import com.fairshare.model.MembershipStatus;
import com.fairshare.model.Settlement;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.SettlementRepository;
import com.fairshare.repository.UserRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActivityService {

    private static final int MAX_RECENT_ITEMS = 8;

    private final GroupMemberRepository groupMemberRepository;
    private final ExpenseGroupRepository expenseGroupRepository;
    private final ExpenseRepository expenseRepository;
    private final SettlementRepository settlementRepository;
    private final UserRepository userRepository;

    public ActivityService(
            GroupMemberRepository groupMemberRepository,
            ExpenseGroupRepository expenseGroupRepository,
            ExpenseRepository expenseRepository,
            SettlementRepository settlementRepository,
            UserRepository userRepository) {
        this.groupMemberRepository = groupMemberRepository;
        this.expenseGroupRepository = expenseGroupRepository;
        this.expenseRepository = expenseRepository;
        this.settlementRepository = settlementRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<RecentActivityItem> getRecentActivityForUser(Long userId) {
        List<Long> candidateGroupIds = groupMemberRepository.findByUserIdAndStatus(userId, MembershipStatus.ACTIVE).stream()
                .map(GroupMember::getGroupId)
                .toList();
        if (candidateGroupIds.isEmpty()) {
            return List.of();
        }

        List<ExpenseGroup> activeGroups = expenseGroupRepository.findByIdInAndDeletedFalse(candidateGroupIds);
        if (activeGroups.isEmpty()) {
            return List.of();
        }
        List<Long> groupIds = activeGroups.stream().map(ExpenseGroup::getId).toList();

        List<Expense> expenses = expenseRepository.findTop10ByGroupIdInOrderByExpenseDateDescCreatedAtDesc(groupIds);
        List<Settlement> settlements = settlementRepository.findTop10ByGroupIdInOrderByPaymentDateDescCreatedAtDesc(groupIds);

        if (expenses.isEmpty() && settlements.isEmpty()) {
            return List.of();
        }

        Map<Long, String> groupNameById = activeGroups.stream()
                .collect(Collectors.toMap(ExpenseGroup::getId, ExpenseGroup::getName));

        Set<Long> userIds = new HashSet<>();
        expenses.forEach(e -> userIds.add(e.getPaidBy()));
        settlements.forEach(s -> {
            userIds.add(s.getFromUserId());
            userIds.add(s.getToUserId());
        });

        Map<Long, String> userNameById = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::getName));

        List<RecentActivityItem> items = new ArrayList<>(expenses.size() + settlements.size());

        for (Expense expense : expenses) {
            String groupName = groupNameById.getOrDefault(expense.getGroupId(), "Group");
            String payerName = userNameById.getOrDefault(expense.getPaidBy(), "Member");
            items.add(new RecentActivityItem(
                    "EXPENSE",
                    expense.getGroupId(),
                    groupName,
                    expense.getDescription(),
                    "Paid by " + payerName + " · " + expense.getCategory().getDisplayName(),
                    expense.getAmount(),
                    expense.getExpenseDate(),
                    expense.getCreatedAt()
            ));
        }

        for (Settlement settlement : settlements) {
            String groupName = groupNameById.getOrDefault(settlement.getGroupId(), "Group");
            String fromName = userNameById.getOrDefault(settlement.getFromUserId(), "Member");
            String toName = userNameById.getOrDefault(settlement.getToUserId(), "Member");
            items.add(new RecentActivityItem(
                    "SETTLEMENT",
                    settlement.getGroupId(),
                    groupName,
                    fromName + " paid " + toName,
                    "Recorded via " + settlement.getPaymentMethod().getDisplayName(),
                    settlement.getAmount(),
                    settlement.getPaymentDate(),
                    settlement.getCreatedAt()
            ));
        }

        return items.stream()
                .sorted(Comparator.comparing(RecentActivityItem::activityDate)
                        .thenComparing(RecentActivityItem::createdAt)
                        .reversed())
                .limit(MAX_RECENT_ITEMS)
                .toList();
    }
}
