package com.fairshare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fairshare.dto.CreateGroupRequest;
import com.fairshare.dto.ExpenseRequest;
import com.fairshare.dto.SettlementRequest;
import com.fairshare.model.AuthProvider;
import com.fairshare.model.ExpenseCategory;
import com.fairshare.model.ExpenseGroup;
import com.fairshare.model.GroupCategory;
import com.fairshare.model.GroupRole;
import com.fairshare.model.PasswordResetToken;
import com.fairshare.model.PaymentMethod;
import com.fairshare.model.PersistentLogin;
import com.fairshare.model.SplitMethod;
import com.fairshare.model.User;
import com.fairshare.repository.ExpenseGroupRepository;
import com.fairshare.repository.ExpenseRepository;
import com.fairshare.repository.ExpenseSplitRepository;
import com.fairshare.repository.ExternalIdentityRepository;
import com.fairshare.repository.GroupMemberRepository;
import com.fairshare.repository.PasswordResetTokenRepository;
import com.fairshare.repository.PersistentLoginRepository;
import com.fairshare.repository.SettlementRepository;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.FairShareUserDetails;
import com.fairshare.security.JpaPersistentTokenRepository;
import com.fairshare.security.PasswordResetRateLimiter;
import com.fairshare.service.EmailMessage;
import com.fairshare.service.EmailSendResult;
import com.fairshare.service.EmailService;
import com.fairshare.service.ExpenseService;
import com.fairshare.service.ExternalAuthService;
import com.fairshare.service.ExternalAuthService.OAuthAccountLinkRequiredException;
import com.fairshare.service.ExternalAuthService.UnverifiedOAuthEmailException;
import com.fairshare.service.GroupAccessDeniedException;
import com.fairshare.service.GroupNotFoundException;
import com.fairshare.service.GroupService;
import com.fairshare.service.InvalidPasswordResetTokenException;
import com.fairshare.service.InvalidSettlementException;
import com.fairshare.service.PasswordResetRequestResult;
import com.fairshare.service.PasswordResetService;
import com.fairshare.service.SettlementService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.rememberme.CookieTheftException;
import org.springframework.security.web.authentication.rememberme.PersistentRememberMeToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@EnabledIfSystemProperty(named = "fairshare.postgres.test.enabled", matches = "true")
@SpringBootTest(properties = {
        "spring.profiles.active=prod",
        "fairshare.email.enabled=false",
        "fairshare.password-reset.cleanup.enabled=false",
        "fairshare.password-reset.app-base-url=https://localhost.test",
        "fairshare.password-reset.require-https=true",
        "fairshare.security.remember-me-key=pg-test-only-remember-me-key-32-chars",
        "server.servlet.session.cookie.secure=false"
})
class PostgresConcurrencyIntegrationTests {

    private static final Pattern TOKEN_PATTERN =
            Pattern.compile("https://localhost\\.test/reset-password\\?token=([A-Za-z0-9_-]+)");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        String url = System.getProperty("fairshare.postgres.test.url", "");
        if (!url.startsWith("jdbc:postgresql://localhost:") && !url.startsWith("jdbc:postgresql://127.0.0.1:")) {
            throw new IllegalStateException(
                    "Refusing to run PostgreSQL integration tests against non-local datasource URL.");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username",
                () -> System.getProperty("fairshare.postgres.test.username", "fairshare_test"));
        registry.add("spring.datasource.password",
                () -> System.getProperty("fairshare.postgres.test.password", "fairshare_test"));
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @TestConfiguration
    static class PgTestEmailConfig {
        @Bean
        @Primary
        PgRecordingEmailService pgRecordingEmailService() {
            return new PgRecordingEmailService();
        }
    }

    static class PgRecordingEmailService implements EmailService {
        final List<EmailMessage> sentMessages = new CopyOnWriteArrayList<>();

        @Override
        public EmailSendResult send(EmailMessage message) {
            sentMessages.add(message);
            return EmailSendResult.sent("<pg-test@brevo.test>");
        }

        @Override
        public boolean isEnabled() {
            return true;
        }
    }

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private PasswordResetRateLimiter rateLimiter;

    @Autowired
    private PasswordResetTokenRepository tokenRepository;

    @Autowired
    private PersistentLoginRepository persistentLoginRepository;

