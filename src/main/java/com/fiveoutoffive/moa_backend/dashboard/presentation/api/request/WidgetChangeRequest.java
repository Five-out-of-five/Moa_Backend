package com.fiveoutoffive.moa_backend.dashboard.presentation.api.request;

import com.fiveoutoffive.moa_backend.dashboard.domain.model.WidgetType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * 위젯 관리 창에서 바꾼 것만 보낸다. 창을 연 뒤 다른 멤버가 추가·제거한 위젯은 건드리지 않기 위해
 * 전체 목록이 아니라 변경분(추가·제거)을 받는다.
 */
public record WidgetChangeRequest(
        @Schema(description = "추가할 위젯 종류. 이미 있으면 그대로 둔다. 생략하면 빈 목록")
        List<WidgetType> add,
        @Schema(description = "제거할 위젯 종류. 이미 없으면 그대로 둔다. 생략하면 빈 목록")
        List<WidgetType> remove) {

    public List<WidgetType> addOrEmpty() {
        return add == null ? List.of() : add;
    }

    public List<WidgetType> removeOrEmpty() {
        return remove == null ? List.of() : remove;
    }
}
