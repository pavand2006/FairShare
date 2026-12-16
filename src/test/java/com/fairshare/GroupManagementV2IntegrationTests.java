package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.dto.ExpenseRequest;
import com.fairshare.model.Expense;
import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.ExpenseSplit;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.MembershipStatus;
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
import com.fairshare.service.ActivityService;
import com.fairshare.service.ExpenseService;
import com.fairshare.service.GroupService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_stage13_test;DB_CLOSE_DELAY=-1")
class GroupManagementV2IntegrationTests {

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
    private ActivityService activityService;

    @Autowired
    private GroupService groupService;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User carol;
    private ExpenseGroup group;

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
        carol = userRepository.save(new User("Carol", "carol@example.com", passwordEncoder.encode("Password123")));

        group = expenseGroupRepository.save(
                new ExpenseGroup("Roommates", "Shared flat", GroupCategory.HOME, "ROOM1313", alice.getId()));
        groupMemberRepository.save(new GroupMember(group.getId(), alice.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(group.getId(), bob.getId(), GroupRole.MEMBER));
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
    void ownerOnlyGroupDeletionRequiresZeroBalancesAndExactNameAndPreservesHistory() throws Exception {
        Expense exp = expenseRepository.save(new Expense(
                group.getId(), "WiFi", new BigDecimal("600.00"), ExpenseCategory.UTILITIES,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 16)));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), alice.getId(), new BigDecimal("300.00")));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), bob.getId(), new BigDecimal("300.00")));

        MockHttpSession bobSession = loginAs("bob@example.com");
        MockHttpSession aliceSession = loginAs("alice@example.com");

        // Non-owner cannot delete
        mockMvc.perform(post("/groups/" + group.getId() + "/delete")
                        .session(bobSession)
                        .with(csrf())
                        .param("confirmName", "Roommates"))
                .andExpect(status().isForbidden());

        // Unsettled group cannot be deleted
        mockMvc.perform(post("/groups/" + group.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf())
                        .param("confirmName", "Roommates"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        // Settle Bob's debt
        settlementRepository.save(new Settlement(
                group.getId(), bob.getId(), alice.getId(), new BigDecimal("300.00"),
                PaymentMethod.UPI, LocalDate.of(2026, 12, 16), null, "settle-1", bob.getId()));

        // Wrong confirmation name rejected
        mockMvc.perform(post("/groups/" + group.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf())
                        .param("confirmName", "Wrong Name"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        // Exact name succeeds and soft-deletes
        mockMvc.perform(post("/groups/" + group.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf())
                        .param("confirmName", "Roommates"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups"));

        ExpenseGroup deleted = expenseGroupRepository.findById(group.getId()).orElseThrow();
        assertThat(deleted.isDeleted()).isTrue();
        assertThat(deleted.getDeletedAt()).isNotNull();
        assertThat(deleted.getDeletedBy()).isEqualTo(alice.getId());

        // Historical financial records preserved
        assertThat(expenseRepository.count()).isEqualTo(1);
        assertThat(expenseSplitRepository.count()).isEqualTo(2);
        assertThat(settlementRepository.count()).isEqualTo(1);

        // Excluded from dashboard, group lists, activity, access, and invite-code joins
        mockMvc.perform(get("/groups").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Roommates"))));
        mockMvc.perform(get("/dashboard").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Roommates"))));
        assertThat(activityService.getRecentActivityForUser(alice.getId())).isEmpty();

        mockMvc.perform(get("/groups/" + group.getId()).session(aliceSession))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "After delete")
                        .param("amount", "100.00")
                        .param("category", "FOOD")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-16")
                        .param("participantIds", alice.getId().toString()))
                .andExpect(status().isNotFound());

        MockHttpSession carolSession = loginAs("carol@example.com");
        mockMvc.perform(post("/groups/join")
                        .session(carolSession)
                        .with(csrf())
                        .param("inviteCode", "ROOM1313"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Invalid invitation code")));
    }

    @Test
    void leaveGroupRequiresZeroBalanceAndMarksInactiveAndAllowsSafeRejoin() throws Exception {
        Expense exp = expenseRepository.save(new Expense(
                group.getId(), "Groceries", new BigDecimal("200.00"), ExpenseCategory.FOOD,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 16)));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), alice.getId(), new BigDecimal("100.00")));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), bob.getId(), new BigDecimal("100.00")));

        MockHttpSession bobSession = loginAs("bob@example.com");

        // Cannot leave with non-zero balance
        mockMvc.perform(post("/groups/" + group.getId() + "/leave")
                        .session(bobSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        // Settle Bob's debt -> Bob can leave
        Settlement settlement = settlementRepository.save(new Settlement(
                group.getId(), bob.getId(), alice.getId(), new BigDecimal("100.00"),
                PaymentMethod.CASH, LocalDate.of(2026, 12, 16), null, "settle-2", bob.getId()));

        mockMvc.perform(post("/groups/" + group.getId() + "/leave")
                        .session(bobSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups"));

        GroupMember bobMembership = groupMemberRepository.findByGroupIdAndUserId(group.getId(), bob.getId()).orElseThrow();
        assertThat(bobMembership.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
        assertThat(bobMembership.getLeftAt()).isNotNull();

        // Inactive Bob cannot access group or see it on dashboard
        mockMvc.perform(get("/groups/" + group.getId()).session(bobSession))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/dashboard").session(bobSession))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Roommates"))));
        assertThat(activityService.getRecentActivityForUser(bob.getId())).isEmpty();

        // Inactive Bob is excluded from new expense payer/participant selection
        MockHttpSession aliceSession = loginAs("alice@example.com");
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "New Expense")
                        .param("amount", "100.00")
                        .param("category", "FOOD")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-16")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("All participants must be members of this group.")));

        // Financial integrity guard: Alice cannot delete historical expense or undo settlement that would make Bob's balance non-zero
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses/" + exp.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        assertThat(expenseRepository.existsById(exp.getId())).isTrue();

        mockMvc.perform(post("/groups/" + group.getId() + "/settlements/" + settlement.getId() + "/delete")
                        .session(bobSession)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        // Safe rejoin via invite code reactivates existing membership record without duplicate row
        mockMvc.perform(post("/groups/join")
                        .session(bobSession)
                        .with(csrf())
                        .param("inviteCode", "ROOM1313"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        GroupMember rejoined = groupMemberRepository.findByGroupIdAndUserId(group.getId(), bob.getId()).orElseThrow();
        assertThat(rejoined.getId()).isEqualTo(bobMembership.getId());
        assertThat(rejoined.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(rejoined.getLeftAt()).isNull();
        assertThat(groupMemberRepository.countByGroupIdAndStatus(group.getId(), MembershipStatus.ACTIVE)).isEqualTo(2);
    }

    @Test
    void ownershipTransferRequiredBeforeOwnerCanLeaveAndMaintainsSingleOwner() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");
        MockHttpSession bobSession = loginAs("bob@example.com");

        // Owner cannot leave before transferring ownership
        mockMvc.perform(post("/groups/" + group.getId() + "/leave")
                        .session(aliceSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()))
                .andExpect(flash().attributeExists("errorMessage"));

        // Non-owner cannot transfer ownership
        mockMvc.perform(post("/groups/" + group.getId() + "/transfer-ownership")
                        .session(bobSession)
                        .with(csrf())
                        .param("newOwnerUserId", bob.getId().toString()))
                .andExpect(status().isForbidden());

        // Alice transfers ownership to Bob
        mockMvc.perform(post("/groups/" + group.getId() + "/transfer-ownership")
                        .session(aliceSession)
                        .with(csrf())
                        .param("newOwnerUserId", bob.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        assertThat(groupMemberRepository.findByGroupIdAndUserId(group.getId(), alice.getId()).orElseThrow().getRole())
                .isEqualTo(GroupRole.MEMBER);
        assertThat(groupMemberRepository.findByGroupIdAndUserId(group.getId(), bob.getId()).orElseThrow().getRole())
                .isEqualTo(GroupRole.OWNER);

        // Now Alice can leave
        mockMvc.perform(post("/groups/" + group.getId() + "/leave")
                        .session(aliceSession)
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups"));
    }

    @Test
    void concurrentLeaveAndExpenseCreationAreSerializedByGroupLock() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Future<Boolean> leaveFuture = executor.submit(() -> {
            ready.countDown();
            start.await();
            try {
                groupService.leaveGroup(group.getId(), bob.getId());
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        });

        Future<Boolean> expenseFuture = executor.submit(() -> {
            ExpenseRequest req = new ExpenseRequest();
            req.setDescription("Concurrent Lunch");
            req.setAmount(new BigDecimal("100.00"));
            req.setCategory(ExpenseCategory.FOOD);
            req.setSplitMethod(SplitMethod.EQUAL);
            req.setPaidBy(alice.getId());
            req.setExpenseDate(LocalDate.of(2026, 12, 16));
            req.setParticipantIds(List.of(alice.getId(), bob.getId()));

            ready.countDown();
            start.await();
            try {
                expenseService.createExpense(group.getId(), alice.getId(), req);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        });

        ready.await();
        start.countDown();

        boolean left = leaveFuture.get();
        boolean created = expenseFuture.get();
        executor.shutdown();

        // Exactly one succeeds: if expense ran first, Bob's balance != 0 so leave fails; if leave ran first, Bob is inactive so expense fails
        assertThat(left ^ created).isTrue();
    }
}