    @Autowired
    private JpaPersistentTokenRepository jpaPersistentTokenRepository;

    @Autowired
    private ExternalAuthService externalAuthService;

    @Autowired
    private ExternalIdentityRepository externalIdentityRepository;

    @Autowired
    private GroupService groupService;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private SettlementService settlementService;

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
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PgRecordingEmailService emailService;

    private User alice;
    private User bob;

    @BeforeAll
    static void verifyLocalPostgresTarget() {
        String url = System.getProperty("fairshare.postgres.test.url", "");
        assertThat(url).satisfiesAnyOf(
                u -> assertThat(u).startsWith("jdbc:postgresql://localhost:"),
                u -> assertThat(u).startsWith("jdbc:postgresql://127.0.0.1:"));
    }

    @BeforeEach
    void setUp() {
        emailService.sentMessages.clear();
        rateLimiter.reset();
        tokenRepository.deleteAll();
        persistentLoginRepository.deleteAll();
        externalIdentityRepository.deleteAll();
        settlementRepository.deleteAll();
        expenseSplitRepository.deleteAll();
        expenseRepository.deleteAll();
        groupMemberRepository.deleteAll();
        expenseGroupRepository.deleteAll();
        userRepository.deleteAll();

        alice = userRepository.save(new User("Alice", "alice@example.com", passwordEncoder.encode("OldPassword123")));
        bob = userRepository.save(new User("Bob", "bob@example.com", passwordEncoder.encode("BobPassword123")));
    }

    @Test
    void concurrentPasswordResetConsumptionAndIssuanceOnPostgres() throws Exception {
        // 1. Two threads attempt to consume the same token
        String token = requestAndExtractToken("alice@example.com", "10.10.0.1");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger wins = new AtomicInteger();
            AtomicInteger rejections = new AtomicInteger();
            List<String> winningPasswords = new CopyOnWriteArrayList<>();

            List<Future<?>> futures = List.of(
                    pool.submit(() -> {
                        ready.countDown();
                        try {
                            start.await(5, TimeUnit.SECONDS);
                            passwordResetService.resetPassword(token, "WinnerPassA123");
                            wins.incrementAndGet();
                            winningPasswords.add("WinnerPassA123");
                        } catch (InvalidPasswordResetTokenException ex) {
                            rejections.incrementAndGet();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    }),
                    pool.submit(() -> {
                        ready.countDown();
                        try {
                            start.await(5, TimeUnit.SECONDS);
                            passwordResetService.resetPassword(token, "WinnerPassB123");
                            wins.incrementAndGet();
                            winningPasswords.add("WinnerPassB123");
                        } catch (InvalidPasswordResetTokenException ex) {
                            rejections.incrementAndGet();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    })
            );
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }

            assertThat(wins.get()).isEqualTo(1);
            assertThat(rejections.get()).isEqualTo(1);
            User updated = userRepository.findById(alice.getId()).orElseThrow();
            assertThat(updated.getSessionVersion()).isEqualTo(1L);
            assertThat(passwordEncoder.matches(winningPasswords.get(0), updated.getPasswordHash())).isTrue();

            // 2. Concurrent issuance + consumption on the same user
            String secondToken = requestAndExtractToken("alice@example.com", "10.10.0.2");
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch start2 = new CountDownLatch(1);
            Future<Boolean> consumeFuture = pool.submit(() -> {
                ready2.countDown();
                start2.await(5, TimeUnit.SECONDS);
                try {
                    passwordResetService.resetPassword(secondToken, "ConcurrentReset2");
                    return true;
                } catch (InvalidPasswordResetTokenException ex) {
                    return false;
                }
            });
            Future<PasswordResetRequestResult> issueFuture = pool.submit(() -> {
                ready2.countDown();
                start2.await(5, TimeUnit.SECONDS);
                return passwordResetService.requestPasswordReset("alice@example.com", "10.10.0.3");
            });

            assertThat(ready2.await(5, TimeUnit.SECONDS)).isTrue();
            start2.countDown();
            boolean consumed = consumeFuture.get(15, TimeUnit.SECONDS);
            assertThat(issueFuture.get(15, TimeUnit.SECONDS).status())
                    .isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);

            long activeTokens = tokenRepository.findByUserId(alice.getId()).stream()
                    .filter(t -> t.getUsedAt() == null && t.getInvalidatedAt() == null)
                    .count();
            assertThat(activeTokens).isLessThanOrEqualTo(1);
            User afterRace = userRepository.findById(alice.getId()).orElseThrow();
            assertThat(afterRace.getSessionVersion()).isEqualTo(consumed ? 2L : 1L);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentRememberMeRotationCommitsTheftRevocationOnPostgres() throws Exception {
        persistentLoginRepository.save(new PersistentLogin("pg-series", alice.getEmail(), "pg-tok-1", Instant.now()));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger thefts = new AtomicInteger();

        try {
            List<Future<?>> futures = List.of(
                    pool.submit(() -> rotateAttempt("pg-series", "pg-tok-1", "pg-tok-A", ready, start, wins, thefts)),
                    pool.submit(() -> rotateAttempt("pg-series", "pg-tok-1", "pg-tok-B", ready, start, wins, thefts))
            );
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(wins.get()).isEqualTo(1);
        assertThat(thefts.get()).isEqualTo(1);
        assertThat(persistentLoginRepository.count()).isZero();
    }

    @Test
    void passwordResetRacingWithRememberMeCreationLeavesNoStaleTokenOnPostgres() throws Exception {
        FairShareUserDetails stalePrincipal = new FairShareUserDetails(alice);
        String resetToken = requestAndExtractToken("alice@example.com", "10.20.0.1");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<Boolean> createFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                PersistentRememberMeToken newToken = new PersistentRememberMeToken(
                        alice.getEmail(), "pg-race-series", "pg-race-val", new Date());
                return jpaPersistentTokenRepository.createNewTokenIfSessionVersionMatches(
                        newToken, alice.getId(), stalePrincipal.getSessionVersion());
            });
            Future<Void> resetFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                passwordResetService.resetPassword(resetToken, "PgResetWins123");
                return null;
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            createFuture.get(15, TimeUnit.SECONDS);
            resetFuture.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(persistentLoginRepository.count()).isZero();
        assertThat(userRepository.findById(alice.getId()).orElseThrow().getSessionVersion()).isEqualTo(1L);
    }

