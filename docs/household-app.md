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
