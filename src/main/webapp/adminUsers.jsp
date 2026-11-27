<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.synapsecalyx.sentrax.model.AppUser, com.synapsecalyx.sentrax.rules.FraudRule, com.synapsecalyx.sentrax.util.CsrfUtil, com.synapsecalyx.sentrax.util.HtmlUtil, java.util.List" %>
<%
    List<AppUser> users = (List<AppUser>) request.getAttribute("users");
    List<FraudRule> rules = (List<FraudRule>) request.getAttribute("rules");
    AppUser current = (AppUser) session.getAttribute("currentUser");
%>
<!DOCTYPE html>
<html>
<head>
    <title>SentraX | Admin Console</title>
    <link rel="stylesheet" href="<%= request.getContextPath() %>/css/style.css">
</head>
<body>
<%@ include file="nav.jspf" %>

<main class="container">
    <div class="page-header">
        <h2>Admin Console</h2>
    </div>

    <% if (request.getAttribute("error") != null) { %>
        <p class="error-text"><%= HtmlUtil.escape(request.getAttribute("error")) %></p>
    <% } %>

    <div class="panel-row">
        <div>
            <section class="panel">
                <h3>Users (<%= users.size() %>)</h3>
                <div class="table-scroll">
                    <table>
                        <thead>
                        <tr><th>Username</th><th>Full Name</th><th>Role</th><th>Action</th></tr>
                        </thead>
                        <tbody>
                        <% for (AppUser u : users) { %>
                            <tr>
                                <td><strong><%= HtmlUtil.escape(u.getUsername()) %></strong></td>
                                <td><%= HtmlUtil.escape(u.getFullName()) %></td>
                                <td><span class="badge badge-neutral"><%= HtmlUtil.escape(u.getRole().name()) %></span></td>
                                <td>
                                    <% if (current != null && u.getId() != current.getId()) { %>
                                        <form method="post" action="<%= request.getContextPath() %>/admin/users">
                                            <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                                            <input type="hidden" name="action" value="delete">
                                            <input type="hidden" name="userId" value="<%= u.getId() %>">
                                            <button type="submit" class="btn-inline btn-danger">Remove</button>
                                        </form>
                                    <% } else { %>
                                        <span class="hint">Current session</span>
                                    <% } %>
                                </td>
                            </tr>
                        <% } %>
                        </tbody>
                    </table>
                </div>
            </section>

            <section class="panel panel-spaced">
                <h3>Registered Fraud Rules</h3>
                <table>
                    <thead>
                    <tr><th>Rule Name</th><th>Weight</th></tr>
                    </thead>
                    <tbody>
                    <% if (rules != null) {
                        for (FraudRule r : rules) { %>
                        <tr>
                            <td><%= HtmlUtil.escape(r.getName()) %></td>
                            <td><%= String.format("%.0f%%", r.getWeight() * 100) %></td>
                        </tr>
                    <%  }
                    } %>
                    </tbody>
                </table>
            </section>
        </div>

        <section class="panel">
            <h3>Create User</h3>
            <form method="post" action="<%= request.getContextPath() %>/admin/users">
                <input type="hidden" name="<%= CsrfUtil.TOKEN_PARAM %>" value="<%= HtmlUtil.escape(CsrfUtil.getToken(request)) %>">
                <input type="hidden" name="action" value="create">

                <label for="username">Username</label>
                <input type="text" id="username" name="username" required>

                <label for="fullName">Full Name</label>
                <input type="text" id="fullName" name="fullName" required>

                <label for="role">Role</label>
                <select id="role" name="role" required>
                    <option value="ANALYST">ANALYST</option>
                    <option value="ADMIN">ADMIN</option>
                </select>

                <label for="password">Initial Password (min 8 characters)</label>
                <input type="password" id="password" name="password" minlength="8" required>

                <button type="submit">Create Account</button>
            </form>
        </section>
    </div>
</main>
</body>
</html>
