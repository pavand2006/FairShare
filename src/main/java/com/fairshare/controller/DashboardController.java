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
        model.addAttribute("userName", displayName);
        return "dashboard";
    }
}