    @Test
    void concurrentSettlementWithSameIdempotencyKeyCreatesSingleRecordOnPostgres() throws Exception {
        CreateGroupRequest groupReq = new CreateGroupRequest();
        groupReq.setName("PG Settlement Group");
        groupReq.setCategory(GroupCategory.HOME);
        ExpenseGroup group = groupService.createGroup(alice.getId(), groupReq);

        CreateGroupRequest joinReq = new CreateGroupRequest();
        joinReq.setName(group.getInviteCode());
        groupService.joinGroup(bob.getId(), group.getInviteCode());

        ExpenseRequest expReq = new ExpenseRequest();
        expReq.setDescription("PG Utilities");
        expReq.setAmount(new BigDecimal("400.00"));
        expReq.setCategory(ExpenseCategory.UTILITIES);
        expReq.setSplitMethod(SplitMethod.EQUAL);
        expReq.setPaidBy(alice.getId());
        expReq.setExpenseDate(LocalDate.of(2026, 12, 16));
        expReq.setParticipantIds(List.of(alice.getId(), bob.getId()));
        expenseService.createExpense(group.getId(), alice.getId(), expReq);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger duplicates = new AtomicInteger();

        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    SettlementRequest req = new SettlementRequest();
                    req.setToUserId(alice.getId());
                    req.setAmount(new BigDecimal("100.00"));
                    req.setPaymentMethod(PaymentMethod.UPI);
                    req.setPaymentDate(LocalDate.of(2026, 12, 16));
                    req.setSubmissionToken("pg-idem-1");
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        settlementService.recordSettlement(group.getId(), bob.getId(), req);
                        wins.incrementAndGet();
                    } catch (InvalidSettlementException ex) {
                        duplicates.incrementAndGet();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(wins.get()).isEqualTo(1);
        assertThat(duplicates.get()).isEqualTo(1);
        assertThat(settlementRepository.count()).isEqualTo(1);
    }

