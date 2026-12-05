# Order service

Order and guest checkout API for Thread & Form.

## Current scope

`POST /api/orders/{guestId}` accepts `{ "checkoutId": "<uuid>" }`. The checkout
ID is the idempotency key and order ID. Checkout reads the cart,
reserves inventory, calls the mock Payment API, commits inventory, clears the
cart, and creates an in-app notification. Order items and totals are snapshotted
from the cart.

`GET /api/orders/{guestId}` returns that guest's order history. Responses
include order `status`, `cartStatus`, and `notificationStatus` so a confirmed
order is not reported as failed if a follow-up cart or notification call fails.
`COMPENSATION_REQUIRED` indicates inventory release needs attention.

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
