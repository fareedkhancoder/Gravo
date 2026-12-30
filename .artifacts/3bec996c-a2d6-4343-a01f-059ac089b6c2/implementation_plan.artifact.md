# Refine Order Tracking Timeline – Stage-Based Status Restrictions & Animation

Update the existing order tracking timeline from 5 stages to 7 stages with strict stage-to-status mapping, dynamic final status handling (`DELIVERED`, `REJECTED`, `FAILED`), and a 1-second delayed radiating pulse animation on active non-final stage dots.

## User Review Required

> [!IMPORTANT]
> - Moving from 5 stages (`Placed`, `Confirmed`, `Packed`, `Out for Delivery`, `Delivered`) to 7 stages (`Placed`, `Confirmed`, `Packed`, `Assigned`, `Picked Up`, `Out for Delivery`, `Delivered / Rejected / Failed`).
> - Adding a 1-second delayed continuous pulsing/radiating animation for active in-transit dots.

## Proposed Changes

### Model Layer
#### [MODIFY] [TimelineState.java](file:///C:/Users/khanf/StudioProjects/Gravo/app/src/main/java/com/gravo/Meher/models/TimelineState.java)
- Add milestone fields for `assignedTime` and `pickedUpTime`.
- Update constructor and getters.

### ViewModel Layer
#### [MODIFY] [OrderTrackViewModel.java](file:///C:/Users/khanf/StudioProjects/Gravo/app/src/main/java/com/gravo/Meher/ui/viewmodels/OrderTrackViewModel.java)
- Update `getProgressStage(status)` mapping:
  - Stage 6: `DELIVERED`, `COMPLETED`, `REJECTED`, `FAILED`, plus existing terminal checks (`CANCEL`, `FAIL`, `REFUND`).
  - Stage 5: `OUT_FOR_DELIVERY`, `DISPATCHED`, `SHIPPED`.
  - Stage 4: `PICKED_UP`.
  - Stage 3: `ASSIGNED`.
  - Stage 2: `PACKED`, `READY_TO_SHIP`, `PROCESSING`, `PREPARING`.
  - Stage 1: `CONFIRMED`, `ACCEPTED`, `APPROVED`.
  - Stage 0: Placed / Created / Pending / default.
- Update `isTerminalStatus(status)` to include `DELIVERED`, `REJECTED`, `FAILED`, `CANCEL`, `REFUND`. Note: for Stage 6, terminal statuses (`DELIVERED`, `REJECTED`, `FAILED`) will be visible on the timeline as Stage 6 (final outcomes), while cancellation/refund may show timeline hidden or as terminal.
- Update `createTimelineState(...)` to parse `assignedAt` and `pickedUpAt` timestamps.
- Update status color and headline logic for `REJECTED`, `FAILED`, `ASSIGNED`, `PICKED_UP`.

### UI Layout
#### [MODIFY] [activity_order_track.xml](file:///C:/Users/khanf/StudioProjects/Gravo/app/src/main/res/layout/activity_order_track.xml)
- Add timeline steps for `Assigned` (Step 3) and `Picked Up` (Step 4).
- Ensure 7 steps total (`Placed`, `Confirmed`, `Packed`, `Assigned`, `Picked Up`, `Out for Delivery`, `Delivered`).

### Activity Layer
#### [MODIFY] [OrderTrackActivity.java](file:///C:/Users/khanf/StudioProjects/Gravo/app/src/main/java/com/gravo/Meher/ui/activities/OrderTrackActivity.java)
- Bind new views (`tvAssignedTime`, `tvPickedUpTime`, `dotAssigned`, `dotPickedUp`, `lineAssigned`, `linePickedUp`, etc.).
- Implement 1-second delayed continuous radiating pulse animation (using `Handler`, `ObjectAnimator` for scale and alpha on a ripple/pulse layer or pulsing effect) for active non-final stage dots (Stages 1–5).
- Stop animation when order reaches final status (Stage 6) or when activity stops/pauses.
- Update status color, icons, and final outcome labels (`DELIVERED`, `REJECTED`, `FAILED`).

## Verification Plan

### Automated Tests
- Run Gradle unit tests / build check (`app:assembleDebug`).

### Manual Verification
- Verify tracking UI with various order statuses (`CONFIRMED`, `PACKED`, `ASSIGNED`, `PICKED_UP`, `OUT_FOR_DELIVERY`, `DELIVERED`, `REJECTED`, `FAILED`).
- Verify 1-second delayed radiating pulse animation on active stage dots.
- Verify final status stops the animation and shows appropriate success/failure visual state.