    @Test
    void ownershipTransferRacingWithDeleteGroupMaintainsConsistentStateOnPostgres() throws Exception {
        CreateGroupRequest groupReq = new CreateGroupRequest();
        groupReq.setName("PG Ownership Group");
        groupReq.setCategory(GroupCategory.FRIENDS);
        ExpenseGroup group = groupService.createGroup(alice.getId(), groupReq);
        groupService.joinGroup(bob.getId(), group.getInviteCode());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try {
            Future<String> transferFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    groupService.transferOwnership(group.getId(), alice.getId(), bob.getId());
                    return "TRANSFERRED";
                } catch (GroupNotFoundException ex) {
                    return "NOT_FOUND";
                }
            });
            Future<String> deleteFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    groupService.deleteGroup(group.getId(), alice.getId(), "PG Ownership Group");
                    return "DELETED";
                } catch (GroupAccessDeniedException ex) {
                    return "DENIED";
                }
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            String transferOutcome = transferFuture.get(15, TimeUnit.SECONDS);
            String deleteOutcome = deleteFuture.get(15, TimeUnit.SECONDS);

            ExpenseGroup finalGroup = expenseGroupRepository.findById(group.getId()).orElseThrow();
            if ("DELETED".equals(deleteOutcome)) {
                assertThat(transferOutcome).isEqualTo("NOT_FOUND");
                assertThat(finalGroup.isDeleted()).isTrue();
            } else {
                assertThat(deleteOutcome).isEqualTo("DENIED");
                assertThat(transferOutcome).isEqualTo("TRANSFERRED");
                assertThat(finalGroup.isDeleted()).isFalse();
                assertThat(groupMemberRepository.findByGroupIdAndUserId(group.getId(), bob.getId()).orElseThrow().getRole())
                        .isEqualTo(GroupRole.OWNER);
                assertThat(groupMemberRepository.findByGroupIdAndUserId(group.getId(), alice.getId()).orElseThrow().getRole())
                        .isEqualTo(GroupRole.MEMBER);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentFirstTimeGoogleAuthWithSameSubjectAndEmailSucceedsWithoutAbortedTxOnPostgres() throws Exception {
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    User u = externalAuthService.authenticateOrRegisterGoogleUser(
                            "pg-sub-1", "pg-google@example.com", "PG Google User", true);
                    return u.getId();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Long> ids = new ArrayList<>();
            for (Future<Long> f : futures) {
                ids.add(f.get(15, TimeUnit.SECONDS));
            }
            assertThat(ids).hasSize(threads);
            assertThat(ids.stream().distinct().count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        User created = userRepository.findByEmail("pg-google@example.com").orElseThrow();
        assertThat(created.getPasswordHash()).isNull();
        assertThat(externalIdentityRepository.findByProviderAndProviderSubject(AuthProvider.GOOGLE, "pg-sub-1"))
                .isPresent();

        // Existing password account is never auto-linked by email; unverified email is rejected
        assertThatThrownBy(() -> externalAuthService.authenticateOrRegisterGoogleUser(
                "pg-sub-alice", "alice@example.com", "Alice Google", true))
                .isInstanceOf(OAuthAccountLinkRequiredException.class);
        assertThatThrownBy(() -> externalAuthService.authenticateOrRegisterGoogleUser(
                "pg-sub-unverified", "unverified@example.com", "Unverified", false))
                .isInstanceOf(UnverifiedOAuthEmailException.class);
    }

    private void rotateAttempt(
            String series,
            String oldToken,
            String newToken,
            CountDownLatch ready,
            CountDownLatch start,
            AtomicInteger wins,
            AtomicInteger thefts) {
        ready.countDown();
        try {
            start.await(5, TimeUnit.SECONDS);
            jpaPersistentTokenRepository.rotateToken(series, oldToken, newToken, 30 * 24 * 60 * 60);
            wins.incrementAndGet();
        } catch (CookieTheftException ex) {
            thefts.incrementAndGet();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private String requestAndExtractToken(String email, String ip) {
        int before = emailService.sentMessages.size();
        PasswordResetRequestResult result = passwordResetService.requestPasswordReset(email, ip);
        assertThat(result.status()).isEqualTo(PasswordResetRequestResult.Status.ACCEPTED);
        await().atMost(Duration.ofSeconds(3)).until(() -> emailService.sentMessages.size() > before);
        Matcher matcher = TOKEN_PATTERN.matcher(
                emailService.sentMessages.get(emailService.sentMessages.size() - 1).textContent());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
