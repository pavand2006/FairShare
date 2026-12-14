package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.dto.GroupBalanceSummary;
import com.fairshare.dto.MemberBalanceView;
import com.fairshare.dto.SettlementSuggestion;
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
import com.fairshare.service.DebtSimplificationService;
import com.fairshare.service.GroupAccessDeniedException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_stage7_test;DB_CLOSE_DELAY=-1")
class DebtSimplificationIntegrationTests {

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
    private DebtSimplificationService debtSimplificationService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User carol;
    private User dave;
    private User outsider;
    private ExpenseGroup group;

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

        group = expenseGroupRepository.save(
                new ExpenseGroup("Goa Squad", "Shared trip", GroupCategory.TRAVEL, "GOA77777", alice.getId()));
        groupMemberRepository.save(new GroupMember(group.getId(), alice.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(group.getId(), bob.getId(), GroupRole.MEMBER));
        groupMemberRepository.save(new GroupMember(group.getId(), carol.getId(), GroupRole.MEMBER));
        groupMemberRepository.save(new GroupMember(group.getId(), dave.getId(), GroupRole.MEMBER));
    }

    private MockHttpSession loginAs(String email) throws Exception {
        MvcResult result = mockMvc.perform(formLogin("/login")
                        .user("email", email)
                        .password("Password123"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private void assertApplyingSuggestionsZeroesAllBalances(
            List<MemberBalanceView> memberBalances,
            List<SettlementSuggestion> suggestions) {

        Map<Long, BigDecimal> balances = new HashMap<>();
        for (MemberBalanceView m : memberBalances) {
            balances.put(m.userId(), m.netBalance());
        }

        for (SettlementSuggestion s : suggestions) {
            assertThat(s.amount()).isPositive();
            balances.put(s.fromUserId(), balances.get(s.fromUserId()).add(s.amount()));
            balances.put(s.toUserId(), balances.get(s.toUserId()).subtract(s.amount()));
        }

        assertThat(balances.values()).allSatisfy(b -> assertThat(b).isEqualByComparingTo("0.00"));
    }

    @Test
    void twoMemberDebtGeneratesSingleSuggestion() throws Exception {
        Expense exp = expenseRepository.save(new Expense(
                group.getId(), "Lunch", new BigDecimal("500.00"), ExpenseCategory.FOOD,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), alice.getId(), new BigDecimal("250.00")));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), bob.getId(), new BigDecimal("250.00")));

        List<SettlementSuggestion> suggestions = debtSimplificationService.suggestSettlements(group.getId(), alice.getId());
        assertThat(suggestions).hasSize(1);
        SettlementSuggestion s = suggestions.get(0);
        assertThat(s.fromUserId()).isEqualTo(bob.getId());
        assertThat(s.toUserId()).isEqualTo(alice.getId());
        assertThat(s.amount()).isEqualByComparingTo("250.00");

        assertApplyingSuggestionsZeroesAllBalances(
                balanceService.calculateGroupBalances(group.getId(), alice.getId()).memberBalances(),
                suggestions);

