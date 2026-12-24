# API Documentation

Base URL (local): `http://localhost:8080`
Base URL (live): `https://eventbooking-production-e86a.up.railway.app`

All request/response bodies are JSON. Authenticated endpoints require:

```
Authorization: Bearer <jwt>
```

Tokens are obtained from `POST /api/auth/login` and expire after `JWT_EXPIRATION_MINUTES`
(default 120 minutes).

---

## Auth

### `POST /api/auth/login`
Public. Exchanges credentials for a JWT.

**Request**
```json
{ "email": "admin@example.com", "password": "your-password" }
```

**Response** `200`
```json
{
  "token": "eyJhbGciOi...",
  "tokenType": "Bearer",
  "expiresAt": "2026-07-04T18:32:00Z",
  "user": { "id": 1, "name": "Administrator", "email": "admin@example.com", "phone": "...", "role": "ADMIN" }
}
```

Rate-limited per IP (`RATE_LIMIT_LOGIN_CAPACITY`, default 5 attempts / 60s window).

### `GET /api/auth/me`
Authenticated. Returns the profile of the currently logged-in user, derived from the JWT.

**Response** `200` — same shape as `user` above.

---

## Users

### `POST /api/users`
Public. Registers a new user (always created with role `USER`).

**Request**
```json
{
  "name": "Jane Doe",
  "email": "jane@example.com",
  "phone": "+911234567890",
  "password": "at-least-8-characters"
}
```
Validation: `name`/`email`/`phone`/`password` all required · email must be valid format ·
phone must match `^[+]?[0-9]{10,15}$` · password 8–72 characters.

**Response** `201`
```json
{ "id": 5, "name": "Jane Doe", "email": "jane@example.com", "phone": "+911234567890", "role": "USER" }
```
Rate-limited per IP (`RATE_LIMIT_SIGNUP_CAPACITY`, default 10 / hour).

### `GET /api/users/{id}` — `ADMIN` only
Returns a single user by ID.

### `GET /api/users` — `ADMIN` only
Returns all users.

---

## Events

### `POST /api/events` — `ADMIN` only
Creates an event.

**Request**
```json
{
  "name": "Tech Conference 2026",
  "venue": "Convention Center",
  "eventDate": "2026-12-01T10:00:00",
  "totalSeats": 500,
  "ticketPrice": 49.99
}
```
Validation: all fields required · `eventDate` must be in the future · `totalSeats` 1–10000 ·
`ticketPrice` cannot be negative.

**Response** `201` — full event object including `availableSeats` (initialized to `totalSeats`),
`status`, and `version` (used for optimistic locking).

### `GET /api/events/{id}`
Public. Returns a single event.

### `GET /api/events`
Public. Search/list with filtering, pagination, and sorting.

| Query param | Type | Default | Notes |
|---|---|---|---|
| `search` | string | — | free-text match |
| `status` | enum | — | filter by event status |
| `minSeats` | int (≥1) | — | only events with at least this many available seats |
| `page` | int | `0` | zero-indexed |
| `size` | int | `10` | page size |
| `sortBy` | string | `eventDate` | field to sort on |
| `sortDir` | string | `asc` | `asc` or `desc` |

**Response** `200` — `PagedResponse<Event>`:
```json
{
  "content": [ /* array of event objects */ ],
  "page": 0,
  "size": 10,
  "totalElements": 42,
  "totalPages": 5,
  "first": true,
  "last": false
}
```

### `PUT /api/events/{id}` — `ADMIN` only
Updates an upcoming event's name, venue, date, or price.

### `DELETE /api/events/{id}` — `ADMIN` only
Cancels an event (soft cancel — sets status, does not hard-delete the row).

---

## Bookings

### `POST /api/bookings`
Authenticated. Creates a booking. This is the endpoint the distributed lock protects — concurrent
requests against the same `eventId` are serialized through Redisson so seat counts can't be
double-decremented.

**Request**
```json
{ "userId": 5, "eventId": 12, "seatsRequired": 2 }
```
Validation: all fields required · `seatsRequired` between 1 and 10.

