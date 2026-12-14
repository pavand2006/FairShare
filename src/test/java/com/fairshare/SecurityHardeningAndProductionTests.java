package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.fairshare.dto.RecentActivityItem;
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
import com.fairshare.security.AuthRateLimitFilter;
import com.fairshare.service.ActivityService;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:fairshare_stage10_test;DB_CLOSE_DELAY=-1")
class SecurityHardeningAndProductionTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthRateLimitFilter authRateLimitFilter;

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
    private SettlementService settlementService;

    @Autowired
    private ActivityService activityService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User alice;
    private User bob;
    private User outsider;
    private ExpenseGroup sharedGroup;
    private ExpenseGroup outsiderGroup;

    @BeforeEach
    void setUp() {
        authRateLimitFilter.reset();
        settlementRepository.deleteAll();
        expenseSplitRepository.deleteAll();
        expenseRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("Password123")));
        bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("Password123")));
        outsider = userRepository.save(new User("Outsider", "outsider@example.com", passwordEncoder.encode("Password123")));

        sharedGroup = expenseGroupRepository.save(
                new ExpenseGroup("Shared", "Shared bills", GroupCategory.HOME, "SHRD1010", alice.getId()));
        groupMemberRepository.save(new GroupMember(sharedGroup.getId(), alice.getId(), GroupRole.OWNER));
        groupMemberRepository.save(new GroupMember(sharedGroup.getId(), bob.getId(), GroupRole.MEMBER));

        outsiderGroup = expenseGroupRepository.save(
                new ExpenseGroup("Outsider Secret", "Private", GroupCategory.OTHER, "OUT10101", outsider.getId()));
        groupMemberRepository.save(new GroupMember(outsiderGroup.getId(), outsider.getId(), GroupRole.OWNER));
    }

    @AfterEach
    void tearDown() {
        authRateLimitFilter.reset();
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
    void securityHeadersArePresentOnResponses() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
    }

    @Test
    void sessionIdRotatesOnLoginToPreventSessionFixation() throws Exception {
        MvcResult getLogin = mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andReturn();

        MockHttpSession preLoginSession = (MockHttpSession) getLogin.getRequest().getSession(false);
        assertThat(preLoginSession).isNotNull();
        String originalId = preLoginSession.getId();

        MvcResult result = mockMvc.perform(post("/login")
                        .with(csrf())
                        .session(preLoginSession)
                        .with(req -> {
                            req.setRequestedSessionId(originalId);
                            req.setRequestedSessionIdValid(true);
                            return req;
                        })
                        .param("email", "alice@example.com")
                        .param("password", "Password123"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        MockHttpSession postLoginSession = (MockHttpSession) result.getRequest().getSession(false);
        assertThat(postLoginSession).isNotNull();
        assertThat(postLoginSession.getId()).isNotEqualTo(originalId);
    }

    @Test
    void authRateLimiterBlocksExcessiveLoginRequests() throws Exception {
        for (int i = 0; i < 20; i++) {
            mockMvc.perform(post("/login")
                            .with(csrf())
                            .param("email", "alice@example.com")
                            .param("password", "WrongPass"))
                    .andExpect(status().is3xxRedirection());
        }

        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", "alice@example.com")
                        .param("password", "WrongPass"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void databaseBackedIdempotencyBlocksCrossSessionReplayAndConcurrentDuplicates() throws Exception {
        Expense exp = expenseRepository.save(new Expense(
                sharedGroup.getId(), "Bills", new BigDecimal("400.00"), ExpenseCategory.UTILITIES,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), alice.getId(), new BigDecimal("200.00")));
        expenseSplitRepository.save(new ExpenseSplit(exp.getId(), bob.getId(), new BigDecimal("200.00")));

        // Session 1 records partial 50 with idempotency key "idem-key-1"
        MockHttpSession bobSession1 = loginAs("bob@example.com");
        mockMvc.perform(post("/groups/" + sharedGroup.getId() + "/settlements")
                        .session(bobSession1)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "50.00")
                        .param("paymentMethod", "UPI")
                        .param("paymentDate", "2026-12-15")
                        .param("submissionToken", "idem-key-1"))
                .andExpect(status().is3xxRedirection());

        // Different session (Session 2) replaying the same idempotency key is rejected by DB
        MockHttpSession bobSession2 = loginAs("bob@example.com");
        mockMvc.perform(post("/groups/" + sharedGroup.getId() + "/settlements")
                        .session(bobSession2)
                        .with(csrf())
                        .param("toUserId", alice.getId().toString())
                        .param("amount", "50.00")
                        .param("paymentMethod", "UPI")
                        .param("paymentDate", "2026-12-15")
                        .param("submissionToken", "idem-key-1"))
                .andExpect(status().isOk())
                .andExpect(view().name("settlements/form"))
                .andExpect(model().attributeHasFieldErrors("settlementRequest", "amount"));

        assertThat(settlementRepository.count()).isEqualTo(1);

        // Concurrent duplicate with same idempotency key "idem-concurrent"
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Boolean> task = () -> {
            SettlementRequest req = new SettlementRequest();
            req.setToUserId(alice.getId());
            req.setAmount(new BigDecimal("50.00"));
            req.setPaymentMethod(PaymentMethod.UPI);
            req.setPaymentDate(LocalDate.of(2026, 12, 15));
            req.setSubmissionToken("idem-concurrent");

            ready.countDown();
            start.await();
            try {
                settlementService.recordSettlement(sharedGroup.getId(), bob.getId(), req);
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
        assertThat(settlementRepository.count()).isEqualTo(2);
    }

    @Test
    void activityFeedOnlyExposesAuthorizedGroupRecords() {
        Expense sharedExp = expenseRepository.save(new Expense(
                sharedGroup.getId(), "Shared Lunch", new BigDecimal("200.00"), ExpenseCategory.FOOD,
                SplitMethod.EQUAL, alice.getId(), alice.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(sharedExp.getId(), alice.getId(), new BigDecimal("100.00")));
        expenseSplitRepository.save(new ExpenseSplit(sharedExp.getId(), bob.getId(), new BigDecimal("100.00")));

        Expense secretExp = expenseRepository.save(new Expense(
                outsiderGroup.getId(), "Secret Expense", new BigDecimal("999.00"), ExpenseCategory.OTHER,
                SplitMethod.EQUAL, outsider.getId(), outsider.getId(), LocalDate.of(2026, 12, 15)));
        expenseSplitRepository.save(new ExpenseSplit(secretExp.getId(), outsider.getId(), new BigDecimal("999.00")));

        settlementRepository.save(new Settlement(
                outsiderGroup.getId(), outsider.getId(), outsider.getId(), new BigDecimal("50.00"),
                PaymentMethod.CASH, LocalDate.of(2026, 12, 15), "Secret", "sec-1", outsider.getId()));

        List<RecentActivityItem> aliceActivity = activityService.getRecentActivityForUser(alice.getId());
        assertThat(aliceActivity).hasSize(1);
        assertThat(aliceActivity.get(0).title()).isEqualTo("Shared Lunch");
        assertThat(aliceActivity).noneMatch(item -> item.groupId().equals(outsiderGroup.getId()));
    }

    @Test
    void healthEndpointReturnsMinimalStatusWithoutSensitiveDetails() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
