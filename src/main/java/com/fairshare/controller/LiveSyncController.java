package com.fairshare.controller;

import com.fairshare.dto.DashboardBalanceSummary;
import com.fairshare.dto.GroupBalanceSummary;
import com.fairshare.dto.GroupDetailView;
import com.fairshare.dto.GroupSummaryView;
import com.fairshare.dto.RecentActivityItem;
import com.fairshare.dto.SettlementSuggestion;
import com.fairshare.dto.SettlementView;
import com.fairshare.dto.ExpenseView;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.ActivityService;
import com.fairshare.service.BalanceService;
import com.fairshare.service.DebtSimplificationService;
import com.fairshare.service.ExpenseService;
import com.fairshare.service.GroupService;
import com.fairshare.service.SettlementService;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

@Controller
public class LiveSyncController {

    private final GroupService groupService;
    private final BalanceService balanceService;
    private final ActivityService activityService;
    private final ExpenseService expenseService;
    private final DebtSimplificationService debtSimplificationService;
    private final SettlementService settlementService;

    public LiveSyncController(
            GroupService groupService,
            BalanceService balanceService,
            ActivityService activityService,
            ExpenseService expenseService,
            DebtSimplificationService debtSimplificationService,
            SettlementService settlementService) {
        this.groupService = groupService;
        this.balanceService = balanceService;
        this.activityService = activityService;
        this.expenseService = expenseService;
        this.debtSimplificationService = debtSimplificationService;
        this.settlementService = settlementService;
    }

    @GetMapping("/dashboard/live")
    @Transactional(readOnly = true)
    public String dashboardLive(
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            HttpServletResponse response,
            Model model) {

        Long userId = userDetails.getId();
        List<GroupSummaryView> groups = groupService.getUserGroups(userId);
        DashboardBalanceSummary balanceSummary = balanceService.calculateDashboardBalances(userId);
        List<RecentActivityItem> recentActivity = activityService.getRecentActivityForUser(userId);

        String etag = computeEtag(
                balanceSummary.totalBalance(),
                balanceSummary.amountOwed(),
                balanceSummary.amountReceivable(),
                groups,
                recentActivity
        );

        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.ETAG, etag);
        if (etag.equals(ifNoneMatch)) {
            response.setStatus(HttpStatus.NOT_MODIFIED.value());
            return null;
        }

        model.addAttribute("totalBalance", balanceSummary.totalBalance());
        model.addAttribute("amountOwed", balanceSummary.amountOwed());
        model.addAttribute("amountReceivable", balanceSummary.amountReceivable());
        model.addAttribute("netBalanceByGroupId", balanceSummary.netBalanceByGroupId());
        model.addAttribute("groups", groups);
        model.addAttribute("groupCount", groups.size());
        model.addAttribute("recentActivity", recentActivity);
        return "dashboard :: dashboardLive";
    }

    @GetMapping("/groups/live")
    @Transactional(readOnly = true)
    public String groupsListLive(
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            HttpServletResponse response,
            Model model) {

        List<GroupSummaryView> groups = groupService.getUserGroups(userDetails.getId());
        String etag = computeEtag(groups);

        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.ETAG, etag);
        if (etag.equals(ifNoneMatch)) {
            response.setStatus(HttpStatus.NOT_MODIFIED.value());
            return null;
        }

        model.addAttribute("groups", groups);
        return "groups/list :: groupsListLive";
    }

    @GetMapping("/groups/{id}/live")
    @Transactional(readOnly = true)
    public String groupDetailLive(
            @PathVariable Long id,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            HttpServletResponse response,
            Model model) {

        Long userId = userDetails.getId();
        GroupDetailView detail = groupService.getGroupDetailForMember(id, userId);
        List<ExpenseView> expenses = expenseService.getGroupExpenses(id, userId);
        GroupBalanceSummary groupBalances = balanceService.calculateGroupBalances(id, userId);
        List<SettlementSuggestion> suggestions = debtSimplificationService.suggestSettlements(id, userId);
        List<SettlementView> settlements = settlementService.getGroupSettlements(id, userId);

        String etag = computeEtag(
                detail.currentUserRole(),
                detail.members(),
                expenses,
                groupBalances,
                suggestions,
                settlements
        );

        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader(HttpHeaders.ETAG, etag);
        if (etag.equals(ifNoneMatch)) {
            response.setStatus(HttpStatus.NOT_MODIFIED.value());
            return null;
        }

        model.addAttribute("detail", detail);
        model.addAttribute("expenses", expenses);
        model.addAttribute("groupBalances", groupBalances);
        model.addAttribute("settlementSuggestions", suggestions);
        model.addAttribute("settlements", settlements);
        model.addAttribute("currentUserId", userId);
        return "groups/detail :: groupDetailLive";
    }

    private String computeEtag(Object... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Object part : parts) {
                String text = String.valueOf(part);
                digest.update(text.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '|');
            }
            byte[] hash = digest.digest();
            return "\"" + HexFormat.of().formatHex(hash, 0, 16) + "\"";
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
