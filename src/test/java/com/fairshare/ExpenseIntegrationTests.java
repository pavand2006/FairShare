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

import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.ExpenseSplit;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.UserRepository;
import java.math.BigDecimal;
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
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_expense_test;DB_CLOSE_DELAY=-1")
class ExpenseIntegrationTests {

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
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User carol;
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
        outsider = userRepository.save(new User("Outsider", "outsider@example.com", passwordEncoder.encode("Password123")));

        group = expenseGroupRepository.save(
                new ExpenseGroup("Trip", "Weekend trip", GroupCategory.TRAVEL, "TRIP1234", alice.getId()));
        groupMemberRepository.save(new GroupMember(group.getId(), alice.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(group.getId(), bob.getId(), GroupRole.MEMBER));
        groupMemberRepository.save(new GroupMember(group.getId(), carol.getId(), GroupRole.MEMBER));
    }

    private MockHttpSession loginAs(String email) throws Exception {
        MvcResult result = mockMvc.perform(formLogin("/login")
                        .user("email", email)
                        .password("Password123"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    @Test
    void equalSplitOf1200Among3Members() throws Exception {
        MockHttpSession session = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(session)
                        .with(csrf())
                        .param("description", "Hotel Booking")
                        .param("amount", "1200.00")
                        .param("category", "ACCOMMODATION")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString(), carol.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        Expense expense = expenseRepository.findAll().get(0);
        assertThat(expense.getAmount()).isEqualByComparingTo("1200.00");

        List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseId(expense.getId());
        assertThat(splits).hasSize(3);
        assertThat(splits).allSatisfy(split -> assertThat(split.getShareAmount()).isEqualByComparingTo("400.00"));
    }

    @Test
    void roundingOf100Among3MembersIsDeterministicAndExact() throws Exception {
        MockHttpSession session = loginAs("bob@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(session)
                        .with(csrf())
                        .param("description", "Snacks")
                        .param("amount", "100.00")
                        .param("category", "FOOD")
                        .param("paidBy", bob.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", carol.getId().toString(), alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        Expense expense = expenseRepository.findAll().get(0);
        List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseId(expense.getId());
        assertThat(splits).hasSize(3);

        BigDecimal total = splits.stream()
                .map(ExpenseSplit::getShareAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(total).isEqualByComparingTo("100.00");

        assertThat(splits)
                .extracting(ExpenseSplit::getShareAmount)
                .containsExactlyInAnyOrder(
                        new BigDecimal("33.34"),
                        new BigDecimal("33.33"),
                        new BigDecimal("33.33"));
    }

    @Test
    void selectedParticipantSubsetSplitsOnlyAmongSelected() throws Exception {
        MockHttpSession session = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(session)
                        .with(csrf())
                        .param("description", "Cab Ride")
                        .param("amount", "500.00")
                        .param("category", "TRANSPORT")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        Expense expense = expenseRepository.findAll().get(0);
        List<ExpenseSplit> splits = expenseSplitRepository.findByExpenseId(expense.getId());
        assertThat(splits).hasSize(2);
        assertThat(splits).extracting(ExpenseSplit::getUserId)
                .containsExactlyInAnyOrder(alice.getId(), bob.getId());
        assertThat(splits).allSatisfy(split -> assertThat(split.getShareAmount()).isEqualByComparingTo("250.00"));
    }

    @Test
    void editAndDeleteExpenseByCreatorAndOwner() throws Exception {
        MockHttpSession bobSession = loginAs("bob@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(bobSession)
                        .with(csrf())
                        .param("description", "Coffee")
                        .param("amount", "300.00")
                        .param("category", "FOOD")
                        .param("paidBy", bob.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString(), carol.getId().toString()))
                .andExpect(status().is3xxRedirection());

        Expense expense = expenseRepository.findAll().get(0);

        // Bob (creator) edits amount to 200 across 2 participants
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + expense.getId())
                        .session(bobSession)
                        .with(csrf())
                        .param("description", "Coffee & Cake")
                        .param("amount", "200.00")
                        .param("category", "FOOD")
                        .param("paidBy", bob.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", bob.getId().toString(), carol.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        Expense updated = expenseRepository.findById(expense.getId()).orElseThrow();
        assertThat(updated.getDescription()).isEqualTo("Coffee & Cake");
        assertThat(updated.getAmount()).isEqualByComparingTo("200.00");
        List<ExpenseSplit> updatedSplits = expenseSplitRepository.findByExpenseId(expense.getId());
        assertThat(updatedSplits).hasSize(2);
        assertThat(updatedSplits).allSatisfy(s -> assertThat(s.getShareAmount()).isEqualByComparingTo("100.00"));

        // Alice (group OWNER) deletes Bob's expense
        MockHttpSession aliceSession = loginAs("alice@example.com");
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + expense.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        assertThat(expenseRepository.count()).isZero();
        assertThat(expenseSplitRepository.count()).isZero();
    }

    @Test
    void invalidAmountAndNonMemberParticipantsAreRejected() throws Exception {
        MockHttpSession session = loginAs("alice@example.com");

        // Zero / negative amount
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(session)
                        .with(csrf())
                        .param("description", "Invalid")
                        .param("amount", "0.00")
                        .param("category", "OTHER")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(view().name("expenses/form"))
                .andExpect(model().attributeHasFieldErrors("expenseRequest", "amount"));

        // Non-member participant
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(session)
                        .with(csrf())
                        .param("description", "Outsider Split")
                        .param("amount", "100.00")
                        .param("category", "OTHER")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), outsider.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(view().name("expenses/form"))
                .andExpect(model().attributeHasFieldErrors("expenseRequest", "participantIds"));

        assertThat(expenseRepository.count()).isZero();
    }

    @Test
    void unauthorizedViewingEditingAndDeletingAreRejected() throws Exception {
        Expense expense = expenseRepository.save(new Expense(
                group.getId(),
                "Alice Lunch",
                new BigDecimal("300.00"),
                ExpenseCategory.FOOD,
                alice.getId(),
                alice.getId(),
                java.time.LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(expense.getId(), alice.getId(), new BigDecimal("150.00")));
        expenseSplitRepository.save(new ExpenseSplit(expense.getId(), bob.getId(), new BigDecimal("150.00")));

        // Outsider cannot view new expense form or create expense
        MockHttpSession outsiderSession = loginAs("outsider@example.com");
        mockMvc.perform(get("/groups/" + group.getId() + "/expenses/new").session(outsiderSession))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(outsiderSession)
                        .with(csrf())
                        .param("description", "Hack")
                        .param("amount", "100.00")
                        .param("category", "OTHER")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString()))
                .andExpect(status().isForbidden());

        // Carol (member, not creator and not owner) cannot edit or delete Alice's expense
        MockHttpSession carolSession = loginAs("carol@example.com");
        mockMvc.perform(get("/groups/" + group.getId() + "/expenses/" + expense.getId() + "/edit")
                        .session(carolSession))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + expense.getId())
                        .session(carolSession)
                        .with(csrf())
                        .param("description", "Tampered")
                        .param("amount", "100.00")
                        .param("category", "OTHER")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + expense.getId() + "/delete")
                        .session(carolSession)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        assertThat(expenseRepository.count()).isEqualTo(1);
    }

    @Test
    void groupDetailDisplaysExpenseAndSplits() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Ferry Tickets")
                        .param("amount", "600.00")
                        .param("category", "TRANSPORT")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-15")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/groups/" + group.getId()).session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ferry Tickets")))
                .andExpect(content().string(containsString("₹600.00")))
                .andExpect(content().string(containsString("₹300.00")));
    }
}
