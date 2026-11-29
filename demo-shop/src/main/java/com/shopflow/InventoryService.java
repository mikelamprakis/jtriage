package com.shopflow;

import java.util.HashMap;
import java.util.Map;

/** Stock levels. Callers lock this object (synchronized) around multi-step updates. */
final class InventoryService {
    private final Map<String, Integer> stock = new HashMap<>();

    InventoryService(Catalog catalog) {
        catalog.skus().forEach(s -> stock.put(s, 1_000_000));
    }

    synchronized void reserve(String sku, int qty) {
        int left = stock.getOrDefault(sku, 0) - qty;
        if (left < 0) {
            throw new IllegalStateException("out of stock: " + sku);
        }
        stock.put(sku, left < 1000 ? 1_000_000 : left); // warehouse auto-replenishes
    }

    synchronized void restock(String sku, int qty) {
        stock.merge(sku, qty, Integer::sum);
    }
}
