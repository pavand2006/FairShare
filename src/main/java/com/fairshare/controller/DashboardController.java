package com.fairshare.controller;

import com.fairshare.dto.DashboardBalanceSummary;
import com.fairshare.dto.GroupSummaryView;
import com.fairshare.dto.RecentActivityItem;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.ActivityService;
import com.fairshare.service.BalanceService;
import com.fairshare.service.GroupService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class DashboardController {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final GroupService groupService;
    private final BalanceService balanceService;
    private final ActivityService activityService;

    public DashboardController(
            GroupService groupService,
            BalanceService balanceService,
            ActivityService activityService) {
        this.groupService = groupService;
        this.balanceService = balanceService;
        this.activityService = activityService;
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        String displayName = userDetails != null ? userDetails.getName() : "User";
        String initial = displayName.isBlank() ? "U" : displayName.substring(0, 1).toUpperCase();

        List<GroupSummaryView> groups = userDetails != null
                ? groupService.getUserGroups(userDetails.getId())
                : List.of();

        DashboardBalanceSummary balanceSummary = userDetails != null
                ? balanceService.calculateDashboardBalances(userDetails.getId())
                : new DashboardBalanceSummary(ZERO, ZERO, ZERO, Map.of());

        List<RecentActivityItem> recentActivity = userDetails != null
                ? activityService.getRecentActivityForUser(userDetails.getId())
                : List.of();

        model.addAttribute("userName", displayName);
        model.addAttribute("userInitial", initial);
        model.addAttribute("activePage", "overview");
        model.addAttribute("totalBalance", balanceSummary.totalBalance());
        model.addAttribute("amountOwed", balanceSummary.amountOwed());
        model.addAttribute("amountReceivable", balanceSummary.amountReceivable());
        model.addAttribute("netBalanceByGroupId", balanceSummary.netBalanceByGroupId());
        model.addAttribute("groups", groups);
        model.addAttribute("groupCount", groups.size());
        model.addAttribute("recentActivity", recentActivity);
        return "dashboard";
    }
}
