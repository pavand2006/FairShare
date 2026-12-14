package com.fairshare.controller;

import com.fairshare.dto.GroupDetailView;
import com.fairshare.dto.SettlementRequest;
import com.fairshare.dto.SettlementSuggestion;
import com.fairshare.model.PaymentMethod;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.service.DebtSimplificationService;
import com.fairshare.service.GroupService;
import com.fairshare.service.InvalidSettlementException;
import com.fairshare.service.SettlementService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
@RequestMapping("/groups/{groupId}/settlements")
public class SettlementController {

    private static final String SESSION_TOKENS_ATTR = "fairshareSettlementTokens";

    private final SettlementService settlementService;
    private final GroupService groupService;
    private final DebtSimplificationService debtSimplificationService;

    public SettlementController(
            SettlementService settlementService,
            GroupService groupService,
            DebtSimplificationService debtSimplificationService) {
        this.settlementService = settlementService;
        this.groupService = groupService;
        this.debtSimplificationService = debtSimplificationService;
    }

    @GetMapping("/new")
    public String newSettlementForm(
            @PathVariable Long groupId,
            @RequestParam(required = false) Long toUserId,
            @RequestParam(required = false) BigDecimal amount,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            HttpSession session,
            Model model) {

        GroupDetailView detail = groupService.getGroupDetailForMember(groupId, userDetails.getId());
        List<SettlementSuggestion> myPayableSuggestions = debtSimplificationService
                .suggestSettlements(groupId, userDetails.getId())
                .stream()
                .filter(s -> s.fromUserId().equals(userDetails.getId()))
                .toList();

        SettlementRequest form = new SettlementRequest();
        form.setPaymentDate(LocalDate.now());
        form.setPaymentMethod(PaymentMethod.UPI);

        SettlementSuggestion matched = null;
        if (toUserId != null) {
            matched = myPayableSuggestions.stream()
                    .filter(s -> s.toUserId().equals(toUserId))
                    .findFirst()
                    .orElse(null);
        } else if (!myPayableSuggestions.isEmpty()) {
            matched = myPayableSuggestions.get(0);
        }

        if (matched != null) {
            form.setToUserId(matched.toUserId());
            form.setAmount(amount != null ? amount : matched.amount());
        } else if (toUserId != null) {
            form.setToUserId(toUserId);
            form.setAmount(amount);
        }

        String token = issueSubmissionToken(session);
        form.setSubmissionToken(token);

        populateFormModel(userDetails, model, detail, form, myPayableSuggestions, matched);
        return "settlements/form";
    }

    @PostMapping
    public String recordSettlement(
            @PathVariable Long groupId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            @Valid @ModelAttribute("settlementRequest") SettlementRequest settlementRequest,
            BindingResult bindingResult,
            HttpSession session,
            Model model,
            RedirectAttributes redirectAttributes) {

        GroupDetailView detail = groupService.getGroupDetailForMember(groupId, userDetails.getId());
        List<SettlementSuggestion> myPayableSuggestions = debtSimplificationService
                .suggestSettlements(groupId, userDetails.getId())
                .stream()
                .filter(s -> s.fromUserId().equals(userDetails.getId()))
                .toList();

        SettlementSuggestion matched = settlementRequest.getToUserId() == null ? null : myPayableSuggestions.stream()
                .filter(s -> s.toUserId().equals(settlementRequest.getToUserId()))
                .findFirst()
                .orElse(null);

        if (!consumeSubmissionTokenIfPresent(session, settlementRequest.getSubmissionToken())) {
            bindingResult.reject("duplicate", "This payment was already submitted. Please refresh before submitting again.");
        }

        if (bindingResult.hasErrors()) {
            settlementRequest.setSubmissionToken(issueSubmissionToken(session));
            populateFormModel(userDetails, model, detail, settlementRequest, myPayableSuggestions, matched);
            return "settlements/form";
        }

        try {
            settlementService.recordSettlement(groupId, userDetails.getId(), settlementRequest);
        } catch (InvalidSettlementException ex) {
            bindingResult.rejectValue(ex.getField(), "invalid", ex.getMessage());
            settlementRequest.setSubmissionToken(issueSubmissionToken(session));
            populateFormModel(userDetails, model, detail, settlementRequest, myPayableSuggestions, matched);
            return "settlements/form";
        }

        redirectAttributes.addFlashAttribute("successMessage", "Payment recorded and group balances updated.");
        return "redirect:/groups/" + groupId;
    }

    @PostMapping("/{settlementId}/delete")
    public String undoSettlement(
            @PathVariable Long groupId,
            @PathVariable Long settlementId,
            @AuthenticationPrincipal FairShareUserDetails userDetails,
            RedirectAttributes redirectAttributes) {

        settlementService.undoSettlement(groupId, settlementId, userDetails.getId());
        redirectAttributes.addFlashAttribute("successMessage", "Recorded payment undone and balances recalculated.");
        return "redirect:/groups/" + groupId;
    }

    private void populateFormModel(
            FairShareUserDetails userDetails,
            Model model,
            GroupDetailView detail,
            SettlementRequest form,
            List<SettlementSuggestion> myPayableSuggestions,
            SettlementSuggestion matchedSuggestion) {

        String displayName = userDetails != null ? userDetails.getName() : "User";
        String initial = displayName.isBlank() ? "U" : displayName.substring(0, 1).toUpperCase();
        model.addAttribute("userName", displayName);
        model.addAttribute("userInitial", initial);
        model.addAttribute("activePage", "groups");
        model.addAttribute("detail", detail);
        model.addAttribute("settlementRequest", form);
        model.addAttribute("paymentMethods", PaymentMethod.values());
        model.addAttribute("myPayableSuggestions", myPayableSuggestions);
        model.addAttribute("matchedSuggestion", matchedSuggestion);
    }

    @SuppressWarnings("unchecked")
    private synchronized String issueSubmissionToken(HttpSession session) {
        Set<String> tokens = (Set<String>) session.getAttribute(SESSION_TOKENS_ATTR);
        if (tokens == null) {
            tokens = new HashSet<>();
            session.setAttribute(SESSION_TOKENS_ATTR, tokens);
        }
        String token = UUID.randomUUID().toString();
        tokens.add(token);
        return token;
    }

    @SuppressWarnings("unchecked")
    private synchronized boolean consumeSubmissionTokenIfPresent(HttpSession session, String token) {
        if (token == null || token.isBlank()) {
            return true;
        }
        Set<String> tokens = (Set<String>) session.getAttribute(SESSION_TOKENS_ATTR);
        if (tokens == null) {
            return false;
        }
        return tokens.remove(token);
    }
}
