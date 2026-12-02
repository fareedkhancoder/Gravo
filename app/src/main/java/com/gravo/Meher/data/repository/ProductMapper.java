package com.gravo.Meher.data.repository;

import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.gravo.Meher.models.Product;
import com.gravo.Meher.data.local.ProductConverters;
import com.gravo.Meher.data.local.ProductEntity;
import java.util.Date;

final class ProductMapper {
    private ProductMapper() {}

    static ProductEntity fromFirestore(DocumentSnapshot document, long now, long ttl) {
        Product product = document.toObject(Product.class);
        if (product == null) return null;
        product.setProductId(document.getId());
        ProductEntity entity = fromProduct(product);
        entity.cachedAt = now;
        entity.expiresAt = now + ttl;
        entity.serverUpdatedAt = now;
        entity.lastAccessedAt = now;
        entity.expiryDate = parseExpiryDate(document.get("expiryDate"));
        return entity;
    }

    static ProductEntity fromProduct(Product product) {
        ProductEntity entity = new ProductEntity();
        entity.productId = product.getProductId();
        entity.name = product.getName();
        entity.description = product.getDescription();
        entity.price = product.getPrice();
        entity.brand = product.getBrand();
        entity.stockQuantity = product.getStockQuantity();
        entity.maxBuyingLimit = product.getMaxBuyingLimit();
        entity.availabilityStatus = product.getAvailabilityStatus();
        entity.discountPercent = product.getDiscountPercent();
        entity.mrp = product.getMRP();
        entity.averageRating = product.getAverageRating();
        entity.ratingCount = product.getRatingCount();
        entity.reviewCount = product.getReviewCount();
        entity.reviewMapJson = ProductConverters.fromMap(product.getReviewMap());
        entity.ratingMapJson = ProductConverters.fromDoubleMap(product.getRatingMap());
        entity.variantTitle = product.getVariantTitle();
        entity.variantMapJson = ProductConverters.fromObjectMap(normalizeVariantMap(product.getVariantMap()));
        entity.costPrice = product.getCostPrice();
        entity.sellerId = product.getSellerId();
        entity.categoryId = product.getCategoryId();
        entity.imageUrlsJson = ProductConverters.fromStrings(product.getImageUrls());
        entity.tagsLowercaseJson = ProductConverters.fromStrings(product.getTagsLowercase());
        entity.isNew = product.isNew();
        entity.isActive = product.isActive();
        entity.schemaVersion = product.getSchemaVersion();
        entity.specificationsJson = ProductConverters.fromMap(product.getSpecifications());

        Date created = product.getCreatedAt();
        entity.createdAt = created == null ? 0 : created.getTime();

        Date updated = product.getUpdatedAt();
        entity.updatedAt = updated == null ? 0 : updated.getTime();

        entity.clicks = product.getClicks();

        Long expiry = product.getExpiryDate();
        if (expiry != null) {
            entity.expiryDate = expiry;
        } else {
            entity.expiryDate = 0L;
        }
        return entity;
    }

    static Product toProduct(ProductEntity entity) {
        Product product = new Product();
        product.setProductId(entity.productId);
        product.setName(entity.name);
        product.setDescription(entity.description);
        product.setPrice(entity.price);
        product.setBrand(entity.brand);
        product.setStockQuantity(entity.stockQuantity);
        product.setMaxBuyingLimit(entity.maxBuyingLimit);
        product.setAvailabilityStatus(entity.availabilityStatus);
        product.setDiscountPercent(entity.discountPercent);
        product.setMRP(entity.mrp);
        product.setAverageRating(entity.averageRating);
        product.setRatingCount(entity.ratingCount);
        product.setReviewCount(entity.reviewCount);
        product.setReviewMap(ProductConverters.toMap(entity.reviewMapJson));
        product.setRatingMap(ProductConverters.toDoubleMap(entity.ratingMapJson));
        product.setVariantTitle(entity.variantTitle);
        product.setVariantMap(ProductConverters.toObjectMap(entity.variantMapJson));
        product.setCostPrice(entity.costPrice);
        product.setSellerId(entity.sellerId);
        product.setCategoryId(entity.categoryId);
        product.setImageUrls(ProductConverters.toStrings(entity.imageUrlsJson));
        product.setTagsLowercase(ProductConverters.toStrings(entity.tagsLowercaseJson));
        product.setNew(entity.isNew);
        product.setActive(entity.isActive);
        product.setSchemaVersion(entity.schemaVersion);
        product.setSpecifications(ProductConverters.toMap(entity.specificationsJson));
        product.setCreatedAt(entity.createdAt == 0 ? null : new Date(entity.createdAt));
        product.setUpdatedAt(entity.updatedAt == 0 ? null : new Date(entity.updatedAt));
        product.setClicks(entity.clicks);
        product.setExpiryDate(entity.expiryDate == 0 ? null : entity.expiryDate);
        return product;
    }

    private static long parseExpiryDate(Object value) {
        if (value == null) return 0;
        if (value instanceof Timestamp) {
            return ((Timestamp) value).toDate().getTime();
        }

        if (value instanceof Date) {
            return ((Date) value).getTime();
        }
        if (value instanceof Long) {
            return (Long) value;
        }
        if (value instanceof Double) {
            return ((Double) value).longValue();
        }
        return 0;
    }

    private static java.util.Map<String, Object> normalizeVariantMap(java.util.Map<String, Object> variants) {
        java.util.Map<String, Object> normalized = new java.util.HashMap<>();
        if (variants == null) return normalized;
        for (java.util.Map.Entry<String, Object> entry : variants.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof DocumentReference) {
                normalized.put(entry.getKey(), ((DocumentReference) value).getId());
            } else if (value != null) {
                normalized.put(entry.getKey(), String.valueOf(value));
            }
        }
        return normalized;
    }
}