        MockHttpSession bobSession = loginAs("bob@example.com");
        mockMvc.perform(get("/groups/" + group.getId()).session(bobSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Suggested Settlements")))
                .andExpect(content().string(containsString("You pay")))
                .andExpect(content().string(containsString("₹250.00")));
    }

    @Test
    void multipleDebtorsAndCreditorsZeroesAllBalances() {
        List<MemberBalanceView> synthetic = List.of(
                new MemberBalanceView(1L, "Alice", "a@x.com", GroupRole.OWNER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("600.00")),
                new MemberBalanceView(2L, "Bob", "b@x.com", GroupRole.MEMBER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("200.00")),
                new MemberBalanceView(3L, "Carol", "c@x.com", GroupRole.MEMBER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("-500.00")),
                new MemberBalanceView(4L, "Dave", "d@x.com", GroupRole.MEMBER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("-300.00"))
        );

        List<SettlementSuggestion> suggestions = debtSimplificationService.simplifyBalances(synthetic);
        assertThat(suggestions).isNotEmpty();
        assertApplyingSuggestionsZeroesAllBalances(synthetic, suggestions);
    }

    @Test
    void alreadySettledGroupShowsSettledMessage() throws Exception {
        List<SettlementSuggestion> suggestions = debtSimplificationService.suggestSettlements(group.getId(), alice.getId());
        assertThat(suggestions).isEmpty();

        MockHttpSession aliceSession = loginAs("alice@example.com");
        mockMvc.perform(get("/groups/" + group.getId()).session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Everyone is settled up")));
    }

    @Test
    void deterministicTieHandlingUsesAscendingUserId() {
        List<MemberBalanceView> tied = List.of(
                new MemberBalanceView(10L, "U10", "10@x.com", GroupRole.OWNER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100.00")),
                new MemberBalanceView(20L, "U20", "20@x.com", GroupRole.MEMBER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("100.00")),
                new MemberBalanceView(30L, "U30", "30@x.com", GroupRole.MEMBER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("-100.00")),
                new MemberBalanceView(40L, "U40", "40@x.com", GroupRole.MEMBER, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("-100.00"))
        );

        List<SettlementSuggestion> firstRun = debtSimplificationService.simplifyBalances(tied);
        List<SettlementSuggestion> secondRun = debtSimplificationService.simplifyBalances(tied);

        assertThat(firstRun).isEqualTo(secondRun);
        assertThat(firstRun).containsExactly(
                new SettlementSuggestion(30L, "U30", 10L, "U10", new BigDecimal("100.00")),
                new SettlementSuggestion(40L, "U40", 20L, "U20", new BigDecimal("100.00"))
        );
    }

    @Test
    void exactPaiseCalculationsWith100SplitAmong3() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Tea")
                        .param("amount", "100.00")
                        .param("category", "FOOD")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString(), carol.getId().toString()))
                .andExpect(status().is3xxRedirection());

        GroupBalanceSummary summary = balanceService.calculateGroupBalances(group.getId(), alice.getId());
        List<SettlementSuggestion> suggestions = debtSimplificationService.suggestSettlements(group.getId(), alice.getId());

        assertThat(suggestions).hasSize(2);
        assertThat(suggestions).allSatisfy(s -> assertThat(s.amount()).isEqualByComparingTo("33.33"));
        assertApplyingSuggestionsZeroesAllBalances(summary.memberBalances(), suggestions);
    }

    @Test
    void suggestionsUpdateAfterExpenseCreateEditAndDeleteWithoutMutatingData() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        // Create 600 among Alice and Bob -> Bob owes Alice 300
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Hotel")
                        .param("amount", "600.00")
                        .param("category", "ACCOMMODATION")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        List<SettlementSuggestion> afterCreate = debtSimplificationService.suggestSettlements(group.getId(), alice.getId());
        assertThat(afterCreate).hasSize(1);
        assertThat(afterCreate.get(0).amount()).isEqualByComparingTo("300.00");

        // Verify persisted balances were NOT mutated by suggestSettlements
        assertThat(balanceService.calculateGroupBalances(group.getId(), alice.getId()).currentUserNetBalance())
                .isEqualByComparingTo("300.00");

        // Edit to 800 -> Bob owes Alice 400
        Long expenseId = expenseRepository.findAll().get(0).getId();
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + expenseId)
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Hotel Updated")
                        .param("amount", "800.00")
                        .param("category", "ACCOMMODATION")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        List<SettlementSuggestion> afterEdit = debtSimplificationService.suggestSettlements(group.getId(), alice.getId());
        assertThat(afterEdit).hasSize(1);
        assertThat(afterEdit.get(0).amount()).isEqualByComparingTo("400.00");

        // Delete -> empty suggestions
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + expenseId + "/delete")
                        .session(aliceSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(debtSimplificationService.suggestSettlements(group.getId(), alice.getId())).isEmpty();
    }

    @Test
    void unauthorizedGroupAccessIsRejected() {
        assertThatThrownBy(() -> debtSimplificationService.suggestSettlements(group.getId(), outsider.getId()))
                .isInstanceOf(GroupAccessDeniedException.class);
    }
}
