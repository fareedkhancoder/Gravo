# Gravo order lifecycle functions

The Functions entrypoint is `index.js` and uses Firebase Cloud Functions v2
with CommonJS. The lifecycle callables calculate prices from
`productInventory`, validate the authenticated user's address and pincode
analytics, and reserve inventory in Firestore transactions.

## Secrets

Configure these Firebase Secret Manager secrets before deploying payment
functions:

- `RAZORPAY_KEY_ID`
- `RAZORPAY_KEY_SECRET`
- `RAZORPAY_WEBHOOK_SECRET`

The Admin app remains the only writer of
`appConfig/cartPricing.pricingVersion`.

## Callable flow

1. Call `prepareCheckout` with `addressId`, `deliveryType`,
   `paymentMethod`, `clientRequestId`, and `items`.
2. For COD, call `confirmCodOrder` with the returned `orderId`.
3. For Razorpay, call `createRazorpayOrder`, complete the gateway checkout,
   then call `verifyRazorpayPayment`.
4. Use `cancelPendingCheckout` only for an unconfirmed reservation.

## Order IDs

`createOrder` and `prepareCheckout` create order IDs in their Firestore
transactions. IDs use an IST date/type prefix and an unpadded Crockford
Base-32 sequence. The counter is stored as a decimal string in
`counters/orderIds_<prefix>`, so sequence growth is not limited by JavaScript
number precision. Its key uses the full ID prefix, including the year digit,
month, day, and order type; this also prevents collisions when the one-character
year cycles after ten years. The transaction checks the candidate order
document before writing the counter, including to avoid colliding with legacy
10-digit order IDs.

Android's `OrderId` utility formats and validates the same alphabet and keeps
legacy 10-digit IDs valid for existing order lookup. Android never allocates
the sequence; only the trusted function transaction does.

The server returns amounts in integer paise. Android must not provide or
override totals, delivery charges, inventory state, payment state, or
eligibility.

`releaseExpiredReservations` runs every five minutes and requires the
`orders(stockStatus, reservationExpiresAt)` composite index in
`firestore.indexes.json`.

## Local validation

From the repository root:

```text
npm --prefix functions install
npm --prefix functions run lint
node --check functions/index.js
node --check functions/orderLifecycle.js
```

Payment verification and webhook behavior require Razorpay credentials or a
mocked gateway; no external payment calls are made by syntax or lint checks.
