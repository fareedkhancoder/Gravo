package com.gravo.Meher.utils;

import com.gravo.Meher.models.Product;

/**
 * Keeps quantity validation consistent between product details and the cart.
 */
public final class ProductQuantityPolicy {
    private ProductQuantityPolicy() {}

    public static int getMaximum(Product product) {
        return product == null ? 0 : product.getMaxAllowedQuantity();
    }

    public static boolean canAdd(Product product, int quantity) {
        return product != null
                && product.isAvailableForPurchase()
                && quantity >= 1
                && quantity <= getMaximum(product);
    }

    public static String getLimitMessage(Product product) {
        if (product == null || !product.isAvailableForPurchase()) {
            return "Item is currently out of stock.";
        }

        int maximum = getMaximum(product);
        int effectiveStock = product.getEffectiveStockQuantity();
        int limit = product.getMaxBuyingLimit();
        if (limit > 0 && effectiveStock >= limit) {
            return "Maximum buying limit reached (" + maximum + ")";
        }
        return "Only " + maximum + " left in stock";
    }
}
