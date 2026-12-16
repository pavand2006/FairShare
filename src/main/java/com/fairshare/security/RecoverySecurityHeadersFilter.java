package com.fairshare.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces {@code Cache-Control: no-store} and {@code Referrer-Policy: no-referrer} on all
 * password-recovery responses (including errors and redirects) so reset tokens never leak via
 * browser caches or {@code Referer} headers.
 */
public class RecoverySecurityHeadersFilter extends OncePerRequestFilter {

    private static final String HEADER_REFERRER_POLICY = "Referrer-Policy";
    private static final String NO_REFERRER = "no-referrer";
    private static final String NO_STORE = "no-store";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !"/forgot-password".equals(path)
                && !"/forgot-password/sent".equals(path)
                && !"/reset-password".equals(path);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        HttpServletResponse wrapped = new HttpServletResponseWrapper(response) {
            @Override
            public void setHeader(String name, String value) {
                if (HEADER_REFERRER_POLICY.equalsIgnoreCase(name)) {
                    super.setHeader(name, NO_REFERRER);
                    return;
                }
                if (HttpHeaders.CACHE_CONTROL.equalsIgnoreCase(name)) {
                    super.setHeader(name, NO_STORE);
                    return;
                }
                super.setHeader(name, value);
            }

            @Override
            public void addHeader(String name, String value) {
                if (HEADER_REFERRER_POLICY.equalsIgnoreCase(name)) {
                    super.setHeader(name, NO_REFERRER);
                    return;
                }
                if (HttpHeaders.CACHE_CONTROL.equalsIgnoreCase(name)) {
                    super.setHeader(name, NO_STORE);
                    return;
                }
                super.addHeader(name, value);
            }
        };

        wrapped.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        wrapped.setHeader(HEADER_REFERRER_POLICY, NO_REFERRER);
        filterChain.doFilter(request, wrapped);
        wrapped.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        wrapped.setHeader(HEADER_REFERRER_POLICY, NO_REFERRER);
    }
}
