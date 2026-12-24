-- 구 형식 컬럼이 있는 설치에만 적용합니다.
-- 원본 4개 문서를 안전한 장소에 백업하고 기존 TEXT 행을 HTML 이스케이프 및 줄바꿈 보존 방식으로
-- 변환한 다음 본문·제목·문서 수와 유형별 조회를 검증해야 합니다. 변환과 검증 전에는 실행하지 않습니다.
ALTER TABLE eshop.APP_POLICY DROP COLUMN CONTENT_FORMAT;
