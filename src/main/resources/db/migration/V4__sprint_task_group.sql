-- 스프린트를 '업무 묶음'으로 쓴다. 한 방에 진행 중 스프린트를 여러 개 둘 수 있게 한다.
-- 업무는 만들 때 스프린트를 지정해 넣고, 마감해도 그 스프린트에 그대로 남는다(백로그로 옮기지 않는다).
-- 스프린트 번호(uk_sprint_no)는 그대로 방 안에서 유일하다. 번호를 매길 때는 서비스가 방 단위로 잠근다.
DROP INDEX IF EXISTS uk_sprint_in_progress;

-- 방의 스프린트 목록(상태별, 번호순)을 자주 읽는다.
CREATE INDEX idx_sprint_room_status ON sprint (room_id, status, sprint_no);

COMMENT ON COLUMN sprint.total_task_count IS '마감 시점 업무 수 (마감 후 진척 기록용). 마감해도 업무는 스프린트에 남는다';
COMMENT ON COLUMN sprint.done_task_count IS '마감 시점 완료 업무 수';
