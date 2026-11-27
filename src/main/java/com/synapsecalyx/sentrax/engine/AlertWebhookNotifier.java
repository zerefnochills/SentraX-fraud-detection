package com.synapsecalyx.sentrax.engine;

import com.synapsecalyx.sentrax.model.Transaction;
import com.synapsecalyx.sentrax.util.JsonUtil;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Optional asynchronous HTTP webhook notifier for high-risk transactions.
 * Disabled cleanly when {@code alert.webhook.url} is blank or unset.
 */
public class AlertWebhookNotifier {

    private static final Logger LOGGER = Logger.getLogger(AlertWebhookNotifier.class.getName());
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final URI webhookUri;
    private final HttpClient httpClient;

    public AlertWebhookNotifier(String webhookUrl) {
        if (webhookUrl == null || webhookUrl.isBlank()) {
            this.webhookUri = null;
            this.httpClient = null;
        } else {
            this.webhookUri = URI.create(webhookUrl.trim());
            this.httpClient = HttpClient.newBuilder()
                    .connectTimeout(TIMEOUT)
                    .build();
        }
    }

    public static AlertWebhookNotifier fromClasspathConfig() {
        Properties props = new Properties();
        try (InputStream in = AlertWebhookNotifier.class.getResourceAsStream("/db.properties")) {
            if (in != null) {
                props.load(in);
            }
        } catch (IOException ex) {
            LOGGER.log(Level.FINE, "Could not read /db.properties for webhook config", ex);
        }
        String url = System.getProperty("sentrax.alert.webhook.url",
                props.getProperty("alert.webhook.url", ""));
        return new AlertWebhookNotifier(url);
    }

    public boolean isEnabled() {
        return webhookUri != null && httpClient != null;
    }

    public void notifyFraud(Transaction transaction, List<String> triggeredRuleNames) {
        if (!isEnabled() || transaction == null) {
            return;
        }
        String payload = buildPayload(transaction, triggeredRuleNames);
        HttpRequest request = HttpRequest.newBuilder(webhookUri)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        try {
            HttpResponse<Void> resp = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() >= 400) {
                LOGGER.log(Level.WARNING, "Webhook endpoint returned HTTP {0} for txn #{1}",
                        new Object[]{resp.statusCode(), transaction.getId()});
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOGGER.log(Level.WARNING, "Interrupted while sending alert webhook for txn #" + transaction.getId(), ex);
        } catch (IOException ex) {
            LOGGER.log(Level.WARNING, "Failed to deliver alert webhook for txn #" + transaction.getId(), ex);
        }
    }

    private String buildPayload(Transaction t, List<String> rules) {
        StringBuilder rulesJson = new StringBuilder("[");
        if (rules != null) {
            for (int i = 0; i < rules.size(); i++) {
                if (i > 0) rulesJson.append(',');
                rulesJson.append(JsonUtil.quote(rules.get(i)));
            }
        }
        rulesJson.append(']');

        return "{"
                + "\"event\":\"FRAUD_ALERT\","
                + "\"transactionId\":" + t.getId() + ","
                + "\"customerId\":" + t.getCustomerId() + ","
                + "\"amount\":" + String.format(Locale.ROOT, "%.2f", t.getAmount()) + ","
                + "\"currency\":" + JsonUtil.quote(t.getCurrency()) + ","
                + "\"location\":" + JsonUtil.quote(t.getLocation()) + ","
                + "\"riskScore\":" + String.format(Locale.ROOT, "%.1f", t.getRiskScore()) + ","
                + "\"riskLevel\":" + JsonUtil.quote(t.getRiskLevel().name()) + ","
                + "\"status\":" + JsonUtil.quote(t.getStatus().name()) + ","
                + "\"triggeredRules\":" + rulesJson
                + "}";
    }
}
