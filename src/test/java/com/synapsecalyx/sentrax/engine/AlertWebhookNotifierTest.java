package com.synapsecalyx.sentrax.engine;

import com.sun.net.httpserver.HttpServer;
import com.synapsecalyx.sentrax.model.RiskLevel;
import com.synapsecalyx.sentrax.model.Transaction;
import org.junit.Test;

import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AlertWebhookNotifierTest {

    @Test
    public void disabledWhenUrlMissing() {
        AlertWebhookNotifier notifier = new AlertWebhookNotifier("");
        assertFalse(notifier.isEnabled());
    }

    @Test
    public void deliversJsonPayloadToWebhookEndpoint() throws Exception {
        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/webhook", exchange -> {
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            try (InputStream in = exchange.getRequestBody()) {
                receivedBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
            latch.countDown();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            AlertWebhookNotifier notifier = new AlertWebhookNotifier("http://127.0.0.1:" + port + "/webhook");
            assertTrue(notifier.isEnabled());

            Transaction txn = new Transaction(7L, 250_000.0, "INR", "Offshore", "Zurich", "DEV-9", LocalDateTime.now());
            txn.setId(42L);
            txn.setRiskScore(91.5);
            txn.setRiskLevel(RiskLevel.FRAUD);
            txn.setStatus(Transaction.Status.FLAGGED);

            notifier.notifyFraud(txn, List.of("Amount Threshold", "Location Mismatch"));

            assertTrue(latch.await(5, TimeUnit.SECONDS));
            assertEquals("application/json", contentType.get());
            String body = receivedBody.get();
            assertTrue(body.contains("\"event\":\"FRAUD_ALERT\""));
            assertTrue(body.contains("\"transactionId\":42"));
            assertTrue(body.contains("\"Amount Threshold\""));
        } finally {
            server.stop(0);
        }
    }
}
