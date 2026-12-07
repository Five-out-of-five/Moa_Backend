package com.fiveoutoffive.moa_backend.global;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;

import com.fiveoutoffive.moa_backend.global.util.KstTime;
import com.fiveoutoffive.moa_backend.global.websocket.RealtimePublisher;
import com.fiveoutoffive.moa_backend.support.Be2ApiTestSupport;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 공개 배포 전 점검에서 고친 백엔드 항목. (예제 API 제거, 익명 투표 투표자 노출, 반려 대상, 지난 마감일 수정) */
class PrelaunchHardeningTest extends Be2ApiTestSupport {

    @MockitoSpyBean
    RealtimePublisher realtime;

    @Test
    void 예제_API_는_없어졌고_로그인_없이_쓸_수_없다() throws Exception {
        send(null, org.springframework.http.HttpMethod.GET, "/examples/1", null).fails(401, "COMMON_UNAUTHORIZED");
        send(null, org.springframework.http.HttpMethod.POST, "/examples", "{\"name\":\"x\"}").fails(401, "COMMON_UNAUTHORIZED");
        assertThat(jdbc.queryForObject("SELECT to_regclass('" + SCHEMA + ".examples') IS NULL", Boolean.class)).isTrue();
    }

    @Test
    void 익명_투표에_참여하면_실시간_이벤트에_투표자를_싣지_않는다() throws Exception {
        Member owner = newMember("투표방장");
        Member voter = newMember("익명투표자");
        Long roomId = newRoom(owner, voter);
        String votes = "/rooms/" + roomId + "/votes";
        Long anonymousId = createVote(owner, votes, true);
        Long namedId = createVote(owner, votes, false);

        cast(voter, votes, anonymousId);
        cast(voter, votes, namedId);

        verify(realtime).toRoom(eq(roomId), eq("VOTE_PARTICIPATION_CHANGED"), any(), isNull());
        verify(realtime).toRoom(eq(roomId), eq("VOTE_PARTICIPATION_CHANGED"), any(), eq(voter.id()));
    }

    @Test
    void 등록자가_방을_나간_업무를_반려하면_미담당이_되고_방장에게_알린다() throws Exception {
        Member owner = newMember("방장");
        Member registrant = newMember("나갈등록자");
        Member assignee = newMember("담당자");
        Long roomId = newRoom(owner, registrant, assignee);
        String tasks = "/rooms/" + roomId + "/tasks";
        Long taskId = post(registrant, tasks, "{\"title\":\"반려할 업무\",\"assigneeAccountId\":" + assignee.id() + "}").ok().id("$.data.taskId");
        delete(registrant, "/rooms/" + roomId + "/members/me").ok();

        Response rejected = post(assignee, tasks + "/" + taskId + "/reject").ok();

        assertThat(rejected.<Object>read("$.data.assignee")).isNull();
        assertThat(jdbc.queryForObject("SELECT assignee_account_id FROM task WHERE id = ?", Long.class, taskId)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE owner_account_id = ? AND notification_type = 'TASK_REJECTED' AND target_id = ?",
                Integer.class, owner.id(), taskId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE owner_account_id = ? AND notification_type = 'TASK_REJECTED'",
                Integer.class, registrant.id())).isZero();
    }

    @Test
    void 등록자가_방에_있으면_반려한_업무는_등록자에게_돌아간다() throws Exception {
        Member owner = newMember("방장");
        Member assignee = newMember("담당자");
        Long roomId = newRoom(owner, assignee);
        String tasks = "/rooms/" + roomId + "/tasks";
        Long taskId = post(owner, tasks, "{\"title\":\"돌려줄 업무\",\"assigneeAccountId\":" + assignee.id() + "}").ok().id("$.data.taskId");

        post(assignee, tasks + "/" + taskId + "/reject").ok();

        assertThat(jdbc.queryForObject("SELECT assignee_account_id FROM task WHERE id = ?", Long.class, taskId)).isEqualTo(owner.id());
    }

    @Test
    void 마감일이_지난_업무도_마감일을_그대로_두면_다른_내용을_고칠_수_있다() throws Exception {
        Member owner = newMember("방장");
        Long roomId = newRoom(owner);
        String tasks = "/rooms/" + roomId + "/tasks";
        Long taskId = post(owner, tasks, "{\"title\":\"지난 업무\",\"assigneeAccountId\":" + owner.id() + ",\"dueDate\":\"" + KstTime.todayKst().plusDays(1) + "\"}").ok().id("$.data.taskId");
        String past = KstTime.todayKst().minusDays(3).toString();
        jdbc.update("UPDATE task SET due_date = ?::date WHERE id = ?", past, taskId);

        patch(owner, tasks + "/" + taskId, "{\"title\":\"제목만 고침\",\"dueDate\":\"" + past + "\"}").ok();
        assertThat(jdbc.queryForObject("SELECT title FROM task WHERE id = ?", String.class, taskId)).isEqualTo("제목만 고침");

        patch(owner, tasks + "/" + taskId, "{\"dueDate\":\"" + KstTime.todayKst().minusDays(1) + "\"}").fails(400, "TASK_DUE_DATE_IN_PAST");
    }

    private Long createVote(Member owner, String votes, boolean anonymous) throws Exception {
        String deadline = OffsetDateTime.now(ZoneOffset.ofHours(9)).plusHours(3).withNano(0).toString();
        return post(owner, votes, "{\"title\":\"투표\",\"voteType\":\"SINGLE\",\"options\":[\"A\",\"B\"],\"deadlineAt\":\"" + deadline + "\",\"anonymous\":" + anonymous + "}")
                .ok().id("$.data.voteId");
    }

    private void cast(Member who, String votes, Long voteId) throws Exception {
        List<Number> optionIds = get(who, votes + "/" + voteId).ok().read("$.data.options[*].optionId");
        put(who, votes + "/" + voteId + "/ballots/me", "{\"optionIds\":[" + optionIds.getFirst() + "]}").ok();
    }
}
