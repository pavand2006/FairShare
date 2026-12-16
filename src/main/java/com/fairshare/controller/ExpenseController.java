package com.fairshare.controller;

import com.fairshare.dto.ExpenseRequest;
import com.fairshare.dto.GroupDetailView;
import com.fairshare.dto.GroupMemberView;
import com.fairshare.dto.GroupSummaryView;
import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.SplitMethod;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.ExpenseService;
import com.fairshare.service.GroupService;
import com.fairshare.service.InvalidExpenseException;
import com.fairshare.service.InvalidGroupOperationException;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class ExpenseController {

    private final ExpenseService expenseService;
    private final GroupService groupService;

    public ExpenseController(ExpenseService expenseService, GroupService groupService) {
        this.expenseService = expenseService;
        this.groupService = groupService;
    }

    @GetMapping("/expenses/new")
    public String selectGroupForExpense(
            @RequestParam(required = false) Long groupId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            Model model) {

        if (groupId != null) {
            return "redirect:/groups/" + groupId + "/expenses/new";
        }

        List<GroupSummaryView> groups = groupService.getUserGroups(userDetails.getId());
        addHeaderModel(userDetails, model, "groups");
        model.addAttribute("groups", groups);
        return "expenses/select-group";
    }

    @GetMapping("/groups/{groupId}/expenses/new")
    public String newExpenseForm(
            @PathVariable Long groupId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            Model model) {

        GroupDetailView detail = groupService.getGroupDetailForMember(groupId, userDetails.getId());
        ExpenseRequest form = new ExpenseRequest();
        form.setPaidBy(userDetails.getId());
        form.setExpenseDate(LocalDate.now());
        form.setParticipantIds(detail.members().stream().map(GroupMemberView::userId).toList());

        populateExpenseFormModel(userDetails, model, detail, form, false, null);
        return "expenses/form";
    }

    @PostMapping("/groups/{groupId}/expenses")
    public String createExpense(
            @PathVariable Long groupId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @Valid @ModelAttribute("expenseRequest") ExpenseRequest expenseRequest,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {

        GroupDetailView detail = groupService.getGroupDetailForMember(groupId, userDetails.getId());
        if (bindingResult.hasErrors()) {
            populateExpenseFormModel(userDetails, model, detail, expenseRequest, false, null);
            return "expenses/form";
        }

        try {
            expenseService.createExpense(groupId, userDetails.getId(), expenseRequest);
        } catch (InvalidExpenseException ex) {
            bindingResult.rejectValue(ex.getField(), "invalid", ex.getMessage());
            populateExpenseFormModel(userDetails, model, detail, expenseRequest, false, null);
            return "expenses/form";
        }

        redirectAttributes.addFlashAttribute("successMessage", "Expense added and split equally.");
        return "redirect:/groups/" + groupId;
    }

    @GetMapping("/groups/{groupId}/expenses/{expenseId}/edit")
    public String editExpenseForm(
            @PathVariable Long groupId,
            @PathVariable Long expenseId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            Model model) {

        GroupDetailView detail = groupService.getGroupDetailForMember(groupId, userDetails.getId());
        ExpenseRequest form = expenseService.getExpenseForEdit(groupId, expenseId, userDetails.getId());

        populateExpenseFormModel(userDetails, model, detail, form, true, expenseId);
        return "expenses/form";
    }

    @PostMapping("/groups/{groupId}/expenses/{expenseId}")
    public String updateExpense(
            @PathVariable Long groupId,
            @PathVariable Long expenseId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @Valid @ModelAttribute("expenseRequest") ExpenseRequest expenseRequest,
            BindingResult bindingResult,
            Model model,
            RedirectAttributes redirectAttributes) {

        GroupDetailView detail = groupService.getGroupDetailForMember(groupId, userDetails.getId());
        if (bindingResult.hasErrors()) {
            populateExpenseFormModel(userDetails, model, detail, expenseRequest, true, expenseId);
            return "expenses/form";
        }

        try {
            expenseService.updateExpense(groupId, expenseId, userDetails.getId(), expenseRequest);
        } catch (InvalidExpenseException ex) {
            bindingResult.rejectValue(ex.getField(), "invalid", ex.getMessage());
            populateExpenseFormModel(userDetails, model, detail, expenseRequest, true, expenseId);
            return "expenses/form";
        } catch (InvalidGroupOperationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
            return "redirect:/groups/" + groupId;
        }

        redirectAttributes.addFlashAttribute("successMessage", "Expense updated.");
        return "redirect:/groups/" + groupId;
    }

    @PostMapping("/groups/{groupId}/expenses/{expenseId}/delete")
    public String deleteExpense(
            @PathVariable Long groupId,
            @PathVariable Long expenseId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            RedirectAttributes redirectAttributes) {

        try {
            expenseService.deleteExpense(groupId, expenseId, userDetails.getId());
            redirectAttributes.addFlashAttribute("successMessage", "Expense deleted.");
        } catch (InvalidGroupOperationException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        return "redirect:/groups/" + groupId;
    }

    private void populateExpenseFormModel(
            FairShareUserDetails userDetails,
            Model model,
            GroupDetailView detail,
            ExpenseRequest form,
            boolean isEdit,
            Long expenseId) {

        addHeaderModel(userDetails, model, "groups");
        model.addAttribute("detail", detail);
        model.addAttribute("expenseRequest", form);
        model.addAttribute("categories", ExpenseCategory.values());
        model.addAttribute("splitMethods", SplitMethod.values());
        model.addAttribute("isEdit", isEdit);
        model.addAttribute("expenseId", expenseId);
    }

    private void addHeaderModel(FairShareUserDetails userDetails, Model model, String activePage) {
        String displayName = userDetails != null ? userDetails.getName() : "User";
        String initial = displayName.isBlank() ? "U" : displayName.substring(0, 1).toUpperCase();
        model.addAttribute("userName", displayName);
        model.addAttribute("userInitial", initial);
        model.addAttribute("activePage", activePage);
    }
}
