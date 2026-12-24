## spring-back-end 문서 허브

### 문서 구성
- 데이터 접근 책임과 공통 테이블 재사용 기준: `data-access-rules.md`
- 백엔드 도메인 구조와 배치 기준: `domain-map.md`
- 프로젝트 검증 기준: `../harness/README.md`
- 공통 DB 조회 절차: `../../AGENTS/runbooks/db-query.md`

### 기본 원칙
- 프론트 `/api` 연동 백엔드 구현은 본 프로젝트에서 담당한다.
- 서비스, 매퍼, DTO, 보조 타입, 테스트는 도메인 책임 기준으로 관리한다.
- 공통 테이블 조회는 기능별 중복 쿼리보다 도메인 공용 매퍼 재사용을 우선한다.
- 배송비 계산 기준은 `../../AGENTS/references/DELIVERY_FEE.md`를 따른다.

### 일일 뉴스 요약
- SSH 터널을 통한 로컬 DB 연결과 앱 실행: [local-ssh-db.md](local-ssh-db.md)
- 원자적 묶음 저장, 조회, MCP 사용 및 운영 연결 조건: [news-daily-api.md](news-daily-api.md)
- 자동 실행하지 않는 보조 테이블 제안: [news-daily-migration-proposal.sql](news-daily-migration-proposal.sql)

- 뉴스 MCP 전용 OAuth와 운영 설정 절차: [news-oauth.md](news-oauth.md)

### 독서 기록

- 배포 전에 기존 업무 API의 MySQL 스키마에서 [독서 기록 테이블 DDL](work-reading-record-schema.sql)을 적용합니다. 운영 DB에 자동 적용하지 않습니다.
- `GET /api/work/reading-records`는 로그인한 사용자의 기록만 최신 등록 순서로 반환합니다. `POST`는 새 기록을 등록합니다.

- 목록 검색은 `title`, `author`의 부분 일치와 `from`, `to`(ISO 날짜)의 독서기간 겹침을 지원합니다. 양쪽 경계를 포함합니다. 시작일만 있으면 진행 중, 완료일만 있으면 완료일 하루로 해석하며, 날짜가 없으면 기간 검색에서만 제외합니다.
- `GET /api/work/reading-records/{id}`로 상세, `PUT`으로 수정, `DELETE`로 삭제합니다. 자신의 기록만 접근할 수 있습니다.

- 기존 설치에 [회차·다시 읽기 컬럼 추가 SQL](work-reading-record-v3-migration.sql)을 배포 전에 한 번 적용합니다. 새 설치는 상단의 최신 DDL만 사용합니다.
- 새 기록의 `readingRound` 기본값은 1, `reread` 기본값은 false입니다. 수정에서 생략된 신규 필드는 기존 값을 유지합니다. 목록 `reread=true`는 다시 읽을 책만, `reread=false`는 미표시 기록만 반환합니다.

### 공개 앱 목록

- BO 앱 관리와 공개 조회 API, 운영 수동 생성 DDL: [공개 앱 목록](app-catalog-api.md)

- 앱별 개인정보처리방침 및 이용약관: [앱 약관 API](app-policy-api.md)
