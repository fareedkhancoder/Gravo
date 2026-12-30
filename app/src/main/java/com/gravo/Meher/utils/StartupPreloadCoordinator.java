package com.gravo.Meher.utils;

import android.app.Activity;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.FutureTarget;
import com.bumptech.glide.request.RequestOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.gravo.Meher.data.repository.ProductRepository;
import com.gravo.Meher.models.Address;
import com.gravo.Meher.models.Banner;
import com.gravo.Meher.models.Category;
import com.gravo.Meher.models.Product;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import com.gravo.Meher.MyApplication;

/**
 * Coordinates the authenticated, address-dependent data needed before Home is shown.
 * The repository remains responsible for Room caching and its existing freshness rules.
 */
public final class StartupPreloadCoordinator {

    private static final String TAG = "StartupPreload";
    private static final int PRODUCT_LIMIT = 50;
    private static final int PRIORITY_CATEGORY_LIMIT = 10;
    private static final int PRIORITY_PRODUCT_LIMIT = 10;
    private static final long IMAGE_TIMEOUT_SECONDS = 4L;

    public interface Callback {
        void onStage(String message);
        void onAddressRequired();
        void onReady();
        void onFailure(String message);
    }

    private final ProductRepository repository;
    private final Context appContext;
    private final FirebaseFirestore firestore = FirebaseFirestore.getInstance();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService imageWorkers = Executors.newFixedThreadPool(4);
    private boolean running;
    private int generation;
    private String activeUid;

    public StartupPreloadCoordinator(android.content.Context context) {
        appContext = context.getApplicationContext();
        ProductRepository sharedRepository = MyApplication.getProductRepository();
        repository = sharedRepository != null
                ? sharedRepository
                : new ProductRepository(appContext);
    }

    public synchronized void start(Activity activity, Callback callback) {
        if (running) return;
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null) {
            postFailure(callback, "Please sign in again.");
            return;
        }
        activeUid = user.getUid();
        running = true;
        final int requestGeneration = ++generation;
        postStage(callback, "Preparing your account...");

        // Reuse verified data from CustomerEntryCoordinator if available to eliminate duplicate network calls
        Address verifiedAddress = CustomerEntryCoordinator.getVerifiedAddress(user.getUid());
        DocumentSnapshot verifiedPincodeDoc = CustomerEntryCoordinator.getVerifiedPincodeDoc(user.getUid());

        if (verifiedAddress != null && verifiedPincodeDoc != null && verifiedPincodeDoc.exists()) {
            postStage(callback, "Fetching products...");
            preloadFromPincode(activity, verifiedPincodeDoc, callback, requestGeneration);
            return;
        }

