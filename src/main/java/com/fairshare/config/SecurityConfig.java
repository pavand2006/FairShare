package com.fairshare.config;

import com.fairshare.security.AuthRateLimitFilter;
import com.fairshare.security.FairShareOidcUserService;
import com.fairshare.security.JpaPersistentTokenRepository;
import com.fairshare.security.OAuth2AuthenticationFailureHandler;
import com.fairshare.security.OAuth2AuthenticationSuccessHandler;
import com.fairshare.security.PasswordAuthenticationSuccessHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.RememberMeServices;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.rememberme.PersistentTokenBasedRememberMeServices;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final int THIRTY_DAYS_SECONDS = 30 * 24 * 60 * 60;

    private final AuthRateLimitFilter authRateLimitFilter;
    private final JpaPersistentTokenRepository persistentTokenRepository;

    public SecurityConfig(
            AuthRateLimitFilter authRateLimitFilter,
            JpaPersistentTokenRepository persistentTokenRepository) {
        this.authRateLimitFilter = authRateLimitFilter;
        this.persistentTokenRepository = persistentTokenRepository;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public RememberMeServices rememberMeServices(
            UserDetailsService userDetailsService,
            @Value("${fairshare.security.remember-me-key}") String rememberMeKey,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookie) {

        PersistentTokenBasedRememberMeServices services = new PersistentTokenBasedRememberMeServices(
                rememberMeKey, userDetailsService, persistentTokenRepository);
        services.setTokenValiditySeconds(THIRTY_DAYS_SECONDS);
        services.setParameter("remember-me");
        services.setCookieName("remember-me");
        services.setUseSecureCookie(secureCookie);
        services.setCookieCustomizer(cookie -> {
            cookie.setHttpOnly(true);
            cookie.setSecure(secureCookie);
            cookie.setAttribute("SameSite", "Lax");
        });
        return services;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            RememberMeServices rememberMeServices,
            ObjectProvider<ClientRegistrationRepository> clientRegistrationRepositoryProvider,
            FairShareOidcUserService fairShareOidcUserService,
            PasswordAuthenticationSuccessHandler passwordSuccessHandler,
            OAuth2AuthenticationSuccessHandler oauth2SuccessHandler,
            OAuth2AuthenticationFailureHandler oauth2FailureHandler,
            @Value("${fairshare.security.remember-me-key}") String rememberMeKey) throws Exception {
        boolean googleOAuthEnabled = clientRegistrationRepositoryProvider.getIfAvailable() != null;
        String formActionDirective = googleOAuthEnabled
                ? "form-action 'self' https://accounts.google.com"
                : "form-action 'self'";

        http
            .addFilterBefore(authRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/login", "/register", "/oauth2/google", "/health", "/css/**", "/js/**", "/favicon.svg").permitAll()
                .requestMatchers("/dashboard", "/dashboard/**", "/groups", "/groups/**", "/expenses", "/expenses/**", "/settings", "/account/**").authenticated()
                .anyRequest().authenticated()
            )
            .sessionManagement(session -> session
                .sessionFixation().migrateSession()
            )
            .headers(headers -> headers
                .contentTypeOptions(Customizer.withDefaults())
                .frameOptions(frame -> frame.deny())
                .referrerPolicy(referrer -> referrer
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .contentSecurityPolicy(csp -> csp
                    .policyDirectives("default-src 'self'; style-src 'self'; script-src 'self'; img-src 'self' data:; font-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'; " + formActionDirective))
                .addHeaderWriter(new StaticHeadersWriter(
                    "Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
            )
            .formLogin(form -> form
                .loginPage("/login")
                .loginProcessingUrl("/login")
                .usernameParameter("email")
                .passwordParameter("password")
                .successHandler(passwordSuccessHandler)
                .failureUrl("/login?error")
                .permitAll()
            )
            .rememberMe(rm -> rm
                .rememberMeServices(rememberMeServices)
                .key(rememberMeKey)
            )
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/login?logout")
                .invalidateHttpSession(true)
                .deleteCookies("JSESSIONID", "remember-me")
                .permitAll()
            );

        if (googleOAuthEnabled) {
            http.oauth2Login(oauth2 -> oauth2
                    .loginPage("/login")
                    .userInfoEndpoint(userInfo -> userInfo.oidcUserService(fairShareOidcUserService))
                    .successHandler(oauth2SuccessHandler)
                    .failureHandler(oauth2FailureHandler)
            );
        }

        return http.build();
    }
}
