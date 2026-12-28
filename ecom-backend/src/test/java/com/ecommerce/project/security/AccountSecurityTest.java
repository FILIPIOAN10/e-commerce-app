package com.ecommerce.project.security;

import com.ecommerce.project.config.OAuth2LoginSuccessHandler;
import com.ecommerce.project.config.TestcontainersConfiguration;
import com.ecommerce.project.model.AppRole;
import com.ecommerce.project.model.User;
import com.ecommerce.project.repository.RoleRepository;
import com.ecommerce.project.repository.UserRepository;
import com.ecommerce.project.security.jwt.JwtUtils;
import com.ecommerce.project.security.redis.PasswordResetService;
import com.ecommerce.project.security.redis.RefreshTokenService;
import com.ecommerce.project.service.EmailService;
import com.jayway.jsonpath.JsonPath;
import com.warrenstrange.googleauth.GoogleAuthenticator;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Who ends up inside an account after a password reset, a 2FA change or a social
 * login. Runs the real security chain against Postgres and Redis: each of these
 * was a gap between two classes that were both correct on their own.
 */
@SpringBootTest(properties = "rate.limit.enabled=false")
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class AccountSecurityTest {

    private static final String PASSWORD = "oldPass123";
    private static final String NEW_PASSWORD = "brandNew456";
    private static final String ACCESS = "springBootEcom";
    private static final String REFRESH = "springBootEcomRefresh";

    @Autowired private WebApplicationContext context;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private PasswordEncoder encoder;
    @Autowired private RefreshTokenService refreshTokens;
    @Autowired private PasswordResetService resetTokens;
    @Autowired private JwtUtils jwtUtils;
    @Autowired private OAuth2LoginSuccessHandler oauthHandler;
    @MockitoBean private EmailService emailService;

    private final GoogleAuthenticator authenticator = new GoogleAuthenticator();
    /** At most 13 characters, so that a prefix still fits the 20 of a username. */
    private final String tag = Long.toUnsignedString(System.nanoTime(), 36);
    private TransactionTemplate tx;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(txManager);
        // data.sql inserts explicit ids, so the sequence has to catch up first.
        tx.execute(s -> entityManager.createNativeQuery(
                "SELECT setval(pg_get_serial_sequence('users','user_id'), "
                        + "(SELECT max(user_id) FROM users) + 1)").getSingleResult());
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        tx.executeWithoutResult(s -> {
            entityManager.createNativeQuery("DELETE FROM user_role WHERE user_id IN "
                            + "(SELECT user_id FROM users WHERE email LIKE :mine OR provider_id LIKE :mine)")
                    .setParameter("mine", "%" + tag + "%").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM users WHERE email LIKE :mine OR provider_id LIKE :mine")
                    .setParameter("mine", "%" + tag + "%").executeUpdate();
        });
    }

    @Nested
    @DisplayName("password reset and change")
    class Passwords {

        @Test
        @DisplayName("a reset signs out every device, access tokens included")
        void resetEndsEverySession() throws Exception {
            User user = account("reset", true);
            Cookie stolenRefresh = new Cookie(REFRESH, refreshTokens.createRefreshToken(user.getUserName()));
            Cookie stolenAccess = new Cookie(ACCESS, jwtUtils.generateTokenFromUsername(user.getUserName()));
            assertThat(profile(stolenAccess)).isEqualTo(200);
            nextSecond();

            assertThat(reset(resetTokens.generateResetToken(user.getEmail())).getStatus()).isEqualTo(200);

            assertThat(perform(post("/api/auth/refresh").cookie(stolenRefresh)).getStatus()).isEqualTo(401);
            assertThat(profile(stolenAccess)).isEqualTo(401);
            assertThat(signIn(user, PASSWORD).getStatus()).isEqualTo(401);
            MockHttpServletResponse fresh = signIn(user, NEW_PASSWORD);
            assertThat(fresh.getStatus()).isEqualTo(200);
            assertThat(profile(fresh.getCookie(ACCESS))).isEqualTo(200);
        }

        @Test
        @DisplayName("a 2FA challenge opened with the old password dies with it")
        void resetEndsAnOpenChallenge() throws Exception {
            User user = account("chal", true);
            String secret = turnOn2fa(user);
            String challenge = challengeFrom(signIn(user, PASSWORD));
            nextSecond();

            reset(resetTokens.generateResetToken(user.getEmail()));

            assertThat(answer(challenge, code(secret)).getStatus()).isEqualTo(401);
        }

        @Test
        @DisplayName("a reset link works once, and a broken one says nothing about why")
        void resetLinkIsSingleUse() throws Exception {
            User user = account("once", true);
            String link = resetTokens.generateResetToken(user.getEmail());

            assertThat(reset(link).getStatus()).isEqualTo(200);

            for (String bad : List.of(link, "not-a-token", jwtUtils.generateTokenFromUsername(user.getUserName()))) {
                MockHttpServletResponse response = reset(bad);
                assertThat(response.getStatus()).isEqualTo(400);
                assertThat(response.getContentAsString()).contains("Invalid or expired reset token");
            }
        }

        @Test
        @DisplayName("changing the password keeps this device and signs out the others")
        void changeKeepsOnlyThisDevice() throws Exception {
            User user = account("change", true);
            MockHttpServletResponse mine = signIn(user, PASSWORD);
            MockHttpServletResponse other = signIn(user, PASSWORD);
            nextSecond();

            MockHttpServletResponse changed = perform(post("/api/users/profile/change-password")
                    .cookie(mine.getCookie(ACCESS)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"));

            assertThat(changed.getStatus()).isEqualTo(200);
            assertThat(profile(other.getCookie(ACCESS))).isEqualTo(401);
            assertThat(perform(post("/api/auth/refresh").cookie(other.getCookie(REFRESH))).getStatus()).isEqualTo(401);
            assertThat(changed.getCookie(ACCESS)).isNotNull();
            assertThat(profile(changed.getCookie(ACCESS))).isEqualTo(200);
            assertThat(perform(post("/api/auth/refresh").cookie(changed.getCookie(REFRESH))).getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("a wrong current password changes nothing and signs nobody out")
        void failedChangeLeavesSessionsAlone() throws Exception {
            User user = account("nochg", true);
            MockHttpServletResponse mine = signIn(user, PASSWORD);

            MockHttpServletResponse changed = perform(post("/api/users/profile/change-password")
                    .cookie(mine.getCookie(ACCESS)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"currentPassword\":\"wrongPass1\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"));

            assertThat(changed.getStatus()).isEqualTo(400);
            assertThat(perform(post("/api/auth/refresh").cookie(mine.getCookie(REFRESH))).getStatus()).isEqualTo(200);
        }
    }

    @Nested
    @DisplayName("two-factor")
    class TwoFactor {

        @Test
        @DisplayName("a 2FA login can be refreshed like any other")
        void loginSetsTheRefreshCookie() throws Exception {
            User user = account("login", true);
            String secret = turnOn2fa(user);

            MockHttpServletResponse response = answer(challengeFrom(signIn(user, PASSWORD)), code(secret));

            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(profile(response.getCookie(ACCESS))).isEqualTo(200);
            assertThat(response.getCookie(REFRESH)).isNotNull();
            assertThat(perform(post("/api/auth/refresh").cookie(response.getCookie(REFRESH))).getStatus()).isEqualTo(200);
        }

        @Test
        @DisplayName("an open session alone cannot turn 2FA off")
        void disableNeedsTheCode() throws Exception {
            User user = account("off", true);
            String secret = turnOn2fa(user);

            assertThat(perform(authed(post("/api/auth/disable-2fa"), user)).getStatus()).isEqualTo(400);
            assertThat(disable(user, wrongCode(secret)).getStatus()).isEqualTo(400);
            assertThat(reload(user).isTwoFactorEnabled()).isTrue();

            assertThat(disable(user, code(secret)).getStatus()).isEqualTo(200);
            assertThat(reload(user).isTwoFactorEnabled()).isFalse();
            assertThat(reload(user).getTwoFactorSecret()).isNull();
        }

        @Test
        @DisplayName("guessing the code to turn 2FA off locks, and then even the right one is refused")
        void disableLocksAfterFiveWrongCodes() throws Exception {
            User user = account("guess", true);
            String secret = turnOn2fa(user);
            for (int i = 0; i < 5; i++) {
                assertThat(disable(user, wrongCode(secret)).getStatus()).isEqualTo(400);
            }

            assertThat(disable(user, code(secret)).getStatus()).isEqualTo(429);
            assertThat(reload(user).isTwoFactorEnabled()).isTrue();
        }

        @Test
        @DisplayName("setting 2FA up again cannot replace an authenticator that is in use")
        void enrolCannotReplaceAnActiveSecret() throws Exception {
            User user = account("enrol", true);
            String secret = turnOn2fa(user);

            assertThat(perform(authed(post("/api/auth/enable-2fa"), user)).getStatus()).isEqualTo(400);

            assertThat(reload(user).getTwoFactorSecret()).isEqualTo(secret);
            // And the set-up endpoint does not confirm guesses about it either.
            assertThat(confirm(user, code(secret)).getStatus()).isEqualTo(400);
        }

        @Test
        @DisplayName("the first set-up still works, and confirming before starting is a 400")
        void firstEnrolment() throws Exception {
            User user = account("first", true);
            assertThat(confirm(user, 123456).getStatus()).isEqualTo(400);

            assertThat(perform(authed(post("/api/auth/enable-2fa"), user)).getStatus()).isEqualTo(200);
            assertThat(reload(user).isTwoFactorEnabled()).isFalse();
            assertThat(confirm(user, code(reload(user).getTwoFactorSecret())).getStatus()).isEqualTo(200);

            assertThat(reload(user).isTwoFactorEnabled()).isTrue();
        }
    }

    @Nested
    @DisplayName("social login")
    class SocialLogin {

        @Test
        @DisplayName("an account someone else registered on my address is mine after I prove the address")
        void unprovenPasswordDies() throws Exception {
            User squatted = account("squat", false);
            assertThat(signIn(squatted, PASSWORD).getStatus()).isEqualTo(403);

            MockHttpServletResponse mine = google(squatted.getEmail(), "sub-" + tag, true);

            assertThat(profile(mine.getCookie(ACCESS))).isEqualTo(200);
            assertThat(signIn(squatted, PASSWORD).getStatus()).isEqualTo(401);
            assertThat(reload(squatted).isVerified()).isTrue();
        }

        @Test
        @DisplayName("moving my account onto someone's address does not let me wait inside it")
        void changedEmailIsUnprovenAgain() throws Exception {
            User attacker = account("moved", true);
            attacker.setProvider("github");
            attacker.setProviderId("gh-" + tag);
            users.save(attacker);
            turnOn2fa(attacker);
            Cookie session = new Cookie(ACCESS, jwtUtils.generateTokenFromUsername(attacker.getUserName()));
            Cookie refresh = new Cookie(REFRESH, refreshTokens.createRefreshToken(attacker.getUserName()));
            String victimEmail = "victim-" + tag + "@example.com";

            assertThat(perform(put("/api/users/profile").cookie(session).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + victimEmail + "\"}"))
                    .getStatus()).isEqualTo(200);
            assertThat(reload(attacker).isVerified()).isFalse();
            verify(emailService).sendVerificationEmail(eq(victimEmail), anyString());
            // Signing in with their own GitHub must not vouch for the new address.
            github("gh-" + tag, "someone", null);
            assertThat(reload(attacker).isVerified()).isFalse();
            nextSecond();

            MockHttpServletResponse victim = google(victimEmail, "sub-" + tag, true);

            assertThat(profile(victim.getCookie(ACCESS))).isEqualTo(200);
            assertThat(profile(session)).isEqualTo(401);
            assertThat(perform(post("/api/auth/refresh").cookie(refresh)).getStatus()).isEqualTo(401);
            assertThat(signIn(attacker, PASSWORD).getStatus()).isEqualTo(401);
            assertThat(reload(attacker).isTwoFactorEnabled()).isFalse();
            assertThat(reload(attacker).getProvider()).isEqualTo("google");
            assertThat(reload(attacker).getProviderId()).isEqualTo("sub-" + tag);
        }

        @Test
        @DisplayName("a verified account keeps its password and is linked to the provider")
        void verifiedAccountIsLinked() throws Exception {
            User user = account("link", true);

            assertThat(google(user.getEmail(), "sub-" + tag, true).getCookie(ACCESS)).isNotNull();

            assertThat(signIn(user, PASSWORD).getStatus()).isEqualTo(200);
            assertThat(reload(user).getProviderId()).isEqualTo("sub-" + tag);
        }

        @Test
        @DisplayName("an address the provider has not verified opens nothing")
        void unverifiedProviderEmailIsRefused() throws Exception {
            User user = account("unver", true);

            for (Boolean verified : new Boolean[]{false, null}) {
                MockHttpServletResponse response = google(user.getEmail(), "sub-" + tag, verified);
                assertThat(response.getCookie(ACCESS)).isNull();
                assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/en/login?error=oauth2");
            }
            assertThat(reload(user).getProviderId()).isNull();
        }

        @Test
        @DisplayName("2FA is asked for on a social login too")
        void socialLoginHonours2fa() throws Exception {
            User user = account("s2fa", true);
            String secret = turnOn2fa(user);

            MockHttpServletResponse response = google(user.getEmail(), "sub-" + tag, true);

            assertThat(response.getHeaders("Set-Cookie")).isEmpty();
            String prefix = "http://localhost:5173/en/oauth2/redirect#challenge=";
            assertThat(response.getRedirectedUrl()).startsWith(prefix);
            String challenge = response.getRedirectedUrl().substring(prefix.length());
            assertThat(profile(new Cookie(ACCESS, challenge))).isEqualTo(401);
            assertThat(answer(challenge, code(secret)).getCookie(REFRESH)).isNotNull();
        }

        @Test
        @DisplayName("an id is only unique within its provider")
        void providerIdsDoNotCrossOver() throws Exception {
            User githubUser = account("ghid", true);
            githubUser.setProvider("github");
            githubUser.setProviderId("42-" + tag);
            users.save(githubUser);

            MockHttpServletResponse response = google("other-" + tag + "@example.com", "42-" + tag, true);

            assertThat(whoami(response)).isNotEqualTo(githubUser.getUserName());
        }

        @Test
        @DisplayName("a GitHub login name somebody gave up does not carry their account with it")
        void recycledGithubNameIsANewAccount() throws Exception {
            // Accounts with a private address used to be stored as <login>@github.com.
            String login = "bob" + tag;
            User bob = account("bob", true);
            bob.setEmail(login + "@github.com");
            bob.setProvider("github");
            bob.setProviderId("1-" + tag);
            users.save(bob);

            assertThat(whoami(github("1-" + tag, "renamed", null))).isEqualTo(bob.getUserName());
            assertThat(whoami(github("2-" + tag, login, null))).isNotEqualTo(bob.getUserName());
        }

        @Test
        @DisplayName("two people with the same long name both get an account")
        void sameNameTwice() throws Exception {
            MockHttpServletResponse one = google("one-" + tag + "@example.com", "one-" + tag, true);
            MockHttpServletResponse two = google("two-" + tag + "@example.com", "two-" + tag, true);

            assertThat(whoami(one)).isNotEmpty().hasSizeLessThanOrEqualTo(20);
            assertThat(whoami(two)).isNotEmpty().isNotEqualTo(whoami(one));
        }

        @Test
        @DisplayName("the redirect page finds a session and can read who it is")
        void redirectLandsOnThePageWithASession() throws Exception {
            MockHttpServletResponse response = google("new-" + tag + "@example.com", "new-" + tag, true);

            assertThat(response.getRedirectedUrl()).isEqualTo("http://localhost:5173/en/oauth2/redirect");
            MockHttpServletResponse me = perform(get("/api/auth/user").cookie(response.getCookie(ACCESS)));
            assertThat(me.getStatus()).isEqualTo(200);
            assertThat(JsonPath.<String>read(me.getContentAsString(), "$.email")).isEqualTo("new-" + tag + "@example.com");
            assertThat(perform(get("/api/auth/user")).getStatus()).isEqualTo(401);
        }
    }

    private User account(String prefix, boolean verified) {
        User user = new User(prefix + tag, prefix + "-" + tag + "@example.com", encoder.encode(PASSWORD));
        user.setVerified(verified);
        user.getRoles().add(roles.findByRoleName(AppRole.ROLE_USER).orElseThrow());
        return users.save(user);
    }

    private User reload(User user) {
        return users.findById(user.getUserId()).orElseThrow();
    }

    private String turnOn2fa(User user) {
        User stored = reload(user);
        stored.setTwoFactorSecret(authenticator.createCredentials().getKey());
        stored.setTwoFactorEnabled(true);
        users.save(stored);
        return stored.getTwoFactorSecret();
    }

    private int code(String secret) {
        return authenticator.getTotpPassword(secret);
    }

    /** Wrong now and in the neighbouring windows the authenticator also accepts. */
    private int wrongCode(String secret) {
        int candidate = 100000;
        while (authenticator.authorize(secret, candidate)) {
            candidate++;
        }
        return candidate;
    }

    /** JWTs carry whole seconds: a token is only "older" once the second has turned. */
    private static void nextSecond() throws InterruptedException {
        Thread.sleep(1000 - System.currentTimeMillis() % 1000 + 5);
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder request, User user) {
        return request.with(csrf())
                .cookie(new Cookie(ACCESS, jwtUtils.generateTokenFromUsername(user.getUserName())));
    }

    private int profile(Cookie access) throws Exception {
        return perform(get("/api/users/profile").cookie(access)).getStatus();
    }

    private String whoami(MockHttpServletResponse login) throws Exception {
        assertThat(login.getCookie(ACCESS)).isNotNull();
        return perform(get("/api/auth/username").cookie(login.getCookie(ACCESS))).getContentAsString();
    }

    private MockHttpServletResponse signIn(User user, String password) throws Exception {
        return perform(post("/api/auth/signin").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user.getUserName() + "\",\"password\":\"" + password + "\"}"));
    }

    private MockHttpServletResponse reset(String token) throws Exception {
        return perform(post("/api/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"" + token + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"));
    }

    private static String challengeFrom(MockHttpServletResponse signIn) throws Exception {
        return JsonPath.read(signIn.getContentAsString(), "$.temp2FAToken");
    }

    private MockHttpServletResponse answer(String challenge, int code) throws Exception {
        return perform(post("/api/auth/public/verify-2fa-login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jwtToken\":\"" + challenge + "\",\"code\":" + code + "}"));
    }

    private MockHttpServletResponse disable(User user, int code) throws Exception {
        return perform(authed(post("/api/auth/disable-2fa"), user)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":" + code + "}"));
    }

    private MockHttpServletResponse confirm(User user, int code) throws Exception {
        return perform(authed(post("/api/auth/verify-2fa"), user).param("code", String.valueOf(code)));
    }

    private MockHttpServletResponse google(String email, String sub, Boolean emailVerified) throws Exception {
        Map<String, Object> attributes = new HashMap<>(
                Map.of("sub", sub, "email", email, "name", "Alexandru Constantin Popescu"));
        if (emailVerified != null) {
            attributes.put("email_verified", emailVerified);
        }
        return socialLogin("google", "sub", attributes);
    }

    /** GitHub sends no address at all when the user keeps it private. */
    private MockHttpServletResponse github(String id, String login, String email) throws Exception {
        Map<String, Object> attributes = new HashMap<>(Map.of("id", id, "login", login));
        attributes.put("email", email);
        return socialLogin("github", "id", attributes);
    }

    private MockHttpServletResponse socialLogin(String provider, String idKey, Map<String, Object> attributes)
            throws Exception {
        var authorities = List.of(new SimpleGrantedAuthority("OAUTH2_USER"));
        var principal = new DefaultOAuth2User(authorities, attributes, idKey);
        MockHttpServletResponse response = new MockHttpServletResponse();
        oauthHandler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                new OAuth2AuthenticationToken(principal, authorities, provider));
        return response;
    }
}
