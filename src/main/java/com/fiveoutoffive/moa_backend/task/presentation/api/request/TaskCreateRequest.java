package com.fiveoutoffive.moa_backend.task.presentation.api.request;

import com.fiveoutoffive.moa_backend.task.application.command.TaskCreateCommand;
import com.fiveoutoffive.moa_backend.task.domain.model.TaskPriority;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

public record TaskCreateRequest(
        @NotBlank @Size(max=100) String title,
        @Size(max=1000) String description,
        @NotNull Long assigneeAccountId,
        LocalDate dueDate,
        TaskPriority priority,
        Long sourceCardId,
        Long sourceVoteId,
        List<Long> fileIds,
        @Schema(description = "넣을 진행 중 스프린트. 비우면 백로그", nullable = true) Long sprintId
) {

    public TaskCreateCommand toCommand() {
        return new TaskCreateCommand(title, description, assigneeAccountId, dueDate, priority, sourceCardId, sourceVoteId, fileIds, sprintId);
    }
}
