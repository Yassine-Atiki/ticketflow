# Payment workflow contracts

This note records the event contracts and responsibilities used to complete the
Payment → Booking → Ticket flow. Names and payloads come from the current
service implementations, not from a new invented catalogue.

## Failed payment rule

A failed or cancelled **payment** leaves the booking `PENDING_PAYMENT`.
The customer may retry until the hold expires. This matches Payment, which
already releases `activeBookingId` after `FAILED` or `CANCELLED`.

Booking DESIGN previously proposed cancelling the booking on `PaymentFailed`.
That would prevent the retry path already implemented in Payment, so Booking
now records the failure and keeps the hold.

## Events

| Event | Topic | Publisher | Consumers | Effect |
|---|---|---|---|---|
| `PaymentSucceeded` | `payment.succeeded` | Payment outbox | Booking | Confirm if `PENDING_PAYMENT` and not expired. Duplicate delivery is ignored. Late or different payment is stored for review and compensated. |
| `PaymentFailed` | `payment.failed` | Payment outbox after simulate `FAILED` or payment cancel | Booking | Keep `PENDING_PAYMENT`. Duplicate delivery is ignored. |
| `BookingCancelled` | `booking.cancelled` | Booking outbox | Payment, Ticket | Payment cancels a `PENDING` payment or refunds a captured one. Ticket marks `ISSUED` tickets `CANCELLED`. |
| `BookingExpired` | `booking.expired` | Booking outbox | Payment | Same Payment handling as cancellation for a pending hold. |
| `PaymentRefundRequested` | `payment.refund.requested` | Booking outbox after late or different payment | Payment | Refund the captured payment. Existing Payment listener contract. |
| `PaymentRefunded` | `payment.refunded` | Payment outbox | Booking | Full refund of a `CONFIRMED` booking cancels it, releases capacity, and publishes `BookingCancelled`. Partial refund leaves the booking confirmed. |
| `BookingConfirmed` | `booking.confirmed` | Booking outbox | Ticket, Notification | Ticket issuance. Unchanged. |

## Synchronous Payment → Booking read

Payment reads booking state through `GET /api/v1/internal/bookings/{id}` with a
client-credentials token for audience `booking-service` and authorized party
`payment-service-m2m`. The user JWT stays on the Payment API. Payment checks
that the booking `customerId` matches the caller.

## Refund and tickets

A full refund (`REFUNDED`) must not leave a confirmed booking or valid issued
tickets. Partial refund (`PARTIALLY_REFUNDED`) keeps the booking and tickets.
