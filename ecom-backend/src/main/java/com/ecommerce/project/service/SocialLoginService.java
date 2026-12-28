package com.ecommerce.project.service;

import com.ecommerce.project.exception.SocialLoginException;
import com.ecommerce.project.model.AppRole;
import com.ecommerce.project.model.User;
import com.ecommerce.project.repository.RoleRepository;
import com.ecommerce.project.repository.UserRepository;
import com.ecommerce.project.security.redis.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Decides which account a social login opens. It does not open it: whether a
 * second factor is still owed is for the caller to ask.
 */
@Service
@RequiredArgsConstructor
public class SocialLoginService {

    /** The width of {@code users.username}. */
    private static final int MAX_USERNAME = 20;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;

    @Transactional
    public User findOrCreate(SocialIdentity identity) {
        return userRepository.findByProviderAndProviderId(identity.provider(), identity.providerId())
                .map(user -> confirmEmail(user, identity))
                .or(() -> findByVerifiedEmail(identity).map(user -> claim(user, identity)))
                .orElseGet(() -> create(identity));
    }

    private Optional<User> findByVerifiedEmail(SocialIdentity identity) {
        return identity.email() == null ? Optional.empty() : userRepository.findByEmail(identity.email());
    }

    /**
     * The provider vouches for the address it sent, which is not necessarily the
     * one on the account: that may have been changed here since.
     */
    private User confirmEmail(User user, SocialIdentity identity) {
        if (!user.isVerified() && user.getEmail().equals(identity.email())) {
            user.setVerified(true);
        }
        return user;
    }

    /** The owner of the address has arrived at an account that carries it. */
    private User claim(User user, SocialIdentity identity) {
        if (!user.isVerified()) {
            discardUnprovenAccess(user);
        }
        if (user.getProviderId() == null) {
            user.setProvider(identity.provider());
            user.setProviderId(identity.providerId());
        }
        return userRepository.save(user);
    }

    /**
     * Nobody ever proved they own this address, so whoever set the account up may
     * not be the person now signing in. Verifying it as it stands would bring their
     * password to life. Every way in that they chose goes; the owner has this
     * login, and can set a password through "forgot password".
     */
    private void discardUnprovenAccess(User user) {
        user.setPassword(unusablePassword());
        user.setPasswordHint(null);
        user.setTwoFactorEnabled(false);
        user.setTwoFactorSecret(null);
        user.setProvider(null);
        user.setProviderId(null);
        refreshTokenService.revokeAllSessions(user.getUserName());
        user.setVerified(true);
    }

    private User create(SocialIdentity identity) {
        User user = new User(freeUsername(identity.displayName()), emailFor(identity), unusablePassword());
        user.setProvider(identity.provider());
        user.setProviderId(identity.providerId());
        user.setVerified(true);
        user.getRoles().add(roleRepository.findByRoleName(AppRole.ROLE_USER).orElseThrow());
        return userRepository.save(user);
    }

    /**
     * GitHub lets people keep their address private, and an account needs one. The
     * stand-in is built from the id, which is never reissued. It used to be
     * {@code <login>@github.com}: a login somebody gives up can be taken by anyone,
     * and the match on email then handed them the previous owner's account.
     */
    private String emailFor(SocialIdentity identity) {
        if (identity.email() != null) {
            return identity.email();
        }
        if ("github".equals(identity.provider())) {
            return identity.providerId() + "@users.noreply.github.com";
        }
        throw new SocialLoginException(identity.provider() + " has not verified this email address");
    }

    /** Display names are neither unique nor short; usernames have to be both. */
    private String freeUsername(String displayName) {
        String base = displayName == null ? "user" : displayName.trim().replaceAll("\\s+", "_");
        String candidate = truncate(base, MAX_USERNAME);
        while (userRepository.existsByUserName(candidate)) {
            String suffix = "_" + ThreadLocalRandom.current().nextInt(100_000, 1_000_000);
            candidate = truncate(base, MAX_USERNAME - suffix.length()) + suffix;
        }
        return candidate;
    }

    private static String truncate(String value, int length) {
        return value.length() <= length ? value : value.substring(0, length);
    }

    private String unusablePassword() {
        return passwordEncoder.encode(UUID.randomUUID().toString());
    }
}
