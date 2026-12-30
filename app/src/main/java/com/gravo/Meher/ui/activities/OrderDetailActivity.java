package com.gravo.Meher.ui.activities;

import com.gravo.Meher.R;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.gravo.Meher.ui.adapters.OrderDetailAdapter;
import com.gravo.Meher.data.local.LocalCartManager;
import com.gravo.Meher.models.Address;
import com.gravo.Meher.models.CartItem;
import com.gravo.Meher.utils.OrderId;
import com.razorpay.Checkout;
import com.razorpay.PaymentData;
import com.razorpay.PaymentResultWithDataListener;

import org.json.JSONObject;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import com.gravo.Meher.models.Order;

/**
 * OrderDetailActivity serves as a strictly read-only review screen for server-validated checkout data.
 * Displays validated cart items, delivery address, delivery type, payment method, charges, and grand total.
 */
public class OrderDetailActivity extends AppCompatActivity implements PaymentResultWithDataListener {

    private static final String TAG = "OrderDetailActivity";

    // Intent Extra Constants
    public static final String EXTRA_DELIVERY_ID = "DELIVERY_ID";
    public static final String EXTRA_DELIVERY_TYPE = "DELIVERY_TYPE";
    public static final String EXTRA_SLOT = "SLOT";
    public static final String EXTRA_PAYMENT_METHOD = "PAYMENT_METHOD";
    public static final String EXTRA_DELIVERY_CHARGE = "DELIVERY_CHARGE";
    public static final String EXTRA_TOTAL_BILL = "TOTAL_BILL";
    public static final String EXTRA_ADDRESS_JSON = "ADDRESS_JSON";
    public static final String EXTRA_CART_ITEMS_JSON = "CART_ITEMS_JSON";

    // Data State
    private String deliveryId;
    private String deliveryType;
    private String slot;
    private String paymentMethod;
    private double deliveryCharge;
    private double totalBill;
    private Address deliveryAddress;
    private List<CartItem> cartItems = new ArrayList<>();
    private String activeOrderId = null;
    private String pendingClientRequestId = null;
    private boolean isProcessingOrder = false;
    private boolean isVerifyingPayment = false;
    private boolean cancelRequested = false;
    private boolean isCancellingCheckout = false;
    private AlertDialog cancellationDialog;

    // UI Views
    private ImageView btnBack;
    private TextView tvRecipientName;
    private TextView tvFullAddress;
    private TextView tvDeliveryType;
    private TextView tvPaymentMethod;
    private TextView tvOrderItemsTitle;
    private RecyclerView rvOrderItems;
    private TextView tvSubtotal;
    private TextView tvDeliveryFee;
    private TextView tvGrandTotal;
    private TextView tvBottomGrandTotal;
    private View btnContinue;
    private View loadingOverlay;
    private TextView tvLoadingMessage;

