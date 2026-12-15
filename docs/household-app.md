# Android household API

Inactive unless HOUSEHOLD_APP_ENABLED=true. Apply docs/sql/household-app-session.sql explicitly first; this is not an automatic migration. Set HOUSEHOLD_APP_GOOGLE_AUDIENCES to the Google OAuth client ID accepted by the server. Use HTTPS for access and refresh tokens. The separate auth chain is stateless, uses no browser cookies, and does not accept legacy tokens. The Google sub alone finds an account. This API does not connect existing /work users or migrate household rows.

API prefix: /api/household-app
- POST /auth/google {idToken}; POST /auth/refresh and /auth/logout {refreshToken}. Login and refresh return {accessToken,refreshToken,user:{id,name,email}}. Access lifetime 15 minutes; refresh token single-use, rotated and extended 30 days. Neither token is stored in plaintext server-side.
- GET /month?month=YYYYMM returns {transactions,methods,pending}. A transaction appears when either usage date or cash date is in requested month. Client must filter by relevant date for each view.
- POST /methods {name,type,issuerCode,last4}.
- POST /imports {sourceApp,eventKey,issuerCode,last4,title,amount,type,date}; eventKey is lowercase SHA-256 hex, stable for retry. No notification body or account credentials.
- POST /imports/{id}/resolve {methodId}. Expense, refund, and income can post with complete inputs; transfer/unknown are held to avoid double counting. Card inference is allowed only on a single issuer+last4 match under the account. Existing linked transactions are updated, not duplicated. At most 100 pending items are shown/processed per operation.
- App settings account deletion and legacy account linking are not exposed by these endpoints.

No live database or credentials are needed for unit tests. Do not use a public Google audience or start with production properties during local testing.

### Bank transfer review
POST /imports/{id}/resolve accepts an optional reviewedType. For original TRANSFER or UNKNOWN, choose EXPENSE, REFUND, or INCOME explicitly and select an owned BANK/WALLET method. Without a choice, no transaction is created (422); the original event type remains in the import, and the linked transaction stores the decision and cash movement. IGNORE can exclude only a pending, unlinked row and does not need a method ID. It cannot clear or delete an already linked transaction.

### Default card funding
Before deploying this controller revision, apply docs/sql/household-default-funding.sql on the existing household schema. No rows are populated by the DDL; the old server continues operating with the added nullable/defaulted fields. Existing eshop APIs and models are unchanged. A DBA should verify both columns and the owner-safe foreign key, since MySQL DDL is not one transaction across the two statements.

PATCH /methods/{id}/default-funding or /web/methods/{id}/default-funding takes {fundingMethodId: string|null, applyToExisting?: boolean}. Only an active bank owned by the authenticated user is allowed. Existing non-null assignments and explicit clears are not overwritten. Credit card payments and immediate check card transactions are eligible; billed purchases stay out of cash totals. If changing a card default only, past data continues using its persisted account. Removing a card default does not clear old transaction assignments.

For web transaction POST/PUT, useDefaultFunding=true applies the current default on that write. A supplied fromMethodId without true is deliberate assignment. useDefaultFunding=false with no fromMethodId is deliberate unassignment, even when later bulk fill is requested. An omitted flag on same-method edits preserves the persisted assignment; new eligible rows use the default when unset. Android PUT /entries/{id}/funding with a null fromMethodId is deliberate unassignment. Month reads return only stored transaction funding, never a read-time fallback.
