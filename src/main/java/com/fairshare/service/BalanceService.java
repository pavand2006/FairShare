package com.fairshare.service;

import com.fairshare.dto.DashboardBalanceSummary;
import com.fairshare.dto.GroupBalanceSummary;
import com.fairshare.dto.MemberBalanceView;
import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseSplit;
import com.fairshare.model.GroupMember;
import com.fairshare.model.Settlement;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.SettlementRepository;
import com.fairshare.repository.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BalanceService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final ExpenseGroupRepository expenseGroupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final ExpenseRepository expenseRepository;
    private final ExpenseSplitRepository expenseSplitRepository;
    private final SettlementRepository settlementRepository;
    private final UserRepository userRepository;

    public BalanceService(
            ExpenseGroupRepository expenseGroupRepository,
            GroupMemberRepository groupMemberRepository,
            ExpenseRepository expenseRepository,
            ExpenseSplitRepository expenseSplitRepository,
            SettlementRepository settlementRepository,
            UserRepository userRepository) {
        this.expenseGroupRepository = expenseGroupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.expenseRepository = expenseRepository;
        this.expenseSplitRepository = expenseSplitRepository;
        this.settlementRepository = settlementRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public GroupBalanceSummary calculateGroupBalances(Long groupId, Long currentUserId) {
        if (!expenseGroupRepository.existsById(groupId)) {
            throw new GroupNotFoundException("Group not found.");
        }
        if (!groupMemberRepository.existsByGroupIdAndUserId(groupId, currentUserId)) {
            throw new GroupAccessDeniedException("You are not a member of this group.");
        }

        List<GroupMember> members = groupMemberRepository.findByGroupIdOrderByJoinedAtAsc(groupId);
        List<Long> memberUserIds = members.stream().map(GroupMember::getUserId).toList();
        Map<Long, User> usersById = userRepository.findAllById(memberUserIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        List<Expense> expenses = expenseRepository.findByGroupIdOrderByExpenseDateDescCreatedAtDesc(groupId);
        Map<Long, BigDecimal> paidByUser = new HashMap<>();
        Map<Long, BigDecimal> shareByUser = new HashMap<>();

        for (Expense expense : expenses) {
            paidByUser.merge(expense.getPaidBy(), expense.getAmount(), BigDecimal::add);
        }

        if (!expenses.isEmpty()) {
            List<Long> expenseIds = expenses.stream().map(Expense::getId).toList();
            List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseIdIn(expenseIds);
            for (ExpenseSplit split : splits) {
                shareByUser.merge(split.getUserId(), split.getShareAmount(), BigDecimal::add);
            }
        }

        List<Settlement> settlements = settlementRepository.findByGroupIdOrderByPaymentDateDescCreatedAtDesc(groupId);
        Map<Long, BigDecimal> sentByUser = new HashMap<>();
        Map<Long, BigDecimal> receivedByUser = new HashMap<>();
        for (Settlement settlement : settlements) {
            sentByUser.merge(settlement.getFromUserId(), settlement.getAmount(), BigDecimal::add);
            receivedByUser.merge(settlement.getToUserId(), settlement.getAmount(), BigDecimal::add);
        }

        List<MemberBalanceView> memberBalances = members.stream()
                .map(member -> {
                    Long uid = member.getUserId();
                    BigDecimal totalPaid = paidByUser.getOrDefault(uid, ZERO).setScale(2, RoundingMode.UNNECESSARY);
                    BigDecimal totalShare = shareByUser.getOrDefault(uid, ZERO).setScale(2, RoundingMode.UNNECESSARY);
                    BigDecimal sent = sentByUser.getOrDefault(uid, ZERO).setScale(2, RoundingMode.UNNECESSARY);
                    BigDecimal received = receivedByUser.getOrDefault(uid, ZERO).setScale(2, RoundingMode.UNNECESSARY);
                    BigDecimal netBalance = totalPaid
                            .subtract(totalShare)
                            .add(sent)
                            .subtract(received)
                            .setScale(2, RoundingMode.UNNECESSARY);

                    User user = usersById.get(uid);
                    String name = user != null ? user.getName() : "Member";
                    String email = user != null ? user.getEmail() : "";

                    return new MemberBalanceView(uid, name, email, member.getRole(), totalPaid, totalShare, netBalance);
                })
                .toList();

        BigDecimal currentUserNet = memberBalances.stream()
                .filter(b -> b.userId().equals(currentUserId))
                .map(MemberBalanceView::netBalance)
                .findFirst()
                .orElse(ZERO);

        return new GroupBalanceSummary(groupId, memberBalances, currentUserNet);
    }

    @Transactional(readOnly = true)
    public DashboardBalanceSummary calculateDashboardBalances(Long userId) {
        List<GroupMember> memberships = groupMemberRepository.findByUserId(userId);
        BigDecimal amountReceivable = ZERO;
        BigDecimal amountOwed = ZERO;
        Map<Long, BigDecimal> netBalanceByGroupId = new LinkedHashMap<>();

        for (GroupMember membership : memberships) {
            Long groupId = membership.getGroupId();
            GroupBalanceSummary groupSummary = calculateGroupBalances(groupId, userId);
            BigDecimal net = groupSummary.currentUserNetBalance();
            netBalanceByGroupId.put(groupId, net);

            if (net.compareTo(BigDecimal.ZERO) > 0) {
                amountReceivable = amountReceivable.add(net);
            } else if (net.compareTo(BigDecimal.ZERO) < 0) {
                amountOwed = amountOwed.add(net.abs());
            }
        }

        BigDecimal totalBalance = amountReceivable.subtract(amountOwed).setScale(2, RoundingMode.UNNECESSARY);
        return new DashboardBalanceSummary(
                totalBalance,
                amountOwed.setScale(2, RoundingMode.UNNECESSARY),
                amountReceivable.setScale(2, RoundingMode.UNNECESSARY),
                netBalanceByGroupId
        );
    }
}
