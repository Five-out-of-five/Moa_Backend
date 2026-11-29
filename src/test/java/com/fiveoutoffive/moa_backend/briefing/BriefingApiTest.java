package com.fiveoutoffive.moa_backend.briefing;

import com.fiveoutoffive.moa_backend.support.Be2ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("11. Briefing")
class BriefingApiTest extends Be2ApiTestSupport {

    @Autowired
    DataSource dataSource;

    Member owner;
    Member member;
    Long roomId;
    String briefing;
    String cards;

    @BeforeEach
    void setUp() throws Exception {
        owner = newMember("방장");
        member = newMember("멤버");
        roomId = newRoom(owner, member);
        briefing = "/rooms/" + roomId + "/briefing";
        cards = "/rooms/" + roomId + "/idea-cards";
        post(member, briefing + "/check").ok();
        post(owner, "/rooms/" + roomId + "/sessions", "{\"title\":\"회차\"}").ok();
    }

    private Long card(Member writer, String title) throws Exception {
        return post(writer, cards, """
                {"cardType":"KEEP","title":"%s"}""".formatted(title)).ok().id("$.data.cardId");
    }

    @Test
    @DisplayName("한 번도 확인하지 않은 첫 참여자는 visible=false")
    void firstVisit() throws Exception {
        Member newbie = newMember("새멤버");
        jdbc.update("INSERT INTO room_member(room_id, account_id, role, status, nickname) VALUES (?, ?, 'MEMBER', 'ACTIVE', ?)",
                roomId, newbie.id(), newbie.name());

        assertThat(get(newbie, briefing).ok().<Boolean>read("$.data.visible")).isFalse();
    }

    @Test
    @DisplayName("남이 만든 카드는 팀 소식에 묶여 나오고 내가 만든 카드는 빠진다")
    void teamNewsExcludesMine() throws Exception {
        card(owner, "방장 카드1");
        card(owner, "방장 카드2");
        card(member, "내 카드");

        Response res = get(member, briefing).ok();

        assertThat(res.<Boolean>read("$.data.visible")).isTrue();
        List<Integer> count = res.read("$.data.teamNews[?(@.eventType=='CARD_CREATED')].count");
        assertThat(count).containsExactly(2);
        List<String> titles = res.read("$.data.teamNews[?(@.eventType=='CARD_CREATED')].items[*].title");
        assertThat(titles).containsExactlyInAnyOrder("방장 카드1", "방장 카드2");
    }

    @Test
    @DisplayName("내 카드에 달린 남의 댓글은 하이라이트에 나온다")
    void commentOnMyCard() throws Exception {
        Long myCard = card(member, "내 카드");
        post(owner, cards + "/" + myCard + "/comments", "{\"content\":\"방장 댓글\"}").ok();

        Response res = get(member, briefing).ok();

        List<Integer> targets = res.read("$.data.highlights.commentsOnMyCards[*].targetId");
        assertThat(targets).containsExactly(myCard.intValue());
    }

    @Test
    @DisplayName("묶음을 소거하면 사라지고, 그 뒤 같은 종류의 새 이벤트는 다시 나온다")
    void dismiss() throws Exception {
        card(owner, "소거 전 카드");

        Response dismissed = post(member, briefing + "/dismiss", "{\"eventType\":\"CARD_CREATED\"}").ok();
        assertThat(dismissed.<List<Object>>read("$.data.teamNews[?(@.eventType=='CARD_CREATED')]")).isEmpty();

        card(owner, "소거 후 카드");
        List<String> titles = get(member, briefing).ok().read("$.data.teamNews[?(@.eventType=='CARD_CREATED')].items[*].title");
        assertThat(titles).containsExactly("소거 후 카드");
    }

    @Test
    @DisplayName("모두 확인하면 팀 소식이 비고, 다른 멤버에게는 영향이 없다")
    void checkAll() throws Exception {
        card(member, "멤버 카드");
        post(owner, briefing + "/check").ok();
        card(owner, "방장 카드");

        Response checked = post(member, briefing + "/check").ok();

        assertThat(checked.<List<Object>>read("$.data.teamNews")).isEmpty();
        Long checkedAt = jdbc.queryForObject("SELECT count(*) FROM room_member WHERE room_id = ? AND account_id = ? AND last_briefing_checked_at IS NOT NULL",
                Long.class, roomId, member.id());
        assertThat(checkedAt).isEqualTo(1L);
        assertThat(get(owner, briefing).ok().<List<Object>>read("$.data.teamNews")).isEmpty();
    }

    @Test
    @DisplayName("'모두 확인'을 한 번도 안 한 멤버는 합류한 뒤의 소식만 본다(합류 1분 뒤에도 합류 전 소식은 안 나옴)")
    void newMemberSeesOnlyAfterJoin() throws Exception {
        Long before = card(owner, "합류 전 카드");
        jdbc.update("UPDATE board_event SET created_at = (now() AT TIME ZONE 'UTC') - interval '2 days' WHERE room_id = ? AND target_id = ?", roomId, before);
        Member newbie = newMember("새멤버");
        jdbc.update("INSERT INTO room_member(room_id, account_id, role, status, nickname, joined_at) VALUES (?, ?, 'MEMBER', 'ACTIVE', ?, (now() AT TIME ZONE 'UTC') - interval '1 day')",
                roomId, newbie.id(), newbie.name());
        card(owner, "합류 후 카드");

        Response res = get(newbie, briefing).ok();
        assertThat(res.<Boolean>read("$.data.visible")).isTrue();
        List<String> titles = res.read("$.data.teamNews[*].items[*].title");
        assertThat(titles).containsExactly("합류 후 카드");
    }

