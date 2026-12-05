package com.fiveoutoffive.moa_backend.integration.application.service;

import com.fiveoutoffive.moa_backend.global.common.api.response.MemberRef;
import com.fiveoutoffive.moa_backend.global.type.MemberStatus;
import com.fiveoutoffive.moa_backend.ideacard.domain.model.CardType;
import com.fiveoutoffive.moa_backend.ideacard.domain.model.IdeaCard;
import com.fiveoutoffive.moa_backend.session.domain.model.BoardSession;
import com.fiveoutoffive.moa_backend.task.domain.model.Task;
import com.fiveoutoffive.moa_backend.task.domain.model.TaskStatus;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("노션 내보내기 본문 (보고서형)")
class NotionPageBuilderTest {

    // UTC 15:30 = KST 다음 날 00:30. 날짜는 한국 날짜로 보여야 한다.
    private final BoardSession session = BoardSession.builder().id(1L).roomId(1L).title("회고 1회차")
            .startedAt(LocalDateTime.of(2026, 12, 1, 15, 30)).closedAt(LocalDateTime.of(2026, 12, 5, 3, 0)).build();

    @Test
    @DisplayName("카드는 종류 순서(안건·유지할 점·문제점·시도할 점)로 묶고, 없는 종류는 제목을 만들지 않는다")
    void groupsCardsByType() {
        List<IdeaCard> cards = List.of(card(CardType.TRY, "주 1회 회고"), card(CardType.AGENDA, "회의 시간"), card(CardType.AGENDA, "문서 위치"));

        List<Map<String, Object>> blocks = NotionPageBuilder.build(session, cards, List.of(), Map.of());

        assertThat(blocks).extracting(b -> b.get("type")).containsExactly(
                "callout", "heading_2", "bulleted_list_item", "bulleted_list_item", "heading_2", "bulleted_list_item", "heading_2", "paragraph");
        assertThat(textOf(blocks.get(0))).isEqualTo("기간 2026.12.02 ~ 2026.12.05 · 카드 3장 · 실행 과제 0개");
        assertThat(textOf(blocks.get(1))).isEqualTo("안건 (2)");
        assertThat(textOf(blocks.get(2))).isEqualTo("회의 시간");
        assertThat(textOf(blocks.get(4))).isEqualTo("시도할 점 (1)");
        assertThat(textOf(blocks.get(6))).isEqualTo("실행 과제 (0)");
    }

    @Test
    @DisplayName("실행 과제는 체크박스이고 완료만 체크된다. 상태 순으로 놓고 담당자 이름·미배정·알 수 없음을 표시한다")
    void tasksAsTodos() {
        List<Task> tasks = List.of(
                task("배포 스크립트", TaskStatus.DONE, 10L),
                task("API 문서 정리", TaskStatus.IN_PROGRESS, null),
                task("테스트 보강", TaskStatus.TODO, 20L));
        Map<Long, MemberRef> assignees = Map.of(
                10L, MemberRef.of(10L, "하연", null, MemberStatus.ACTIVE),
                20L, MemberRef.of(20L, "진도", null, MemberStatus.LEFT));

        List<Map<String, Object>> blocks = NotionPageBuilder.build(session, List.of(card(CardType.KEEP, "좋았던 점")), tasks, assignees);
        List<Map<String, Object>> todos = blocks.stream().filter(b -> "to_do".equals(b.get("type"))).toList();

        assertThat(todos).extracting(NotionPageBuilderTest::textOf).containsExactly(
                "테스트 보강 — 할 일 · 담당 알 수 없음",
                "API 문서 정리 — 진행 중 · 담당 없음",
                "배포 스크립트 — 완료 · 담당 하연");
        assertThat(todos).extracting(b -> body(b).get("checked")).containsExactly(false, false, true);
    }

    @Test
    @DisplayName("카드가 없으면 안내 문구를 넣고, 노션 한도(2000자)를 넘는 글은 자른다")
    void emptyAndLongText() {
        List<Map<String, Object>> empty = NotionPageBuilder.build(session, List.of(), List.of(), Map.of());
        assertThat(textOf(empty.get(1))).isEqualTo("등록된 카드가 없습니다.");

        List<Map<String, Object>> blocks = NotionPageBuilder.build(session, List.of(card(CardType.KEEP, "가".repeat(2500))), List.of(), Map.of());
        assertThat(textOf(blocks.get(2))).hasSize(NotionPageBuilder.MAX_TEXT);
    }

    private static IdeaCard card(CardType type, String title) {
        return IdeaCard.builder().cardType(type).title(title).build();
    }

    private static Task task(String title, TaskStatus status, Long assignee) {
        return Task.builder().title(title).status(status).assigneeAccountId(assignee).build();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> body(Map<String, Object> block) {
        return (Map<String, Object>) block.get(block.get("type"));
    }

    @SuppressWarnings("unchecked")
    private static String textOf(Map<String, Object> block) {
        List<Map<String, Object>> richText = (List<Map<String, Object>>) body(block).get("rich_text");
        return (String) ((Map<String, Object>) richText.getFirst().get("text")).get("content");
    }
}
