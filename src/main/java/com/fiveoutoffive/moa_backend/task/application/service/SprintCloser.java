package com.fiveoutoffive.moa_backend.task.application.service;

import com.fiveoutoffive.moa_backend.global.util.KstTime;
import com.fiveoutoffive.moa_backend.global.websocket.RealtimePublisher;
import com.fiveoutoffive.moa_backend.task.domain.model.Sprint;
import com.fiveoutoffive.moa_backend.task.domain.model.SprintStatus;
import com.fiveoutoffive.moa_backend.task.domain.model.Task;
import com.fiveoutoffive.moa_backend.task.domain.model.TaskStatus;
import com.fiveoutoffive.moa_backend.task.domain.repository.SprintRepository;
import com.fiveoutoffive.moa_backend.task.domain.repository.TaskRepository;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 마감 시점 업무 수를 기록한다. 스프린트는 업무 묶음이라 마감해도 업무를 옮기지 않는다.
 * 이어서 할 미완료 업무는 사람이 업무 스프린트 변경(PATCH /tasks/{taskId}/sprint)으로 다른 스프린트나 백로그로 옮긴다.
 */
@Component
@RequiredArgsConstructor
public class SprintCloser {

    private final SprintRepository sprintRepository;
    private final TaskRepository taskRepository;
    private final RealtimePublisher realtime;

    public Sprint close(Sprint sprint, Long closedBy) {
        List<Task> tasks = taskRepository.findBySprintIdAndDeletedAtIsNull(sprint.getId());
        int done = (int) tasks.stream().filter(t -> t.getStatus() == TaskStatus.DONE).count();
        Sprint saved = sprintRepository.save(sprint.toBuilder().status(SprintStatus.CLOSED).closedAt(KstTime.nowUtc()).closedByAccountId(closedBy).totalTaskCount(tasks.size()).doneTaskCount(done).build());
        realtime.toRoom(saved.getRoomId(), "SPRINT_CLOSED", Map.of("sprintId", saved.getId()), closedBy);
        return saved;
    }
}
