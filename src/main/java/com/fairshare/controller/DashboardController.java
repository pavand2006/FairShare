package com.fairshare.controller;

import com.fairshare.security.FairShareUserDetails;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class DashboardController {

    @GetMapping("/dashboard")
    public String dashboard(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        String displayName = userDetails != null ? userDetails.getName() : "User";
        String initial = displayName.isBlank() ? "U" : displayName.substring(0, 1).toUpperCase();

        model.addAttribute("userName", displayName);
        model.addAttribute("userInitial", initial);
        model.addAttribute("activePage", "overview");
        model.addAttribute("totalBalance", "$0.00");
        model.addAttribute("amountOwed", "$0.00");
        model.addAttribute("amountReceivable", "$0.00");
        return "dashboard";
    }
}
