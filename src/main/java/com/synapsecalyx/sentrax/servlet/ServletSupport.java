package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.CustomerDAO;
import com.synapsecalyx.sentrax.dao.CustomerDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.engine.FraudDetectionService;
import com.synapsecalyx.sentrax.model.Customer;

import javax.servlet.ServletContext;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Shared servlet helpers to keep controllers concise and avoid duplicate boilerplate. */
final class ServletSupport {

    private ServletSupport() {
    }

    static boolean requireLogin(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (req.getSession(false) == null || req.getSession().getAttribute("currentUser") == null) {
            resp.sendRedirect(req.getContextPath() + "/login");
            return false;
        }
        return true;
    }

    static FraudDetectionService resolveSharedService(ServletContext ctx, CustomerDAO customerDAO) {
        Object shared = ctx != null ? ctx.getAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE) : null;
        if (shared instanceof FraudDetectionService) {
            return (FraudDetectionService) shared;
        }
        return new FraudDetectionService(new TransactionDAOImpl(), customerDAO, new AlertDAOImpl());
    }

    static boolean isSharedService(ServletContext ctx, FraudDetectionService service) {
        return ctx != null && ctx.getAttribute(FraudDetectionService.CONTEXT_ATTRIBUTE) == service;
    }

    static Map<Long, Customer> loadCustomerMap(CustomerDAO customerDAO) {
        Map<Long, Customer> map = new HashMap<>();
        for (Customer c : customerDAO.findAll()) {
            map.put(c.getId(), c);
        }
        return map;
    }

    static <E extends Enum<E>> E parseEnum(String raw, Class<E> enumType) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    static int parsePositiveInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
