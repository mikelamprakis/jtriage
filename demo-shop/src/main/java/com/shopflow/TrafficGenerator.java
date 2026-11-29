package com.shopflow;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Simulated customers hitting the real HTTP API (browse + checkout), plus a once-every-5s
 * line with throughput and latency: the symptom you would see on a dashboard. It tells you
 * the service is sick, not why. That's jtriage's job.
 */
final class TrafficGenerator {
    static final int CLIENTS = 40;
    static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final int port;
    private final List<String> skus;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(TIMEOUT)
            .build();

    private final List<Long> latenciesMicros = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong errors = new AtomicLong();
    private final AtomicLong timeouts = new AtomicLong();
    private volatile String lastWindow = "{\"req_per_s\":0,\"p50_ms\":0,\"p99_ms\":0,\"errors\":0,\"timeouts\":0}";

    TrafficGenerator(int port, Catalog catalog) {
        this.port = port;
        this.skus = catalog.skus();
    }

    void start() {
        for (int i = 0; i < CLIENTS; i++) {
            Thread.ofVirtual().name("customer-" + i).start(this::customerLoop);
        }
        Thread reporter = new Thread(this::reportLoop, "traffic-reporter");
        reporter.setDaemon(true);
        reporter.start();
    }

    private void customerLoop() {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        String base = "http://localhost:" + port;
        while (true) {
            HttpRequest req;
            if (rnd.nextInt(100) < 40) {
                String body = "sku=" + skus.get(rnd.nextInt(skus.size())) + "&qty=" + (1 + rnd.nextInt(3));
                req = HttpRequest.newBuilder(URI.create(base + "/api/orders")).timeout(TIMEOUT)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            } else {
                req = HttpRequest.newBuilder(URI.create(base + "/api/products")).timeout(TIMEOUT).GET().build();
            }
            long start = System.nanoTime();
            try {
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
                latenciesMicros.add((System.nanoTime() - start) / 1000);
                if (res.statusCode() >= 500) {
                    errors.incrementAndGet();
                }
            } catch (HttpTimeoutException e) {
                timeouts.incrementAndGet();
            } catch (Exception e) {
                errors.incrementAndGet();
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void reportLoop() {
        while (true) {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                return;
            }
            List<Long> window;
            synchronized (latenciesMicros) {
                window = new ArrayList<>(latenciesMicros);
                latenciesMicros.clear();
            }
            Collections.sort(window);
            long rps = window.size() / 5;
            double p50 = pct(window, 0.50), p99 = pct(window, 0.99);
            long err = errors.getAndSet(0), to = timeouts.getAndSet(0);
            lastWindow = String.format("{\"req_per_s\":%d,\"p50_ms\":%.1f,\"p99_ms\":%.1f,\"errors\":%d,\"timeouts\":%d}",
                    rps, p50, p99, err, to);
            Runtime rt = Runtime.getRuntime();
            System.out.printf("[traffic] %,6d req/s   p50 %7.1f ms   p99 %7.1f ms   errors %d   timeouts %d   | heap %d/%d MB, full GCs %d%n",
                    rps, p50, p99, err, to,
                    (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024), rt.maxMemory() / (1024 * 1024),
                    Jvm.fullGcCount());
        }
    }

    private static double pct(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        return sorted.get((int) Math.min(sorted.size() - 1, Math.floor(sorted.size() * p))) / 1000.0;
    }

    String lastWindowJson() {
        return lastWindow;
    }
}
