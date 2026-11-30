package com.fiveoutoffive.moa_backend.dashboard.presentation.api.request;

import com.fiveoutoffive.moa_backend.dashboard.domain.model.WidgetType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** 위젯 추가 창에서 체크한 결과. 대시보드에 남길 위젯 종류 전체를 보낸다. */
public record WidgetSetRequest(
        @Schema(description = "남길 위젯 종류 전체. 없던 종류는 빈자리에 최소 크기로 추가하고, 빠진 종류는 제거한다. 비어 있으면 DASHBOARD_LAST_WIDGET")
        @NotNull List<WidgetType> widgetTypes) {
}
