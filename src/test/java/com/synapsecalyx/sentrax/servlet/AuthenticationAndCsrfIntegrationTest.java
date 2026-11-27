package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.db.DBConnection;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.model.Alert;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Customer;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ContextState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.RequestState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.ResponseState;
import com.synapsecalyx.sentrax.testsupport.ServletTestSupport.SessionState;
import com.synapsecalyx.sentrax.testsupport.TestDatabaseSupport;
import com.synapsecalyx.sentrax.util.CsrfUtil;
import com.synapsecalyx.sentrax.util.PasswordUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.synapsecalyx.sentrax.testsupport.ServletTestSupport.dispatchThroughFilter;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AuthenticationAndCsrfIntegrationTest {

    private AppUserDAO appUserDAO;
    private CustomerDAO customerDAO;
    private TransactionDAO transactionDAO;
    private AlertDAO alertDAO;
    private FraudDetectionService fraudService;

    private CsrfFilter csrfFilter;
    private LoginServlet loginServlet;
    private LogoutServlet logoutServlet;
    private DashboardServlet dashboardServlet;
    private TransactionServlet transactionServlet;
    private AlertServlet alertServlet;

    private ContextState contextState;
    private ServletContext servletContext;

    @Before
    public void setUp() throws Exception {
        TestDatabaseSupport.initPoolAndSchema();
        appUserDAO = new AppUserDAOImpl();
        customerDAO = new CustomerDAOImpl();
        transactionDAO = new TransactionDAOImpl();
        alertDAO = new AlertDAOImpl();
        fraudService = new FraudDetectionService(transactionDAO, customerDAO, alertDAO);

        appUserDAO.save(new AppUser(0, "analyst", PasswordUtil.hash("analyst123", 10), "Deepak (Analyst)", Role.ANALYST));

        contextState = new ContextState();
        servletContext = contextState.asServletContext();
        servletContext.setAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE, fraudService);

        csrfFilter = new CsrfFilter();
        loginServlet = new LoginServlet(appUserDAO);
        logoutServlet = new LogoutServlet();
        dashboardServlet = new DashboardServlet();
        transactionServlet = new TransactionServlet();
        transactionServlet.init(contextState.asServletConfig("TransactionServlet"));
        alertServlet = new AlertServlet(alertDAO);
    }

    @After
    public void tearDown() {
        fraudService.shutdown(5, TimeUnit.SECONDS);
        DBConnection.shutdown();
    }

    @Test
    public void loginFlowValidatesCsrfAndBCryptAndRotatesSessionAndToken() throws Exception {
        SessionState session = new SessionState();
        String initialSessionId = session.getId();

        // 1. GET /login issues a CSRF token in session and request attribute.
        RequestState getLogin = new RequestState("GET", "/login", session, servletContext);
        ResponseState getLoginResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, getLogin, getLoginResp);

        assertEquals("/login.jsp", getLogin.getForwardedPath());
        String csrfToken = (String) getLogin.getAttribute(CsrfUtil.TOKEN_PARAM);
        assertNotNull(csrfToken);
        assertEquals(csrfToken, session.getAttributes().get(CsrfUtil.SESSION_ATTR));

        // 2. POST /login without CSRF token is rejected with 403 Forbidden.
        RequestState missingCsrfLogin = new RequestState("POST", "/login", session, servletContext)
                .param("username", "analyst")
                .param("password", "analyst123");
        ResponseState missingCsrfResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, missingCsrfLogin, missingCsrfResp);

        assertEquals(HttpServletResponse.SC_FORBIDDEN, missingCsrfResp.getStatus());
        assertNull(session.getAttributes().get("currentUser"));

        // 3. POST /login with invalid CSRF token is rejected with 403 Forbidden.
        RequestState badCsrfLogin = new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, "tampered-token")
                .param("username", "analyst")
                .param("password", "analyst123");
        ResponseState badCsrfResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, badCsrfLogin, badCsrfResp);

        assertEquals(HttpServletResponse.SC_FORBIDDEN, badCsrfResp.getStatus());
        assertNull(session.getAttributes().get("currentUser"));

        // 4. POST /login with valid CSRF but wrong password stays unauthenticated.
        RequestState wrongPassLogin = new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrfToken)
                .param("username", "analyst")
                .param("password", "wrongpass");
        ResponseState wrongPassResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, wrongPassLogin, wrongPassResp);

        assertEquals("/login.jsp", wrongPassLogin.getForwardedPath());
        assertNotNull(wrongPassLogin.getAttribute("error"));
        assertNull(session.getAttributes().get("currentUser"));

        // 5. POST /login with valid CSRF and valid BCrypt credentials succeeds,
        //    regenerates session ID, and rotates CSRF token.
        RequestState validLogin = new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrfToken)
                .param("username", "analyst")
                .param("password", "analyst123");
        ResponseState validResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, validLogin, validResp);

        assertEquals("/sentrax/dashboard", validResp.getRedirectLocation());
        AppUser loggedIn = (AppUser) session.getAttributes().get("currentUser");
        assertNotNull(loggedIn);
        assertEquals("analyst", loggedIn.getUsername());
        assertNotEquals("Session ID must be regenerated on login", initialSessionId, session.getId());
        String rotatedCsrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);
        assertNotNull(rotatedCsrf);
        assertNotEquals("CSRF token must rotate on login", csrfToken, rotatedCsrf);
    }

    @Test
    public void protectedEndpointsRequireAuthenticationAndCsrfAndLogoutIsPostOnly() throws Exception {
        // Unauthenticated GET /dashboard redirects to /login.
        SessionState unauthSession = new SessionState();
        RequestState unauthDash = new RequestState("GET", "/dashboard", unauthSession, servletContext);
        ResponseState unauthDashResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, dashboardServlet, unauthDash, unauthDashResp);
        assertEquals("/sentrax/login", unauthDashResp.getRedirectLocation());

        // Authenticate via LoginServlet.
        SessionState session = authenticateAsAnalyst();
        String csrf = (String) session.getAttributes().get(CsrfUtil.SESSION_ATTR);

        Customer customer = customerDAO.save(new Customer(0, "Ravi Kumar", "ravi@example.com", "Noida", "DEV-1001"));

        // POST /transaction/new without CSRF -> 403.
        RequestState noCsrfTxn = new RequestState("POST", "/transaction/new", session, servletContext)
                .param("customerId", String.valueOf(customer.getId()))
                .param("amount", "95000")
                .param("currency", "INR")
                .param("merchant", "Unknown")
                .param("location", "London")
                .param("deviceId", "DEV-999");
        ResponseState noCsrfTxnResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, transactionServlet, noCsrfTxn, noCsrfTxnResp);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, noCsrfTxnResp.getStatus());
        assertEquals(0, TestDatabaseSupport.countRows("transaction"));

        // POST /transaction/new with valid CSRF -> scored and persisted.
        RequestState validTxn = new RequestState("POST", "/transaction/new", session, servletContext)
                .header(CsrfUtil.TOKEN_HEADER, csrf)
                .param("customerId", String.valueOf(customer.getId()))
                .param("amount", "500")
                .param("currency", "INR")
                .param("merchant", "Local Store")
                .param("location", "Noida")
                .param("deviceId", "DEV-1001");
        ResponseState validTxnResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, transactionServlet, validTxn, validTxnResp);
        assertEquals("/transactionResult.jsp", validTxn.getForwardedPath());
        assertEquals(1, TestDatabaseSupport.countRows("transaction"));

        // Seed an unresolved alert and test POST /alerts with and without CSRF.
        Transaction savedTxn = transactionDAO.findAll().get(0);
        Alert alert = alertDAO.save(new Alert(savedTxn.getId(), "Location Mismatch", "Test alert"));

        RequestState badAlertPost = new RequestState("POST", "/alerts", session, servletContext)
                .param("alertId", String.valueOf(alert.getId()));
        ResponseState badAlertResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, alertServlet, badAlertPost, badAlertResp);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, badAlertResp.getStatus());
        assertFalse(alertDAO.findById(alert.getId()).orElseThrow().isResolved());

        RequestState validAlertPost = new RequestState("POST", "/alerts", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf)
                .param("alertId", String.valueOf(alert.getId()));
        ResponseState validAlertResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, alertServlet, validAlertPost, validAlertResp);
        assertEquals("/sentrax/alerts", validAlertResp.getRedirectLocation());

        Alert resolved = alertDAO.findById(alert.getId()).orElseThrow();
        assertTrue(resolved.isResolved());
        assertEquals("analyst", resolved.getResolvedBy());

        // GET /logout must NOT log the user out (protects against logout CSRF).
        RequestState getLogout = new RequestState("GET", "/logout", session, servletContext);
        ResponseState getLogoutResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, logoutServlet, getLogout, getLogoutResp);
        assertEquals(HttpServletResponse.SC_METHOD_NOT_ALLOWED, getLogoutResp.getStatus());
        assertFalse(session.isInvalidated());

        // POST /logout without CSRF -> 403.
        RequestState badLogout = new RequestState("POST", "/logout", session, servletContext);
        ResponseState badLogoutResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, logoutServlet, badLogout, badLogoutResp);
        assertEquals(HttpServletResponse.SC_FORBIDDEN, badLogoutResp.getStatus());
        assertFalse(session.isInvalidated());

        // POST /logout with valid CSRF -> invalidates session and redirects to /login.
        RequestState validLogout = new RequestState("POST", "/logout", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, csrf);
        ResponseState validLogoutResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, logoutServlet, validLogout, validLogoutResp);
        assertEquals("/sentrax/login", validLogoutResp.getRedirectLocation());
        assertTrue(session.isInvalidated());
    }

    private SessionState authenticateAsAnalyst() throws Exception {
        SessionState session = new SessionState();
        String token = CsrfUtil.getOrCreateToken(session.asHttpSession(servletContext));
        RequestState loginReq = new RequestState("POST", "/login", session, servletContext)
                .param(CsrfUtil.TOKEN_PARAM, token)
                .param("username", "analyst")
                .param("password", "analyst123");
        ResponseState loginResp = new ResponseState();
        dispatchThroughFilter(csrfFilter, loginServlet, loginReq, loginResp);
        assertEquals("/sentrax/dashboard", loginResp.getRedirectLocation());
        return session;
    }
}
