package com.ecommerce.project.service.impl;

import com.ecommerce.project.exception.APIException;
import com.ecommerce.project.exception.AccountLockedException;
import com.ecommerce.project.exception.InvalidCredentialsException;
import com.ecommerce.project.exception.UserNotFoundException;
import com.ecommerce.project.model.User;
import com.ecommerce.project.payload.AuthenticationResult;
import com.ecommerce.project.repository.UserRepository;
import com.ecommerce.project.security.jwt.JwtUtils;
import com.ecommerce.project.security.redis.RefreshTokenService;
import com.ecommerce.project.security.redis.TokenBlacklistService;
import com.ecommerce.project.security.redis.TwoFactorAttemptService;
import com.ecommerce.project.security.services.UserDetailsImpl;
import com.ecommerce.project.service.TotpService;
import com.ecommerce.project.service.TwoFactorService;
import com.ecommerce.project.util.UserInfoMapper;
import com.warrenstrange.googleauth.GoogleAuthenticatorKey;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class TwoFactorServiceImpl implements TwoFactorService {

    private final UserRepository userRepository;
    private final TotpService totpService;
    private final JwtUtils jwtUtils;
    private final RefreshTokenService refreshTokenService;
    private final TwoFactorAttemptService twoFactorAttemptService;
    private final TokenBlacklistService tokenBlacklistService;

    public TwoFactorServiceImpl(UserRepository userRepository, TotpService totpService, JwtUtils jwtUtils,
                                RefreshTokenService refreshTokenService,
                                TwoFactorAttemptService twoFactorAttemptService,
                                TokenBlacklistService tokenBlacklistService) {
        this.userRepository = userRepository;
        this.totpService = totpService;
        this.jwtUtils = jwtUtils;
        this.refreshTokenService = refreshTokenService;
        this.twoFactorAttemptService = twoFactorAttemptService;
        this.tokenBlacklistService = tokenBlacklistService;
    }

    @Override
    public GoogleAuthenticatorKey generate2FASecret(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        // Overwriting a secret that is in use would let an open session swap the
        // owner's authenticator for another one without ever answering it.
        if (user.isTwoFactorEnabled()) {
            throw new APIException("Two-factor authentication is already on. Turn it off first to set it up again.");
        }
        GoogleAuthenticatorKey key = totpService.generateSecret();
        user.setTwoFactorSecret(key.getKey());
        userRepository.save(user);
        return key;
    }

    @Override
    public boolean validate2FACode(Long userId, int code) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        // Confirms a set-up in progress and nothing else. Answering for an active
        // secret would be a way to test guesses that no attempt counter sees.
        return !user.isTwoFactorEnabled()
                && user.getTwoFactorSecret() != null
                && totpService.verifyCode(user.getTwoFactorSecret(), code);
    }

    @Override
    public void enable2FA(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        user.setTwoFactorEnabled(true);
        userRepository.save(user);
    }

    /**
     * Turning the second factor off takes the second factor. A session alone is
     * what it exists to distrust: without this, a borrowed browser could remove
     * the protection for good. Wrong codes spend the same budget as at sign-in,
     * so the six digits cannot be walked here instead.
     */
    @Override
    public void disable2FA(Long userId, int code) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        if (user.isTwoFactorEnabled()) {
            String username = user.getUserName();
            if (twoFactorAttemptService.isLocked(username)) {
                throw new AccountLockedException(lockedMessage(username));
            }
            if (!totpService.verifyCode(user.getTwoFactorSecret(), code)) {
                twoFactorAttemptService.recordFailedAttempt(username);
                // Not InvalidCredentialsException: its 401 makes the client refresh
                // the session and send the same wrong code a second time.
                throw new APIException(rejectedCodeMessage(username));
            }
            twoFactorAttemptService.resetAttempts(username);
        }
        user.setTwoFactorEnabled(false);
        user.setTwoFactorSecret(null);
        userRepository.save(user);
    }

    /**
     * Completes a 2FA login, counting wrong codes so the six-digit space cannot
     * simply be walked. See {@link TwoFactorAttemptService} for why the counter
     * is keyed on the username rather than on the challenge token.
     */
    @Override
    public AuthenticationResult complete2FALogin(String jwtToken, int code) {
        // A rejected token and a rejected code answer identically on purpose:
        // telling them apart tells an attacker whether a challenge is still live.
        // Nor does a challenge outlive the password it was opened with.
        if (!jwtUtils.validateTwoFactorToken(jwtToken) || tokenBlacklistService.isBlacklisted(jwtToken)) {
            throw new InvalidCredentialsException("Invalid 2FA code");
        }
        String username = jwtUtils.getUserNameFromJWTToken(jwtToken);

        if (twoFactorAttemptService.isLocked(username)) {
            throw new AccountLockedException(lockedMessage(username));
        }

        User user = userRepository.findByUserName(username)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
        if (!user.isTwoFactorEnabled()) {
            throw new InvalidCredentialsException("Invalid 2FA code");
        }

        if (!totpService.verifyCode(user.getTwoFactorSecret(), code)) {
            twoFactorAttemptService.recordFailedAttempt(username);
            throw new InvalidCredentialsException(rejectedCodeMessage(username));
        }

        // Only a completed login clears the counter, so a run of wrong codes
        // that stops short of the cap still expires rather than being forgiven.
        twoFactorAttemptService.resetAttempts(username);

        UserDetailsImpl userDetails = UserDetailsImpl.build(user);
        ResponseCookie jwtCookie = jwtUtils.generateJwtCookie(userDetails);
        String refreshToken = refreshTokenService.createRefreshToken(user.getUserName());
        ResponseCookie refreshCookie = refreshTokenService.generateRefreshCookie(refreshToken);
        return new AuthenticationResult(UserInfoMapper.toUserInfoResponse(user), jwtCookie, refreshCookie, false, null);
    }

    /**
     * Keeps the "Invalid 2FA code" prefix whatever the remaining count, so the
     * message is one string to match on and the count is advice, not a contract.
     */
    private String rejectedCodeMessage(String username) {
        int remaining = twoFactorAttemptService.getRemainingAttempts(username);
        return remaining > 0
                ? "Invalid 2FA code. " + remaining + " attempts remaining."
                : "Invalid 2FA code. " + lockedMessage(username);
    }

    private String lockedMessage(String username) {
        long minutesLeft = Math.max(twoFactorAttemptService.getLockTimeRemaining(username) / 60, 1);
        return "Too many incorrect 2FA codes. Try again in " + minutesLeft + " minutes.";
    }
}
