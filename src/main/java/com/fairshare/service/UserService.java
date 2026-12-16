package com.fairshare.service;

import com.fairshare.dto.RegistrationRequest;
import com.fairshare.model.User;
import com.fairshare.repository.UserRepository;
import com.fairshare.security.FairShareUserDetails;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService implements UserDetailsService {

    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_LENGTH = 72;
    public static final int MAX_PASSWORD_UTF8_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Normalizes email addresses by trimming whitespace and lowercasing with ROOT locale.
     */
    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Validates password length against both character policy and BCrypt's 72-byte UTF-8 limit.
     */
    public static void validatePassword(String password) {
        if (password == null || password.isBlank()) {
            throw new InvalidPasswordException("Password is required.");
        }
        if (password.length() < MIN_PASSWORD_LENGTH || password.length() > MAX_PASSWORD_LENGTH) {
            throw new InvalidPasswordException(
                    "Password must be between " + MIN_PASSWORD_LENGTH + " and " + MAX_PASSWORD_LENGTH + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_UTF8_BYTES) {
            throw new InvalidPasswordException(
                    "Password must not exceed " + MAX_PASSWORD_UTF8_BYTES + " UTF-8 bytes.");
        }
    }

    @Transactional
    public User register(RegistrationRequest request) {
        String normalizedEmail = normalizeEmail(request.getEmail());
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new DuplicateEmailException("An account with this email already exists.");
        }

        validatePassword(request.getPassword());

        String normalizedName = request.getName().trim();
        String passwordHash = passwordEncoder.encode(request.getPassword());
        User user = new User(normalizedName, normalizedEmail, passwordHash);
        return userRepository.save(user);
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        String normalizedEmail = normalizeEmail(email);
        User user = userRepository.findByEmail(normalizedEmail)
                .orElseThrow(() -> new UsernameNotFoundException("Invalid email or password."));
        return new FairShareUserDetails(user);
    }
}
