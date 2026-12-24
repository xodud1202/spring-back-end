# 공개 앱 목록 API

- 먼저 운영 MySQL의 eshop 스키마에 [DDL](sql/app-catalog.sql)을 직접 적용합니다. Spring 부팅 시 자동 테이블·초기 앱 생성은 하지 않습니다. 기존 APP_CODE 컬럼을 가진 설치만 [앱 코드 제거 마이그레이션](sql/app-catalog-remove-code.sql)을 적용합니다.
- 초기 앱 및 아이콘은 BO의 `/admin/app/list` 화면에서 직접 등록합니다. 개인용 가계부는 실제 공개하기 전까지 노출 여부 N으로 관리합니다.
- `GET /api/admin/app/list`: 기존 백오피스 USER_BASE 계정의 ACCESS Bearer JWT 인증이 필요합니다. 비노출 앱을 포함해 앱 정보 배열을 반환합니다.
- `POST /api/admin/app/save`: 기존 백오피스 USER_BASE 계정의 ACCESS Bearer JWT 인증이 필요합니다. `appId`를 생략하면 신규 등록, 전달하면 기존 앱 수정입니다. 응답은 저장된 앱 정보입니다.
- `GET /api/resume/app-catalog/list`: 로그인 없이 공개된 앱만 조회합니다. 정렬은 sortOrder 오름차순, 동일 순서일 경우 appId 오름차순입니다. 직접 입력한 약관 주소가 없을 때만 [앱 약관 API](app-policy-api.md)의 등록 상태에 따라 자동 URL을 반환합니다.

앱 정보 필드: appId, appName, description, iconDataUrl, privacyUrl, termsUrl, storeUrl, displayYn, releaseYn, sortOrder. iconDataUrl, storeUrl, privacyUrl, termsUrl은 null을 허용합니다. 이전 설치는 [약관 URL nullable 변경 DDL](sql/app-catalog-policy-url-nullable.sql)을 적용하고 기존 주소는 유지합니다. 약관 주소는 선택 입력이며, 직접 입력한 경우 HTTPS를 원칙으로 하되 SSL 적용 전까지 front.xodud1202.kro.kr의 HTTP(기본 포트 또는 80)만 임시 허용합니다. 스토어 주소는 HTTPS만 허용합니다. 업무·쇼핑몰·스니펫의 서명 쿠키/토큰과 가계부 전용 토큰은 BO ACCESS JWT가 아니므로 관리 API에 사용할 수 없습니다. 사용자 등급은 기존 BO 로그인 권한 규칙을 그대로 따릅니다. 출시 여부는 노출 여부와 독립적이며 스토어 버튼은 출시된 앱에만 표시합니다. 이미지 데이터 URL은 PNG만 허용하며 512×512 및 디코딩 데이터 크기 256KiB를 초과하지 않아야 합니다.