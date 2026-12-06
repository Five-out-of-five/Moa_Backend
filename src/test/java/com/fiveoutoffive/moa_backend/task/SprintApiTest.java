package com.fiveoutoffive.moa_backend.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.fiveoutoffive.moa_backend.support.Be2ApiTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 스프린트는 업무 묶음이다. 진행 중 스프린트를 여러 개 두고, 업무를 지정한 스프린트에 넣으며, 마감해도 업무가 남는다. */
class SprintApiTest extends Be2ApiTestSupport {

    @Test
    void 진행_중_스프린트를_여러_개_둘_수_있고_번호는_방_안에서_이어진다() throws Exception {
        Member owner = newMember("스프린트방장");
        Long roomId = newRoom(owner);

        Response first = sprint(owner, roomId, "기능 개발");
        Response second = sprint(owner, roomId, "버그 수정");

        assertThat(first.<Integer>read("$.data.sprintNo")).isEqualTo(1);
        assertThat(second.<Integer>read("$.data.sprintNo")).isEqualTo(2);
        Response list = get(owner, "/rooms/" + roomId + "/sprints?status=IN_PROGRESS").ok();
        assertThat(list.<List<Integer>>read("$.data.content[*].sprintNo")).containsExactly(2, 1);
        // 하위 호환: 가장 최근에 시작한 진행 중 스프린트
        assertThat(get(owner, "/rooms/" + roomId + "/sprints/current").ok().id("$.data.sprintId")).isEqualTo(second.id("$.data.sprintId"));
    }

    @Test
    void 동시에_시작해도_스프린트_번호가_겹치지_않는다() throws Exception {
        Member owner = newMember("동시방장");
        Long roomId = newRoom(owner);

        List<Integer> statuses = sendTogether(
                () -> sprint(owner, roomId, "A"), () -> sprint(owner, roomId, "B"), () -> sprint(owner, roomId, "C"));

        assertThat(statuses).containsOnly(200);
        assertThat(jdbc.queryForList("SELECT sprint_no FROM sprint WHERE room_id = ? ORDER BY sprint_no", Integer.class, roomId)).containsExactly(1, 2, 3);
    }

    @Test
    void 업무는_지정한_스프린트에_들어가고_지정하지_않으면_백로그다() throws Exception {
        Member owner = newMember("업무방장");
        Long roomId = newRoom(owner);
        Long sprintA = sprint(owner, roomId, "A").id("$.data.sprintId");
        Long sprintB = sprint(owner, roomId, "B").id("$.data.sprintId");

        Long inA = task(owner, roomId, "A 업무", sprintA);
        Long inB = task(owner, roomId, "B 업무", sprintB);
        Long backlog = task(owner, roomId, "백로그 업무", null);

        assertThat(taskIds(owner, roomId, "?sprintId=" + sprintA)).containsExactly(inA);
        assertThat(taskIds(owner, roomId, "?sprintId=" + sprintB)).containsExactly(inB);
        assertThat(taskIds(owner, roomId, "?backlog=true")).containsExactly(backlog);
    }

    @Test
    void 마감된_스프린트나_다른_방_스프린트에는_업무를_넣을_수_없다() throws Exception {
        Member owner = newMember("마감방장");
        Long roomId = newRoom(owner);
        Long otherRoom = newRoom(owner);
        Long closed = sprint(owner, roomId, "끝난 것").id("$.data.sprintId");
        post(owner, "/rooms/" + roomId + "/sprints/" + closed + "/close").ok();
        Long others = sprint(owner, otherRoom, "다른 방").id("$.data.sprintId");

        post(owner, "/rooms/" + roomId + "/tasks", taskJson(owner, "t", closed)).fails(409, "SPRINT_NOT_IN_PROGRESS");
        post(owner, "/rooms/" + roomId + "/tasks", taskJson(owner, "t", others)).fails(404, "SPRINT_NOT_FOUND");
    }

