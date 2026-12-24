# 앱 테스트 목록

- 공개 화면: https://front.xodud1202.kro.kr/app/test/list (기존 front Nginx prefix에 따라 Next 내부 /app/notice/app/test/list).
- BO /admin/app/list 등록·수정: androidTestUrl, webTestUrl 선택값. 공백은 NULL, HTTP(S) 및 호스트 필수, 사용자 정보가 포함된 주소는 금지, 최대 1024자.
- 공개 조회 GET /api/resume/app-catalog/test/list: 인증 불필요, no-store, APP_CATALOG의 DISPLAY_YN=Y이고 안전한 테스트 URL이 하나 이상인 행만 정렬(SORT_ORDER, APP_ID). RELEASE_YN과 무관(미출시 앱도 테스트 가능).
- 공개 테스트 응답은 appId, appName, description, iconDataUrl, androidTestUrl, webTestUrl, sortOrder로 제한합니다. 일반 서비스 안내 목록에는 테스트 링크를 제공하지 않습니다.
- 기존 운영 테이블에는 docs/sql/app-catalog-test-url.sql 최초 1회 적용. 두 컬럼은 NULL DEFAULT NULL이며 변경된 기존 값 없음.
- 공개 URL이므로 로그인 정보·비밀 토큰이 있는 링크를 넣지 마세요.
