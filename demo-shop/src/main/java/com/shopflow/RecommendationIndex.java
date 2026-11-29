package com.shopflow;

/**
 * "Customers also bought": an in-memory graph of product relations, rebuilt from the order
 * history and refreshed by a background job.
 *
 * BUG (long-gc incident), three changes that are each harmless alone:
 *  1. the deploy config switched the JVM to -XX:+UseSerialGC with a 1.5 GB heap ("fewer GC
 *     threads, more memory: should be cheaper"),
 *  2. this index keeps ~6 million small linked objects alive (a legitimately large working
 *     set, NOT a leak: the heap is only about a third full),
 *  3. the refresh job calls System.gc() "to reclaim the old index straight away".
 *
 * Every forced Full GC has to trace all of those objects (and their String keys) with ONE
 * thread while every application thread is stopped: a multi-second freeze, every 8 seconds.
 *
 * FIX: drop the System.gc() call (or run with -XX:+DisableExplicitGC), use a parallel or
 * low-pause collector (G1 is the default; ZGC for very low pauses), and store the relations
 * compactly (e.g. primitive long[] arrays) instead of millions of node objects.
 */
final class RecommendationIndex {

    static final class Relation {
        final long productId;
        final String key;
        Relation next; // linked: millions of pointers for the GC to trace

        Relation(long productId, Relation next) {
            this.productId = productId;
            this.key = "rel-" + productId;
            this.next = next;
        }
    }

    static final int SIZE = Integer.getInteger("shopflow.indexSize", 6_000_000);
    static final long REFRESH_EVERY_MS = 8_000;

    private volatile Relation head;
    private volatile Thread job;

    synchronized void enable() {
        if (job != null) {
            return;
        }
        job = new Thread(this::run, "recommendation-index-job");
        job.setDaemon(true);
        job.start();
    }

    synchronized void disable() {
        if (job != null) {
            job.interrupt();
            job = null;
        }
        head = null;
    }

    private void run() {
        try {
            long start = System.currentTimeMillis();
            Relation h = null;
            for (long i = 0; i < SIZE; i++) {
                h = new Relation(i, h);
            }
            head = h;
            System.out.printf("[recommendations] index built: %,d relations in %,d ms%n",
                    SIZE, System.currentTimeMillis() - start);
            while (!Thread.currentThread().isInterrupted()) {
                Thread.sleep(REFRESH_EVERY_MS);
                long t = System.currentTimeMillis();
                System.gc(); // BUG: "reclaim the old index now"
                System.out.printf("[recommendations] index refreshed in %,d ms%n", System.currentTimeMillis() - t);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
