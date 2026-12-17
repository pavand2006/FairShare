package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.SettlementRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.service.GroupService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_stage14_test;DB_CLOSE_DELAY=-1")
class LiveSyncIntegrationTests {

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
    private GroupService groupService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User outsider;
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
        outsider = userRepository.save(new User("Outsider", "outsider@example.com", passwordEncoder.encode("Password123")));

        group = expenseGroupRepository.save(
                new ExpenseGroup("Live Sync Group", "Trip", GroupCategory.TRAVEL, "SYNC1414", alice.getId()));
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
    void syncEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/dashboard/live"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mockMvc.perform(get("/groups/live"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));

        mockMvc.perform(get("/groups/" + group.getId() + "/live"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    void dashboardAndGroupsLiveUseEtagAndReturn304WhenUnchanged() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        MvcResult dashRes = mockMvc.perform(get("/dashboard/live").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().string(containsString("Live Sync Group")))
                .andReturn();

        String dashEtag = dashRes.getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(get("/dashboard/live").session(aliceSession)
                        .header(HttpHeaders.IF_NONE_MATCH, dashEtag))
                .andExpect(status().isNotModified());

        MvcResult groupsRes = mockMvc.perform(get("/groups/live").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andExpect(content().string(containsString("Live Sync Group")))
                .andReturn();

        String groupsEtag = groupsRes.getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(get("/groups/live").session(aliceSession)
                        .header(HttpHeaders.IF_NONE_MATCH, groupsEtag))
                .andExpect(status().isNotModified());
    }

    @Test
    void twoSessionsObserveExpenseAndSettlementChangesViaLiveEndpoint() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");
        MockHttpSession bobSession = loginAs("bob@example.com");

        MvcResult bobInitial = mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andReturn();
        String initialEtag = bobInitial.getResponse().getHeader(HttpHeaders.ETAG);

        // Unchanged -> 304
        mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession)
                        .header(HttpHeaders.IF_NONE_MATCH, initialEtag))
                .andExpect(status().isNotModified());

        // Alice adds an expense
        mockMvc.perform(post("/groups/" + group.getId() + "/expenses")
                        .session(aliceSession)
                        .with(csrf())
                        .param("description", "Live Boat Ride")
                        .param("amount", "600.00")
                        .param("category", "TRANSPORT")
                        .param("splitMethod", "EQUAL")
                        .param("paidBy", alice.getId().toString())
                        .param("expenseDate", "2026-12-16")
                        .param("participantIds", alice.getId().toString(), bob.getId().toString()))
                .andExpect(status().is3xxRedirection());

        // Bob's next poll gets 200 with updated expense, balance, and settlement suggestion
        MvcResult bobAfterExpense = mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession)
                        .header(HttpHeaders.IF_NONE_MATCH, initialEtag))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Live Boat Ride")))
                .andExpect(content().string(containsString("Owes ₹300.00")))
                .andExpect(content().string(containsString("Record Payment")))
                .andReturn();

        String afterExpenseEtag = bobAfterExpense.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(afterExpenseEtag).isNotEqualTo(initialEtag);
    }

    @Test
    void unauthorizedInactiveAndDeletedGroupsAreRejectedOnLiveEndpoint() throws Exception {
        MockHttpSession outsiderSession = loginAs("outsider@example.com");
        mockMvc.perform(get("/groups/" + group.getId() + "/live").session(outsiderSession))
                .andExpect(status().isForbidden());

        // Bob leaves group -> inactive -> 403
        groupService.leaveGroup(group.getId(), bob.getId());
        MockHttpSession bobSession = loginAs("bob@example.com");
        mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession))
                .andExpect(status().isForbidden());

        // Alice deletes group -> 404
        groupService.deleteGroup(group.getId(), alice.getId(), "Live Sync Group");
        MockHttpSession aliceSession = loginAs("alice@example.com");
        mockMvc.perform(get("/groups/" + group.getId() + "/live").session(aliceSession))
                .andExpect(status().isNotFound());
    }

    @Test
    void formPagesDoNotEnableLiveSyncContainer() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");

        mockMvc.perform(get("/groups/" + group.getId() + "/expenses/new").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("live-sync-container"))));

        mockMvc.perform(get("/groups/new").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("live-sync-container"))));
    }

    @Test
    void ownershipTransferUpdatesOwnerAndMemberManagementControlsViaLiveEndpointAndEnforcesServerAuth() throws Exception {
        MockHttpSession aliceSession = loginAs("alice@example.com");
        MockHttpSession bobSession = loginAs("bob@example.com");

        // Initial Live Sync state: Alice sees owner controls, Bob sees Leave Group
        MvcResult aliceInitial = mockMvc.perform(get("/groups/" + group.getId() + "/live").session(aliceSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Transfer Ownership")))
                .andExpect(content().string(containsString("Delete Group")))
                .andExpect(content().string(not(containsString("Leave Group"))))
                .andReturn();
        String aliceInitialEtag = aliceInitial.getResponse().getHeader(HttpHeaders.ETAG);

        MvcResult bobInitial = mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Leave Group")))
                .andExpect(content().string(not(containsString("Transfer Ownership"))))
                .andExpect(content().string(not(containsString("Delete Group"))))
                .andReturn();
        String bobInitialEtag = bobInitial.getResponse().getHeader(HttpHeaders.ETAG);

        // Alice transfers ownership to Bob
        mockMvc.perform(post("/groups/" + group.getId() + "/transfer-ownership")
                        .session(aliceSession)
                        .with(csrf())
                        .param("newOwnerUserId", bob.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups/" + group.getId()));

        // Bob's next poll receives updated ETag, owner controls (with CSRF), and no Leave Group button
        MvcResult bobAfter = mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession)
                        .header(HttpHeaders.IF_NONE_MATCH, bobInitialEtag))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Transfer Ownership")))
                .andExpect(content().string(containsString("Delete Group")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(not(containsString("Leave Group"))))
                .andReturn();
        String bobAfterEtag = bobAfter.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(bobAfterEtag).isNotEqualTo(bobInitialEtag);

        mockMvc.perform(get("/groups/" + group.getId() + "/live").session(bobSession)
                        .header(HttpHeaders.IF_NONE_MATCH, bobAfterEtag))
                .andExpect(status().isNotModified());

        // Alice's next poll receives updated ETag, Leave Group (with CSRF), and stale owner controls are gone
        MvcResult aliceAfter = mockMvc.perform(get("/groups/" + group.getId() + "/live").session(aliceSession)
                        .header(HttpHeaders.IF_NONE_MATCH, aliceInitialEtag))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Leave Group")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(not(containsString("Transfer Ownership"))))
                .andExpect(content().string(not(containsString("Delete Group"))))
                .andReturn();
        String aliceAfterEtag = aliceAfter.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(aliceAfterEtag).isNotEqualTo(aliceInitialEtag);

        // Server-side authorization rejects Alice (former owner) attempting owner-only operations
        mockMvc.perform(post("/groups/" + group.getId() + "/transfer-ownership")
                        .session(aliceSession)
                        .with(csrf())
                        .param("newOwnerUserId", bob.getId().toString()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/groups/" + group.getId() + "/delete")
                        .session(aliceSession)
                        .with(csrf())
                        .param("confirmName", "Live Sync Group"))
                .andExpect(status().isForbidden());

        // Bob (new owner) can perform owner-only operations
        mockMvc.perform(post("/groups/" + group.getId() + "/delete")
                        .session(bobSession)
                        .with(csrf())
                        .param("confirmName", "Live Sync Group"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/groups"));
    }
}
