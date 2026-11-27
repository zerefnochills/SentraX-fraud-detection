package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.engine.RiskScoringEngine;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ContextState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.RequestState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ResponseState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.SessionState;
import com.synapsecalyx.sentrax.testsupport.TestDatabaseSupport;
import com.synapsecalyx.sentrax.util.CsrfUtil;
import com.synapsecalyx.sentrax.util.LoginRateLimiter;
import com.synapsecalyx.sentrax.util.PasswordUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.FilterChain;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.synapsecalyx.sentrax.testsupport.ServletTestSupport.dispatchThroughFilter;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SecurityAndAuthFilterIntegrationTest {

    private AppUserDAO appUserDAO;
    private ServletContext servletContext;
    private SecurityHeadersFilter headersFilter;
    private AuthFilter authFilter;
    private CsrfFilter csrfFilter;

    @Before
    public void setUp() {
        TestDatabaseSupport.initPoolAndSchema();
        appUserDAO = new AppUserDAOImpl();
        servletContext = new ContextState().asServletContext();
        headersFilter = new SecurityHeadersFilter();
        authFilter = new AuthFilter();
        csrfFilter = new CsrfFilter();
    }

    @After
    public void tearDown() {
        DBConnection.shutdown();
    }

    @Test
    public void securityHeadersFilterAddsStrictCspAndHardeningHeaders() throws Exception {
        RequestState req = new RequestState("GET", "/login", new SessionState(), servletContext);
        ResponseState resp = new ResponseState();
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        FilterChain chain = (r, s) -> chainCalled.set(true);

        headersFilter.doFilter(req.asHttpServletRequest(), resp.asHttpServletResponse(), chain);

        assertTrue(chainCalled.get());
        assertEquals("nosniff", resp.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", resp.getHeader("X-Frame-Options"));
        assertEquals("strict-origin-when-cross-origin", resp.getHeader("Referrer-Policy"));
        assertNotNull(resp.getHeader("Content-Security-Policy"));
        assertTrue(resp.getHeader("Content-Security-Policy").contains("script-src 'self'"));
    }

    @Test
    public void authFilterEnforcesAuthenticationAndAdminRoleBoundaries() throws Exception {
        // Public static asset passes without session.
        RequestState staticReq = new RequestState("GET", "/js/app.js", null, servletContext);
        ResponseState staticResp = new ResponseState();
        AtomicBoolean staticAllowed = new AtomicBoolean(false);
        authFilter.doFilter(staticReq.asHttpServletRequest(), staticResp.asHttpServletResponse(),
                (r, s) -> staticAllowed.set(true));
        assertTrue(staticAllowed.get());

        // Unauthenticated protected route redirects to /login.
        RequestState unauthReq = new RequestState("GET", "/customers", null, servletContext);
        ResponseState unauthResp = new ResponseState();
        authFilter.doFilter(unauthReq.asHttpServletRequest(), unauthResp.asHttpServletResponse(), (r, s) -> { });
        assertEquals("/sentrax/login", unauthResp.getRedirectLocation());

        // ANALYST cannot access /admin/users -> 403 Forbidden.
        SessionState analystSession = new SessionState();
        AppUser analyst = appUserDAO.save(new AppUser(0, "analyst1",
                PasswordUtil.hash("Pass1234!", 10), "Analyst One", Role.ANALYST));
        analystSession.getAttributes().put("currentUser", analyst);

        RequestState analystAdminReq = new RequestState("GET", "/admin/users", analystSession, servletContext);
        ResponseState analystAdminResp = new ResponseState();
        authFilter.doFilter(analystAdminReq.asHttpServletRequest(), analystAdminResp.asHttpServletResponse(), (r, s) -> { });
        assertEquals(HttpServletResponse.SC_FORBIDDEN, analystAdminResp.getStatus());

        // ADMIN can access /admin/users.
        SessionState adminSession = new SessionState();
        AppUser admin = appUserDAO.save(new AppUser(0, "admin1",
                PasswordUtil.hash("Pass1234!", 10), "Admin One", Role.ADMIN));
        adminSession.getAttributes().put("currentUser", admin);

        AdminUserServlet adminServlet = new AdminUserServlet(appUserDAO, new RiskScoringEngine());
        RequestState adminReq = new RequestState("GET", "/admin/users", adminSession, servletContext);
        ResponseState adminResp = new ResponseState();
        authFilter.doFilter(adminReq.asHttpServletRequest(), adminResp.asHttpServletResponse(),
                (r, s) -> adminServlet.service(r, s));
        assertEquals("/adminUsers.jsp", adminReq.getForwardedPath());
    }

    @Test
    public void loginRateLimiterLocksOutAfterRepeatedFailuresAndRecoversAfterExpiry() throws Exception {
        AppUser user = appUserDAO.save(new AppUser(0, "lockeduser",
                PasswordUtil.hash("CorrectPass1", 10), "Locked User", Role.ANALYST));
        MutableClock clock = new MutableClock(Instant.parse("2026-11-27T10:00:00Z"));
        LoginRateLimiter limiter = new LoginRateLimiter(3, Duration.ofMinutes(5), clock);
        LoginServlet loginServlet = new LoginServlet(appUserDAO, limiter);

        SessionState session = new SessionState();
        String csrf = CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));

        for (int i = 0; i < 3; i++) {
            RequestState bad = new RequestState("POST", "/login", session, servletContext)
                    .param(CsrfUtil.TOKEN_PARAM, csrf)
                    .param("username", user.getUsername())
                    .param("password", "wrong");
            dispatchThroughFilter(csrfFilter, loginServlet, bad, new ResponseState());
            assertNull(session.getAttributes().get("currentUser"));
        }

        // 4th attempt even with right password is blocked while locked out.
        RequestState blocked = new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("username", user.getUsername())
                .param("password", "CorrectPass1");
        dispatchThroughFilter(csrfFilter, loginServlet, blocked, new ResponseState());
        assertNull(session.getAttributes().get("currentUser"));
        assertTrue(String.valueOf(blocked.getAttribute("error")).contains("Too many"));

        // Advance clock past lockout -> login succeeds.
        clock.advance(Duration.ofMinutes(6));
        RequestState recovered = new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("username", user.getUsername())
                .param("password", "CorrectPass1");
        ResponseState recoveredResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, recovered, recoveredResp);
        assertEquals("/sentrax/dashboard", recoveredResp.getRedirectLocation());
        assertNotNull(session.getAttributes().get("currentUser"));
    }

    @Test
    public void passwordChangeServletVerifiesCurrentAndRotatesBCryptHash() throws Exception {
        AppUser user = appUserDAO.save(new AppUser(0, "pwuser",
                PasswordUtil.hash("OldPass123", 10), "PW User", Role.ANALYST));
        SessionState session = new SessionState();
        session.getAttributes().put("currentUser", user);
        String csrf = CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));

        PasswordChangeServlet servlet = new PasswordChangeServlet(appUserDAO);

        // Wrong current password rejected.
        RequestState wrongCurrent = new RequestState("POST", "/account/password", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("currentPassword", "WrongPass")
                .param("newPassword", "NewPass1234")
                .param("confirmPassword", "NewPass1234");
        dispatchThroughFilter(csrfFilter, servlet, wrongCurrent, new ResponseState());
        assertNotNull(wrongCurrent.getAttribute("error"));

        // Valid update rotates hash in DB.
        RequestState valid = new RequestState("POST", "/account/password", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("currentPassword", "OldPass123")
                .param("newPassword", "NewPass1234")
                .param("confirmPassword", "NewPass1234");
        dispatchThroughFilter(csrfFilter, servlet, valid, new ResponseState());
        assertNotNull(valid.getAttribute("success"));

        AppUser reloaded = appUserDAO.findById(user.getId()).orElseThrow();
        assertFalse(PasswordUtil.matches("OldPass123", reloaded.getPasswordHash()));
        assertTrue(PasswordUtil.matches("NewPass1234", reloaded.getPasswordHash()));
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void advance(Duration d) {
            this.current = this.current.plus(d);
        }

        @Override
        public ZoneId getZone() { return ZoneId.of("UTC"); }

        @Override
        public Clock withZone(ZoneId zone) { return this; }

        @Override
        public Instant instant() { return current; }
    }
}