**Response** `201`
```json
{
  "id": 30,
  "bookingRef": "BK-...",
  "userId": 5,
  "userName": "Jane Doe",
  "eventId": 12,
  "eventName": "Tech Conference 2026",
  "seatsBooked": 2,
  "totalAmount": 99.98,
  "status": "PENDING",
  "bookedAt": "2026-07-04T18:00:00",
  "cancelledAt": null,
  "expiresAt": "2026-07-04T18:05:00"
}
```
`PENDING` bookings expire 5 minutes after creation if not confirmed — `BookingExpiryJob` runs
every 60 seconds and releases the held seats back to the event.

### `POST /api/bookings/{reference}/confirm`
Confirms a pending booking (models the "payment succeeded" step). Moves status from `PENDING`
to `CONFIRMED`, cancelling the expiry.

### `GET /api/bookings/{reference}`
Fetches a booking by its reference code.

### `GET /api/bookings?userId={id}`
Lists bookings, optionally filtered by user.

### `DELETE /api/bookings/{reference}`
Cancels a booking and releases its seats back to the event.

---

## Error format

All errors are handled centrally (`GlobalExceptionHandler`) and returned as JSON, e.g.:
```json
{ "status": 404, "error": "Not Found", "message": "Event not found: 999" }
```

Common status codes:
| Code | Meaning |
|---|---|
| `400` | Validation failure (missing/invalid fields) |
| `401` | Missing/invalid/expired JWT |
| `403` | Authenticated but lacking the required role |
| `404` | Resource not found |
| `409` | Conflict — e.g. duplicate booking, seats unavailable |
| `429` | Rate limit exceeded (login/signup only) |

---

## Trying it against the live deployment

```bash
# Register
curl -X POST https://eventbooking-production-e86a.up.railway.app/api/users \
  -H "Content-Type: application/json" \
  -d '{"name":"Test User","email":"test@example.com","phone":"+911234567890","password":"password123"}'

# Log in
curl -X POST https://eventbooking-production-e86a.up.railway.app/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"test@example.com","password":"password123"}'

# Use the returned token
curl https://eventbooking-production-e86a.up.railway.app/api/auth/me \
  -H "Authorization: Bearer <token>"
```

---

## Organizers and event moderation

Any verified user can become an organizer. Organizer events are reviewed by an admin before they
are public. Only `APPROVED` events appear in listings, can be fetched by strangers, saved to a
wishlist, or booked; an unapproved event is visible only to its owner and to admins (everyone else
gets `404`).

### `POST /api/auth/become-organizer`
Authenticated. Upgrades the caller from `USER` to `ORGANIZER` (admins are left unchanged) and
returns a **new token** in the same shape as login. The role is embedded in the token, so the old
token stops working; the client must switch to the new one.

### `POST /api/events`: `ORGANIZER` or `ADMIN`
Same body as before. An organizer's event is created as `PENDING` and owned by them; an admin's is
`APPROVED` immediately. An organizer may have at most 10 events `PENDING` at a time.

### `PUT /api/events/{id}`, `DELETE /api/events/{id}`: owner or `ADMIN`
Anyone else gets `403`. When an organizer edits a `REJECTED` event it goes back to `PENDING`.
Editing an `APPROVED` event keeps it live; an admin can still reject it afterwards.

### `GET /api/organizer/events`: `ORGANIZER` or `ADMIN`
The caller's own events in every approval state (`page`, `size`).

### `GET /api/admin/events?approval=PENDING`: `ADMIN`
Moderation queue. Omit `approval` to list everything.

### `POST /api/admin/events/{id}/approve`: `ADMIN`
Makes the event public. Cancelled or completed events cannot be approved.

### `POST /api/admin/events/{id}/reject`: `ADMIN`
Body: `{ "reason": "..." }` (required, shown to the organizer). Hides the event and blocks new
bookings. Existing bookings are not touched; cancel the event to cancel those.

Event responses now include `organizerId`, `approvalStatus` and `rejectionReason`.

### Free events (RSVP)
When `ticketPrice` is `0`, `POST /api/bookings` returns the booking already `CONFIRMED` with
`expiresAt: null`; there is no hold and no payment step, and the confirmation email is sent after
the booking commits. The user can cancel a free RSVP with `DELETE /api/bookings/{reference}`,
which releases the seats.

---

## Public event pages

