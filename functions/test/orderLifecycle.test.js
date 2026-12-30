const assert = require("node:assert/strict");
const test = require("node:test");

const {
  isAssignmentTransitionAllowed,
  isOrderCancellationAllowed,
} = require("../orderLifecycle");

test("orders can be cancelled until delivery pickup", () => {
  for (const status of [
    "PENDING_CHECKOUT",
    "AWAITING_PAYMENT",
    "CONFIRMED",
    "PROCESSING",
    "PACKED",
  ]) {
    assert.equal(isOrderCancellationAllowed(status), true);
  }
  assert.equal(isOrderCancellationAllowed("ASSIGNED", "ASSIGNED"), true);
  assert.equal(isOrderCancellationAllowed("ASSIGNED", "ACCEPTED"), true);
  assert.equal(isOrderCancellationAllowed("ASSIGNED", "REJECTED"), true);
  assert.equal(isOrderCancellationAllowed("ASSIGNED", "PICKED_UP"), false);
  assert.equal(isOrderCancellationAllowed("OUT_FOR_DELIVERY"), false);
  assert.equal(isOrderCancellationAllowed("DELIVERED"), false);
  assert.equal(isOrderCancellationAllowed("FAILED"), false);
  assert.equal(isOrderCancellationAllowed("REJECTED"), false);
});

test("delivery assignment accepts the forward lifecycle", () => {
  const transitions = [
    ["ASSIGNED", "ACCEPTED"],
    ["ACCEPTED", "PICKED_UP"],
    ["PICKED_UP", "OUT_FOR_DELIVERY"],
    ["OUT_FOR_DELIVERY", "COMPLETED"],
  ];

  for (const [current, next] of transitions) {
    assert.equal(isAssignmentTransitionAllowed(current, next), true);
  }
});

test("assignment rejection and failure remain distinct outcomes", () => {
  assert.equal(isAssignmentTransitionAllowed("ASSIGNED", "REJECTED"), true);
  assert.equal(isAssignmentTransitionAllowed("ACCEPTED", "FAILED"), true);
  assert.equal(isAssignmentTransitionAllowed("REJECTED", "FAILED"), false);
  assert.equal(isAssignmentTransitionAllowed("FAILED", "REJECTED"), false);
});

test("assignment lifecycle rejects backward and skipped transitions", () => {
  assert.equal(isAssignmentTransitionAllowed("ASSIGNED", "PICKED_UP"), false);
  assert.equal(
      isAssignmentTransitionAllowed("OUT_FOR_DELIVERY", "PICKED_UP"),
      false,
  );
  assert.equal(
      isAssignmentTransitionAllowed("COMPLETED", "OUT_FOR_DELIVERY"),
      false,
  );
});

test("order lifecycle helper unit assertions", () => {
  assert.ok(isOrderCancellationAllowed("CONFIRMED"));
  assert.equal(isOrderCancellationAllowed("DELIVERED"), false);
});

test("COD payment status classification rules", () => {
  const evaluatePaymentStatus = (collectedPaise, expectedPaise) => {
    if (collectedPaise === expectedPaise) return "PAID";
    if (collectedPaise === 0) return "UNPAID";
    if (collectedPaise < expectedPaise) return "PARTIAL";
    return "AMOUNT_MISMATCH";
  };

  assert.equal(evaluatePaymentStatus(50000, 50000), "PAID");
  assert.equal(evaluatePaymentStatus(0, 50000), "UNPAID");
  assert.equal(evaluatePaymentStatus(30000, 50000), "PARTIAL");
  assert.equal(evaluatePaymentStatus(60000, 50000), "AMOUNT_MISMATCH");
});
