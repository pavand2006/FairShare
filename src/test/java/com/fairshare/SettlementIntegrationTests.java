package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.fairshare.dto.DashboardBalanceSummary;
import com.fairshare.dto.GroupBalanceSummary;
import com.fairshare.dto.MemberBalanceView;
import com.fairshare.dto.SettlementRequest;
import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.ExpenseSplit;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.PaymentMethod;
import com.fairshare.model.Settlement;
import com.fairshare.model.SplitMethod;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.SettlementRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.service.BalanceService;
import com.fairshare.service.DebtSimplificationService;
import com.fairshare.service.InvalidSettlementException;
import com.fairshare.service.SettlementService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_stage8_test;DB_CLOSE_DELAY=-1")
class SettlementIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExpenseGroupRepository expenseGroupRepository;

    @Autowired
    private GroupMemberRepository groupMemberRepository;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private ExpenseSplitRepository expenseSplitRepository;

    @Autowired
    private SettlementRepository settlementRepository;

    @Autowired
    private BalanceService balanceService;

    @Autowired
    private DebtSimplificationService debtSimplificationService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User outsider;
    private ExpenseGroup group;
    private Expense expense;

    @BeforeEach
    void setUp() {
        settlementRepository.deleteAll();
        expenseSplitRepository.deleteAll();
        expenseRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));
        bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("Password123")));
        outsider = userRepository.save(new User("Outsider", "outsider@example.com", passwordEncoder.encode("Password123")));

        group = expenseGroupRepository.save(
                new ExpenseGroup("Flatmates", "Rent and bills", GroupCategory.HOME, "FLAT8888", alice.getId()));
        groupMemberRepository.save(new GroupMember(group.getId(), alice.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(group.getId(), bob.getId(), GroupRole.MEMBER));

        // Alice pays 1000 equally for Alice and Bob -> Alice +500, Bob -500
        expense = expenseRepository.save(new Expense(
                group.getId(), "Rent", new BigDecimal("1000.00"), ExpenseCategory.UTILITIES,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(expense.getId(), alice.getId(), new BigDecimal("500.00")));
        expenseSplitRepository.save(new ExpenseSplit(expense.getId(), bob.getId(), new BigDecimal("500.00")));
    }

    private MockHttpSession loginAs(String email) throws Exception {
        MvcResult result = mockMvc.perform(formLogin("/login")
                        .user("email", email)
                        .password("Password123"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private void assertZeroSum(GroupBalanceSummary summary) {
        BigDecimal sum = summary.memberBalances().stream()
                .map(MemberBalanceView::netBalance)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sum).isEqualByComparingTo("0.00");
    }

    @Test
    void partialAndFullSettlementUpdateBalancesWithoutModifyingExpense() throws Exception {
        MockHttpSession bobSession = loginAs("bob@example.com");

        // Partial payment of 200.00
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "200.00")
                        .param("paymentMethod", "UPI")
                        .param("paymentDate", "2026-12-15")
                        .param("note", "Part 1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        GroupBalanceSummary afterPartial = balanceService.calculateGroupBalances(group.getId(), bob.getId());
        assertZeroSum(afterPartial);
        assertThat(afterPartial.currentUserNetBalance()).isEqualByComparingTo("-300.00");
        assertThat(debtSimplificationService.suggestSettlements(group.getId(), bob.getId()).get(0).amount())
                .isEqualByComparingTo("300.00");

        // Remaining 300.00 full settlement
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "300.00")
                        .param("paymentMethod", "BANK_TRANSFER")
                        .param("paymentDate", "2026-12-15")
                        .param("note", "Final"))
                .andExpect(status().is3xxRedirection());

        GroupBalanceSummary afterFull = balanceService.calculateGroupBalances(group.getId(), bob.getId());
        assertZeroSum(afterFull);
        assertThat(afterFull.currentUserNetBalance()).isEqualByComparingTo("0.00");
        assertThat(debtSimplificationService.suggestSettlements(group.getId(), bob.getId())).isEmpty();

        // Dashboard reflects 0.00 for both Alice and Bob
        DashboardBalanceSummary bobDash = balanceService.calculateDashboardBalances(bob.getId());
        DashboardBalanceSummary aliceDash = balanceService.calculateDashboardBalances(alice.getId());
        assertThat(bobDash.totalBalance()).isEqualByComparingTo("0.00");
        assertThat(aliceDash.totalBalance()).isEqualByComparingTo("0.00");

        // Original expense untouched
        assertThat(expenseRepository.findById(expense.getId()).orElseThrow().getAmount())
                .isEqualByComparingTo("1000.00");
    }

    @Test
    void overpaymentAndStaleSuggestionAreRejected() throws Exception {
        MockHttpSession bobSession = loginAs("bob@example.com");

        // Overpayment (600 > 500)
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "600.00")
                        .param("paymentMethod", "CASH")
                        .param("paymentDate", "2026-12-15"))
                .andExpect(status().isOk())
                .andExpect(view().name("settlements/form"))
                .andExpect(model().attributeHasFieldErrors("settlementRequest", "amount"));

        // Alice (creditor) has no payable suggestion -> stale/invalid
        MockHttpSession aliceSession = loginAs("alice@example.com");
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(aliceSession)
                        .with(csrf())
                        .param("toUserId", bob.getId().toString())
                        .param("amount", "100.00")
                        .param("paymentMethod", "CASH")
                        .param("paymentDate", "2026-12-15"))
                .andExpect(status().isOk())
                .andExpect(view().name("settlements/form"))
                .andExpect(model().attributeHasFieldErrors("settlementRequest", "amount"));

        assertThat(settlementRepository.count()).isZero();
    }

    @Test
    void duplicateSubmissionTokenIsRejected() throws Exception {
        MockHttpSession bobSession = loginAs("bob@example.com");

        MvcResult formRes = mockMvc.perform(get("/groups/" + group.getId() + "/settlements/new")
                        .session(bobSession)
                        .param("toUserId", alice.getId().toString()))
                .andExpect(status().isOk())
                .andReturn();

        SettlementRequest formAttr = (SettlementRequest) formRes.getModelAndView().getModel().get("settlementRequest");
        String token = formAttr.getSubmissionToken();
        assertThat(token).isNotBlank();

        // First submission succeeds (partial 100)
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "100.00")
                        .param("paymentMethod", "UPI")
                        .param("paymentDate", "2026-12-15")
                        .param("submissionToken", token))
                .andExpect(status().is3xxRedirection());

        // Replaying same token is rejected
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "100.00")
                        .param("paymentMethod", "UPI")
                        .param("paymentDate", "2026-12-15")
                        .param("submissionToken", token))
                .andExpect(status().isOk())
                .andExpect(view().name("settlements/form"))
                .andExpect(model().hasErrors());

        assertThat(settlementRepository.count()).isEqualTo(1);
    }

    @Test
    void concurrentSettlementSubmissionsPreventOverpayment() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Boolean> task = () -> {
            SettlementRequest req = new SettlementRequest();
            req.setToUserId(alice.getId());
            req.setAmount(new BigDecimal("500.00"));
            req.setPaymentMethod(PaymentMethod.UPI);
            req.setPaymentDate(LocalDate.of(2026, 12, 15));

            ready.countDown();
            start.await();
            try {
                settlementService.recordSettlement(group.getId(), bob.getId(), req);
                return true;
            } catch (InvalidSettlementException ex) {
                return false;
            }
        };

        List<Future<Boolean>> futures = new ArrayList<>();
        futures.add(executor.submit(task));
        futures.add(executor.submit(task));
        ready.await();
        start.countDown();

        int successes = 0;
        for (Future<Boolean> f : futures) {
            if (Boolean.TRUE.equals(f.get())) {
                successes++;
            }
        }
        executor.shutdown();

        assertThat(successes).isEqualTo(1);
        assertThat(settlementRepository.count()).isEqualTo(1);
        assertThat(balanceService.calculateGroupBalances(group.getId(), bob.getId()).currentUserNetBalance())
                .isEqualByComparingTo("0.00");
    }

    @Test
    void invalidAmountsAndUnauthorizedAccessAreRejected() throws Exception {
        MockHttpSession bobSession = loginAs("bob@example.com");

        // Zero amount
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "0.00")
                        .param("paymentMethod", "CASH")
                        .param("paymentDate", "2026-12-15"))
                .andExpect(status().isOk())
                .andExpect(view().name("settlements/form"))
                .andExpect(model().attributeHasFieldErrors("settlementRequest", "amount"));

        // Excessive decimal precision
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "10.123")
                        .param("paymentMethod", "CASH")
                        .param("paymentDate", "2026-12-15"))
                .andExpect(status().isOk())
                .andExpect(view().name("settlements/form"))
                .andExpect(model().attributeHasFieldErrors("settlementRequest", "amount"));

        // Outsider cannot record settlement
        MockHttpSession outsiderSession = loginAs("outsider@example.com");
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(outsiderSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "100.00")
                        .param("paymentMethod", "CASH")
                        .param("paymentDate", "2026-12-15"))
                .andExpect(status().isForbidden());
    }

    @Test
    void undoSettlementOnlyAllowedForRecorderAndRecalculatesBalances() throws Exception {
        MockHttpSession bobSession = loginAs("bob@example.com");
        MockHttpSession aliceSession = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/settlements")
                        .session(bobSession)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "500.00")
                        .param("paymentMethod", "UPI")
                        .param("paymentDate", "2026-12-15"))
                .andExpect(status().is3xxRedirection());

        Settlement saved = settlementRepository.findAll().get(0);

        // Alice (recipient / owner, NOT the recorder) cannot undo Bob's settlement
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements/" + saved.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        // Bob (original recorder) can undo
        mockMvc.perform(post("/groups/" + group.getId() + "/settlements/" + saved.getId() + "/delete")
                        .session(bobSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        assertThat(settlementRepository.count()).isZero();
        GroupBalanceSummary afterUndo = balanceService.calculateGroupBalances(group.getId(), bob.getId());
        assertZeroSum(afterUndo);
        assertThat(afterUndo.currentUserNetBalance()).isEqualByComparingTo("-500.00");
        assertThat(debtSimplificationService.suggestSettlements(group.getId(), bob.getId()).get(0).amount())
                .isEqualByComparingTo("500.00");

        // Group detail shows Record Payment link for Bob again
        mockMvc.perform(get("/groups/" + group.getId()).session(bobSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Record Payment")));
    }
}
