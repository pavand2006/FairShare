package com.fairshare.service;

import com.fairshare.dto.GroupBalanceSummary;
import com.fairshare.dto.MemberBalanceView;
import com.fairshare.dto.SettlementSuggestion;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DebtSimplificationService {

    private final BalanceService balanceService;

    public DebtSimplificationService(BalanceService balanceService) {
        this.balanceService = balanceService;
    }

    @Transactional(readOnly = true)
    public List<SettlementSuggestion> suggestSettlements(Long groupId, Long currentUserId) {
        GroupBalanceSummary balanceSummary = balanceService.calculateGroupBalances(groupId, currentUserId);
        return simplifyBalances(balanceSummary.memberBalances());
    }

    /**
     * Generates deterministic minimal-transfer settlement suggestions using two PriorityQueues
     * (largest debtor matched with largest creditor; ties broken by ascending userId).
     */
    public List<SettlementSuggestion> simplifyBalances(List<MemberBalanceView> memberBalances) {
        BigDecimal totalNet = memberBalances.stream()
                .map(MemberBalanceView::netBalance)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY), BigDecimal::add);

        if (totalNet.compareTo(BigDecimal.ZERO) != 0) {
            throw new IllegalStateException("Group member net balances must sum to zero, but summed to " + totalNet);
        }

        Comparator<LedgerEntry> order = Comparator
                .comparing(LedgerEntry::amount)
                .reversed()
                .thenComparing(LedgerEntry::userId);

        PriorityQueue<LedgerEntry> debtors = new PriorityQueue<>(order);
        PriorityQueue<LedgerEntry> creditors = new PriorityQueue<>(order);

        for (MemberBalanceView member : memberBalances) {
            BigDecimal net = member.netBalance().setScale(2, RoundingMode.UNNECESSARY);
            int cmp = net.compareTo(BigDecimal.ZERO);
            if (cmp < 0) {
                debtors.offer(new LedgerEntry(member.userId(), member.userName(), net.abs()));
            } else if (cmp > 0) {
                creditors.offer(new LedgerEntry(member.userId(), member.userName(), net));
            }
        }

        List<SettlementSuggestion> suggestions = new ArrayList<>();
        while (!debtors.isEmpty() && !creditors.isEmpty()) {
            LedgerEntry debtor = debtors.poll();
            LedgerEntry creditor = creditors.poll();

            BigDecimal transfer = debtor.amount().min(creditor.amount()).setScale(2, RoundingMode.UNNECESSARY);
            if (transfer.compareTo(BigDecimal.ZERO) > 0) {
                suggestions.add(new SettlementSuggestion(
                        debtor.userId(),
                        debtor.userName(),
                        creditor.userId(),
                        creditor.userName(),
                        transfer
                ));
            }

            BigDecimal remainingDebt = debtor.amount().subtract(transfer).setScale(2, RoundingMode.UNNECESSARY);
            BigDecimal remainingCredit = creditor.amount().subtract(transfer).setScale(2, RoundingMode.UNNECESSARY);

            if (remainingDebt.compareTo(BigDecimal.ZERO) > 0) {
                debtors.offer(new LedgerEntry(debtor.userId(), debtor.userName(), remainingDebt));
            }
            if (remainingCredit.compareTo(BigDecimal.ZERO) > 0) {
                creditors.offer(new LedgerEntry(creditor.userId(), creditor.userName(), remainingCredit));
            }
        }

        return List.copyOf(suggestions);
    }

    private record LedgerEntry(Long userId, String userName, BigDecimal amount) {
    }
}
