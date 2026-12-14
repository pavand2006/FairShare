package com.fairshare.controller;

import com.fairshare.dto.GroupSummaryView;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.GroupService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class DashboardController {

    private final GroupService groupService;

    public DashboardController(GroupService groupService) {
        this.groupService = groupService;
    }

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        String displayName = userDetails != null ? userDetails.getName() : "User";
        String initial = displayName.isBlank() ? "U" : displayName.substring(0, 1).toUpperCase();
        List<GroupSummaryView> groups = userDetails != null
                ? groupService.getUserGroups(userDetails.getId())
                : List.of();

        model.addAttribute("userName", displayName);
        model.addAttribute("userInitial", initial);
        model.addAttribute("activePage", "overview");
        model.addAttribute("totalBalance", "₹0.00");
        model.addAttribute("amountOwed", "₹0.00");
        model.addAttribute("amountReceivable", "₹0.00");
        model.addAttribute("groups", groups);
        model.addAttribute("groupCount", groups.size());
        return "dashboard";
    }
}