### `GET /e/{id}-{slug}`
Public HTML page for an approved event, e.g. `/e/42-tech-fest`. It is the normal app with the
event's title, description, Open Graph/Twitter preview tags and schema.org `Event` data in the
head, so links unfurl in WhatsApp and similar apps and can show up in Google's event results. A
wrong or missing slug gets a `301` to the canonical URL. Unknown or unapproved events return `404`
(the app still loads, so an organizer signed in can preview their own pending event).

`og:image` is only set when the event's `imageUrl` is an `https://` link; `imageUrl` must now be
`https://` on create and update.

### `GET /sitemap.xml`, `GET /robots.txt`
Sitemap of approved upcoming events, and a robots file that points to it and keeps crawlers off
`/api/`. All absolute links use `PUBLIC_BASE_URL`; set it in production.

---

## Tickets and door check-in

### `GET /api/bookings/{reference}/ticket`
Owner or `ADMIN`, `CONFIRMED` bookings only. Returns `{ "bookingRef", "token" }`. The token
(`EVT1.<ref>.<signature>`) is what the ticket QR encodes; it is HMAC-signed with `TICKET_SECRET`
(or a key derived from `JWT_SECRET` when that is unset), so a booking reference alone cannot be
turned into a working QR.

### `POST /api/organizer/events/{eventId}/check-in`: event owner or `ADMIN`
Body: `{ "token": "<scanned QR>" }` or `{ "bookingRef": "BK-..." }` (typed by hand). Always `200`
for a scan, with `outcome` one of `ADMITTED`, `ALREADY_CHECKED_IN`, `WRONG_EVENT`, `NOT_VALID`
(cancelled, unpaid, refunded, or the event is cancelled) and `INVALID` (forged or unknown), plus
`message`, `attendeeName`, `seats` and `checkedInAt`. `403` if the caller does not run this event.
A booking is admitted exactly once, even with several scanners at the same door. A checked-in
booking can no longer be cancelled.

### `GET /api/organizer/events/{eventId}/attendees`: event owner or `ADMIN`
Confirmed bookings with name, email, phone, seats and `checkedInAt`, plus totals
(`bookings`, `seats`, `checkedInBookings`, `checkedInSeats`).

Booking responses now include `checkedInAt`.

---

## Passwordless sign-in (email code)

Used by the RSVP flow, so attendees never need a password, and by "Email me a sign-in code" on the
login screen.

### `POST /api/auth/email-code` (public)
Body: `{ "email", "name"?, "phone"? }`. Always `204`, whether or not the email has an account.
Emails a 6-digit code valid for 10 minutes. Asking again within a minute keeps the same code.
`name` and `phone` are only used if the account is created; an existing profile is never changed.
Admin accounts never receive a code (they must use their password).

### `POST /api/auth/email-code/verify` (public)
Body: `{ "email", "code" }`. Returns the same token response as `/api/auth/login`. Signs in an
existing account (marking its email verified) or creates a `USER` account on first use. A wrong or
expired code is `400` with a readable `message`; after 5 wrong guesses the code is destroyed.

Both endpoints are rate-limited per IP like signup and login.

---

## Registration questions

Organizers can add up to 10 questions to an event, like a Google Form.

Event create/update bodies and event responses carry `questions`:
```json
[{ "id": "q3f9a01bc", "label": "Year of study", "type": "SELECT", "options": ["1st", "2nd"], "required": true }]
```
`type` is `SHORT_TEXT` (max 300 characters), `LONG_TEXT` (max 2000), `SELECT` (pick one) or
`CHECKBOXES` (pick any); the last two need at least 2 options. Leave `id` out for a new question;
send it back unchanged when editing so earlier answers stay attached. On update, omitting
`questions` keeps the current ones and `[]` removes them.

`POST /api/bookings` takes `answers`, keyed by question id: a string, or a list of strings for
`CHECKBOXES`. Answers are checked against the form before any seat is reserved: a missing required
answer or an option that isn't on the list is `400` with a readable `message`.

`GET /api/organizer/events/{id}/attendees` returns `questions` and each attendee's `answers`; the
CSV export gets one column per current question.

---

## Shortlisting (approval mode) and registration deadlines

Event create/update bodies take `requiresApproval` (free events only for now) and an optional
`registrationDeadline` (must be before `eventDate`). Event responses add `requiresApproval`,
`registrationDeadline` and `registrationOpen`.

