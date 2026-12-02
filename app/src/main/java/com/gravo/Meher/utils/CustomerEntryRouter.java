package com.gravo.Meher.utils;

import android.app.Activity;
import android.content.Intent;
import com.gravo.Meher.ui.activities.SplashActivity;

public final class CustomerEntryRouter {
    private CustomerEntryRouter() { }
    public static void restart(Activity activity) {
        Intent intent = new Intent(activity, SplashActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        activity.startActivity(intent);
        activity.finish();
    }

    public static void restartForHome(Activity activity, boolean openCart) {
        Intent intent = new Intent(activity, SplashActivity.class);
        intent.putExtra("ENTRY_OPEN_CART", openCart);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        activity.startActivity(intent);
        activity.finish();
    }
}