    @Test
    void 마감해도_업무는_스프린트에_남고_다른_스프린트로_옮길_수_있다() throws Exception {
        Member owner = newMember("이월방장");
        Long roomId = newRoom(owner);
        Long first = sprint(owner, roomId, "1차").id("$.data.sprintId");
        Long done = task(owner, roomId, "끝낸 업무", first);
        Long left = task(owner, roomId, "남은 업무", first);
        String tasks = "/rooms/" + roomId + "/tasks/";
        patch(owner, tasks + done + "/status", "{\"status\":\"DONE\",\"toIndex\":0,\"version\":" + get(owner, tasks + done).ok().id("$.data.version") + "}").ok();

        Response closed = post(owner, "/rooms/" + roomId + "/sprints/" + first + "/close").ok();

        assertThat(closed.<Integer>read("$.data.totalTaskCount")).isEqualTo(2);
        assertThat(closed.<Integer>read("$.data.doneTaskCount")).isEqualTo(1);
        assertThat(taskIds(owner, roomId, "?sprintId=" + first)).containsExactlyInAnyOrder(done, left);
        assertThat(taskIds(owner, roomId, "?backlog=true")).isEmpty();

        Long second = sprint(owner, roomId, "2차").id("$.data.sprintId");
        patch(owner, tasks + left + "/sprint", "{\"sprintId\":" + second + "}").ok();
        assertThat(taskIds(owner, roomId, "?sprintId=" + second)).containsExactly(left);
        // 마감 기록은 마감 때 값 그대로
        Response detail = get(owner, "/rooms/" + roomId + "/sprints/" + first).ok();
        assertThat(detail.<String>read("$.data.status")).isEqualTo("CLOSED");
        assertThat(detail.<Integer>read("$.data.totalTaskCount")).isEqualTo(2);
    }

    @Test
    void 진척도는_스프린트를_지정하면_그것만_없으면_진행_중_전체를_합산한다() throws Exception {
        Member owner = newMember("진척방장");
        Long roomId = newRoom(owner);
        Long a = sprint(owner, roomId, "A").id("$.data.sprintId");
        Long b = sprint(owner, roomId, "B").id("$.data.sprintId");
        Long doneInA = task(owner, roomId, "A1", a);
        task(owner, roomId, "A2", a);
        task(owner, roomId, "B1", b);
        task(owner, roomId, "B2", b);
        task(owner, roomId, "백로그", null);
        String tasks = "/rooms/" + roomId + "/tasks/";
        patch(owner, tasks + doneInA + "/status", "{\"status\":\"DONE\",\"toIndex\":0,\"version\":" + get(owner, tasks + doneInA).ok().id("$.data.version") + "}").ok();

        Response onlyA = get(owner, "/rooms/" + roomId + "/tasks/progress?sprintId=" + a).ok();
        Response all = get(owner, "/rooms/" + roomId + "/tasks/progress").ok();

        assertThat(onlyA.id("$.data.sprint.sprintId")).isEqualTo(a);
        assertThat(onlyA.<Integer>read("$.data.totalCount")).isEqualTo(2);
        assertThat(onlyA.<Integer>read("$.data.progressRate")).isEqualTo(50);
        assertThat(all.<Object>read("$.data.sprint")).isNull();
        assertThat(all.<Integer>read("$.data.totalCount")).isEqualTo(4);
        assertThat(all.<Integer>read("$.data.progressRate")).isEqualTo(25);
    }

    @Test
    void 스프린트_목록은_상태로_거르고_생략하면_전체다() throws Exception {
        Member owner = newMember("목록방장");
        Long roomId = newRoom(owner);
        Long closed = sprint(owner, roomId, "지난 것").id("$.data.sprintId");
        post(owner, "/rooms/" + roomId + "/sprints/" + closed + "/close").ok();
        Long open = sprint(owner, roomId, "지금 것").id("$.data.sprintId");

        assertThat(sprintIds(owner, roomId, "")).containsExactly(open, closed);
        assertThat(sprintIds(owner, roomId, "?status=CLOSED")).containsExactly(closed);
        assertThat(sprintIds(owner, roomId, "?status=IN_PROGRESS")).containsExactly(open);
    }

    private Response sprint(Member who, Long roomId, String name) throws Exception {
        return post(who, "/rooms/" + roomId + "/sprints", "{\"name\":\"" + name + "\",\"startDate\":\"2026-11-01\",\"endDate\":\"2099-12-31\"}");
    }

    private Long task(Member who, Long roomId, String title, Long sprintId) throws Exception {
        return post(who, "/rooms/" + roomId + "/tasks", taskJson(who, title, sprintId)).ok().id("$.data.taskId");
    }

    private static String taskJson(Member assignee, String title, Long sprintId) {
        return "{\"title\":\"" + title + "\",\"assigneeAccountId\":" + assignee.id() + (sprintId == null ? "" : ",\"sprintId\":" + sprintId) + "}";
    }

    private List<Long> taskIds(Member who, Long roomId, String query) throws Exception {
        List<Number> ids = get(who, "/rooms/" + roomId + "/tasks" + query).ok().read("$.data[*].taskId");
        return ids.stream().map(Number::longValue).toList();
    }

    private List<Long> sprintIds(Member who, Long roomId, String query) throws Exception {
        List<Number> ids = get(who, "/rooms/" + roomId + "/sprints" + query).ok().read("$.data.content[*].sprintId");
        return ids.stream().map(Number::longValue).toList();
    }
}