    /** 혼자 있는 방. 합류 1분 안에는 브리핑을 숨기므로 합류 시각을 앞으로 당긴다. 내 이벤트는 빠지므로 자동 마감 소식만 남는다. */
    private Long soloRoom(Member solo) {
        Long room = newRoom(solo);
        jdbc.update("UPDATE room_member SET joined_at = joined_at - interval '5 minutes' WHERE room_id = ?", room);
        return room;
    }

    @Test
    @DisplayName("투표가 전원 참여로 자동 마감돼 행동한 사람이 없는 소식만 있어도 브리핑은 200, actorName 은 null")
    void autoClosedVoteHasNoActor() throws Exception {
        Member solo = newMember("혼자");
        Long room = soloRoom(solo);
        String votes = "/rooms/" + room + "/votes";
        String deadline = java.time.OffsetDateTime.now(java.time.ZoneOffset.ofHours(9)).plusHours(3).withNano(0).toString();
        Response created = post(solo, votes, "{\"title\":\"회의 요일\",\"voteType\":\"SINGLE\",\"options\":[\"화\",\"목\"],"
                + "\"deadlineAt\":\"" + deadline + "\",\"anonymous\":false}").ok();
        List<Number> optionIds = created.read("$.data.options[*].optionId");
        put(solo, votes + "/" + created.id("$.data.voteId") + "/ballots/me", "{\"optionIds\":[" + optionIds.getFirst() + "]}").ok();

        Response res = get(solo, "/rooms/" + room + "/briefing").ok();

        assertThat(res.<List<String>>read("$.data.teamNews[*].eventType")).containsExactly("VOTE_CLOSED");
        assertThat(res.<List<String>>read("$.data.teamNews[0].items[*].title")).containsExactly("회의 요일");
        assertThat(res.<List<Object>>read("$.data.teamNews[0].items[*].actorName")).containsExactly((Object) null);
    }

    @Test
    @DisplayName("회차가 마감 시각에 자동으로 닫힌 소식만 있어도 브리핑은 200, actorName 은 null")
    void autoClosedSessionHasNoActor(@Autowired com.fiveoutoffive.moa_backend.session.application.service.SessionScheduler scheduler) throws Exception {
        Member solo = newMember("혼자");
        Long room = soloRoom(solo);
        Long sessionId = post(solo, "/rooms/" + room + "/sessions", "{\"title\":\"자동 마감 회차\"}").ok().id("$.data.sessionId");
        jdbc.update("UPDATE board_session SET deadline_at = (now() AT TIME ZONE 'UTC') - interval '1 minute' WHERE id = ?", sessionId);
        scheduler.closeExpired();

        Response res = get(solo, "/rooms/" + room + "/briefing").ok();

        assertThat(res.<List<String>>read("$.data.teamNews[*].eventType")).containsExactly("SESSION_CLOSED");
        assertThat(res.<List<Object>>read("$.data.teamNews[0].items[*].actorName")).containsExactly((Object) null);
    }

    @Test
    @DisplayName("소식 지우기를 동시에 두 번 눌러도 둘 다 성공")
    void dismissTwiceTogether() throws Exception {
        card(owner, "카드");
        String path = briefing + "/dismiss";
        String body = "{\"eventType\":\"CARD_CREATED\"}";

        assertThat(sendTogether(() -> post(member, path, body), () -> post(member, path, body))).containsExactly(200, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM briefing_dismissal WHERE room_id = ? AND account_id = ?", Integer.class, roomId, member.id())).isLessThanOrEqualTo(1);
    }

    @Test
    @DisplayName("강퇴가 커밋되기 직전에 강퇴 대상이 '모두 확인'을 눌러도 강퇴가 되돌려지지 않는다 (확인 시각만 바꾼다)")
    void checkDoesNotUndoKick() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (java.sql.Connection kicking = dataSource.getConnection()) {
            // 강퇴가 멤버 행을 바꾸고 아직 커밋하지 않은 상태를 만든다.
            kicking.setAutoCommit(false);
            try (java.sql.PreparedStatement update = kicking.prepareStatement(
                    "UPDATE room_member SET status = 'KICKED', nickname = NULL WHERE room_id = ? AND account_id = ?")) {
                update.setLong(1, roomId);
                update.setLong(2, member.id());
                assertThat(update.executeUpdate()).isEqualTo(1);
            }
            java.util.concurrent.Future<Response> checking = pool.submit(() -> post(member, briefing + "/check"));
            Thread.sleep(700);

            kicking.commit();
            checking.get(20, java.util.concurrent.TimeUnit.SECONDS).fails(403, "ROOM_NOT_MEMBER");
        } finally {
            pool.shutdownNow();
        }
        String status = jdbc.queryForObject("SELECT status FROM room_member WHERE room_id = ? AND account_id = ?", String.class, roomId, member.id());
        assertThat(status).isEqualTo("KICKED");
    }

    @Test
    @DisplayName("'모두 확인'은 확인 시각만 바꾸고 닉네임 등 다른 칸은 건드리지 않는다")
    void checkUpdatesOnlyCheckedAt() throws Exception {
        jdbc.update("UPDATE room_member SET last_briefing_checked_at = NULL WHERE room_id = ? AND account_id = ?", roomId, member.id());
        String before = jdbc.queryForObject("SELECT coalesce(nickname, '-') || '/' || role || '/' || status FROM room_member WHERE room_id = ? AND account_id = ?", String.class, roomId, member.id());

        post(member, briefing + "/check").ok();

        String after = jdbc.queryForObject("SELECT coalesce(nickname, '-') || '/' || role || '/' || status FROM room_member WHERE room_id = ? AND account_id = ?", String.class, roomId, member.id());
        assertThat(after).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT last_briefing_checked_at IS NOT NULL FROM room_member WHERE room_id = ? AND account_id = ?", Boolean.class, roomId, member.id())).isTrue();
    }
}
