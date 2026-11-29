package com.shopflow;

/** Switches the real bugs on. Each one is a plausible change that made it to production. */
final class Incidents {
    private final OrderService orders;
    private final PricingService pricing;
    private final RecommendationIndex recommendations = new RecommendationIndex();
    private volatile String active = "none";
    private volatile Thread refundBatch;

    Incidents(OrderService orders, PricingService pricing) {
        this.orders = orders;
        this.pricing = pricing;
    }

    String active() {
        return active;
    }

    synchronized String trigger(String name) {
        switch (name) {
            case "memory-leak" -> {
                orders.receiptRedownload = true;
                active = name;
                return "Feature flag 'receipt-redownload' enabled: every receipt is now cached in memory";
            }
            case "lock-contention" -> {
                pricing.liveTaxProvider = true;
                active = name;
                return "Feature flag 'tax-provider-v2' enabled: checkout now calls the tax provider live";
            }
            case "deadlock" -> {
                if (refundBatch == null) {
                    refundBatch = new Thread(this::runRefundBatch, "refund-batch-job");
                    refundBatch.setDaemon(true);
                    refundBatch.start();
                }
                active = name;
                return "Nightly refund batch job started while checkout traffic is live";
            }
            case "long-gc" -> {
                recommendations.enable();
                active = name;
                return "Recommendations feature enabled: building the in-memory index, refreshed every "
                        + RecommendationIndex.REFRESH_EVERY_MS / 1000 + " s";
            }
            case "reset" -> {
                orders.receiptRedownload = false;
                OrderService.RECEIPT_CACHE.clear();
                pricing.liveTaxProvider = false;
                recommendations.disable();
                boolean stuck = refundBatch != null;
                active = stuck ? "deadlock (needs restart)" : "none";
                return stuck ? "Flags off; the deadlocked threads can't be freed, restart the app"
                        : "All incidents off";
            }
            default -> {
                return "Unknown incident '" + name + "' (memory-leak, lock-contention, deadlock, long-gc, reset)";
            }
        }
    }

    private void runRefundBatch() {
        long n = 0;
        try {
            while (true) {
                orders.refund(new Order(n++, "SKU-1004", 1, 12900, "pay_" + n));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
