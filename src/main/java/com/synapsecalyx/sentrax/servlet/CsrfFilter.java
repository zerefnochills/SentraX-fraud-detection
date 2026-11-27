package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.util.CsrfUtil;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Set;

/**
 * Enforces synchronizer-token CSRF validation on all state-changing HTTP
 * requests and ensures a CSRF token is available to JSP views on safe requests.
 */
public class CsrfFilter implements Filter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    @Override
    public void init(FilterConfig filterConfig) {
        // No filter configuration needed.
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!(request instanceof HttpServletRequest) || !(response instanceof HttpServletResponse)) {
            chain.doFilter(request, response);
            return;
        }

        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;

        String method = req.getMethod() == null ? "GET" : req.getMethod().toUpperCase();
        String path = extractRelativePath(req);

        if (SAFE_METHODS.contains(method)) {
            if (!isStaticAsset(path)) {
                HttpSession session = req.getSession(true);
                req.setAttribute(CsrfUtil.TOKEN_PARAM, CsrfUtil.getOrCreateToken(session));
            }
            chain.doFilter(request, response);
            return;
        }

        if (!CsrfUtil.isValidToken(req)) {
            resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid or missing CSRF token.");
            return;
        }

        HttpSession session = req.getSession(false);
        if (session != null) {
            req.setAttribute(CsrfUtil.TOKEN_PARAM, CsrfUtil.getOrCreateToken(session));
        }
        chain.doFilter(request, response);
    }

    @Override
    public void destroy() {
        // No resources to release.
    }

    private String extractRelativePath(HttpServletRequest req) {
        String uri = req.getRequestURI();
        String contextPath = req.getContextPath();
        if (uri == null) {
            return "";
        }
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private boolean isStaticAsset(String path) {
        return path.startsWith("/css/")
                || path.startsWith("/js/")
                || path.endsWith(".css")
                || path.endsWith(".js")
                || path.endsWith(".ico");
    }
}
