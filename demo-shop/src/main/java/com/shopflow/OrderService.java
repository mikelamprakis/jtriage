package com.shopflow;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

final class OrderService {
    /** A rendered PDF receipt kept so customers can re-download it. */
    record Receipt(long orderId, String customerEmail, byte[] pdf) {
    }

    private final Catalog catalog;
    private final InventoryService inventory;
    private final PaymentService payments;
    private final PricingService pricing;
    private final AtomicLong ids = new AtomicLong(100_000);

    /*
     * BUG (memory-leak incident): feature flag "receipt-redownload" keeps every receipt in this
     * map, keyed by order id, so customers can download it again. Nothing ever removes entries.
     * At a few hundred orders per second the heap fills in under a minute and the JVM ends up
     * running back-to-back Full GCs (and eventually OutOfMemoryError).
     *
     * FIX: store receipts outside the heap (object storage / DB), or use a bounded cache with
     * eviction, e.g. Caffeine.newBuilder().maximumSize(10_000).expireAfterWrite(1h).
     */
    static final Map<Long, Receipt> RECEIPT_CACHE = new ConcurrentHashMap<>();
    volatile boolean receiptRedownload = false;

    OrderService(Catalog catalog, InventoryService inventory, PaymentService payments, PricingService pricing) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.payments = payments;
        this.pricing = pricing;
    }

    Order placeOrder(String sku, int qty) throws InterruptedException {
        catalog.get(sku);
        long total = pricing.quote(sku, qty);
        long id = ids.incrementAndGet();
        String paymentRef;
        // Stock and payment must change together: lock inventory, then payment.
        synchronized (inventory) {
            inventory.reserve(sku, qty);
            synchronized (payments) {
                paymentRef = payments.charge(id, total);
            }
        }
        Order order = new Order(id, sku, qty, total, paymentRef);
        if (receiptRedownload) {
            cacheReceipt(order);
        }
        return order;
    }

    private void cacheReceipt(Order order) {
        // Demo-only safety valve: stop just short of OutOfMemoryError so the JVM stays up and
        // thrashing (a real service would crash and restart, hiding the evidence).
        Runtime rt = Runtime.getRuntime();
        if (RECEIPT_CACHE.size() * RECEIPT_BYTES < rt.maxMemory() * 0.94) {
            RECEIPT_CACHE.put(order.id(), new Receipt(order.id(), "customer" + order.id() + "@example.com",
                    new byte[8 * 1024]));
        }
    }

    private static final long RECEIPT_BYTES = 8 * 1024 + 200;

    /** Nightly refund job: give money back, then put the items back on the shelf. */
    void refund(Order order) throws InterruptedException {
        /*
         * BUG (deadlock incident): placeOrder() locks inventory -> payments, but this method
         * locks payments -> inventory. As soon as the refund batch runs while customers are
         * checking out, one order thread holds inventory and waits for payments while the
         * refund thread holds payments and waits for inventory. Both wait forever, and every
         * later checkout queues up behind them until the service stops answering.
         *
         * FIX: acquire the two locks in the same order everywhere (inventory, then payments),
         * or use ReentrantLock.tryLock(timeout) and retry.
         */
        synchronized (payments) {
            payments.refund(order.paymentRef());
            synchronized (inventory) {
                inventory.restock(order.sku(), order.qty());
            }
        }
    }

    long placedCount() {
        return ids.get() - 100_000;
    }

    long cachedReceipts() {
        return RECEIPT_CACHE.size();
    }
}
