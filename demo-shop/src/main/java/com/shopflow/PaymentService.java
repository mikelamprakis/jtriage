package com.shopflow;

import java.util.concurrent.atomic.AtomicLong;

/** Talks to the (simulated) payment gateway. Callers lock this object around charges/refunds. */
final class PaymentService {
    private final AtomicLong refs = new AtomicLong(700_000);

    synchronized String charge(long orderId, long amountCents) {
        return "pay_" + refs.incrementAndGet();
    }

    synchronized void refund(String paymentRef) throws InterruptedException {
        Thread.sleep(5); // round-trip to the bank
    }
}
