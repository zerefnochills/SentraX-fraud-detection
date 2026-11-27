package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AppUserDAO;
import com.synapsecalyx.sentrax.dao.AppUserDAOImpl;
import com.synapsecalyx.sentrax.dao.AuditLogDAO;
import com.synapsecalyx.sentrax.dao.AuditLogDAOImpl;
import com.synapsecalyx.sentrax.model.AppUser;
import com.synapsecalyx.sentrax.util.PasswordUtil;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Lets authenticated analysts/admins rotate their own BCrypt password. */
@WebServlet("/account/password")
public class PasswordChangeServlet extends HttpServlet {

    private static final int MIN_PASSWORD_LENGTH = 8;

    private final AppUserDAO appUserDAO;
    private final AuditLogDAO auditLogDAO;

    public PasswordChangeServlet() {
        this(new AppUserDAOImpl(), new AuditLogDAOImpl());
    }

    public PasswordChangeServlet(AppUserDAO appUserDAO) {
        this(appUserDAO, new AuditLogDAOImpl());
    }

    public PasswordChangeServlet(AppUserDAO appUserDAO, AuditLogDAO auditLogDAO) {
        this.appUserDAO = appUserDAO;
        this.auditLogDAO = auditLogDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }
        req.getRequestDispatcher("/changePassword.jsp").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        AppUser current = (AppUser) req.getSession().getAttribute("currentUser");
        String currentPassword = req.getParameter("currentPassword");
        String newPassword = req.getParameter("newPassword");
        String confirmPassword = req.getParameter("confirmPassword");

        AppUser freshUser = appUserDAO.findById(current.getId()).orElse(current);
        if (!PasswordUtil.matches(currentPassword, freshUser.getPasswordHash())) {
            req.setAttribute("error", "Current password is incorrect.");
            req.getRequestDispatcher("/changePassword.jsp").forward(req, resp);
            return;
        }
        if (newPassword == null || newPassword.length() < MIN_PASSWORD_LENGTH) {
            req.setAttribute("error", "New password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
            req.getRequestDispatcher("/changePassword.jsp").forward(req, resp);
            return;
        }
        if (!newPassword.equals(confirmPassword)) {
            req.setAttribute("error", "New password and confirmation do not match.");
            req.getRequestDispatcher("/changePassword.jsp").forward(req, resp);
            return;
        }

        String updatedHash = PasswordUtil.hash(newPassword);
        appUserDAO.updatePasswordHash(freshUser.getId(), updatedHash);
        freshUser.setPasswordHash(updatedHash);
        req.getSession().setAttribute("currentUser", freshUser);
        ServletSupport.recordAudit(auditLogDAO, freshUser.getUsername(), "PASSWORD_CHANGED",
                freshUser.getUsername(), "User rotated password");
        req.setAttribute("success", "Password updated successfully.");
        req.getRequestDispatcher("/changePassword.jsp").forward(req, resp);
    }
}
