package com.ecommerce.project.service.impl;

import com.ecommerce.project.model.User;
import com.ecommerce.project.repository.UserRepository;
import com.ecommerce.project.service.EmailService;
import com.ecommerce.project.service.PasswordResetService;
import com.ecommerce.project.security.redis.RefreshTokenService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PasswordResetServiceImpl implements PasswordResetService {

    private static final String INVALID_TOKEN = "Invalid or expired reset token";

    private final UserRepository userRepository;
    private final com.ecommerce.project.security.redis.PasswordResetService tokenService;
    private final EmailService emailService;
    private final PasswordEncoder encoder;
    private final RefreshTokenService refreshTokenService;

    public PasswordResetServiceImpl(UserRepository userRepository,
                                    com.ecommerce.project.security.redis.PasswordResetService tokenService,
                                    EmailService emailService,
                                    PasswordEncoder encoder,
                                    RefreshTokenService refreshTokenService) {
        this.userRepository = userRepository;
        this.tokenService = tokenService;
        this.emailService = emailService;
        this.encoder = encoder;
        this.refreshTokenService = refreshTokenService;
    }

    @Override
    public void initiatePasswordReset(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found with email: " + email));

        String token = tokenService.generateResetToken(email);
        emailService.sendPasswordResetEmail(email, token);
    }

    @Override
    public void resetPassword(String token, String newPassword) {
        String email = emailFrom(token);

        if (!tokenService.validateResetToken(token, email)) {
            throw new RuntimeException(INVALID_TOKEN);
        }

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RuntimeException("User not found"));

        user.setPassword(encoder.encode(newPassword));

        // Password reset must NOT clear the account lockout. Only admin unlock does that.
        userRepository.save(user);

        tokenService.invalidateToken(email);
        // People reset a password because someone else may know it. Whoever is
        // already signed in with the old one has to go with it.
        refreshTokenService.revokeAllSessions(user.getUserName());
    }

    /** The parser says exactly what is wrong with a token; the caller only gets that it is. */
    private String emailFrom(String token) {
        try {
            return tokenService.extractEmailFromToken(token);
        } catch (RuntimeException e) {
            throw new RuntimeException(INVALID_TOKEN, e);
        }
    }
}
