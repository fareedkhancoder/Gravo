package com.gravo.Meher.ui.viewmodels;

import android.app.Application;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;
import com.google.firebase.functions.FirebaseFunctions;
import com.gravo.Meher.MyApplication;
import com.gravo.Meher.models.Order;
import com.gravo.Meher.models.Product;
import com.gravo.Meher.data.repository.ProductRepository;
import com.gravo.Meher.models.CancellationResult;
import com.gravo.Meher.models.OrderDetails;
import com.gravo.Meher.models.OrderProduct;
import com.gravo.Meher.models.TimelineState;
import com.gravo.Meher.utils.Event;
import com.gravo.Meher.utils.OrderId;

import java.text.NumberFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class OrderTrackViewModel extends AndroidViewModel {

    private static final String COLLECTION_ORDERS = "orders";

    private final MutableLiveData<OrderDetails> orderDetails = new MutableLiveData<>();
    private final MutableLiveData<List<OrderProduct>> orderProducts = new MutableLiveData<>();
    private final MutableLiveData<TimelineState> timelineState = new MutableLiveData<>();
    private final MutableLiveData<Boolean> isLoading = new MutableLiveData<>(true);
    private final MutableLiveData<Boolean> isCancelling = new MutableLiveData<>(false);
    private final MutableLiveData<Event<String>> fatalError = new MutableLiveData<>();
    private final MutableLiveData<Event<String>> toastMessage = new MutableLiveData<>();
    private final MutableLiveData<Event<CancellationResult>> cancellationEvent = new MutableLiveData<>();

    private String orderId;
    private String currentStatus = "";
    private boolean cancelRequestRunning = false;
    private boolean firstSnapshotReceived = false;
    private int productLoadRequestId = 0;

    private DocumentReference orderReference;
    private ListenerRegistration orderListener;
    private final ProductRepository productRepository;

    public OrderTrackViewModel(@NonNull Application application) {
        super(application);
        ProductRepository repo = MyApplication.getProductRepository();
        if (repo == null) {
            repo = new ProductRepository(application);
        }
        this.productRepository = repo;
    }

    public LiveData<OrderDetails> getOrderDetails() { return orderDetails; }
    public LiveData<List<OrderProduct>> getOrderProducts() { return orderProducts; }
    public LiveData<TimelineState> getTimelineState() { return timelineState; }
    public LiveData<Boolean> getIsLoading() { return isLoading; }
    public LiveData<Boolean> getIsCancelling() { return isCancelling; }
    public LiveData<Event<String>> getFatalError() { return fatalError; }
    public LiveData<Event<String>> getToastMessage() { return toastMessage; }
    public LiveData<Event<CancellationResult>> getCancellationEvent() { return cancellationEvent; }

    public void setOrderId(String orderId) {
        if (this.orderId != null && this.orderId.equals(orderId)) {
            return;
        }

        FirebaseUser currentUser = FirebaseAuth.getInstance().getCurrentUser();
        if (currentUser == null) {
            isLoading.setValue(false);
            fatalError.setValue(new Event<>("Please sign in to view this order."));
            return;
        }

        if (TextUtils.isEmpty(orderId)) {
            isLoading.setValue(false);
            fatalError.setValue(new Event<>("Order ID is missing."));
            return;
        }
        if (!OrderId.isSupported(orderId)) {
            isLoading.setValue(false);
            fatalError.setValue(new Event<>("Order ID is invalid."));
            return;
        }

        this.orderId = orderId;
        isLoading.setValue(true);
        attachOrderListener(currentUser.getUid());
    }

    private void attachOrderListener(String uid) {
        removeOrderListener();

        DocumentReference rootOrderRef = FirebaseFirestore.getInstance()
                .collection(COLLECTION_ORDERS)
                .document(orderId);

        orderListener = rootOrderRef.addSnapshotListener((snapshot, error) -> {
            if (error != null) {
                isLoading.setValue(false);
                if (snapshot != null && snapshot.exists()) {
                    firstSnapshotReceived = true;
                    renderOrder(snapshot);
                    toastMessage.setValue(new Event<>("Offline mode. Showing cached information."));
                } else {
                    if (!firstSnapshotReceived) {
                        toastMessage.setValue(new Event<>("Unable to connect to server. Please check your internet connection."));
                    } else {
                        toastMessage.setValue(new Event<>("Order refresh failed. Showing the last available information."));
                    }
                }
                return;
            }

            if (snapshot == null || !snapshot.exists()) {
                isLoading.setValue(false);
                if (!firstSnapshotReceived) {
                    fatalError.setValue(new Event<>("This order could not be found."));
                }
                return;
            }

            if (!isOrderOwnedByCurrentUser(snapshot, uid)) {
                isLoading.setValue(false);
                fatalError.setValue(new Event<>("You are not authorized to view this order."));
                return;
            }

            firstSnapshotReceived = true;
            isLoading.setValue(false);
            renderOrder(snapshot);
        });
    }

    private void removeOrderListener() {
        if (orderListener != null) {
            orderListener.remove();
            orderListener = null;
        }
    }

    private boolean isOrderOwnedByCurrentUser(DocumentSnapshot snapshot, String currentUid) {
        if (TextUtils.isEmpty(currentUid)) return false;

        Map<String, Object> data = snapshot.getData();
        if (data == null) return false;

        String ownerId = firstString(data,
                "userId", "uid", "customerId", "customerUid",
                "user_id", "customer_id", "userUID", "customerUID");

        if (TextUtils.isEmpty(ownerId)) {
            ownerId = firstString(asMap(data.get("user")), "uid", "userId", "id");
        }
        if (TextUtils.isEmpty(ownerId)) {
            ownerId = firstString(asMap(data.get("customer")), "uid", "userId", "id", "customerId");
        }

        return !TextUtils.isEmpty(ownerId) && ownerId.equals(currentUid);
    }

    private void renderOrder(DocumentSnapshot snapshot) {
        Map<String, Object> data = snapshot.getData();
        if (data == null) data = Collections.emptyMap();

        currentStatus = extractOrderStatus(data);

        String displayStatus = humanizeStatus(currentStatus);
        String statusColorHex = getStatusColorHex(currentStatus);

        Object createdAtValue = firstValue(data,
                "createdAt", "created_at", "orderDate", "order_date", "placedAt", "timestamp");
        Date createdAt = toDate(createdAtValue);

        String dateText = createdAt == null
                ? firstString(data, "orderDateText", "date")
                : "Placed " + formatDate(createdAt);
        if (TextUtils.isEmpty(dateText)) dateText = "Order date unavailable";

        String deliveryHeadline = getDeliveryHeadline(currentStatus);

        Object etaValue = firstValue(data,
                "slot", "deliverySlot",
                "estimatedDeliveryAt", "estimatedDeliveryDate", "estimatedDelivery",
                "expectedDeliveryDate", "deliveryDate", "eta");
        String eta = formatDateOrText(etaValue);
        if (TextUtils.isEmpty(eta)) eta = "To be confirmed";

        String documentId = snapshot.getId();
        String orderNumber = firstString(data, "orderNumber", "orderNo", "displayOrderId");
        String displayOrderId = TextUtils.isEmpty(orderNumber) ? documentId : orderNumber;

        AddressInfo addressInfo = parseAddress(data);
        PaymentSummaryInfo paymentInfo = parsePaymentSummary(data);

        Date updatedAt = toDate(firstValue(data, "updatedAt", "updated_at", "lastUpdatedAt"));
        String lastUpdatedText = updatedAt == null
                ? "Order information"
                : "Last updated " + formatDate(updatedAt);

        boolean canCancel = canCancelOrder(currentStatus);

        Order rawOrder = new Order();
        rawOrder.setOrderId(documentId);
        rawOrder.setOrderStatus(currentStatus);
        rawOrder.setSlot(firstString(data, "slot", "deliverySlot"));
        if (createdAt != null) {
            rawOrder.setOrderDate(new Timestamp(createdAt));
        }
        rawOrder.setTotalAmount(paymentInfo.orderTotal);

        OrderDetails details = new OrderDetails(
                rawOrder, documentId, displayOrderId, currentStatus, displayStatus,
                statusColorHex, dateText, deliveryHeadline, eta,
                addressInfo.recipientName, addressInfo.deliveryAddressText, addressInfo.recipientPhone,
                formatCurrency(paymentInfo.itemsTotal),
                paymentInfo.deliveryFee <= 0 ? "Free" : formatCurrency(paymentInfo.deliveryFee),
                paymentInfo.discount <= 0 ? "—" : "− " + formatCurrency(paymentInfo.discount),
                formatCurrency(paymentInfo.orderTotal),
                paymentInfo.paymentMethodStatusText,
                lastUpdatedText, canCancel
        );

        orderDetails.setValue(details);

        TimelineState timeline = createTimelineState(data, createdAt);
        timelineState.setValue(timeline);

        updateProducts(data, paymentInfo, details);
    }

    private TimelineState createTimelineState(Map<String, Object> data, @Nullable Date createdAt) {
        boolean isTerminal = isTerminalStatus(currentStatus);
        int stage = getProgressStage(currentStatus);
        boolean visible = !isTerminal;

        String subtitle;
        if (isTerminal) {
            subtitle = "This order is " + humanizeStatus(currentStatus).toLowerCase(Locale.ROOT) + ".";
        } else if (stage == 6) {
            if ("REJECTED".equals(currentStatus)) {
                subtitle = "This order was rejected.";
            } else if ("FAILED".equals(currentStatus)) {
                subtitle = "Delivery failed for this order.";
            } else {
                subtitle = "Your order has been successfully delivered.";
            }
        } else if (stage >= 4) {
            subtitle = "Your order is moving towards your delivery address.";
        } else {
            subtitle = "We'll keep you informed as your order moves.";
        }

        String placedTime = formatMilestone(data, createdAt,
                "placedAt", "orderPlacedAt", "createdAt", "created_at", "orderDate");
        String confirmedTime = formatMilestone(data, null,
                "confirmedAt", "orderConfirmedAt", "acceptedAt");
        String packedTime = formatMilestone(data, null,
                "packedAt", "readyAt", "processingAt");
        String assignedTime = formatMilestone(data, null,
                "assignedAt", "deliveryAssignedAt");
        String pickedUpTime = formatMilestone(data, null,
                "pickedUpAt", "pickupAt");
        String outForDeliveryTime = formatMilestone(data, null,
                "outForDeliveryAt", "shippedAt", "dispatchedAt");
        String deliveredTime = formatMilestone(data, null,
                "deliveredAt", "completedAt", "rejectedAt", "failedAt");

        return new TimelineState(stage, visible, subtitle, placedTime, confirmedTime, packedTime, assignedTime, pickedUpTime, outForDeliveryTime, deliveredTime);
    }

    private void updateProducts(Map<String, Object> data, PaymentSummaryInfo initialPaymentInfo, OrderDetails currentDetails) {
        Object rawItems = firstValue(data,
                "items", "products", "orderItems", "order_items", "itemsList", "cartItems");

        List<Map<String, Object>> itemMaps = normalizeItemCollection(rawItems);
        List<OrderItemPayload> payloadItems = new ArrayList<>();
        List<String> productIds = new ArrayList<>();

        for (Map<String, Object> item : itemMaps) {
            String productId = firstString(item, "productId", "id", "product_id");
            if (TextUtils.isEmpty(productId)) continue;

            int quantity = Math.max(1, (int) firstNumber(item, 1,
                    "quantity", "qty", "count"));

            double unitCost = readMoney(item,
                    new String[]{"unitPricePaise", "costPaise", "unitCostPaise"},
                    new String[]{"unitPrice", "cost", "unitCost"});

            double lineCost = readMoney(item,
                    new String[]{"lineTotalPaise", "subtotalPaise", "totalPricePaise", "amountPaise"},
                    new String[]{"lineTotal", "subtotal", "totalPrice", "amount", "itemTotal"});

            if (unitCost <= 0 && lineCost > 0) {
                unitCost = lineCost / quantity;
            }

            payloadItems.add(new OrderItemPayload(productId, quantity, unitCost));
            productIds.add(productId);
        }

        final int requestId = ++productLoadRequestId;
        if (productIds.isEmpty()) {
            orderProducts.setValue(Collections.emptyList());
            return;
        }

        productRepository.getProducts(productIds, fetchedProducts -> {
            if (requestId != productLoadRequestId) return;

            Map<String, Product> productsById = new HashMap<>();
            if (fetchedProducts != null) {
                for (Product product : fetchedProducts) {
                    if (product != null && !TextUtils.isEmpty(product.getProductId())) {
                        productsById.put(product.getProductId(), product);
                    }
                }
            }

            List<OrderProduct> products = new ArrayList<>();
            double calculatedItemsTotal = 0;
            for (OrderItemPayload payloadItem : payloadItems) {
                Product product = productsById.get(payloadItem.productId);
                String name = product == null || TextUtils.isEmpty(product.getName())
                        ? "Product unavailable" : product.getName();
                String imageUrl = product == null ? "" : product.getThumbnailUrl();
                if (imageUrl == null) imageUrl = "";
                double lineTotal = payloadItem.unitCost * payloadItem.quantity;

                products.add(new OrderProduct(
                        payloadItem.productId, name, imageUrl, "", payloadItem.quantity,
                        payloadItem.unitCost, lineTotal));
                calculatedItemsTotal += lineTotal;
            }

            orderProducts.setValue(products);

            // Re-eval Payment summary if initial itemsTotal was 0
            if (initialPaymentInfo.itemsTotal <= 0 && calculatedItemsTotal > 0) {
                double deliveryFee = initialPaymentInfo.deliveryFee;
                double discount = initialPaymentInfo.discount;
                double orderTotal = initialPaymentInfo.orderTotal > 0
                        ? initialPaymentInfo.orderTotal
                        : Math.max(0, calculatedItemsTotal + deliveryFee - discount);

                OrderDetails updatedDetails = new OrderDetails(
                        currentDetails.getRawOrder(), currentDetails.getOrderId(), currentDetails.getDisplayOrderId(),
                        currentDetails.getRawStatus(), currentDetails.getDisplayStatus(), currentDetails.getStatusColorHex(),
                        currentDetails.getOrderDateText(), currentDetails.getDeliveryHeadline(), currentDetails.getEstimatedDelivery(),
                        currentDetails.getRecipientName(), currentDetails.getDeliveryAddressText(), currentDetails.getRecipientPhone(),
                        formatCurrency(calculatedItemsTotal),
                        deliveryFee <= 0 ? "Free" : formatCurrency(deliveryFee),
                        discount <= 0 ? "—" : "− " + formatCurrency(discount),
                        formatCurrency(orderTotal),
                        currentDetails.getPaymentMethodStatus(),
                        currentDetails.getLastUpdatedText(), currentDetails.canCancel()
                );
                orderDetails.setValue(updatedDetails);
            }
        });
    }

    public void requestCancellation() {
        if (cancelRequestRunning || TextUtils.isEmpty(orderId)) return;

        cancelRequestRunning = true;
        isCancelling.setValue(true);

        Map<String, Object> payload = new HashMap<>();
        payload.put("orderId", orderId);

        FirebaseFunctions.getInstance()
                .getHttpsCallable("cancelOrder")
                .call(payload)
                .addOnSuccessListener(result -> {
                    cancelRequestRunning = false;
                    isCancelling.setValue(false);
                    cancellationEvent.setValue(new Event<>(new CancellationResult(true, "Cancellation request submitted.")));
                })
                .addOnFailureListener(error -> {
                    cancelRequestRunning = false;
                    isCancelling.setValue(false);
                    String msg = error != null && !TextUtils.isEmpty(error.getLocalizedMessage())
                            ? error.getLocalizedMessage()
                            : "Please try again.";
                    cancellationEvent.setValue(new Event<>(new CancellationResult(false, "Unable to cancel order: " + msg)));
                });
    }

    @Override
    protected void onCleared() {
        removeOrderListener();
        super.onCleared();
    }

    private String getStatusColorHex(String status) {
        if (isTerminalStatus(status) || "REJECTED".equals(status) || "FAILED".equals(status)) {
            return "#B42318";
        } else if ("DELIVERED".equals(status) || "COMPLETED".equals(status)) {
            return "#167647";
        } else {
            return "#315CE8";
        }
    }

    private String getDeliveryHeadline(String status) {
        if (status.contains("CANCEL")) return "Your order was cancelled";
        if (status.contains("REFUND")) return "Refund is being processed";
        if ("REJECTED".equals(status)) return "Your order was rejected";
        if ("FAILED".equals(status)) return "Delivery failed";
        if ("DELIVERED".equals(status) || "COMPLETED".equals(status)) return "Your order has been delivered";
        if ("OUT_FOR_DELIVERY".equals(status)) return "Your order is out for delivery";
        if ("PICKED_UP".equals(status)) return "Your order has been picked up";
        if ("ASSIGNED".equals(status)) return "Delivery partner assigned";
        if ("PACKED".equals(status) || "READY_TO_SHIP".equals(status)) return "Your order is packed";
        if ("CONFIRMED".equals(status) || "ACCEPTED".equals(status)) return "Your order is confirmed";
        return "We're preparing your order";
    }

    private int getProgressStage(String status) {
        if ("DELIVERED".equals(status) || "COMPLETED".equals(status) || "REJECTED".equals(status) || "FAILED".equals(status)) return 6;
        if ("OUT_FOR_DELIVERY".equals(status) || "DISPATCHED".equals(status) || "SHIPPED".equals(status)) return 5;
        if ("PICKED_UP".equals(status)) return 4;
        if ("ASSIGNED".equals(status)) return 3;
        if ("PACKED".equals(status) || "READY_TO_SHIP".equals(status) || "PROCESSING".equals(status) || "PREPARING".equals(status)) return 2;
        if ("CONFIRMED".equals(status) || "ACCEPTED".equals(status) || "APPROVED".equals(status)) return 1;
        return 0;
    }

    private boolean isTerminalStatus(String status) {
        return status.contains("CANCEL")
                || status.contains("REFUND");
    }

    private boolean canCancelOrder(String status) {
        if (TextUtils.isEmpty(status)) return false;
        String s = status.trim().toUpperCase(Locale.ROOT);
        return "PENDING".equals(s)
                || "PENDING_CHECKOUT".equals(s)
                || "AWAITING_PAYMENT".equals(s)
                || "PLACED".equals(s)
                || "ORDER_PLACED".equals(s)
                || "CONFIRMED".equals(s)
                || "ACCEPTED".equals(s)
                || "CREATED".equals(s)
                || "PROCESSING".equals(s)
                || "PREPARING".equals(s)
                || "PACKED".equals(s)
                || "ASSIGNED".equals(s);
    }

    private String extractOrderStatus(Map<String, Object> data) {
        if (data == null || data.isEmpty()) return "";

        String s1 = normalizeStatus(firstString(data, "orderStatus", "order_status"));
        String s2 = normalizeStatus(firstString(data, "status", "order_state", "state"));

        if (TextUtils.isEmpty(s1) && TextUtils.isEmpty(s2)) {
            Map<String, Object> nestedOrder = asMap(data.get("order"));
            s1 = normalizeStatus(firstString(nestedOrder, "orderStatus", "order_status"));
            s2 = normalizeStatus(firstString(nestedOrder, "status", "order_state", "state"));
        }

        if (isTerminalStatus(s1)) return s1;
        if (isTerminalStatus(s2)) return s2;

        int stage1 = getProgressStage(s1);
        int stage2 = getProgressStage(s2);

        if (!TextUtils.isEmpty(s1) && stage1 >= stage2) {
            return s1;
        } else if (!TextUtils.isEmpty(s2)) {
            return s2;
        }
        return !TextUtils.isEmpty(s1) ? s1 : s2;
    }

    private String normalizeStatus(String value) {
        if (value == null) return "";
        return value.trim()
                .replace('-', '_')
                .replace(' ', '_')
                .toUpperCase(Locale.ROOT);
    }

    private String humanizeStatus(String status) {
        if (TextUtils.isEmpty(status)) return "Status unavailable";
        String[] words = status.toLowerCase(Locale.ROOT).split("_");
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) out.append(word.substring(1));
        }
        return out.toString();
    }

    private String formatMilestone(Map<String, Object> data, @Nullable Date fallback, String... keys) {
        Date date = toDate(firstValue(data, keys));
        if (date == null) date = fallback;
        return date == null ? "Pending" : formatDate(date);
    }

    private AddressInfo parseAddress(Map<String, Object> data) {
        Map<String, Object> address = asMap(firstValue(data,
                "deliveryAddress", "shippingAddress", "address", "addressSnapshot"));

        String recipient = firstString(data,
                "recipientName", "customerName", "fullName", "name");
        if (TextUtils.isEmpty(recipient)) {
            recipient = firstString(address, "recipientName", "name", "fullName", "contactName");
        }
        if (TextUtils.isEmpty(recipient)) recipient = "Recipient";

        Object rawAddress = firstValue(data,
                "deliveryAddress", "shippingAddress", "address", "addressSnapshot");
        String addressText = firstString(data,
                "deliveryAddressText", "shippingAddressText", "formattedAddress");
        if (TextUtils.isEmpty(addressText) && rawAddress instanceof String) {
            addressText = String.valueOf(rawAddress).trim();
        }
        if (TextUtils.isEmpty(addressText)) {
            addressText = firstString(address,
                    "formattedAddress", "fullAddress", "addressLine", "addressText", "address");
        }
        if (TextUtils.isEmpty(addressText)) {
            List<String> parts = new ArrayList<>();
            addIfPresent(parts, firstString(address, "houseNo", "houseNumber", "flat", "building"));
            addIfPresent(parts, firstString(address, "street", "streetAddress", "area", "locality"));
            addIfPresent(parts, firstString(address, "landmark"));
            addIfPresent(parts, firstString(address, "city", "district", "town"));
            addIfPresent(parts, firstString(address, "state"));
            addIfPresent(parts, firstString(address, "pincode", "pinCode", "postalCode", "zipCode"));
            addressText = TextUtils.join(", ", parts);
        }
        if (TextUtils.isEmpty(addressText)) addressText = "Delivery address unavailable";

        String phone = firstString(data,
                "recipientPhone", "customerPhone", "phoneNumber", "phone", "mobile");
        if (TextUtils.isEmpty(phone)) {
            phone = firstString(address, "phoneNumber", "phone", "mobile", "contactNumber");
        }
        if (TextUtils.isEmpty(phone)) phone = "Phone number unavailable";

        return new AddressInfo(recipient, addressText, phone);
    }

    private PaymentSummaryInfo parsePaymentSummary(Map<String, Object> data) {
        Map<String, Object> payment = asMap(firstValue(data, "payment", "paymentDetails", "paymentInfo"));

        double itemsTotal = readMoney(data,
                new String[]{"itemsTotalPaise", "subtotalPaise", "productTotalPaise", "cartTotalPaise"},
                new String[]{"itemsTotal", "subtotal", "subTotal", "productTotal", "cartSubtotal", "itemsSubtotal"});

        double deliveryFee = readMoney(data,
                new String[]{"deliveryFeePaise", "deliveryChargePaise", "shippingChargePaise"},
                new String[]{"deliveryFee", "deliveryCharge", "shippingCharge", "deliveryCost"});

        double discount = readMoney(data,
                new String[]{"discountPaise", "couponDiscountPaise", "totalDiscountPaise"},
                new String[]{"discount", "couponDiscount", "totalDiscount", "offerDiscount"});

        double orderTotal = readMoney(data,
                new String[]{"totalAmountPaise", "grandTotalPaise", "payableAmountPaise", "amountPaise"},
                new String[]{"totalAmount", "grandTotal", "payableAmount", "orderTotal", "total", "amount"});

        if (orderTotal <= 0 && itemsTotal > 0) orderTotal = Math.max(0, itemsTotal + deliveryFee - discount);

        String method = firstString(data, "paymentMethod", "payment_method");
        if (TextUtils.isEmpty(method)) method = firstString(payment, "method", "paymentMethod");

        String paymentStatus = firstString(data, "paymentStatus", "payment_status");
        if (TextUtils.isEmpty(paymentStatus)) paymentStatus = firstString(payment, "status", "paymentStatus");

        String paymentSummary = TextUtils.isEmpty(method) ? "Payment method unavailable" : "Payment method: " + humanizeStatus(normalizeStatus(method));
        if (!TextUtils.isEmpty(paymentStatus)) {
            paymentSummary += " · " + humanizeStatus(normalizeStatus(paymentStatus));
        } else if ("COD".equalsIgnoreCase(method) || "CASH_ON_DELIVERY".equalsIgnoreCase(method)) {
            paymentSummary += " · Pay on delivery";
        }

        return new PaymentSummaryInfo(itemsTotal, deliveryFee, discount, orderTotal, paymentSummary);
    }

    private List<Map<String, Object>> normalizeItemCollection(Object rawItems) {
        List<Map<String, Object>> result = new ArrayList<>();

        if (rawItems instanceof List) {
            for (Object item : (List<?>) rawItems) {
                Map<String, Object> map = asMap(item);
                if (!map.isEmpty()) result.add(map);
            }
        } else if (rawItems instanceof Map) {
            Map<String, Object> map = asMap(rawItems);

            boolean looksLikeSingleProduct =
                    map.containsKey("productName")
                            || map.containsKey("name")
                            || map.containsKey("title")
                            || map.containsKey("productId")
                            || map.containsKey("quantity")
                            || map.containsKey("qty");

            if (looksLikeSingleProduct) {
                result.add(map);
            } else {
                for (Map.Entry<String, Object> entry : map.entrySet()) {
                    Map<String, Object> item = asMap(entry.getValue());
                    if (!item.isEmpty()) {
                        if (!item.containsKey("productId")) item.put("productId", entry.getKey());
                        result.add(item);
                    }
                }
            }
        }

        return result;
    }

    private String formatDate(Date date) {
        return new SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(date);
    }

    private String formatDateOrText(Object value) {
        if (value == null) return "";
        Date date = toDate(value);
        if (date != null) {
            return new SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault()).format(date);
        }
        return String.valueOf(value).trim();
    }

    @Nullable
    private Date toDate(@Nullable Object value) {
        if (value == null) return null;
        if (value instanceof Timestamp) return ((Timestamp) value).toDate();
        if (value instanceof Date) return (Date) value;
        if (value instanceof Number) {
            long raw = ((Number) value).longValue();
            if (raw > 0 && raw < 100000000000L) raw *= 1000L;
            return raw > 0 ? new Date(raw) : null;
        }

        String text = String.valueOf(value).trim();
        if (text.isEmpty()) return null;

        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss.SSSX",
                "yyyy-MM-dd'T'HH:mm:ssX",
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd",
                "dd MMM yyyy HH:mm:ss"
        };
        for (String pattern : patterns) {
            try {
                SimpleDateFormat format = new SimpleDateFormat(pattern, Locale.US);
                format.setLenient(false);
                return format.parse(text);
            } catch (ParseException ignored) {
            }
        }
        return null;
    }

    private String formatCurrency(double rupees) {
        NumberFormat format = NumberFormat.getCurrencyInstance(new Locale("en", "IN"));
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(Math.max(0, rupees));
    }

    private double readMoney(
            Map<String, Object> data,
            String[] paiseKeys,
            String[] rupeeKeys
    ) {
        Object value = firstValue(data, paiseKeys);
        if (value != null) return parseDouble(value, 0) / 100.0;

        value = firstValue(data, rupeeKeys);
        return value == null ? 0 : parseDouble(value, 0);
    }

    private double parseDouble(Object value, double fallback) {
        if (value instanceof Number) return ((Number) value).doubleValue();
        if (value == null) return fallback;
        try {
            String cleaned = String.valueOf(value)
                    .replace("₹", "")
                    .replace(",", "")
                    .replace(" ", "")
                    .trim();
            return cleaned.isEmpty() ? fallback : Double.parseDouble(cleaned);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private double firstNumber(Map<String, Object> data, double fallback, String... keys) {
        Object value = firstValue(data, keys);
        return value == null ? fallback : parseDouble(value, fallback);
    }

    @Nullable
    private Object firstValue(Map<String, Object> data, String... keys) {
        if (data == null) return null;
        for (String key : keys) {
            if (data.containsKey(key) && data.get(key) != null) return data.get(key);
        }
        return null;
    }

    private String firstString(Map<String, Object> data, String... keys) {
        Object value = firstValue(data, keys);
        if (value == null) return "";
        if (value instanceof Map || value instanceof List) return "";
        String result = String.valueOf(value).trim();
        return "null".equalsIgnoreCase(result) ? "" : result;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        if (value instanceof Map) return new HashMap<>((Map<String, Object>) value);
        return new HashMap<>();
    }

    private void addIfPresent(List<String> parts, String value) {
        if (!TextUtils.isEmpty(value)) parts.add(value);
    }

    private static class OrderItemPayload {
        final String productId;
        final int quantity;
        final double unitCost;

        OrderItemPayload(String productId, int quantity, double unitCost) {
            this.productId = productId;
            this.quantity = quantity;
            this.unitCost = unitCost;
        }
    }

    private static class AddressInfo {
        final String recipientName;
        final String deliveryAddressText;
        final String recipientPhone;

        AddressInfo(String recipientName, String deliveryAddressText, String recipientPhone) {
            this.recipientName = recipientName;
            this.deliveryAddressText = deliveryAddressText;
            this.recipientPhone = recipientPhone;
        }
    }

    private static class PaymentSummaryInfo {
        final double itemsTotal;
        final double deliveryFee;
        final double discount;
        final double orderTotal;
        final String paymentMethodStatusText;

        PaymentSummaryInfo(double itemsTotal, double deliveryFee, double discount,
                           double orderTotal, String paymentMethodStatusText) {
            this.itemsTotal = itemsTotal;
            this.deliveryFee = deliveryFee;
            this.discount = discount;
            this.orderTotal = orderTotal;
            this.paymentMethodStatusText = paymentMethodStatusText;
        }
    }
}
