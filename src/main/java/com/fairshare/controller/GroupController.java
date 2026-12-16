package com.fairshare.controller;

import com.fairshare.dto.CreateGroupRequest;
import com.fairshare.dto.GroupDetailView;
import com.fairshare.dto.JoinGroupRequest;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupCategory;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.AlreadyGroupMemberException;
import com.fairshare.service.BalanceService;
import com.fairshare.service.DebtSimplificationService;
import com.fairshare.service.ExpenseService;
import com.fairshare.service.GroupService;
import com.fairshare.service.InvalidGroupOperationException;
import com.fairshare.service.InvalidInviteCodeException;
import com.fairshare.service.SettlementService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/groups")
public class GroupController {

    private final GroupService groupService;
    private final ExpenseService expenseService;
    private final BalanceService balanceService;
    private final DebtSimplificationService debtSimplificationService;
    private final SettlementService settlementService;

    public GroupController(
            GroupService groupService,
            ExpenseService expenseService,
            BalanceService balanceService,
            DebtSimplificationService debtSimplificationService,
            SettlementService settlementService) {
        this.groupService = groupService;
        this.expenseService = expenseService;
        this.balanceService = balanceService;
        this.debtSimplificationService = debtSimplificationService;
        this.settlementService = settlementService;
    }

    @GetMapping
    public String listGroups(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        addUserHeaderModel(userDetails, model);
        model.addAttribute("groups", groupService.getUserGroups(userDetails.getId()));
        return "groups/list";
    }

    @GetMapping("/new")
    public String createGroupForm(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        addUserHeaderModel(userDetails, model);
        if (!model.containsAttribute("createGroupRequest")) {
            model.addAttribute("createGroupRequest", new CreateGroupRequest());
        }
        model.addAttribute("categories", GroupCategory.values());
        return "groups/create";
    }

    @PostMapping
    public String createGroup(
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @Valid @ModelAttribute("createGroupRequest") CreateGroupRequest createGroupRequest,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {

        if (bindingResult.hasErrors()) {
            addUserHeaderModel(userDetails, model);
            model.addAttribute("categories", GroupCategory.values());
            return "groups/create";
        }

        ExpenseGroup group = groupService.createGroup(userDetails.getId(), createGroupRequest);
        redirectAttributes.addFlashAttribute("successMessage", "Group created. Share the invitation code with your members.");
        return "redirect:/groups/" + group.getId();
    }

    @GetMapping("/join")
    public String joinGroupForm(@AuthenticationPrincipal FairShareUserDetails userDetails, Model model) {
        addUserHeaderModel(userDetails, model);
        if (!model.containsAttribute("joinGroupRequest")) {
            model.addAttribute("joinGroupRequest", new JoinGroupRequest());
        }
        return "groups/join";
    }

    @PostMapping("/join")
    public String joinGroup(
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @Valid @ModelAttribute("joinGroupRequest") JoinGroupRequest joinGroupRequest,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {

        if (bindingResult.hasErrors()) {
            addUserHeaderModel(userDetails, model);
            return "groups/join";
        }

        try {
            ExpenseGroup group = groupService.joinGroup(userDetails.getId(), joinGroupRequest.getInviteCode());
            redirectAttributes.addFlashAttribute("successMessage", "You have joined " + group.getName() + ".");
            return "redirect:/groups/" + group.getId();
        } catch (InvalidInviteCodeException | AlreadyGroupMemberException ex) {
            bindingResult.rejectValue("inviteCode", "invalid", ex.getMessage());
            addUserHeaderModel(userDetails, model);
            return "groups/join";
        }
    }

    @GetMapping("/{id}")
    public String groupDetails(
            @PathVariable Long id,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            Model model) {

        GroupDetailView detail = groupService.getGroupDetailForMember(id, userDetails.getId());
        addUserHeaderModel(userDetails, model);
        model.addAttribute("detail", detail);
        model.addAttribute("expenses", expenseService.getGroupExpenses(id, userDetails.getId()));
        model.addAttribute("groupBalances", balanceService.calculateGroupBalances(id, userDetails.getId()));
        model.addAttribute("settlementSuggestions", debtSimplificationService.suggestSettlements(id, userDetails.getId()));
        model.addAttribute("settlements", settlementService.getGroupSettlements(id, userDetails.getId()));
        model.addAttribute("currentUserId", userDetails.getId());
        return "groups/detail";
    }

    @PostMapping("/{id}/delete")
    public String deleteGroup(
            @PathVariable Long id,
            @RequestParam(defaultValue = "") String confirmName,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            RedirectAttributes redirectAttributes) {
        try {
            groupService.deleteGroup(id, userDetails.getId(), confirmName);
            redirectAttributes.addFlashAttribute("successMessage", "Group deleted. Historical records remain archived.");
            return "redirect:/groups";
        } catch (InvalidGroupOperationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/groups/" + id;
        }
    }

    @PostMapping("/{id}/leave")
    public String leaveGroup(
            @PathVariable Long id,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            RedirectAttributes redirectAttributes) {
        try {
            groupService.leaveGroup(id, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "You have left the group.");
            return "redirect:/groups";
        } catch (InvalidGroupOperationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/groups/" + id;
        }
    }

    @PostMapping("/{id}/transfer-ownership")
    public String transferOwnership(
            @PathVariable Long id,
            @RequestParam Long newOwnerUserId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            RedirectAttributes redirectAttributes) {
        try {
            groupService.transferOwnership(id, userDetails.getId(), newOwnerUserId);
            redirectAttributes.addFlashAttribute("successMessage", "Group ownership transferred.");
        } catch (InvalidGroupOperationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/groups/" + id;
    }

    private void addUserHeaderModel(FairShareUserDetails userDetails, Model model) {
        String displayName = userDetails != null ? userDetails.getName() : "User";
        String initial = displayName.isBlank() ? "U" : displayName.substring(0, 1).toUpperCase();
        model.addAttribute("userName", displayName);
        model.addAttribute("userInitial", initial);
        model.addAttribute("activePage", "groups");
    }
}