- After the deadline, `POST /api/bookings` is `400` ("Registration for this event has closed").
- For an approval event, `POST /api/bookings` returns status `APPLIED`. It holds **no seat**; an
  email confirms the registration was received. `DELETE /api/bookings/{ref}` withdraws it.
- One active registration per person and event (`PENDING`, `PAYMENT_PENDING`, `CONFIRMED` or
  `APPLIED`); a second one is `409`.

### `GET /api/organizer/events/{eventId}/registrations` (event owner or `ADMIN`)
`APPLIED`, `CONFIRMED` and `DECLINED` registrations, oldest first, with answers, plus counts
(`waiting`, `approved`, `declined`), `availableSeats` and the event's `questions`.

### `POST /api/organizer/events/{eventId}/registrations/decisions` (event owner or `ADMIN`)
Body: `{ "decision": "APPROVE" | "DECLINE", "bookingRefs": ["BK-...", ...] }` (1 to 200 refs).
Approving reserves the seat at that moment and emails the ticket; declining emails a polite note.
Anything that can't be done is listed in `skipped` with a reason ("Not enough seats left",
"Already decided or withdrawn", ...) rather than failing the whole request. Response:
`{ "approved", "declined", "skipped": [{ "bookingRef", "reason" }], "availableSeats" }`.
Decisions use the same per-event lock as bookings, so they never race for the last seat.

At the door, `APPLIED` and `DECLINED` registrations are `NOT_VALID`.


## Volunteer door links

Organizers can let helpers scan tickets on their own phones without an account.

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/organizer/events/{eventId}/door-links` | Organizer/admin | Body `{ "label": "Gate 2 - Rahul" }`. Returns `{ id, label, token, createdAt }`. The token is shown **once**; only its SHA-256 hash is stored. Max 20 active links per event. |
| GET | `/api/organizer/events/{eventId}/door-links` | Organizer/admin | `[{ id, label, createdAt, active }]`, newest first. |
| DELETE | `/api/organizer/events/{eventId}/door-links/{linkId}` | Organizer/admin | Turns the link off immediately. |
| GET | `/api/door/session` | `X-Door-Token` header | `{ eventId, eventName, venue, eventDate, label, seats, checkedInSeats }`. |
| POST | `/api/door/check-in` | `X-Door-Token` header | Same body and result as the organizer check-in (`{ "token": ... }` or `{ "bookingRef": ... }`). `checkedInBy` is left empty. |

The volunteer page is `/door#<token>`. The token sits in the URL fragment, so it never reaches server logs or `Referer` headers. A link stops working when it is turned off, the event is cancelled or completed, or 24 hours after the event starts. Invalid or expired links return 403. Volunteers never see the attendee list or export.

## Account, cities and policy pages

| Method | Path | Auth | Notes |
|---|---|---|---|
| POST | `/api/users/me/delete` | Signed in | Body `{ "confirmation": "DELETE" }`. Returns 204. Refused (409) for admins, organizers with upcoming events, and users holding paid or in-payment tickets for upcoming events. Otherwise cancels upcoming free registrations (seats released), erases name, email, phone, registration answers and wishlist, and invalidates every token. The user row stays, de-identified, so past bookings and reviews remain consistent. |
| GET | `/api/events/cities` | Public | `[{ "name": "Pune", "events": 6 }]`: cities with approved upcoming events, busiest first. Feeds the city picker. |
| GET | `/terms`, `/privacy`, `/refunds`, `/help` | Public | Policy pages and help centre (static HTML in `static/legal/`). Payment providers and app stores ask for these URLs. |

Booking responses now also include `eventDate` and `eventVenue`, so the app can split bookings into Upcoming and Past.

"Detect my city" runs entirely in the browser: the phone's position is compared with a built-in list of city centres and never sent to the server.

## Host names

- `PUT /api/users/me` accepts an optional `hostName` (max 80 characters): the name shown as "By ..." on the organizer's events, such as "GDG Pune". An empty string clears it; leaving it out keeps the current value.
- `GET /api/users/me` and the other user responses include `hostName`.
- Public event responses (`GET /api/events`, `GET /api/events/{id}`, and the wishlist) include `organizerName`: the host name, else the organizer's own name. It is `null` for events without an organizer and for deleted accounts.

