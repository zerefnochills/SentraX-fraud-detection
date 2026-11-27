package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.engine.RiskScoringEngine;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.util.PasswordUtil;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Administrator console for creating/removing dashboard users and inspecting
 * active fraud scoring rules and weights. Restricted to {@link Role#ADMIN}.
 */
@WebServlet("/admin/users")
public class AdminUserServlet extends HttpServlet {

    private final AppUserDAO appUserDAO;
    private final RiskScoringEngine scoringEngine;

    public AdminUserServlet() {
        this(new AppUserDAOImpl(), new RiskScoringEngine());
    }

    public AdminUserServlet(AppUserDAO appUserDAO, RiskScoringEngine scoringEngine) {
        this.appUserDAO = appUserDAO;
        this.scoringEngine = scoringEngine;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!requireAdmin(req, resp)) {
            return;
        }
        req.setAttribute("users", appUserDAO.findAll());
        req.setAttribute("rules", scoringEngine.getRules());
        req.getRequestDispatcher("/adminUsers.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!requireAdmin(req, resp)) {
            return;
        }

        String action = req.getParameter("action");
        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");

        if ("delete".equalsIgnoreCase(action)) {
            long targetId;
            try {
                targetId = Long.parseLong(req.getParameter("userId"));
            } catch (NumberFormatException ex) {
                resp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid user ID.");
                return;
            }
            if (targetId == current.getId()) {
                req.setAttribute("error", "You cannot delete your own active account.");
                doGet(req, resp);
                return;
            }
            appUserDAO.deleteById(targetId);
            resp.sendRedirect(req.getContextPath() + "/admin/users");
            return;
        }

        String username = trimOrEmpty(req.getParameter("username"));
        String fullName = trimOrEmpty(req.getParameter("fullName"));
        String password = req.getParameter("password");
        Role role = ServletSupport.parseEnum(req.getParameter("role"), Role.class);

        if (username.isEmpty() || fullName.isEmpty() || role == null) {
            req.setAttribute("error", "Username, full name, and valid role are required.");
            doGet(req, resp);
            return;
        }
        if (password == null || password.length() < 8) {
            req.setAttribute("error", "Password must be at least 8 characters.");
            doGet(req, resp);
            return;
        }
        if (appUserDAO.findByUsername(username).isPresent()) {
            req.setAttribute("error", "Username '" + username + "' already exists.");
            doGet(req, resp);
            return;
        }

        appUserDAO.save(new AppUser(0, username, PasswordUtil.hash(password), fullName, role));
        resp.sendRedirect(req.getContextPath() + "/admin/users");
    }

    private boolean requireAdmin(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return false;
        }
        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        if (current.getRole() != Role.ADMIN) {
            resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Administrator role required.");
            return false;
        }
        return true;
    }

    private String trimOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
