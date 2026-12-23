-- 기존 APP_CODE 컬럼이 있는 설치만 운영 배포와 함께 수동 적용합니다.
-- APP_ID 및 기존 앱 정보는 유지하며 APP_CODE 컬럼만 제거합니다.
ALTER TABLE eshop.APP_CATALOG DROP COLUMN APP_CODE;