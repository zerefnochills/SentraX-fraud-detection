package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.util.CsrfUtil;
import com.synapsecalyx.sentrax.util.LoginRateLimiter;
import com.synapsecalyx.sentrax.util.PasswordUtil;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Optional;

@WebServlet("/login")
public class LoginServlet extends HttpServlet {

    private final AppUserDAO appUserDAO;
    private final LoginRateLimiter rateLimiter;

    public LoginServlet() {
        this(new AppUserDAOImpl(), new LoginRateLimiter());
    }

    public LoginServlet(AppUserDAO appUserDAO) {
        this(appUserDAO, new LoginRateLimiter());
    }

    public LoginServlet(AppUserDAO appUserDAO, LoginRateLimiter rateLimiter) {
        this.appUserDAO = appUserDAO;
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.getRequestDispatcher("/login.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        String rawUsername = req.getParameter("username");
        String username = rawUsername == null ? "" : rawUsername.trim();
        String password = req.getParameter("password");
        String rateKey = buildRateKey(req, username);

        if (rateLimiter.isBlocked(rateKey)) {
            req.setAttribute("error", "Too many failed login attempts. Please wait a few minutes and try again.");
            req.getRequestDispatcher("/login.jsp").forward(req, resp);
            return;
        }

        Optional<AppUser> userOpt = username.isEmpty()
                ? Optional.empty()
                : appUserDAO.findByUsername(username);

        if (userOpt.isPresent() && PasswordUtil.matches(password, userOpt.get().getPasswordHash())) {
            rateLimiter.recordSuccess(rateKey);
            HttpSession session = req.getSession(true);
            req.changeSessionId();
            session.setAttribute("currentUser", userOpt.get());
            session.setMaxInactiveInterval(30 * 60);
            CsrfUtil.rotateToken(session);
            resp.sendRedirect(req.getContextPath() + "/dashboard");
        } else {
            rateLimiter.recordFailure(rateKey);
            req.setAttribute("error", "Invalid username or password.");
            req.getRequestDispatcher("/login.jsp").forward(req, resp);
        }
    }

    private String buildRateKey(HttpServletRequest req, String username) {
        String addr = req.getRemoteAddr();
        return (addr == null ? "local" : addr) + ":" + username.toLowerCase();
    }
}