## Payments: Razorpay

Set `PAYMENTS_PROVIDER=razorpay` with `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET` and `RAZORPAY_WEBHOOK_SECRET`. The app refuses to start if any is missing or the key doesn't start with `rzp_test_` / `rzp_live_`.

**Flow**

1. `POST /api/bookings/{ref}/payment` creates a Razorpay order for the booking total (sent in paise) and returns `keyId`, `orderId`, `amount`, `currency` and `expiresAt` (end of the seat hold).
2. The page opens Razorpay Checkout with that order. Its `timeout` ends 20 seconds before the seat hold.
3. `POST /api/bookings/{ref}/payment/verify` with `razorpay_order_id`, `razorpay_payment_id`, `razorpay_signature` (as `orderId`, `paymentId`, `signature`). The server checks the HMAC-SHA256 signature of `order_id|payment_id` with the key secret, **then fetches the payment from Razorpay** and uses Razorpay's amount and status. An `authorized` payment is captured. The amount must equal the booking total or the payment is rejected.
4. `POST /api/webhooks/payments` receives Razorpay webhooks. The `X-Razorpay-Signature` header must be the HMAC-SHA256 of the raw body with the webhook secret. `payment.captured` and `order.paid` settle the order; `payment.failed` is logged; other events are acknowledged and ignored. Duplicates (same `X-Razorpay-Event-Id`) are ignored.

Steps 3 and 4 are idempotent and race-safe: whichever arrives first confirms the booking, the other changes nothing. A payment that arrives after the seat hold expired is refunded automatically.

**Reconciliation** (every 5 minutes, `PAYMENTS_RECONCILE_INTERVAL_MS`)

- Orders still waiting for money, 10 minutes to 72 hours old, are looked up on Razorpay. A captured payment is settled exactly as a webhook would. Orders with no payment are left open, never failed, because UPI can land late.
- `REFUND_FAILED` payments are retried at most every 30 minutes. Razorpay refuses refunds above the captured amount, so a retry can't refund twice.

**Admin endpoints** (ADMIN only)

| Method | Path | Notes |
|---|---|---|
| GET | `/api/admin/payments/issues` | Payments needing a human: `REFUND_FAILED`, `REFUND_PENDING`, and amount mismatches. |
| POST | `/api/admin/payments/reconcile` | Runs reconciliation now. Returns `{ ordersChecked, paymentsRecovered, refundsRetried, refundsStillFailing, errors }`. |
| GET | `/api/admin/payments/ledger.csv?from=YYYY-MM-DD&to=YYYY-MM-DD` | Every payment in the range with event, organizer and attendee, for settling with organizers. Max one year. |

**Time zone.** All times are local (no zone), so the app runs on `APP_TIMEZONE` (default `Asia/Kolkata`) whatever the host's clock.

## Organizer settlements