        repository.getDefaultAddressFromServer(user.getUid(), new ProductRepository.DefaultAddressCallback() {
            @Override
            public void onAddressFound(Address address) {
                if (!isCurrent(requestGeneration)) return;
                if (address == null || address.getPincode() == null ||
                        address.getPincode().trim().isEmpty()) {
                    finishAddressRequired(callback, requestGeneration);
                    return;
                }
                preload(activity, address.getPincode().trim(), callback, requestGeneration);
            }

            @Override
            public void onAddressNotFound() {
                finishAddressRequired(callback, requestGeneration);
            }

            @Override
            public void onFailure(Exception error) {
                Log.w(TAG, "Unable to load default address", error);
                finishFailure(callback, requestGeneration,
                        "We couldn't verify your delivery address. Check your connection and retry.");
            }
        });
    }

    public synchronized void cancel() {
        generation++;
        running = false;
    }

    public void shutdown() {
        cancel();
        imageWorkers.shutdownNow();
    }

    private void preload(Activity activity, String pincode, Callback callback, int requestGeneration) {
        postStage(callback, "Loading your delivery address...");
        firestore.collection("analytics").document("pincode-" + pincode).get()
                .addOnSuccessListener(snapshot -> {
                    if (!isCurrent(requestGeneration)) return;
                    if (!snapshot.exists() || !Boolean.TRUE.equals(snapshot.getBoolean("isServiceable"))) {
                        finishFailure(callback, requestGeneration,
                                "Delivery is not available for this pincode.");
                        return;
                    }
                    postStage(callback, "Fetching products...");
                    preloadFromPincode(activity, snapshot, callback, requestGeneration);
                })
                .addOnFailureListener(error -> {
                    Log.w(TAG, "Pincode preload failed", error);
                    finishFailure(callback, requestGeneration,
                            "We couldn't verify delivery availability. Check your connection and retry.");
                });
    }

    @SuppressWarnings("unchecked")
    private void preloadFromPincode(Activity activity, DocumentSnapshot snapshot,
                                     Callback callback, int requestGeneration) {
        Set<String> productIds = new LinkedHashSet<>();
        Object productObject = snapshot.get("productIds");
        if (productObject == null) productObject = snapshot.get("productsIds");
        if (productObject instanceof java.util.Map) {
            productIds.addAll(((java.util.Map<String, Object>) productObject).keySet());
        } else if (productObject instanceof List) {
            for (Object value : (List<?>) productObject) {
                if (value != null) productIds.add(String.valueOf(value));
            }
        }
        List<String> firstProducts = new ArrayList<>(productIds);
        if (firstProducts.size() > PRODUCT_LIMIT) {
            firstProducts = new ArrayList<>(firstProducts.subList(0, PRODUCT_LIMIT));
        }

        List<String> bannerIds = new ArrayList<>();
        Object bannerObject = snapshot.get("banners");
        if (bannerObject instanceof List) {
            for (Object value : (List<?>) bannerObject) {
                if (value != null) bannerIds.add(String.valueOf(value));
            }
        }

        final List<String> productBatch = firstProducts;
        final List<String> banners = bannerIds;
        List<List<String>> productBatches = new ArrayList<>();
        for (int start = 0; start < productBatch.size(); start += 25) {
            productBatches.add(new ArrayList<>(productBatch.subList(
                    start, Math.min(start + 25, productBatch.size()))));
        }

        // Accurately calculate total expected requests: product batches + banners request (if any) + categories request
        int totalRequests = productBatches.size() + 1 + (banners.isEmpty() ? 0 : 1);
        AtomicInteger pendingData = new AtomicInteger(totalRequests);
        AtomicBoolean dataFinished = new AtomicBoolean(false);
        AtomicBoolean criticalFailure = new AtomicBoolean(false);

        List<Product> products = new ArrayList<>();
        List<Banner> loadedBanners = new ArrayList<>();
        List<Category> categories = new ArrayList<>();

        Runnable oneDataRequestFinished = () -> {
            if (pendingData.decrementAndGet() == 0 && dataFinished.compareAndSet(false, true)) {
                if (criticalFailure.get() && categories.isEmpty() && products.isEmpty()) {
                    finishFailure(callback, requestGeneration,
                            "We couldn't load your Gravo storefront. Check your connection and retry.");
                } else {
                    preloadImagesAndFinish(products, loadedBanners, categories,
                            callback, requestGeneration);
                }
            }
        };

        if (productBatches.isEmpty()) {
            // If no products in pincode doc, decrement count for product batch
            // (handled by totalRequests logic)
        }

        for (List<String> batch : productBatches) {
            repository.getProducts(batch, new ProductRepository.ProductsCallback() {
                @Override public void onSuccess(List<Product> value) {
                    if (value != null) products.addAll(value);
                    oneDataRequestFinished.run();
                }
                @Override public void onFailure(Exception error) {
                    Log.w(TAG, "Product batch load failed non-fatally", error);
                    oneDataRequestFinished.run();
                }
            });
        }

        if (!banners.isEmpty()) {
            repository.getBanners(banners, new ProductRepository.BannersCallback() {
                @Override public void onSuccess(List<Banner> value) {
                    if (value != null) loadedBanners.addAll(value);
                    oneDataRequestFinished.run();
                }
                @Override public void onFailure(Exception error) {
                    Log.w(TAG, "Banner load failed non-fatally", error);
                    oneDataRequestFinished.run();
                }
            });
        }

        repository.getCategories(new ProductRepository.CategoriesCallback() {
            @Override public void onSuccess(List<Category> value) {
                if (value != null) categories.addAll(value);
                oneDataRequestFinished.run();
            }
            @Override public void onFailure(Exception error) {
                Log.w(TAG, "Categories load failed", error);
                criticalFailure.set(true);
                oneDataRequestFinished.run();
            }
        });
    }

    private void preloadImagesAndFinish(List<Product> products,
                                        List<Banner> loadedBanners, List<Category> categories,
                                        Callback callback, int requestGeneration) {
        if (!isCurrent(requestGeneration)) return;
        postStage(callback, "Loading your storefront...");
        Set<String> imageUrls = new LinkedHashSet<>();

        for (Banner banner : loadedBanners) {
            if (banner != null) addUrl(imageUrls, banner.getImageUrl());
        }

        int categoryCount = 0;
        for (Category category : categories) {
            if (category != null && categoryCount++ < PRIORITY_CATEGORY_LIMIT) {
                addUrl(imageUrls, category.getIconUrl());
            }
        }

        int productCount = 0;
        for (Product product : products) {
            if (product != null && productCount++ < PRIORITY_PRODUCT_LIMIT) {
                String thumbUrl = product.getThumbnailUrl();
                if (thumbUrl != null) {
                    addUrl(imageUrls, thumbUrl);
                }
            }
        }

        // Finish immediately so Home UI is displayed without waiting for image network prefetching
        if (isCurrent(requestGeneration)) {
            finishReady(callback, requestGeneration);
        }

        // Asynchronously prefetch images in background thread pool to populate Glide disk cache
        if (!imageUrls.isEmpty()) {
            prefetchImagesAsync(imageUrls);
        }
    }

    private void prefetchImagesAsync(Set<String> urls) {
        if (urls == null || urls.isEmpty() || !isNetworkAvailable()) return;
        RequestOptions cacheOptions = new RequestOptions()
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .override(512, 512);

        for (String url : urls) {
            imageWorkers.execute(() -> {
                FutureTarget<?> target = null;
                try {
                    target = Glide.with(appContext).downloadOnly().load(url)
                            .apply(cacheOptions).submit(512, 512);
                    target.get(IMAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                } finally {
                    if (target != null) Glide.with(appContext).clear(target);
                }
            });
        }
    }

    private boolean isNetworkAvailable() {
        ConnectivityManager connectivityManager =
                (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) return false;

        Network activeNetwork = connectivityManager.getActiveNetwork();
        NetworkCapabilities capabilities =
                activeNetwork == null
                        ? null
                        : connectivityManager.getNetworkCapabilities(activeNetwork);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private boolean addUrl(Set<String> urls, String value) {
        if (value != null && (value.startsWith("http://") || value.startsWith("https://"))) {
            urls.add(value);
            return true;
        }
        return false;
    }

    private boolean isCurrent(int requestGeneration) {
        FirebaseUser current = FirebaseAuth.getInstance().getCurrentUser();
        return running && generation == requestGeneration && current != null
                && activeUid != null && activeUid.equals(current.getUid());
    }

    private void finishAddressRequired(Callback callback, int requestGeneration) {
        if (!isCurrent(requestGeneration)) return;
        running = false;
        postMain(callback::onAddressRequired);
    }

    private void finishReady(Callback callback, int requestGeneration) {
        if (!isCurrent(requestGeneration)) return;
        running = false;
        postStage(callback, "Finalizing your experience...");
        postMain(callback::onReady);
    }

    private void finishFailure(Callback callback, int requestGeneration, String message) {
        if (!isCurrent(requestGeneration)) return;
        running = false;
        postMain(() -> callback.onFailure(message));
    }

    private void postStage(Callback callback, String message) {
        postMain(() -> callback.onStage(message));
    }

    private void postFailure(Callback callback, String message) {
        postMain(() -> callback.onFailure(message));
    }

    private void postMain(Runnable action) {
        mainHandler.post(action);
    }
}
