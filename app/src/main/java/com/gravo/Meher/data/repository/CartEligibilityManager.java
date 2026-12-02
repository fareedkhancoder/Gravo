package com.gravo.Meher.data.repository;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import com.google.firebase.auth.FirebaseAuth;

public class CartEligibilityManager {

    private static final String TAG = "CartEligibilityManager";
    private static final String PREFS_NAME = "GravoCartPrefs";

    // SharedPreferences Keys
    public static final String KEY_SELECTED_DELIVERY_TYPE = "selected_delivery_type";
    public static final String KEY_CART_LAST_MODIFIED_AT = "cart_last_modified_at";

    public static final String TYPE_NORMAL = "NORMAL";
    public static final String TYPE_INSTANT = "INSTANT";

    private static SharedPreferences getPrefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Saves the currently selected delivery type ("NORMAL" or "INSTANT") persistently.
     */
    public static void saveSelectedDeliveryType(Context context, String deliveryType) {
        if (context == null) return;
        String typeToSave = TYPE_INSTANT.equalsIgnoreCase(deliveryType) ? TYPE_INSTANT : TYPE_NORMAL;
        getPrefs(context).edit()
                .putString(userKey(KEY_SELECTED_DELIVERY_TYPE), typeToSave)
                .apply();
        Log.d(TAG, "Saved selected_delivery_type: " + typeToSave);
    }

    /**
     * Retrieves the saved delivery type, defaulting to "NORMAL" if not set or invalid.
     */
    public static String getSelectedDeliveryType(Context context) {
        if (context == null) return TYPE_NORMAL;
        String saved = getPrefs(context).getString(userKey(KEY_SELECTED_DELIVERY_TYPE), TYPE_NORMAL);
        return TYPE_INSTANT.equalsIgnoreCase(saved) ? TYPE_INSTANT : TYPE_NORMAL;
    }

    /**
     * Centralized method to record a successful cart modification timestamp.
     */
    public static void recordCartModification(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        getPrefs(context).edit()
                .putLong(userKey(KEY_CART_LAST_MODIFIED_AT), now)
                .apply();
        Log.d(TAG, "Recorded cart modification timestamp: " + now);
    }

    /**
     * Records a successful free delivery eligibility check response from Firebase for a specific delivery type.
     */
    public static void recordEligibilityCheckSuccess(Context context, String uid, String addressId,
                                                      String deliveryType, boolean isEligible,
                                                      String message, String pincode,
                                                      long pricingVersion) {
        if (context == null) return;
        String typeKey = TYPE_INSTANT.equalsIgnoreCase(deliveryType) ? TYPE_INSTANT : TYPE_NORMAL;
        long now = System.currentTimeMillis();

        getPrefs(context).edit()
                .putLong("free_delivery_last_checked_at_" + typeKey, now)
                .putString("free_delivery_cached_uid_" + typeKey, uid)
                .putString("free_delivery_cached_address_id_" + typeKey, addressId)
                .putBoolean("free_delivery_cached_eligible_" + typeKey, isEligible)
                .putString("free_delivery_cached_message_" + typeKey, message != null ? message : "")
                .putString("free_delivery_cached_pincode_" + typeKey, pincode != null ? pincode : "")
                .putLong("free_delivery_cached_pricing_version_" + typeKey, pricingVersion)
                .apply();

        Log.d(TAG, "Recorded eligibility check success for " + typeKey + ", address: " + addressId + ", eligible: " + isEligible);
    }

    /**
     * Determines whether the cached eligibility response is valid for the given context and delivery type.
     */
    public static boolean isCacheValid(Context context, String uid, String addressId, String deliveryType,
                                       long currentPricingVersion) {
        if (context == null || uid == null || addressId == null || deliveryType == null) {
            return false;
        }

        String typeKey = TYPE_INSTANT.equalsIgnoreCase(deliveryType) ? TYPE_INSTANT : TYPE_NORMAL;
        SharedPreferences prefs = getPrefs(context);

        String cachedUid = prefs.getString("free_delivery_cached_uid_" + typeKey, null);
        String cachedAddressId = prefs.getString("free_delivery_cached_address_id_" + typeKey, null);
        long lastCheckedAt = prefs.getLong("free_delivery_last_checked_at_" + typeKey, 0);
        long cachedPricingVersion = prefs.getLong("free_delivery_cached_pricing_version_" + typeKey, -1);

        if (!uid.equals(cachedUid) || !addressId.equals(cachedAddressId)) {
            return false;
        }

        if (lastCheckedAt <= 0 || currentPricingVersion < 0 || cachedPricingVersion < 0
                || cachedPricingVersion != currentPricingVersion) {
            return false; // Never checked or check failed
        }

        long cartLastModifiedAt = prefs.getLong(userKey(KEY_CART_LAST_MODIFIED_AT), 0);

        // Cache is valid if cart has NOT been modified after the last check
        return cartLastModifiedAt <= lastCheckedAt;
    }

    /**
     * Retrieves the cached eligibility result for the given delivery type.
     */
    public static EligibilityResult getCachedEligibility(Context context, String deliveryType) {
        if (context == null) return null;
        String typeKey = TYPE_INSTANT.equalsIgnoreCase(deliveryType) ? TYPE_INSTANT : TYPE_NORMAL;
        SharedPreferences prefs = getPrefs(context);

        boolean isEligible = prefs.getBoolean("free_delivery_cached_eligible_" + typeKey, false);
        String message = prefs.getString("free_delivery_cached_message_" + typeKey, "");
        String pincode = prefs.getString("free_delivery_cached_pincode_" + typeKey, "");
        long pricingVersion = prefs.getLong("free_delivery_cached_pricing_version_" + typeKey, -1);

        return new EligibilityResult(isEligible, message, pincode, pricingVersion);
    }

    /**
     * Clears user eligibility cache on account switch or logout.
     */
    public static void clearUserCache(Context context) {
        if (context == null) return;
        getPrefs(context).edit()
                .remove("free_delivery_last_checked_at_NORMAL")
                .remove("free_delivery_cached_uid_NORMAL")
                .remove("free_delivery_cached_address_id_NORMAL")
                .remove("free_delivery_cached_eligible_NORMAL")
                .remove("free_delivery_cached_message_NORMAL")
                .remove("free_delivery_cached_pincode_NORMAL")
                .remove("free_delivery_cached_pricing_version_NORMAL")
                .remove("free_delivery_last_checked_at_INSTANT")
                .remove("free_delivery_cached_uid_INSTANT")
                .remove("free_delivery_cached_address_id_INSTANT")
                .remove("free_delivery_cached_eligible_INSTANT")
                .remove("free_delivery_cached_message_INSTANT")
                .remove("free_delivery_cached_pincode_INSTANT")
                .remove("free_delivery_cached_pricing_version_INSTANT")
                .apply();
        Log.d(TAG, "Cleared user eligibility cache.");
    }

    public static class EligibilityResult {
        public final boolean isEligible;
        public final String message;
        public final String pincode;
        public final long pricingVersion;

        public EligibilityResult(boolean isEligible, String message, String pincode, long pricingVersion) {
            this.isEligible = isEligible;
            this.message = message;
            this.pincode = pincode;
            this.pricingVersion = pricingVersion;
        }
    }

    private static String userKey(String key) {
        com.google.firebase.auth.FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        String uid = user == null ? "anonymous" : user.getUid();
        return key + "_" + uid;
    }
}