Evently collects ticket money through Razorpay and pays organizers out. Every successful paid booking writes a ledger line: `gross` (what the buyer paid), `gatewayFee` (Razorpay's actual fee incl. GST, read from the payment), `commission` (gross × the organizer's rate) and `net` = gross − fee − commission. Cancelling an event refunds every paid booking in full and writes a reversal line (gross and commission returned; Razorpay doesn't return its fee, so the organizer bears it).

Earnings become payable `SETTLEMENT_HOLD_DAYS` (default 2) after the event, or immediately if it was cancelled. Commission defaults to `SETTLEMENT_COMMISSION_BPS` (200 = 2%) and can be overridden per organizer.

Organizers must have **verified payout details** before they can create a paid event (or turn a free one paid); admins are exempt. PAN, account number and UPI ID are encrypted with AES-256-GCM using `DATA_ENCRYPTION_KEY` (32 random bytes, base64). Losing that key makes stored payout details unreadable. Changing verified details sends them back for review.

Payouts are manual: the admin creates a payout (it claims all payable, unclaimed ledger lines), transfers the money from the bank, then marks it paid with the UTR. Cancelling a pending payout releases its lines.

### Organizer (`ORGANIZER` or `ADMIN`)
- `GET /api/organizer/payout-profile`: masked details and status (`PENDING_REVIEW`, `VERIFIED`, `REJECTED`); `204` if none.
- `PUT /api/organizer/payout-profile`: `{ "legalName", "pan", "method": "BANK"|"UPI", "accountHolder", "accountNumber", "ifsc", "upiId" }`. Returns the masked profile, status `PENDING_REVIEW`.
- `GET /api/organizer/earnings`: `{ currency, commissionPercent, holdDays, profile, totals{gross, gatewayFees, commission, net, available, pending, inPayout, paidOut}, events[], payouts[] }`.
- `GET /api/organizer/earnings.csv`: every ledger line.

### Admin (`ADMIN`)
- `GET /api/admin/payout-profiles?status=PENDING_REVIEW`, `POST /api/admin/payout-profiles/{userId}/verify`, `POST /api/admin/payout-profiles/{userId}/reject` `{ "reason" }`.
- `GET /api/admin/settlements`: balance per organizer.
- `POST /api/admin/settlements/{organizerId}/payouts` `{ "notes" }`: create a payout of everything payable (`409`/`400` if nothing is payable or details aren't verified).
- `PUT /api/admin/organizers/{organizerId}/commission` `{ "percent": 0-50 | null }`: `null` returns to the default. New sales only.
- `GET /api/admin/payouts?status=PENDING|PAID|CANCELLED`, `GET /api/admin/payouts/{id}` (shows the full account number while the payout is pending; each view is logged).
- `POST /api/admin/payouts/{id}/paid` `{ "reference", "notes" }`, `POST /api/admin/payouts/{id}/cancel`, `GET /api/admin/payouts/{id}/entries.csv`.

## Security changes (Dec 2026 review)

- **Password login** (`POST /api/auth/login`) takes an optional `"totp"`. When `ADMIN_TOTP_SECRET` is set, an admin's correct password returns `401` with `validationErrors.totp = "required"` until the current authenticator-app code is sent too; each code works once. 10 wrong passwords (or codes) within 15 minutes lock that account for the rest of the window, whatever the IP. Google sign-in is refused for admin accounts.
- **Email-code sign-in**: at most 10 codes per email per day (silently, same `204`). Per-IP limits: 60 code requests per hour and 30 code checks per minute, generous because a whole venue can share one WiFi address. Set `RATE_LIMIT_TRUSTED_PROXY_HOPS=1` behind a reverse proxy.
- **Event edits**: when an organizer changes the name, description, poster, venue, city or date of an APPROVED event, it returns to `PENDING` (hidden until approved; bookings stay valid). A date or venue change emails everyone with a confirmed booking. Price-only edits stay live; admin edits never go back to review.
- **Posters**: `imageUrl` must be an uploaded `/media/{id}`; outside links are refused (existing ones were cleared by V120). `/media/{id}` serves an image only while an event that isn't rejected uses it, or for 24 hours after upload; unused uploads are deleted after a day. Uploads: 30 per hour and 60 per day per account.
- **Payouts**: each sale's earliest payout date is fixed at sale time (event date + hold), so moving the event earlier doesn't release money sooner. New organizers wait `SETTLEMENT_NEW_ORGANIZER_HOLD_DAYS` (7) until a first payout has been paid. A payout stores an encrypted copy of the verified bank details at creation; `GET /api/admin/payouts/{id}` shows that copy, and it is deleted once the payout is paid or cancelled. Payout details can't be changed while a payout is pending.
- **Account deletion** is refused while a payout is pending or ticket earnings are unsettled; afterwards the host name and payout details are deleted too.
- **Door check-in by typed reference** returns "Admit N only if they are NAME (ask for ID)": references are not secret, only the QR code is signed.
- **Headers**: every response sends a Content-Security-Policy (scripts only from this site, Google sign-in and Razorpay), `Referrer-Policy: strict-origin-when-cross-origin` and a `Permissions-Policy`.
- `PAYMENTS_PROVIDER` now defaults to `disabled` everywhere; `fake` must be chosen explicitly.

## Sub-events (fests and symposiums)

An event can carry up to 20 sub-events: a paper presentation, a quiz, a workshop. Each one has its own price, seats and optional start time. The event's own `totalSeats` caps how many people can enter the fest; each sub-event caps its own room.

### On `POST /api/events` and `PUT /api/events/{id}`

```json
"subEvents": [
  { "name": "Paper presentation", "price": 150, "totalSeats": 60, "startsAt": "2027-02-14T10:00", "description": "Teams of up to 2" },
  { "id": 82, "name": "Technical quiz", "price": 0, "totalSeats": 100 }
]
```

- On update, leave `subEvents` out (or `null`) to keep them unchanged. Send the full list to replace them: items with an `id` are edited, items without one are added, and missing ones are removed.
- You can't remove a sub-event that has bookings, or cut its seats below what's already booked (`409`).
- Names must be unique within the event. A start time can't be more than 14 days after the event date.
- If any sub-event is paid, the organizer must be able to sell tickets, and approval mode is off (approval mode is for free events only).
- Renaming, re-describing or re-timing a sub-event sends the event back to review, just like editing the event itself.

`EventDto.Response.subEvents` lists them in order, each with `availableSeats`.

### On `POST /api/bookings`

```json
{ "eventId": 8, "seatsRequired": 2, "subEventIds": [81, 82], "answers": { ... } }
```

- For an event with sub-events, pick at least one (`400` otherwise). Ids from another event are rejected.
- Total = (event ticket price + sum of the chosen sub-event prices) × seats.
- Seats are taken from the event and from every chosen sub-event together. If any one is full, nothing is held and you get `409 "\"Workshop\" is full"`.
- Cancelling, an expired hold, or a declined registration gives the sub-event seats back.
- `BookingDto.Response.subEvents` is the list of chosen names (kept as a snapshot on the booking).

### Exports

`GET /api/organizer/events/{eventId}/attendees.csv?subEvent={id}` exports only the people registered for that sub-event. Without `subEvent`, the export covers everyone and, for fests, adds a "Sub-events" column.

## Certificates

Each event has a certificate setting, `certificates`, on the event (`EventDto`), plus an optional `certificateSignatory` (e.g. "Dr. R. Kumar, Convener") printed under the signature line. If there's no signatory, the host name is printed instead.

| `certificates` | Who gets a participation certificate |
|---|---|
| `OFF` (default) | No one |
| `CHECKED_IN` | People admitted at the door |
| `EVERYONE` | Every confirmed registration |

Certificates unlock when the event starts and only for confirmed bookings. They are checked live: turning certificates off or cancelling the event withdraws them, and they stop verifying. Deleting an account clears its certificate IDs and awards.

Every certificate has a 10-character ID (no 0/O/1/I), printed as `7KQ2M-9XD3P`. A participation ID is created the first time the certificate is issued. An award gets its ID when the award is added.

### Attendee (booking owner, the event's organizer, or `ADMIN`)

- `BookingDto.Response.certificateAvailable`: the tickets screen shows a "Certificate" button when this is true.
- `GET /api/bookings/{reference}/certificates`: lists `[{ kind: "participation" | "award", title, code, fileName }]`.
- `GET /api/bookings/{reference}/certificates/{code}`: the PDF (A4 landscape, about 65 KB, fonts embedded, text selectable).

### Organizer (event owner or `ADMIN`)

- `GET /api/organizer/events/{eventId}/certificates`: returns `{ mode, signatory, eventStarted, eligible, confirmed, checkedIn, awards[] }`.
- `PUT /api/organizer/events/{eventId}/certificates` with `{ "mode": "CHECKED_IN", "signatory": "..." }`. Works after the event too, which is when most organizers think of it.
- `POST /api/organizer/events/{eventId}/awards` with `{ "bookingRef": "BK-...", "title": "First place – Quiz" }`. Returns `201`. Only after the event starts, only for confirmed bookings, and only for checked-in ones in `CHECKED_IN` mode. The same title twice for one person returns `409`. At most 500 awards per event.
- `DELETE /api/organizer/events/{eventId}/awards/{awardId}`: returns `204`. That award's certificate stops verifying.
- `GET /api/organizer/events/{eventId}/certificates.zip`: every participation and award PDF in one ZIP. If nobody qualifies yet, you get `400` with the reason.

### Public check

`GET /c/{code}` is a plain HTML page with no sign-in. It shows the name, the certificate type or award, the event, date, venue and organiser, or "We couldn't find this certificate". It's marked `noindex` so names don't end up in search results. `GET /c?code=...` (the page's own form) redirects to `/c/{CODE}`. Set `PUBLIC_BASE_URL` in production, because the link printed on certificates is built from it.
