package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.ExpenseSplit;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.SplitMethod;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.service.BalanceService;
import com.fairshare.service.GroupAccessDeniedException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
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
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_stage6_test;DB_CLOSE_DELAY=-1")
class BalanceAndCustomSplitIntegrationTests {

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
    private BalanceService balanceService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User carol;
    private User dave;
    private User outsider;
    private ExpenseGroup groupA;
    private ExpenseGroup groupB;

    @BeforeEach
    void setUp() {
        expenseSplitRepository.deleteAll();
        expenseRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));
        bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("Password123")));
        carol = userRepository.save(new User("Carol", "carol@example.com", passwordEncoder.encode("Password123")));
        dave = userRepository.save(new User("Dave", "dave@example.com", passwordEncoder.encode("Password123")));
        outsider = userRepository.save(new User("Outsider", "outsider@example.com", passwordEncoder.encode("Password123")));

        groupA = expenseGroupRepository.save(
                new ExpenseGroup("Group A", "Primary group", GroupCategory.FRIENDS, "GRPA1111", alice.getId()));
        groupMemberRepository.save(new GroupMember(groupA.getId(), alice.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(groupA.getId(), bob.getId(), GroupRole.MEMBER));
        groupMemberRepository.save(new GroupMember(groupA.getId(), carol.getId(), GroupRole.MEMBER));
        groupMemberRepository.save(new GroupMember(groupA.getId(), dave.getId(), GroupRole.MEMBER));

        groupB = expenseGroupRepository.save(
                new ExpenseGroup("Group B", "Secondary group", GroupCategory.TRAVEL, "GRPB2222", bob.getId()));
        groupMemberRepository.save(new GroupMember(groupB.getId(), bob.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(groupB.getId(), alice.getId(), GroupRole.MEMBER));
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

    private MemberBalanceView balanceFor(GroupBalanceSummary summary, Long userId) {
        return summary.memberBalances().stream()
                .filter(b -> b.userId().equals(userId))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void validCustomSplitCreateAndEditPersistsExactShares() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Custom Dinner")
                        .param("amount", "1000.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "CUSTOM")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString(), carol.getId().toString())
                        .param("customShares[" + alice.getId() + "]", "500.00")
                        .param("customShares[" + bob.getId() + "]", "300.00")
                        .param("customShares[" + carol.getId() + "]", "200.00"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + groupA.getId()));

        Expense saved = expenseRepository.findAll().get(0);
        assertThat(saved.getSplitMethod()).isEqualTo(SplitMethod.CUSTOM);

        GroupBalanceSummary summary = balanceService.calculateGroupBalances(groupA.getId(), alice.getId());
        assertZeroSum(summary);
        assertThat(balanceFor(summary, alice.getId()).netBalance()).isEqualByComparingTo("500.00");
        assertThat(balanceFor(summary, bob.getId()).netBalance()).isEqualByComparingTo("-300.00");
        assertThat(balanceFor(summary, carol.getId()).netBalance()).isEqualByComparingTo("-200.00");
        assertThat(balanceFor(summary, dave.getId()).netBalance()).isEqualByComparingTo("0.00");

        // Edit to a new custom split
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses/" + saved.getId())
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Updated Custom Dinner")
                        .param("amount", "1000.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "CUSTOM")
                        .param("paidBy", bob.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString())
                        .param("customShares[" + alice.getId() + "]", "400.00")
                        .param("customShares[" + bob.getId() + "]", "600.00"))
                .andExpect(status().is3xxRedirection());

        GroupBalanceSummary afterEdit = balanceService.calculateGroupBalances(groupA.getId(), alice.getId());
        assertZeroSum(afterEdit);
        assertThat(balanceFor(afterEdit, alice.getId()).netBalance()).isEqualByComparingTo("-400.00");
        assertThat(balanceFor(afterEdit, bob.getId()).netBalance()).isEqualByComparingTo("400.00");
        assertThat(balanceFor(afterEdit, carol.getId()).netBalance()).isEqualByComparingTo("0.00");
    }

    @Test
    void invalidCustomSplitsAreRejected() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        // Sum mismatch
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Mismatch")
                        .param("amount", "500.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "CUSTOM")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString())
                        .param("customShares[" + alice.getId() + "]", "200.00")
                        .param("customShares[" + bob.getId() + "]", "200.00"))
                .andExpect(status().isOk())
                .andExpect(view().name("expenses/form"))
                .andExpect(model().attributeHasFieldErrors("expenseRequest", "customShares"));

        // Negative share
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Negative")
                        .param("amount", "500.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "CUSTOM")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString())
                        .param("customShares[" + alice.getId() + "]", "600.00")
                        .param("customShares[" + bob.getId() + "]", "-100.00"))
                .andExpect(status().isOk())
                .andExpect(view().name("expenses/form"))
                .andExpect(model().attributeHasFieldErrors("expenseRequest", "customShares"));

        // Excessive decimal precision
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Precision")
                        .param("amount", "100.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "CUSTOM")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString())
                        .param("customShares[" + alice.getId() + "]", "50.005")
                        .param("customShares[" + bob.getId() + "]", "49.995"))
                .andExpect(status().isOk())
                .andExpect(view().name("expenses/form"))
                .andExpect(model().attributeHasFieldErrors("expenseRequest", "customShares"));

        // Duplicate participants
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Duplicate")
                        .param("amount", "100.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), alice.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(view().name("expenses/form"))
                .andExpect(model().attributeHasFieldErrors("expenseRequest", "participantIds"));

        assertThat(expenseRepository.count()).isZero();
    }

    @Test
    void payerExcludedFromParticipantsAndZeroActivityMember() {
        Expense exp = expenseRepository.save(new Expense(
                groupA.getId(), "Gift", new BigDecimal("500.00"), ExpenseCategory.SHOPPING,
                null, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 15)));
        assertThat(exp.getSplitMethod()).isEqualTo(SplitMethod.EQUAL);

        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), bob.getId(), new BigDecimal("250.00")));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), carol.getId(), new BigDecimal("250.00")));

        GroupBalanceSummary summary = balanceService.calculateGroupBalances(groupA.getId(), alice.getId());
        assertZeroSum(summary);
        assertThat(balanceFor(summary, alice.getId()).totalPaid()).isEqualByComparingTo("500.00");
        assertThat(balanceFor(summary, alice.getId()).totalShare()).isEqualByComparingTo("0.00");
        assertThat(balanceFor(summary, alice.getId()).netBalance()).isEqualByComparingTo("500.00");
        assertThat(balanceFor(summary, bob.getId()).netBalance()).isEqualByComparingTo("-250.00");
        assertThat(balanceFor(summary, carol.getId()).netBalance()).isEqualByComparingTo("-250.00");
        assertThat(balanceFor(summary, dave.getId()).netBalance()).isEqualByComparingTo("0.00");
    }

    @Test
    void multipleExpensesAndDeletionRecalculateBalances() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");
        MockHttpSession bobSession = loginAs("bob@example.com");

        // Alice pays 900 equally for Alice, Bob, Carol (300 each) -> Alice +600, Bob -300, Carol -300
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Groceries")
                        .param("amount", "900.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString(), carol.getId().toString()))
                .andExpect(status().is3xxRedirection());

        // Bob pays 400 equally for Alice, Bob (200 each) -> Alice +400, Bob -100, Carol -300
        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses")
                        .session(bobSession)
                        .with(csrf())
                        .param("description", "Cab")
                        .param("amount", "400.00")
                        .param("category", "TRANSPORT")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", bob.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        GroupBalanceSummary summary = balanceService.calculateGroupBalances(groupA.getId(), alice.getId());
        assertZeroSum(summary);
        assertThat(balanceFor(summary, alice.getId()).netBalance()).isEqualByComparingTo("400.00");
        assertThat(balanceFor(summary, bob.getId()).netBalance()).isEqualByComparingTo("-100.00");
        assertThat(balanceFor(summary, carol.getId()).netBalance()).isEqualByComparingTo("-300.00");

        // Delete Bob's expense -> Alice +600, Bob -300, Carol -300
        Long cabId = expenseRepository.findByGroupIdOrderByExpenseDateDescCreatedAtDesc(groupA.getId()).stream()
                .filter(e -> e.getDescription().equals("Cab"))
                .findFirst().orElseThrow().getId();

        mockMvc.perform(post("/groups/" + groupA.getId() + "/expenses/" + cabId + "/delete")
                        .session(bobSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        GroupBalanceSummary afterDelete = balanceService.calculateGroupBalances(groupA.getId(), alice.getId());
        assertZeroSum(afterDelete);
        assertThat(balanceFor(afterDelete, alice.getId()).netBalance()).isEqualByComparingTo("600.00");
        assertThat(balanceFor(afterDelete, bob.getId()).netBalance()).isEqualByComparingTo("-300.00");
        assertThat(balanceFor(afterDelete, carol.getId()).netBalance()).isEqualByComparingTo("-300.00");
    }

    @Test
    void dashboardAggregatesAcrossMultipleGroupsAndIsolatesNonMemberGroups() throws Exception {
        // Group A: Alice pays 600 for Alice & Bob -> Alice +300 in Group A
        Expense expA = expenseRepository.save(new Expense(
                groupA.getId(), "Dinner", new BigDecimal("600.00"), ExpenseCategory.FOOD,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(expA.getId(), alice.getId(), new BigDecimal("300.00")));
        expenseSplitRepository.save(new ExpenseSplit(expA.getId(), bob.getId(), new BigDecimal("300.00")));

        // Group B: Bob pays 200 for Alice & Bob -> Alice -100 in Group B
        Expense expB = expenseRepository.save(new Expense(
                groupB.getId(), "Tickets", new BigDecimal("200.00"), ExpenseCategory.ENTERTAINMENT,
                SplitMethod.EQUAL, bob.getId(), bob.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(expB.getId(), alice.getId(), new BigDecimal("100.00")));
        expenseSplitRepository.save(new ExpenseSplit(expB.getId(), bob.getId(), new BigDecimal("100.00")));

        // Group C (Outsider only) should NOT affect Alice's dashboard
        ExpenseGroup groupC = expenseGroupRepository.save(
                new ExpenseGroup("Outsider Group", null, GroupCategory.OTHER, "OUTC3333", outsider.getId()));
        groupMemberRepository.save(new GroupMember(groupC.getId(), outsider.getId(), GroupRole.OWNER));
        Expense expC = expenseRepository.save(new Expense(
                groupC.getId(), "Solo", new BigDecimal("999.00"), ExpenseCategory.OTHER,
                SplitMethod.EQUAL, outsider.getId(), outsider.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(expC.getId(), outsider.getId(), new BigDecimal("999.00")));

        DashboardBalanceSummary aliceDash = balanceService.calculateDashboardBalances(alice.getId());
        assertThat(aliceDash.amountReceivable()).isEqualByComparingTo("300.00");
        assertThat(aliceDash.amountOwed()).isEqualByComparingTo("100.00");
        assertThat(aliceDash.totalBalance()).isEqualByComparingTo("200.00");
        assertThat(aliceDash.netBalanceByGroupId()).containsOnlyKeys(groupA.getId(), groupB.getId());

        MockHttpSession aliceSession = loginAs("alice@example.com");
        mockMvc.perform(get("/dashboard").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("₹200.00")))
                .andExpect(content().string(containsString("₹100.00")))
                .andExpect(content().string(containsString("₹300.00")));
    }

    @Test
    void outsiderCannotAccessGroupBalances() {
        assertThatThrownBy(() -> balanceService.calculateGroupBalances(groupA.getId(), outsider.getId()))
                .isInstanceOf(GroupAccessDeniedException.class);
    }
}
