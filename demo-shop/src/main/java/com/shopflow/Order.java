package com.shopflow;

record Order(long id, String sku, int qty, long totalCents, String paymentRef) {
    String toJson() {
        return "{\"id\":" + id + ",\"sku\":\"" + sku + "\",\"qty\":" + qty
                + ",\"total_cents\":" + totalCents + ",\"payment_ref\":\"" + paymentRef + "\"}";
    }
}
