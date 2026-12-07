-- =============================================================
-- Flyway V6: 가입 시 만 14세 이상 확인 여부 저장
--
-- 가입 API 가 ageConfirmed(true/false)를 받고, 확인한 회원은 true 로 저장한다.
-- 이 컬럼이 생기기 전에 가입한 회원은 확인 기록이 없으므로 false 로 둔다.
-- =============================================================

ALTER TABLE account
    ADD COLUMN age_confirmed BOOLEAN NOT NULL DEFAULT FALSE;

COMMENT ON COLUMN account.age_confirmed IS '가입 시 만 14세 이상임을 확인했는지 (V6 이전 가입자는 false)';
