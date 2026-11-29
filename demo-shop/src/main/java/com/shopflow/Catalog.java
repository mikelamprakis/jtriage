package com.shopflow;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

final class Catalog {
    record Product(String sku, String name, long priceCents) {
        String toJson() {
            return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"price_cents\":" + priceCents + "}";
        }
    }

    private final Map<String, Product> products = new LinkedHashMap<>();

    Catalog() {
        add("SKU-1001", "Espresso beans 1kg", 2490);
        add("SKU-1002", "Pour-over kettle", 4900);
        add("SKU-1003", "Ceramic dripper", 1890);
        add("SKU-1004", "Burr grinder", 12900);
        add("SKU-1005", "Paper filters x100", 590);
        add("SKU-1006", "Milk frothing jug", 1490);
        add("SKU-1007", "Digital scale", 2990);
        add("SKU-1008", "Travel mug", 1990);
    }

    private void add(String sku, String name, long price) {
        products.put(sku, new Product(sku, name, price));
    }

    Product get(String sku) {
        Product p = products.get(sku);
        if (p == null) {
            throw new IllegalArgumentException("unknown sku " + sku);
        }
        return p;
    }

    List<String> skus() {
        return List.copyOf(products.keySet());
    }

    String toJson() {
        return products.values().stream().map(Product::toJson).collect(Collectors.joining(",", "[", "]"));
    }
}
