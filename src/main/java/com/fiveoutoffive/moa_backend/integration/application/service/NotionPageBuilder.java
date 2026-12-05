package com.fiveoutoffive.moa_backend.integration.application.service;

import com.fiveoutoffive.moa_backend.global.common.api.response.MemberRef;
import com.fiveoutoffive.moa_backend.global.util.KstTime;
import com.fiveoutoffive.moa_backend.ideacard.domain.model.CardType;
import com.fiveoutoffive.moa_backend.ideacard.domain.model.IdeaCard;
import com.fiveoutoffive.moa_backend.session.domain.model.BoardSession;
import com.fiveoutoffive.moa_backend.task.domain.model.Task;
import com.fiveoutoffive.moa_backend.task.domain.model.TaskStatus;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 회차 내보내기 페이지 본문(노션 블록)을 만든다. 보고서형: 요약 콜아웃, 카드 종류별 제목과 글머리표, 실행 과제 체크박스.
 *
 * <p>회차 정보는 DB 속성이 아니라 본문에 넣는다. 사용자가 고른 데이터베이스에 그 속성이 있다는 보장이 없어서다.
 */
final class NotionPageBuilder {

    /** 노션 rich_text 한 조각의 최대 길이 */
    static final int MAX_TEXT = 2000;

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd");
    /** 콜아웃 아이콘(전구). 소스에 이모지를 직접 쓰지 않으려고 코드 포인트로 둔다. */
    private static final String CALLOUT_ICON = new String(Character.toChars(0x1F4A1));

    /** 화면(프론트) 표기와 같은 이름 */
    private static final Map<CardType, String> CARD_LABELS = Map.of(
            CardType.AGENDA, "안건",
            CardType.KEEP, "유지할 점",
            CardType.PROBLEM, "문제점",
            CardType.TRY, "시도할 점");
    private static final Map<TaskStatus, String> TASK_LABELS = Map.of(
            TaskStatus.TODO, "할 일",
            TaskStatus.IN_PROGRESS, "진행 중",
            TaskStatus.REVIEW, "리뷰",
            TaskStatus.DONE, "완료");

    private NotionPageBuilder() {
    }

    /**
     * @param cards     회차 카드 (정렬 순서대로)
     * @param tasks     회차 카드에서 만든 업무
     * @param assignees 담당자 계정 ID → 표시 이름
     */
    static List<Map<String, Object>> build(BoardSession session, List<IdeaCard> cards, List<Task> tasks, Map<Long, MemberRef> assignees) {
        List<Map<String, Object>> blocks = new ArrayList<>();
        blocks.add(callout("기간 " + date(session.getStartedAt()) + " ~ " + date(session.getClosedAt())
                + " · 카드 " + cards.size() + "장 · 실행 과제 " + tasks.size() + "개"));

        if (cards.isEmpty()) {
            blocks.add(paragraph("등록된 카드가 없습니다."));
        }
        for (CardType type : CardType.values()) {
            List<IdeaCard> ofType = cards.stream().filter(c -> c.getCardType() == type).toList();
            if (ofType.isEmpty()) {
                continue;
            }
            blocks.add(heading(CARD_LABELS.get(type) + " (" + ofType.size() + ")"));
            ofType.forEach(card -> blocks.add(bullet(card.getTitle())));
        }

        blocks.add(heading("실행 과제 (" + tasks.size() + ")"));
        if (tasks.isEmpty()) {
            blocks.add(paragraph("이 회차 카드에서 만든 업무가 없습니다."));
        }
        tasks.stream()
                .sorted(Comparator.comparing(Task::getStatus).thenComparing(t -> t.getSortOrder() == null ? Integer.MAX_VALUE : t.getSortOrder()))
                .forEach(task -> blocks.add(todo(task.getTitle() + " — " + TASK_LABELS.get(task.getStatus()) + " · 담당 " + assignee(task, assignees),
                        task.getStatus() == TaskStatus.DONE)));
        return blocks;
    }

    private static String assignee(Task task, Map<Long, MemberRef> assignees) {
        if (task.getAssigneeAccountId() == null) {
            return "없음";
        }
        MemberRef ref = assignees.get(task.getAssigneeAccountId());
        // 나간 멤버·탈퇴 계정은 MemberRef 가 이름을 비운다(공통 규칙).
        return ref == null || ref.displayName() == null ? "알 수 없음" : ref.displayName();
    }

    private static String date(LocalDateTime utc) {
        return utc == null ? "-" : KstTime.toKst(utc).format(DATE);
    }

    static List<Map<String, Object>> text(String content) {
        String value = content == null ? "" : content;
        return List.of(Map.of("type", "text", "text", Map.of("content", value.length() > MAX_TEXT ? value.substring(0, MAX_TEXT) : value)));
    }

    private static Map<String, Object> block(String type, Map<String, Object> body) {
        return Map.of("object", "block", "type", type, type, body);
    }

    private static Map<String, Object> callout(String content) {
        return block("callout", Map.of("rich_text", text(content), "icon", Map.of("type", "emoji", "emoji", CALLOUT_ICON), "color", "gray_background"));
    }

    private static Map<String, Object> heading(String content) {
        return block("heading_2", Map.of("rich_text", text(content)));
    }

    private static Map<String, Object> bullet(String content) {
        return block("bulleted_list_item", Map.of("rich_text", text(content)));
    }

    private static Map<String, Object> todo(String content, boolean checked) {
        return block("to_do", Map.of("rich_text", text(content), "checked", checked));
    }

    private static Map<String, Object> paragraph(String content) {
        return block("paragraph", Map.of("rich_text", text(content)));
    }
}
