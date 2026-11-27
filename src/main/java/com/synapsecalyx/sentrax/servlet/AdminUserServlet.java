package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.dao.RuleConfigDAO;
import com.synapsecalyx.sentrax.dao.RuleConfigDAOImpl;
import com.synapsecalyx.sentrax.engine.RiskScoringEngine;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.model.Role;
import com.synapsecalyx.sentrax.model.RuleConfig;
import com.synapsecalyx.sentrax.rules.FraudRule;
import com.synapsecalyx.sentrax.util.PasswordUtil;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Administrator console for managing dashboard users, tuning fraud rule
 * weights/toggles, and reviewing the security audit trail. Restricted to {@link Role#ADMIN}.
 */
@WebServlet("/admin/users")
public class AdminUserServlet extends HttpServlet {

    private final AppUserDAO appUserDAO;
    private final RiskScoringEngine scoringEngine;
    private final RuleConfigDAO ruleConfigDAO;
    private final AuditLogDAO auditLogDAO;

    public AdminUserServlet() {
        this(new AppUserDAOImpl(), new RiskScoringEngine(), new RuleConfigDAOImpl(), new AuditLogDAOImpl());
    }

    public AdminUserServlet(AppUserDAO appUserDAO, RiskScoringEngine scoringEngine) {
        this(appUserDAO, scoringEngine, new RuleConfigDAOImpl(), new AuditLogDAOImpl());
    }

    public AdminUserServlet(AppUserDAO appUserDAO, RiskScoringEngine scoringEngine,
                            RuleConfigDAO ruleConfigDAO, AuditLogDAO auditLogDAO) {
        this.appUserDAO = appUserDAO;
        this.scoringEngine = scoringEngine;
        this.ruleConfigDAO = ruleConfigDAO;
        this.auditLogDAO = auditLogDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!requireAdmin(req, resp)) {
            return;
        }
        req.setAttribute("users", appUserDAO.findAll());
        req.setAttribute("rules", scoringEngine.getRules());
        Map<String, RuleConfig> ruleConfigs = ruleConfigDAO.findAllAsMap();
        req.setAttribute("ruleConfigs", ruleConfigs);
        req.setAttribute("auditLogs", auditLogDAO.findRecent(25));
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
            handleDeleteUser(req, resp, current);
            return;
        }

        if ("updateRule".equalsIgnoreCase(action)) {
            handleUpdateRule(req, resp, current);
            return;
        }

        handleCreateUser(req, resp, current);
    }

    private void handleDeleteUser(HttpServletRequest req, HttpServletResponse resp, AppUser current)
            throws ServletException, IOException {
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
        String deletedName = appUserDAO.findById(targetId).map(AppUser::getUsername).orElse("id:" + targetId);
        appUserDAO.deleteById(targetId);
        ServletSupport.recordAudit(auditLogDAO, current.getUsername(), "USER_DELETED", deletedName,
                "Removed dashboard account");
        resp.sendRedirect(req.getContextPath() + "/admin/users");
    }

    private void handleUpdateRule(HttpServletRequest req, HttpServletResponse resp, AppUser current)
            throws ServletException, IOException {
        String ruleName = trimOrEmpty(req.getParameter("ruleName"));
        Set<String> validRules = scoringEngine.getRules().stream()
                .map(FraudRule::getName)
                .collect(Collectors.toSet());
        if (!validRules.contains(ruleName)) {
            req.setAttribute("error", "Unknown fraud rule: " + ruleName);
            doGet(req, resp);
            return;
        }

        double weight;
        try {
            weight = Double.parseDouble(req.getParameter("weight"));
        } catch (NumberFormatException | NullPointerException ex) {
            req.setAttribute("error", "Rule weight must be a decimal between 0.0 and 1.0.");
            doGet(req, resp);
            return;
        }
        if (!Double.isFinite(weight) || weight < 0.0 || weight > 1.0) {
            req.setAttribute("error", "Rule weight must be between 0.0 and 1.0.");
            doGet(req, resp);
            return;
        }

        boolean enabled = "true".equalsIgnoreCase(req.getParameter("enabled"))
                || "on".equalsIgnoreCase(req.getParameter("enabled"));

        Double thresholdValue = null;
        String rawThreshold = trimOrEmpty(req.getParameter("thresholdValue"));
        if (!rawThreshold.isEmpty()) {
            try {
                thresholdValue = Double.parseDouble(rawThreshold);
                if (!Double.isFinite(thresholdValue) || thresholdValue < 0.0) {
                    req.setAttribute("error", "Threshold value must be a non-negative finite number.");
                    doGet(req, resp);
                    return;
                }
            } catch (NumberFormatException ex) {
                req.setAttribute("error", "Threshold value must be a valid number.");
                doGet(req, resp);
                return;
            }
        }

        Integer windowMinutes = null;
        String rawWindow = trimOrEmpty(req.getParameter("windowMinutes"));
        if (!rawWindow.isEmpty()) {
            try {
                windowMinutes = Integer.parseInt(rawWindow);
            } catch (NumberFormatException ex) {
                req.setAttribute("error", "Window / end-hour must be a valid integer.");
                doGet(req, resp);
                return;
            }
        }

        ruleConfigDAO.saveOrUpdate(new RuleConfig(
                ruleName, weight, enabled, thresholdValue, windowMinutes,
                current.getUsername(), LocalDateTime.now()));
        ServletSupport.recordAudit(auditLogDAO, current.getUsername(), "RULE_UPDATED", ruleName,
                String.format("weight=%.2f, enabled=%s, threshold=%s, window=%s",
                        weight, enabled, thresholdValue, windowMinutes));
        resp.sendRedirect(req.getContextPath() + "/admin/users");
    }

    private void handleCreateUser(HttpServletRequest req, HttpServletResponse resp, AppUser current)
            throws ServletException, IOException {
        String username = trimOrEmpty(req.getParameter("username"));
        String fullName = trimOrEmpty(req.getParameter("fullName"));
        String password = req.getParameter("password");
        Role role = ServletSupport.parseEnum(req.getParameter("role"), Role.class);

        if (username.isEmpty() || fullName.isEmpty() || role == null) {
            req.setAttribute("error", "Username, full name, and valid role are required.");
            doGet(req, resp);
            return;
        }
        if (username.length() > 50 || fullName.length() > 100) {
            req.setAttribute("error", "Username (max 50) or full name (max 100) exceeds maximum length.");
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
        ServletSupport.recordAudit(auditLogDAO, current.getUsername(), "USER_CREATED", username,
                "Role " + role.name());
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
