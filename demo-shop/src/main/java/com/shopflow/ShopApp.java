package com.shopflow;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ShopFlow Orders: a small but realistic order service used as a target for jtriage.
 *
 * It serves an HTTP API on a fixed pool of worker threads and, by default, drives its own
 * customer traffic so it behaves like a busy production service. While it runs you can switch
 * on one of four "incidents" (each a real bug in the code below, hidden behind a feature
 * flag or a batch job) and watch latency collapse, then point jtriage at it.
 *
 *   GET  /api/products        catalog
 *   POST /api/orders          place an order (sku=..&qty=..)
 *   GET  /api/health          liveness
 *   GET  /stats               traffic + JVM numbers (what a dashboard would show you)
 *   POST /incident/{name}     memory-leak | lock-contention | deadlock | long-gc
 *   POST /incident/reset      turn incidents off (a deadlock needs a restart)
 */
public final class ShopApp {

    static final int WORKERS = 32;

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8085"));
        boolean traffic = !"0".equals(System.getenv("TRAFFIC"));

        Catalog catalog = new Catalog();
        InventoryService inventory = new InventoryService(catalog);
        PaymentService payments = new PaymentService();
        PricingService pricing = new PricingService(catalog);
        OrderService orders = new OrderService(catalog, inventory, payments, pricing);
        Incidents incidents = new Incidents(orders, pricing);
        TrafficGenerator generator = new TrafficGenerator(port, catalog);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 512);
        AtomicInteger n = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(WORKERS, r -> {
            Thread t = new Thread(r, "http-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(pool);

        server.createContext("/api/products", ex -> send(ex, 200, catalog.toJson()));
        server.createContext("/api/health", ex -> send(ex, 200, "{\"status\":\"UP\"}"));
        server.createContext("/api/orders", ex -> {
            if (!"POST".equals(ex.getRequestMethod())) {
                send(ex, 405, "{\"error\":\"use POST\"}");
                return;
            }
            try {
                var form = Forms.parse(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                Order order = orders.placeOrder(form.getOrDefault("sku", "SKU-1001"),
                        Integer.parseInt(form.getOrDefault("qty", "1")));
                send(ex, 201, order.toJson());
            } catch (IllegalArgumentException | IllegalStateException e) {
                send(ex, 409, "{\"error\":\"" + e.getMessage() + "\"}");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                send(ex, 503, "{\"error\":\"interrupted\"}");
            }
        });
        server.createContext("/stats", ex -> send(ex, 200, stats(generator, incidents, orders)));
        server.createContext("/incident/", ex -> {
            if (!"POST".equals(ex.getRequestMethod())) {
                send(ex, 405, "{\"error\":\"use POST\"}");
                return;
            }
            String name = ex.getRequestURI().getPath().substring("/incident/".length());
            String msg = incidents.trigger(name);
            System.out.println("[incident] " + msg);
            send(ex, msg.startsWith("Unknown") ? 404 : 200, "{\"message\":\"" + msg + "\"}");
        });
        server.createContext("/", ex -> send(ex, 200, """
                ShopFlow Orders
                  GET  /api/products   GET /api/health   POST /api/orders   GET /stats
                  POST /incident/memory-leak | lock-contention | deadlock | long-gc | reset
                """));

        server.start();
        System.out.println("ShopFlow Orders listening on http://localhost:" + port
                + "  (pid " + ProcessHandle.current().pid() + ", " + WORKERS + " HTTP workers, max heap "
                + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB)");
        if (traffic) {
            generator.start();
            System.out.println("Simulated customer traffic is ON (set TRAFFIC=0 to disable).");
        }
        System.out.println("READY");
        Thread.currentThread().join();
    }

    static String stats(TrafficGenerator gen, Incidents incidents, OrderService orders) {
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
        long max = rt.maxMemory() / (1024 * 1024);
        int blocked = 0;
        for (ThreadInfo ti : ManagementFactory.getThreadMXBean().dumpAllThreads(false, false)) {
            if (ti.getThreadState() == Thread.State.BLOCKED) {
                blocked++;
            }
        }
        return "{\"traffic\":" + gen.lastWindowJson()
                + ",\"incident\":\"" + incidents.active() + "\""
                + ",\"orders_placed\":" + orders.placedCount()
                + ",\"heap_used_mb\":" + used + ",\"heap_max_mb\":" + max
                + ",\"full_gcs\":" + Jvm.fullGcCount()
                + ",\"blocked_threads\":" + blocked + "}";
    }

    static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type",
                body.startsWith("{") || body.startsWith("[") ? "application/json" : "text/plain");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private ShopApp() {
    }
}
