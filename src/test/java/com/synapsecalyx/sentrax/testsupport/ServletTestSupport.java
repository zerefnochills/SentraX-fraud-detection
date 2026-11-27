package com.synapsecalyx.sentrax.testsupport;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Lightweight Servlet 4.0 test doubles built with {@link Proxy} so servlets,
 * filters, and listeners can be exercised end-to-end without container overhead.
 */
public final class ServletTestSupport {

    private ServletTestSupport() {
    }

    public static final class SessionState {
        private String id = UUID.randomUUID().toString();
        private final Map<String, Object> attributes = new HashMap<>();
        private boolean invalidated;
        private int maxInactiveInterval = 1800;

        public String getId() { return id; }
        public boolean isInvalidated() { return invalidated; }
        public Map<String, Object> getAttributes() { return attributes; }

        public String rotateId() {
            this.id = UUID.randomUUID().toString();
            return this.id;
        }

        public HttpSession asHttpSession(ServletContext context) {
            return (HttpSession) Proxy.newProxyInstance(
                    ServletTestSupport.class.getClassLoader(),
                    new Class<?>[]{HttpSession.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getId":
                                return id;
                            case "getAttribute":
                                return attributes.get(args[0]);
                            case "setAttribute":
                                attributes.put((String) args[0], args[1]);
                                return null;
                            case "removeAttribute":
                                attributes.remove(args[0]);
                                return null;
                            case "getAttributeNames":
                                return Collections.enumeration(attributes.keySet());
                            case "invalidate":
                                invalidated = true;
                                attributes.clear();
                                return null;
                            case "setMaxInactiveInterval":
                                maxInactiveInterval = (Integer) args[0];
                                return null;
                            case "getMaxInactiveInterval":
                                return maxInactiveInterval;
                            case "getServletContext":
                                return context;
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }
    }

    public static final class ContextState {
        private final Map<String, Object> attributes = new HashMap<>();

        public ServletContext asServletContext() {
            return (ServletContext) Proxy.newProxyInstance(
                    ServletTestSupport.class.getClassLoader(),
                    new Class<?>[]{ServletContext.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getAttribute":
                                return attributes.get(args[0]);
                            case "setAttribute":
                                attributes.put((String) args[0], args[1]);
                                return null;
                            case "removeAttribute":
                                attributes.remove(args[0]);
                                return null;
                            case "getAttributeNames":
                                return Collections.enumeration(attributes.keySet());
                            case "getContextPath":
                                return "/sentrax";
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }

        public ServletConfig asServletConfig(String servletName) {
            ServletContext ctx = asServletContext();
            return new ServletConfig() {
                @Override
                public String getServletName() { return servletName; }
                @Override
                public ServletContext getServletContext() { return ctx; }
                @Override
                public String getInitParameter(String name) { return null; }
                @Override
                public Enumeration<String> getInitParameterNames() { return Collections.emptyEnumeration(); }
            };
        }
    }

    public static final class RequestState {
        private final String method;
        private final String uri;
        private final String contextPath = "/sentrax";
        private final Map<String, String> parameters = new HashMap<>();
        private final Map<String, String[]> multiParameters = new HashMap<>();
        private final Map<String, String> headers = new HashMap<>();
        private final Map<String, Object> attributes = new HashMap<>();
        private SessionState sessionState;
        private final ServletContext servletContext;
        private String forwardedPath;

        public RequestState(String method, String path, SessionState sessionState, ServletContext servletContext) {
            this.method = method;
            this.uri = contextPath + path;
            this.sessionState = sessionState;
            this.servletContext = servletContext;
        }

        public RequestState param(String name, String value) {
            parameters.put(name, value);
            multiParameters.put(name, new String[]{value});
            return this;
        }

        public RequestState paramValues(String name, String... values) {
            multiParameters.put(name, values);
            if (values != null && values.length > 0) {
                parameters.put(name, values[0]);
            }
            return this;
        }

        public RequestState header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        public SessionState getSessionState() { return sessionState; }
        public String getForwardedPath() { return forwardedPath; }
        public Object getAttribute(String name) { return attributes.get(name); }

        public HttpServletRequest asHttpServletRequest() {
            return (HttpServletRequest) Proxy.newProxyInstance(
                    ServletTestSupport.class.getClassLoader(),
                    new Class<?>[]{HttpServletRequest.class},
                    (proxy, m, args) -> {
                        switch (m.getName()) {
                            case "getMethod":
                                return method;
                            case "getRequestURI":
                                return uri;
                            case "getContextPath":
                                return contextPath;
                            case "getParameter":
                                return parameters.get(args[0]);
                            case "getParameterValues":
                                return multiParameters.get(args[0]);
                            case "getHeader":
                                return headers.get(args[0]);
                            case "getAttribute":
                                return attributes.get(args[0]);
                            case "setAttribute":
                                attributes.put((String) args[0], args[1]);
                                return null;
                            case "removeAttribute":
                                attributes.remove(args[0]);
                                return null;
                            case "getSession":
                                boolean create = args == null || args.length == 0 || Boolean.TRUE.equals(args[0]);
                                if ((sessionState == null || sessionState.isInvalidated()) && create) {
                                    sessionState = new SessionState();
                                }
                                if (sessionState == null || sessionState.isInvalidated()) {
                                    return null;
                                }
                                return sessionState.asHttpSession(servletContext);
                            case "changeSessionId":
                                if (sessionState == null || sessionState.isInvalidated()) {
                                    throw new IllegalStateException("No active session");
                                }
                                return sessionState.rotateId();
                            case "getRequestDispatcher":
                                String target = (String) args[0];
                                return (RequestDispatcher) Proxy.newProxyInstance(
                                        ServletTestSupport.class.getClassLoader(),
                                        new Class<?>[]{RequestDispatcher.class},
                                        (dProxy, dMethod, dArgs) -> {
                                            if ("forward".equals(dMethod.getName())
                                                    || "include".equals(dMethod.getName())) {
                                                forwardedPath = target;
                                            }
                                            return null;
                                        });
                            case "getServletContext":
                                return servletContext;
                            case "getRemoteAddr":
                                return "127.0.0.1";
                            default:
                                return defaultValue(m.getReturnType());
                        }
                    });
        }
    }

    public static final class ResponseState {
        private int status = HttpServletResponse.SC_OK;
        private String errorMessage;
        private String redirectLocation;
        private String contentType;
        private final Map<String, String> headers = new HashMap<>();
        private final StringWriter bodyWriter = new StringWriter();
        private final PrintWriter printWriter = new PrintWriter(bodyWriter);

        public int getStatus() { return status; }
        public String getErrorMessage() { return errorMessage; }
        public String getRedirectLocation() { return redirectLocation; }
        public String getContentType() { return contentType; }
        public String getHeader(String name) { return headers.get(name); }
        public String getBody() { printWriter.flush(); return bodyWriter.toString(); }

        public HttpServletResponse asHttpServletResponse() {
            return (HttpServletResponse) Proxy.newProxyInstance(
                    ServletTestSupport.class.getClassLoader(),
                    new Class<?>[]{HttpServletResponse.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "setStatus":
                                status = (Integer) args[0];
                                return null;
                            case "getStatus":
                                return status;
                            case "setHeader":
                                headers.put((String) args[0], (String) args[1]);
                                return null;
                            case "setContentType":
                                contentType = (String) args[0];
                                return null;
                            case "getWriter":
                                return printWriter;
                            case "sendError":
                                status = (Integer) args[0];
                                errorMessage = args.length > 1 ? (String) args[1] : null;
                                return null;
                            case "sendRedirect":
                                status = HttpServletResponse.SC_FOUND;
                                redirectLocation = (String) args[0];
                                return null;
                            default:
                                return defaultValue(method.getReturnType());
                        }
                    });
        }
    }

    public static void dispatchThroughFilter(Filter filter, HttpServlet servlet,
                                            RequestState reqState, ResponseState respState)
            throws ServletException, IOException {
        FilterChain chain = (ServletRequest req, ServletResponse res) -> servlet.service(req, res);
        filter.doFilter(reqState.asHttpServletRequest(), respState.asHttpServletResponse(), chain);
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) {
            return null;
        }
        if (returnType == boolean.class) return false;
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == double.class) return 0.0d;
        if (returnType == float.class) return 0.0f;
        if (returnType == short.class) return (short) 0;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == char.class) return '\0';
        return null;
    }
}
