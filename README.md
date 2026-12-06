# Order service

Order and guest checkout API for Thread & Form.

## Current scope

`POST /api/orders/{guestId}` accepts `{ "checkoutId": "<uuid>" }`. The checkout
ID is the idempotency key and order ID. It creates a `PENDING_PAYMENT` order
from a cart snapshot without reserving inventory or calling the Payment API.

Submit the mock payment after order creation using
`POST /api/orders/{guestId}/{orderId}/payment`; signed-in customers use
`POST /api/account/orders/{accountId}/{orderId}/payment`. The request contains
the mock outcome and safe metadata only: card brand, last four digits, and
expiry month/year. Full card number, cardholder name, and CVV remain in the
browser and are never sent to a service. An approved result reserves and
commits inventory, confirms the order, clears the cart, and creates an in-app
notification. A declined result keeps the order pending and releases its stock
reservation so payment can be retried.

`GET /api/orders/{guestId}` returns that guest's order history. Responses
include order `status`, `paymentStatus`, `cartStatus`, and `notificationStatus`
so payment results and follow-up failures are visible. A declined mock payment
leaves the order in `PENDING_PAYMENT` and releases reserved inventory.
`COMPENSATION_REQUIRED` indicates that releasing inventory failed and needs
attention.

Signed-in checkout uses `POST /api/account/orders/{accountId}` and account
history uses `GET /api/account/orders/{accountId}`. Account and guest ownership
keys are stored in separate namespaces; the Gateway requires the matching
account JWT for the account routes.

The Payment API is mock-only; no real charge is made.

## Local development

Prerequisites: Java 21, MongoDB, and running Cart, Inventory, Payment, and
Notification APIs. The default database is `threadform_orders`; set
`MONGODB_URI` to override the connection string. Configure
`CART_SERVICE_URL`, `INVENTORY_SERVICE_URL`, `PAYMENT_SERVICE_URL`, and
`NOTIFICATION_SERVICE_URL` when changing service locations.

```powershell
.\mvnw.cmd spring-boot:run
```

The service listens on port `8084`; health is available at
`http://localhost:8084/actuator/health`.

## Checks

```powershell
.\mvnw.cmd test
```