    private OrderDetailAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_order_detail);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        // Initialize Razorpay
        Checkout.preload(getApplicationContext());

        if (savedInstanceState != null) {
            activeOrderId = savedInstanceState.getString("ACTIVE_ORDER_ID");
            pendingClientRequestId = savedInstanceState.getString("PENDING_CLIENT_REQUEST_ID");
            totalBill = savedInstanceState.getDouble("TOTAL_BILL", totalBill);
        }

        initViews();
        parseIntentData();
        setupRecyclerView();
        bindDataToUi();
        setupListeners();
        setupBackPressRouting();
    }

    private void initViews() {
        btnBack = findViewById(R.id.btnBack);
        tvRecipientName = findViewById(R.id.tvRecipientName);
        tvFullAddress = findViewById(R.id.tvFullAddress);
        tvDeliveryType = findViewById(R.id.tvDeliveryType);
        tvPaymentMethod = findViewById(R.id.tvPaymentMethod);
        tvOrderItemsTitle = findViewById(R.id.tvOrderItemsTitle);
        rvOrderItems = findViewById(R.id.rvOrderItems);
        tvSubtotal = findViewById(R.id.tvSubtotal);
        tvDeliveryFee = findViewById(R.id.tvDeliveryFee);
        tvGrandTotal = findViewById(R.id.tvGrandTotal);
        tvBottomGrandTotal = findViewById(R.id.tvBottomGrandTotal);
        btnContinue = findViewById(R.id.btnContinue);
        loadingOverlay = findViewById(R.id.loadingOverlay);
        tvLoadingMessage = findViewById(R.id.tvLoadingMessage);
    }

    private void parseIntentData() {
        Intent intent = getIntent();
        if (intent == null) {
            Toast.makeText(this, "Order details unavailable.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        deliveryId = intent.getStringExtra(EXTRA_DELIVERY_ID);
        deliveryType = intent.getStringExtra(EXTRA_DELIVERY_TYPE);
        slot = intent.getStringExtra(EXTRA_SLOT);
        paymentMethod = intent.getStringExtra(EXTRA_PAYMENT_METHOD);
        deliveryCharge = intent.getDoubleExtra(EXTRA_DELIVERY_CHARGE, 0.0);
        totalBill = intent.getDoubleExtra(EXTRA_TOTAL_BILL, 0.0);

        String addressJson = intent.getStringExtra(EXTRA_ADDRESS_JSON);
        if (!TextUtils.isEmpty(addressJson)) {
            try {
                deliveryAddress = new Gson().fromJson(addressJson, Address.class);
            } catch (Exception e) {
                Log.e(TAG, "Error parsing address JSON", e);
            }
        }

        String cartItemsJson = intent.getStringExtra(EXTRA_CART_ITEMS_JSON);
        if (!TextUtils.isEmpty(cartItemsJson)) {
            try {
                Type type = new TypeToken<List<CartItem>>() {}.getType();
                List<CartItem> parsedList = new Gson().fromJson(cartItemsJson, type);
                if (parsedList != null) {
                    cartItems.addAll(parsedList);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error parsing cart items JSON", e);
            }
        }
    }

    private void setupRecyclerView() {
        rvOrderItems.setLayoutManager(new LinearLayoutManager(this));
        adapter = new OrderDetailAdapter(this, cartItems);
        rvOrderItems.setAdapter(adapter);
    }

    private void bindDataToUi() {
        // Address
        if (deliveryAddress != null) {
            String name = deliveryAddress.getFullName() != null ? deliveryAddress.getFullName() : "Recipient";
            String phone = deliveryAddress.getPhone() != null ? deliveryAddress.getPhone() : "";
            tvRecipientName.setText(phone.isEmpty() ? name : name + " (" + phone + ")");

            StringBuilder sb = new StringBuilder();
            if (!TextUtils.isEmpty(deliveryAddress.getHouseNo())) sb.append(deliveryAddress.getHouseNo()).append(", ");
            if (!TextUtils.isEmpty(deliveryAddress.getStreet())) sb.append(deliveryAddress.getStreet()).append(", ");
            if (!TextUtils.isEmpty(deliveryAddress.getLandmark())) sb.append(deliveryAddress.getLandmark()).append(", ");
            if (!TextUtils.isEmpty(deliveryAddress.getCity())) sb.append(deliveryAddress.getCity()).append(", ");
            if (!TextUtils.isEmpty(deliveryAddress.getState())) sb.append(deliveryAddress.getState());
            if (!TextUtils.isEmpty(deliveryAddress.getPincode())) sb.append(" - ").append(deliveryAddress.getPincode());

            tvFullAddress.setText(sb.toString().trim());
        } else {
            tvRecipientName.setText("Delivery Address");
            tvFullAddress.setText("Address details provided.");
        }

        // Delivery Type
        if (!TextUtils.isEmpty(slot)) {
            tvDeliveryType.setText(slot);
        } else if ("INSTANT".equalsIgnoreCase(deliveryType)) {
            tvDeliveryType.setText("Instant Delivery (30-45 mins)");
        } else {
            tvDeliveryType.setText("Standard Delivery");
        }

        // Payment Method
        if ("COD".equalsIgnoreCase(paymentMethod)) {
            tvPaymentMethod.setText("Cash on Delivery (COD)");
        } else if ("RAZORPAY".equalsIgnoreCase(paymentMethod)) {
            tvPaymentMethod.setText("Online Payment (Razorpay)");
        } else {
            tvPaymentMethod.setText(paymentMethod != null ? paymentMethod : "Online");
        }

        // Order Items Title
        int totalQuantity = 0;
        for (CartItem item : cartItems) {
            if (item != null) {
                totalQuantity += Math.max(1, item.getQuantity());
            }
        }
        tvOrderItemsTitle.setText(String.format(Locale.US, "Order Items (%d)", totalQuantity));

        // Subtotal & Charges
        double itemsSubtotal = Math.max(0.0, totalBill - deliveryCharge);
        tvSubtotal.setText(String.format(Locale.US, "₹%.2f", itemsSubtotal));

        if (deliveryCharge <= 0.0) {
            tvDeliveryFee.setText("FREE");
            tvDeliveryFee.setTextColor(0xFF12B76A); // Green
        } else {
            tvDeliveryFee.setText(String.format(Locale.US, "₹%.2f", deliveryCharge));
            tvDeliveryFee.setTextColor(0xFF111827);
        }

        String formattedGrandTotal = String.format(Locale.US, "₹%.2f", totalBill);
        tvGrandTotal.setText(formattedGrandTotal);
        tvBottomGrandTotal.setText(formattedGrandTotal);
    }

    private void setupListeners() {
        if (btnBack != null) {
            btnBack.setOnClickListener(v -> showCancellationDialog());
        }

        if (btnContinue != null) {
            btnContinue.setOnClickListener(v -> handleContinueClick());
        }
    }

    /**
     * Requirement: Back press routing on OrderDetailActivity should trigger a checkout cancellation confirmation dialog.
     */
    private void setupBackPressRouting() {
        OnBackPressedCallback callback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                showCancellationDialog();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, callback);
    }

    private void showCancellationDialog() {
        if (isVerifyingPayment || isCancellingCheckout || isFinishing() || isDestroyed()) {
            return;
        }
        if (cancellationDialog != null && cancellationDialog.isShowing()) {
            return;
        }
        cancellationDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Cancel Checkout?")
                .setMessage("Are you sure you want to cancel your checkout? Your cart items will remain saved.")
                .setPositiveButton("Yes, Cancel", (dialog, which) -> confirmCancelCheckout())
                .setNegativeButton("Continue Checkout", (dialog, which) -> dialog.dismiss())
                .setCancelable(true)
                .show();
    }

    private void confirmCancelCheckout() {
        if (isVerifyingPayment || isCancellingCheckout) {
            return;
        }
        cancelRequested = true;
        if (activeOrderId != null) {
            cancelPendingCheckoutAndFinish(activeOrderId);
        } else if (isProcessingOrder) {
            showLoading("Cancelling checkout...");
        } else {
            finish();
        }
    }

    private void cancelPendingCheckoutAndFinish(String orderId) {
        if (isCancellingCheckout) {
            return;
        }
        if (TextUtils.isEmpty(orderId)) {
            if (!isFinishing() && !isDestroyed()) {
                hideLoading();
                finish();
            }
            return;
        }
        isCancellingCheckout = true;
        if (!isFinishing() && !isDestroyed()) {
            showLoading("Cancelling checkout...");
        }

        FirebaseFunctions.getInstance()
                .getHttpsCallable("cancelPendingCheckout")
                .call(Collections.singletonMap("orderId", orderId))
                .addOnSuccessListener(result -> {
                    activeOrderId = null;
                    pendingClientRequestId = null;
                    isProcessingOrder = false;
                    isCancellingCheckout = false;
                    if (!isFinishing() && !isDestroyed()) {
                        hideLoading();
                        finish();
                    }
                })
                .addOnFailureListener(error -> {
                    Log.w(TAG, "cancelPendingCheckout failed for order " + orderId, error);
                    isProcessingOrder = false;
                    isCancellingCheckout = false;
                    if (!isFinishing() && !isDestroyed()) {
                        hideLoading();
                        String msg = error != null && !TextUtils.isEmpty(error.getLocalizedMessage())
                                ? error.getLocalizedMessage()
                                : "Unable to cancel pending checkout. Please try again.";
                        Toast.makeText(OrderDetailActivity.this, msg, Toast.LENGTH_LONG).show();
                    }
                });
    }

    // =========================================================================
    // ORDER CREATION & PAYMENT FLOW
    // =========================================================================

    private void handleContinueClick() {
        if (isProcessingOrder || isVerifyingPayment || isCancellingCheckout || cancelRequested) {
            return;
        }
        if ("COD".equalsIgnoreCase(paymentMethod)) {
            processCodOrder();
        } else {
            processRazorpayOrder();
        }
    }

    /**
     * Calls `createOrder` Cloud Function for Cash on Delivery (COD), then confirms COD reservation.
     */
    @SuppressWarnings("unchecked")
    private void processCodOrder() {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) {
            Toast.makeText(this, "Please log in to place your order.", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(this, MainActivity.class);
            startActivity(intent);
            return;
        }
        cancelRequested = false;
        isProcessingOrder = true;
        showLoading("Placing your order...");

        if (!TextUtils.isEmpty(activeOrderId)) {
            isProcessingOrder = false;
            hideLoading();
            LocalCartManager.clearCart(OrderDetailActivity.this);
            navigateToSuccessScreen(activeOrderId);
            return;
        }

        if (pendingClientRequestId == null) {
            pendingClientRequestId = UUID.randomUUID().toString();
        }

        Map<String, Object> payload = new HashMap<>();
        payload.put("addressId", deliveryId);
        payload.put("deliveryType", "INSTANT".equalsIgnoreCase(deliveryType) ? "INSTANT" : "NORMAL");
        if (slot != null) {
            payload.put("slot", slot);
        }
        payload.put("paymentMethod", "COD");
        payload.put("clientRequestId", pendingClientRequestId);

        currentUser.getIdToken(false)
                .addOnSuccessListener(tokenResult -> {
                    if (isFinishing() || isDestroyed()) {
                        isProcessingOrder = false;
                        return;
                    }
                    if (cancelRequested) {
                        isProcessingOrder = false;
                        hideLoading();
                        finish();
                        return;
                    }
                    FirebaseFunctions.getInstance()
                            .getHttpsCallable("createOrder")
                            .call(payload)
                            .addOnSuccessListener(result -> {
                                isProcessingOrder = false;
                                Map<String, Object> resData = (Map<String, Object>) result.getData();
                                if (resData == null || !resData.containsKey("orderId")) {
                                    if (!isFinishing() && !isDestroyed()) {
                                        hideLoading();
                                        if (cancelRequested) {
                                            finish();
                                        } else {
                                            Toast.makeText(OrderDetailActivity.this, "Order creation failed. Please try again.", Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                    return;
                                }

                                Object returnedOrderId = resData.get("orderId");
                                String orderId = returnedOrderId instanceof String
                                        ? (String) returnedOrderId : "";
                                if (!OrderId.isSupported(orderId)) {
                                    if (!isFinishing() && !isDestroyed()) {
                                        hideLoading();
                                        if (cancelRequested) {
                                            finish();
                                        } else {
                                            Toast.makeText(OrderDetailActivity.this,
                                                    "The server returned an invalid order ID.",
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                    return;
                                }

                                activeOrderId = orderId;
                                pendingClientRequestId = null;

                                if (cancelRequested) {
                                    cancelPendingCheckoutAndFinish(orderId);
                                    return;
                                }
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }

                                hideLoading();
                                LocalCartManager.clearCart(OrderDetailActivity.this);
                                navigateToSuccessScreen(orderId);
                            })
                            .addOnFailureListener(error -> {
                                isProcessingOrder = false;
                                if (isFinishing() || isDestroyed()) return;
                                hideLoading();
                                if (cancelRequested) {
                                    finish();
                                    return;
                                }
                                String msg = error != null && !TextUtils.isEmpty(error.getLocalizedMessage())
                                        ? error.getLocalizedMessage()
                                        : "Could not create order. Please try again.";
                                Toast.makeText(OrderDetailActivity.this, msg, Toast.LENGTH_LONG).show();
                            });
                })
                .addOnFailureListener(e -> {
                    isProcessingOrder = false;
                    if (isFinishing() || isDestroyed()) return;
                    hideLoading();
                    if (cancelRequested) {
                        finish();
                        return;
                    }
                    Toast.makeText(OrderDetailActivity.this, "Authentication failed. Please log in again.", Toast.LENGTH_LONG).show();
                });
    }



    private void promptPriceChangeConfirmation(double newTotal, Runnable onConfirm) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Price Updated")
                .setMessage(String.format(Locale.US, "The total bill has updated to ₹%.2f. Would you like to continue with the updated total?", newTotal))
                .setPositiveButton("Continue", (dialog, which) -> {
                    totalBill = newTotal;
                    bindDataToUi();
                    onConfirm.run();
                })
                .setNegativeButton("Cancel", (dialog, which) -> {
                    isProcessingOrder = false;
                    hideLoading();
                })
                .setCancelable(false)
                .show();
    }

    /**
     * Calls `createOrder` (if not already created) then `createRazorpayOrder` to launch Razorpay gateway checkout.
     */
    @SuppressWarnings("unchecked")
    private void processRazorpayOrder() {
        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) {
            Toast.makeText(this, "Please log in to place your order.", Toast.LENGTH_LONG).show();
            Intent intent = new Intent(this, MainActivity.class);
            startActivity(intent);
            return;
        }

        cancelRequested = false;
        isProcessingOrder = true;
        showLoading("Initializing payment...");

        if (!TextUtils.isEmpty(activeOrderId)) {
            currentUser.getIdToken(false)
                    .addOnSuccessListener(tokenResult -> {
                        if (isFinishing() || isDestroyed() || cancelRequested || TextUtils.isEmpty(activeOrderId)) {
                            isProcessingOrder = false;
                            return;
                        }
                        requestRazorpayOrderAndLaunch(activeOrderId);
                    })
                    .addOnFailureListener(e -> {
                        isProcessingOrder = false;
                        if (isFinishing() || isDestroyed()) return;
                        hideLoading();
                        if (!cancelRequested) {
                            Toast.makeText(OrderDetailActivity.this, "Authentication failed. Please log in again.", Toast.LENGTH_LONG).show();
                        }
                    });
            return;
        }

        if (pendingClientRequestId == null) {
            pendingClientRequestId = UUID.randomUUID().toString();
        }

        Map<String, Object> payload = new HashMap<>();
        payload.put("addressId", deliveryId);
        payload.put("deliveryType", "INSTANT".equalsIgnoreCase(deliveryType) ? "INSTANT" : "NORMAL");
        if (slot != null) {
            payload.put("slot", slot);
        }
        payload.put("paymentMethod", "RAZORPAY");
        payload.put("clientRequestId", pendingClientRequestId);

        currentUser.getIdToken(false)
                .addOnSuccessListener(tokenResult -> {
                    if (isFinishing() || isDestroyed()) {
                        isProcessingOrder = false;
                        return;
                    }
                    if (cancelRequested) {
                        isProcessingOrder = false;
                        hideLoading();
                        finish();
                        return;
                    }
                    FirebaseFunctions.getInstance()
                            .getHttpsCallable("createOrder")
                            .call(payload)
                            .addOnSuccessListener(result -> {
                                Map<String, Object> resData = (Map<String, Object>) result.getData();
                                if (resData == null || !resData.containsKey("orderId")) {
                                    isProcessingOrder = false;
                                    if (!isFinishing() && !isDestroyed()) {
                                        hideLoading();
                                        if (cancelRequested) {
                                            finish();
                                        } else {
                                            Toast.makeText(OrderDetailActivity.this, "Order creation failed.", Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                    return;
                                }

                                Object returnedOrderId = resData.get("orderId");
                                String orderId = returnedOrderId instanceof String
                                        ? (String) returnedOrderId : "";
                                if (!OrderId.isSupported(orderId)) {
                                    isProcessingOrder = false;
                                    if (!isFinishing() && !isDestroyed()) {
                                        hideLoading();
                                        if (cancelRequested) {
                                            finish();
                                        } else {
                                            Toast.makeText(OrderDetailActivity.this,
                                                    "The server returned an invalid order ID.",
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                    return;
                                }
                                activeOrderId = orderId;
                                pendingClientRequestId = null;

                                Number serverTotalAmount = resData.get("totalAmount") instanceof Number ? (Number) resData.get("totalAmount") : null;
                                Number serverAmountPaise = resData.get("amountPaise") instanceof Number ? (Number) resData.get("amountPaise") : null;
                                if (serverTotalAmount != null) {
                                    totalBill = serverTotalAmount.doubleValue();
                                } else if (serverAmountPaise != null) {
                                    totalBill = serverAmountPaise.doubleValue() / 100.0;
                                }

                                if (cancelRequested) {
                                    isProcessingOrder = false;
                                    cancelPendingCheckoutAndFinish(orderId);
                                    return;
                                }
                                if (isFinishing() || isDestroyed()) {
                                    isProcessingOrder = false;
                                    return;
                                }

                                requestRazorpayOrderAndLaunch(orderId);
                            })
                            .addOnFailureListener(error -> {
                                isProcessingOrder = false;
                                if (isFinishing() || isDestroyed()) return;
                                hideLoading();
                                if (cancelRequested) {
                                    finish();
                                    return;
                                }
                                String msg = error != null ? error.getLocalizedMessage() : "Order creation failed.";
                                Toast.makeText(OrderDetailActivity.this, msg, Toast.LENGTH_LONG).show();
                            });
                })
                .addOnFailureListener(e -> {
                    isProcessingOrder = false;
                    if (isFinishing() || isDestroyed()) return;
                    hideLoading();
                    if (cancelRequested) {
                        finish();
                        return;
                    }
                    Toast.makeText(OrderDetailActivity.this, "Authentication failed. Please log in again.", Toast.LENGTH_LONG).show();
                });
    }

    @SuppressWarnings("unchecked")
    private void requestRazorpayOrderAndLaunch(String orderId) {
        Map<String, Object> rzpPayload = new HashMap<>();
        rzpPayload.put("orderId", orderId);

        FirebaseFunctions.getInstance()
                .getHttpsCallable("createRazorpayOrder")
                .call(rzpPayload)
                .addOnSuccessListener(rzpResult -> {
                    isProcessingOrder = false;
                    if (isFinishing() || isDestroyed() || cancelRequested || isCancellingCheckout || TextUtils.isEmpty(activeOrderId)) {
                        return;
                    }
                    hideLoading();
                    Map<String, Object> rzpData = (Map<String, Object>) rzpResult.getData();
                    if (rzpData != null) {
                        String keyId = (String) rzpData.get("keyId");
                        String razorpayOrderId = (String) rzpData.get("razorpayOrderId");
                        launchRazorpayCheckout(keyId, razorpayOrderId, orderId);
                    } else {
                        Toast.makeText(OrderDetailActivity.this, "Failed to initialize payment gateway.", Toast.LENGTH_SHORT).show();
                    }
                })
                .addOnFailureListener(rzpErr -> {
                    isProcessingOrder = false;
                    if (isFinishing() || isDestroyed() || cancelRequested || isCancellingCheckout) {
                        return;
                    }
                    hideLoading();
                    String msg = rzpErr != null ? rzpErr.getLocalizedMessage() : "Payment setup failed.";
                    Toast.makeText(OrderDetailActivity.this, msg, Toast.LENGTH_LONG).show();
                });
    }

    private void launchRazorpayCheckout(String keyId, String razorpayOrderId, String orderId) {
        if (isFinishing() || isDestroyed() || cancelRequested || isCancellingCheckout) {
            return;
        }
        try {
            Checkout checkout = new Checkout();
            if (!TextUtils.isEmpty(keyId)) {
                checkout.setKeyID(keyId);
            }

            JSONObject options = new JSONObject();
            options.put("name", "Gravo");
            options.put("description", "Order #" + orderId);
            options.put("currency", "INR");
            options.put("amount", Math.round(totalBill * 100));
            options.put("order_id", razorpayOrderId);

            if (FirebaseAuth.getInstance().getCurrentUser() != null) {
                String email = FirebaseAuth.getInstance().getCurrentUser().getEmail();
                if (!TextUtils.isEmpty(email)) {
                    options.put("prefill.email", email);
                }
            }

            if (deliveryAddress != null && !TextUtils.isEmpty(deliveryAddress.getPhone())) {
                options.put("prefill.contact", deliveryAddress.getPhone());
            }

            checkout.open(this, options);
        } catch (Exception e) {
            Log.e(TAG, "Error launching Razorpay checkout", e);
            Toast.makeText(this, "Error starting payment: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // =========================================================================
    // RAZORPAY PAYMENT RESULT CALLBACKS
    // =========================================================================

    @SuppressWarnings("unchecked")
    @Override
    public void onPaymentSuccess(String razorpayPaymentId, PaymentData paymentData) {
        isProcessingOrder = false;
        isVerifyingPayment = true;
        if (cancellationDialog != null && cancellationDialog.isShowing()) {
            cancellationDialog.dismiss();
        }
        showLoading("Verifying payment...");

        String rzpOrderId = paymentData != null ? paymentData.getOrderId() : null;
        String rzpSignature = paymentData != null ? paymentData.getSignature() : null;

        Map<String, Object> verifyPayload = new HashMap<>();
        verifyPayload.put("orderId", activeOrderId);
        verifyPayload.put("razorpayPaymentId", razorpayPaymentId);
        verifyPayload.put("razorpayOrderId", rzpOrderId);
        verifyPayload.put("razorpaySignature", rzpSignature);

        FirebaseFunctions.getInstance()
                .getHttpsCallable("verifyRazorpayPayment")
                .call(verifyPayload)
                .addOnSuccessListener(res -> {
                    isVerifyingPayment = false;
                    if (isFinishing() || isDestroyed()) return;
                    hideLoading();
                    Map<String, Object> resData = res != null ? (Map<String, Object>) res.getData() : null;
                    String orderStatus = resData != null ? (String) resData.get("orderStatus") : null;
                    String paymentStatus = resData != null ? (String) resData.get("paymentStatus") : null;
                    if ("CONFIRMED".equalsIgnoreCase(orderStatus) || "PAID".equalsIgnoreCase(paymentStatus)) {
                        LocalCartManager.clearCart(OrderDetailActivity.this);
                        navigateToSuccessScreen(activeOrderId);
                    } else {
                        Toast.makeText(OrderDetailActivity.this, "Payment pending or verification incomplete.", Toast.LENGTH_LONG).show();
                    }
                })
                .addOnFailureListener(err -> {
                    isVerifyingPayment = false;
                    if (isFinishing() || isDestroyed()) return;
                    hideLoading();
                    String errMsg = err != null && !TextUtils.isEmpty(err.getLocalizedMessage())
                            ? err.getLocalizedMessage()
                            : "Payment verification pending.";
                    Toast.makeText(OrderDetailActivity.this, errMsg, Toast.LENGTH_LONG).show();
                });
    }

    @Override
    public void onPaymentError(int code, String response, PaymentData paymentData) {
        isProcessingOrder = false;
        if (isFinishing() || isDestroyed()) return;
        hideLoading();
        Toast.makeText(this, "Payment cancelled or failed. Please try again.", Toast.LENGTH_LONG).show();
    }

    /**
     * Navigates user to OrderConfirmedActivity upon successful order placement.
     */
    private void navigateToSuccessScreen(String orderId) {
        Intent intent = new Intent(OrderDetailActivity.this, OrderConfirmedActivity.class);
        intent.putExtra("ORDER_ID", orderId);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        finish();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("ACTIVE_ORDER_ID", activeOrderId);
        outState.putString("PENDING_CLIENT_REQUEST_ID", pendingClientRequestId);
        outState.putDouble("TOTAL_BILL", totalBill);
    }

    private void showLoading(String message) {
        if (tvLoadingMessage != null) {
            tvLoadingMessage.setText(message);
        }
        if (loadingOverlay != null) {
            loadingOverlay.setVisibility(View.VISIBLE);
        }
        if (btnContinue != null) {
            btnContinue.setEnabled(false);
        }
    }

    private void hideLoading() {
        if (loadingOverlay != null) {
            loadingOverlay.setVisibility(View.GONE);
        }
        if (btnContinue != null) {
            btnContinue.setEnabled(true);
        }
    }

    @Override
    protected void onDestroy() {
        if (cancellationDialog != null && cancellationDialog.isShowing()) {
            cancellationDialog.dismiss();
        }
        super.onDestroy();
    }
}
