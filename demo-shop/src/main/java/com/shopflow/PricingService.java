package com.shopflow;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Computes order totals including tax. */
final class PricingService {
    private final Catalog catalog;
    private final Map<String, Integer> cachedTaxBasisPoints = new ConcurrentHashMap<>();

    /** Feature flag "tax-provider-v2": real-time tax rates from an external provider. */
    volatile boolean liveTaxProvider = false;

    PricingService(Catalog catalog) {
        this.catalog = catalog;
    }

    long quote(String sku, int qty) throws InterruptedException {
        long net = catalog.get(sku).priceCents() * qty;
        int bp = liveTaxProvider ? fetchLiveTaxRate(sku)
                : cachedTaxBasisPoints.computeIfAbsent(sku, s -> 2000);
        return net + net * bp / 10_000;
    }

    /*
     * BUG (lock-contention incident): the provider's SDK client "isn't thread safe", so somebody
     * made the whole method synchronized, and the HTTP call to the provider (~40 ms) now happens
     * while holding the PricingService lock. Every checkout in the JVM is serialized behind it:
     * 32 workers, one of them working, the rest BLOCKED.
     *
     * FIX: give each thread its own client (or a pooled one), keep only the shared-state update
     * inside a small critical section, and cache rates with a TTL instead of calling per request.
     */
    private synchronized int fetchLiveTaxRate(String sku) throws InterruptedException {
        Thread.sleep(40); // HTTPS call to tax provider
        return 2000;
    }
}
