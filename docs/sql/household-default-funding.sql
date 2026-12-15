-- Run against the household schema before deploying the application.
-- Preflight: SHOW CREATE TABLE household.HOUSEHOLD_PAYMENT_METHOD;
-- Also run: SHOW CREATE TABLE household.HOUSEHOLD_TXN;
-- The owner+method composite unique key must already exist. Run once.
-- Existing default-funding table/column changes should produce zero rows:
SELECT TABLE_NAME,COLUMN_NAME
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='household'
  AND ((TABLE_NAME='HOUSEHOLD_PAYMENT_METHOD' AND COLUMN_NAME='DEFAULT_FUNDING_METHOD_ID')
       OR (TABLE_NAME='HOUSEHOLD_TXN' AND COLUMN_NAME='FUNDING_CLEARED_YN'));
-- If a previous attempt already added either column, execute only the missing ALTER.
-- DDL can acquire metadata locks and auto-commits; choose a quiet interval.
-- It does not populate transaction values or delete records.
ALTER TABLE household.HOUSEHOLD_PAYMENT_METHOD
  ADD COLUMN DEFAULT_FUNDING_METHOD_ID BIGINT NULL COMMENT 'Owner-scoped default bank account for card cash settlement',
  ADD KEY IX_HPM_DEFAULT_FUNDING (USER_ID, DEFAULT_FUNDING_METHOD_ID),
  ADD CONSTRAINT FK_HPM_DEFAULT_FUNDING FOREIGN KEY (USER_ID, DEFAULT_FUNDING_METHOD_ID)
    REFERENCES household.HOUSEHOLD_PAYMENT_METHOD (USER_ID, PAYMENT_METHOD_ID);

ALTER TABLE household.HOUSEHOLD_TXN
  ADD COLUMN FUNDING_CLEARED_YN CHAR(1) NOT NULL DEFAULT 'N'
    COMMENT 'Y means user explicitly left the funding account unassigned';

-- Verification: exactly one column row for each table and two FK columns, in order.
SELECT TABLE_NAME,COLUMN_NAME,IS_NULLABLE,COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='household'
  AND ((TABLE_NAME='HOUSEHOLD_PAYMENT_METHOD' AND COLUMN_NAME='DEFAULT_FUNDING_METHOD_ID')
       OR (TABLE_NAME='HOUSEHOLD_TXN' AND COLUMN_NAME='FUNDING_CLEARED_YN'));
SELECT COLUMN_NAME,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME
FROM information_schema.KEY_COLUMN_USAGE
WHERE TABLE_SCHEMA='household' AND TABLE_NAME='HOUSEHOLD_PAYMENT_METHOD'
  AND CONSTRAINT_NAME='FK_HPM_DEFAULT_FUNDING'
ORDER BY ORDINAL_POSITION;
-- Verify both new columns / FK before promoting backend. If interrupted,
-- inspect SHOW CREATE TABLE and only run the missing ALTER.
-- To roll back application behavior, redeploy the old binary and leave columns in place.
