package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupMember;
import com.fairshare.model.GroupRole;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.UserRepository;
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
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_group_test;DB_CLOSE_DELAY=-1")
class GroupIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExpenseGroupRepository expenseGroupRepository;

    @Autowired
    private GroupMemberRepository groupMemberRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));
        bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("Password123")));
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
    void createGroupAutomaticallyAddsCreatorAsOwner() throws Exception {
        MockHttpSession session = loginAs("alice@example.com");

        mockMvc.perform(post("/groups")
                        .session(session)
                        .with(csrf())
                        .param("name", "Goa Trip")
                        .param("description", "Beach weekend expenses")
                        .param("category", "TRAVEL"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/groups/*"));

        ExpenseGroup group = expenseGroupRepository.findAll().get(0);
        assertThat(group.getName()).isEqualTo("Goa Trip");
        assertThat(group.getCategory()).isEqualTo(GroupCategory.TRAVEL);
        assertThat(group.getCreatedBy()).isEqualTo(alice.getId());
        assertThat(group.getInviteCode()).hasSize(8);

        GroupMember owner = groupMemberRepository.findByGroupIdAndUserId(group.getId(), alice.getId()).orElseThrow();
        assertThat(owner.getRole()).isEqualTo(GroupRole.OWNER);
    }

    @Test
    void joinGroupWithValidAndInvalidInviteCode() throws Exception {
        ExpenseGroup group = expenseGroupRepository.save(
                new ExpenseGroup("Flat 4B", "Monthly utilities", GroupCategory.HOME, "FLAT4B99", alice.getId()));
        groupMemberRepository.save(new GroupMember(group.getId(), alice.getId(), GroupRole.OWNER));

        MockHttpSession bobSession = loginAs("bob@example.com");

        // Invalid code
        mockMvc.perform(post("/groups/join")
                        .session(bobSession)
                        .with(csrf())
                        .param("inviteCode", "WRONGCDE"))
                .andExpect(status().isOk())
                .andExpect(view().name("groups/join"))
                .andExpect(model().attributeHasFieldErrors("joinGroupRequest", "inviteCode"));

        // Valid code (lowercase + whitespace normalized)
        mockMvc.perform(post("/groups/join")
                        .session(bobSession)
                        .with(csrf())
                        .param("inviteCode", "  flat4b99 "))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/groups/*"));

        GroupMember bobMembership = groupMemberRepository.findByGroupIdAndUserId(group.getId(), bob.getId()).orElseThrow();
        assertThat(bobMembership.getRole()).isEqualTo(GroupRole.MEMBER);
    }

    @Test
    void duplicateMembershipIsPrevented() throws Exception {
        ExpenseGroup group = expenseGroupRepository.save(
                new ExpenseGroup("Dinner Club", null, GroupCategory.FRIENDS, "DINNER22", alice.getId()));
        groupMemberRepository.save(new GroupMember(group.getId(), alice.getId(), GroupRole.OWNER));

        MockHttpSession aliceSession = loginAs("alice@example.com");

        mockMvc.perform(post("/groups/join")
                        .session(aliceSession)
                        .with(csrf())
                        .param("inviteCode", "DINNER22"))
                .andExpect(status().isOk())
                .andExpect(view().name("groups/join"))
                .andExpect(model().attributeHasFieldErrors("joinGroupRequest", "inviteCode"));

        assertThat(groupMemberRepository.countByGroupId(group.getId())).isEqualTo(1);
    }

    @Test
    void unauthorizedUserCannotAccessGroupDetails() throws Exception {
        ExpenseGroup aliceGroup = expenseGroupRepository.save(
                new ExpenseGroup("Private Group", null, GroupCategory.COUPLE, "PRIV8899", alice.getId()));
        groupMemberRepository.save(new GroupMember(aliceGroup.getId(), alice.getId(), GroupRole.OWNER));

        MockHttpSession bobSession = loginAs("bob@example.com");

        mockMvc.perform(get("/groups/" + aliceGroup.getId()).session(bobSession))
                .andExpect(status().isForbidden());
    }

    @Test
    void usersOnlySeeGroupsTheyBelongTo() throws Exception {
        ExpenseGroup aliceGroup = expenseGroupRepository.save(
                new ExpenseGroup("Alice Only", null, GroupCategory.OTHER, "ALICE111", alice.getId()));
        groupMemberRepository.save(new GroupMember(aliceGroup.getId(), alice.getId(), GroupRole.OWNER));

        ExpenseGroup bobGroup = expenseGroupRepository.save(
                new ExpenseGroup("Bob Only", null, GroupCategory.TRAVEL, "BOB22222", bob.getId()));
        groupMemberRepository.save(new GroupMember(bobGroup.getId(), bob.getId(), GroupRole.OWNER));

        MockHttpSession bobSession = loginAs("bob@example.com");

        mockMvc.perform(get("/groups").session(bobSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Bob Only")))
                .andExpect(content().string(not(containsString("Alice Only"))));

        mockMvc.perform(get("/dashboard").session(bobSession))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Bob Only")))
                .andExpect(content().string(not(containsString("Alice Only"))));
    }
}
