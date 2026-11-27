package com.synapsecalyx.sentrax.servlet;

import com.synapsecalyx.sentrax.dao.AlertDAO;
import com.synapsecalyx.sentrax.dao.AlertDAOImpl;
import com.synapsecalyx.sentrax.dao.TransactionDAO;
import com.synapsecalyx.sentrax.dao.TransactionDAOImpl;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.util.JsonUtil;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.Map;

/** Read-only live JSON telemetry endpoint for dashboard KPIs, rule triggers, and 7-day trends. */
@WebServlet("/api/metrics")
public class MetricsServlet extends HttpServlet {

    private final TransactionDAO transactionDAO;
    private final AlertDAO alertDAO;

    public MetricsServlet() {
        this(new TransactionDAOImpl(), new AlertDAOImpl());
    }

    public MetricsServlet(TransactionDAO transactionDAO, AlertDAO alertDAO) {
        this.transactionDAO = transactionDAO;
        this.alertDAO = alertDAO;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if (!ServletSupport.requireLogin(req, resp)) {
            return;
        }

        int safeCount = transactionDAO.countFiltered(RiskLevel.SAFE, null, null);
        int suspiciousCount = transactionDAO.countFiltered(RiskLevel.SUSPICIOUS, null, null);
        int fraudCount = transactionDAO.countFiltered(RiskLevel.FRAUD, null, null);
        int totalTransactions = safeCount + suspiciousCount + fraudCount;
        int openAlertCount = alertDAO.findUnresolved().size();
        int resolvedAlertCount = alertDAO.findResolved().size();
        int flaggedCount = transactionDAO.findFlagged().size();
        Map<String, Integer> ruleTriggers = alertDAO.countAllByRule();
        List<TransactionDAO.DailyRiskSummary> dailyTrend = transactionDAO.findDailyRiskSummary(7);

        StringBuilder ruleJson = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Integer> entry : ruleTriggers.entrySet()) {
            if (!first) ruleJson.append(',');
            first = false;
            ruleJson.append(JsonUtil.quote(entry.getKey())).append(':').append(entry.getValue());
        }
        ruleJson.append('}');

        StringBuilder trendJson = new StringBuilder("[");
        for (int i = 0; i < dailyTrend.size(); i++) {
            TransactionDAO.DailyRiskSummary d = dailyTrend.get(i);
            if (i > 0) trendJson.append(',');
            trendJson.append('{')
                    .append("\"date\":").append(JsonUtil.quote(d.getDate())).append(',')
                    .append("\"safe\":").append(d.getSafeCount()).append(',')
                    .append("\"suspicious\":").append(d.getSuspiciousCount()).append(',')
                    .append("\"fraud\":").append(d.getFraudCount()).append(',')
                    .append("\"total\":").append(d.getTotalCount())
                    .append('}');
        }
        trendJson.append(']');

        resp.setContentType("application/json; charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        PrintWriter out = resp.getWriter();
        out.printf(
                "{\"safeCount\":%d,\"suspiciousCount\":%d,\"fraudCount\":%d,"
                        + "\"totalTransactions\":%d,\"openAlertCount\":%d,"
                        + "\"resolvedAlertCount\":%d,\"flaggedCount\":%d,"
                        + "\"ruleTriggers\":%s,\"dailyTrend\":%s}",
                safeCount, suspiciousCount, fraudCount,
                totalTransactions, openAlertCount, resolvedAlertCount, flaggedCount,
                ruleJson, trendJson);
        out.flush();
    }
}
