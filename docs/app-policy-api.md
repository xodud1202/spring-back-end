# 앱별 개인정보처리방침 및 이용약관 API

- 배포 전에 eshop 스키마에 [APP_POLICY DDL](sql/app-policy.sql)을 직접 적용합니다. APP_CATALOG의 APP_ID를 FK로 참조하며 앱별 문서 구분(PRIVACY/TERMS)을 복합 기본키로 사용합니다. 기존 APP_CATALOG과 게시판 원본을 변경하지 않습니다.
- BO의 `/admin/app/privacyAndTerms`에서 전체 또는 앱별 문서를 조회하며 등록/수정하면 즉시 공개 API에 반영됩니다. 기존 앱 관리와 동일한 백오피스 ACCESS Bearer JWT 인증이 필요합니다.
- `GET /api/admin/app/policy/list`: 전체 문서, `?appId=1`은 해당 앱 문서만 반환합니다.
- `POST /api/admin/app/policy/save`: `appId, documentType, title, content`을 입력합니다. 앱과 문서 구분이 같으면 수정하고 없으면 등록합니다. 응답은 저장된 문서입니다. 잘못된 입력은 400, 등록하지 않은 앱 번호는 404를 반환합니다.
- `GET /api/resume/app/policy/{type}/{appId}`: 로그인 없이 type(privacy 또는 terms)에 해당하는 문서를 반환합니다. 등록하지 않은 문서 및 유효하지 않은 문서 구분은 404를 반환합니다. 앱 카탈로그의 공개·출시 여부와 별개로, 등록한 약관은 심사와 비공개 테스트에서도 열람할 수 있습니다.
- 문서 조회·저장 응답 필드는 `appId, appName, documentType, title, content, updatedAt`입니다. `updatedAt`은 DB의 수정 시각(ISO 로컬 날짜·시간)입니다. 본문은 HTML 단일 형식으로 관리합니다. 허용된 문서 요소와 링크(HTTP, HTTPS, mailto)만 저장하고 조회 시 재검증합니다. 제목은 1~200자, 본문은 1~1,000,000자입니다.
- 기존 앱 관리의 개인정보처리방침·약관 URL 입력은 선택사항입니다. 빈 주소는 DB에 NULL로 저장합니다. 기존 설치는 [URL nullable 변경 DDL](sql/app-catalog-policy-url-nullable.sql)을 먼저 적용하며 기존 값은 변경하지 않습니다. 공개 앱 목록은 직접 입력 주소를 우선 반환하며, 미입력 시 해당 문서가 등록되어 있으면 `https://front.xodud1202.kro.kr/privacy/{appId}` 또는 `https://front.xodud1202.kro.kr/terms/{appId}`를 반환합니다. 미등록 문서의 NULL 또는 기존 빈 주소는 그대로 반환합니다. 관리자 앱 조회/저장 응답은 직접 입력한 값을 그대로 유지합니다.
- 기존 꾸깃냥 URL 및 하루뉴스 URL을 유지하고 웹의 진입 경로에서 새 공개 문서 API를 연결합니다. 기존 게시판 API와 게시글은 변경하거나 삭제하지 않습니다.
- 기존 앱의 이관은 선행 조회로 카탈로그의 APP_ID와 공개 최신 본문을 확인한 뒤 APP_POLICY에 같은 제목과 본문을 등록합니다. 기존 일반 텍스트는 HTML 특수문자를 이스케이프하고 줄바꿈을 <br> 또는 문단으로 변환해 HTML로 보존합니다. HTML의 내부 링크는 실제 공개 HTTPS 주소로 정리합니다. 이관 전후 전체 본문 비교, 두 문서 유형별 조회 및 기존 URL 확인을 수행합니다. 기존 문서를 덮어쓰는 재이관은 하지 않습니다.

- CONTENT_FORMAT이 존재하는 구 설치는 원본 전체를 별도 백업하고 TEXT 본문을 이스케이프·줄바꿈 변환하여 HTML로 갱신한 후 제목·내용·개수와 문서 조회를 검증합니다. 검증 이후에만 [기존 형식 컬럼 제거 DDL](sql/app-policy-html-only.sql)을 적용합니다. 새 설치에는 최신 APP_POLICY DDL만 적용합니다.
