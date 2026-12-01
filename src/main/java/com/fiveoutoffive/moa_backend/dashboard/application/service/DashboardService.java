package com.fiveoutoffive.moa_backend.dashboard.application.service;

import org.springframework.dao.DataIntegrityViolationException;
import com.fiveoutoffive.moa_backend.ai.application.service.AiGateway;
import com.fiveoutoffive.moa_backend.ai.domain.model.AiFeature;
import com.fiveoutoffive.moa_backend.dashboard.application.command.WidgetPlacement;
import com.fiveoutoffive.moa_backend.dashboard.application.result.DashboardResponse;
import com.fiveoutoffive.moa_backend.dashboard.application.result.LayoutRecommendResponse;
import com.fiveoutoffive.moa_backend.dashboard.application.usecase.DashboardUseCase;
import com.fiveoutoffive.moa_backend.dashboard.domain.model.RoomLayoutSnapshot;
import com.fiveoutoffive.moa_backend.dashboard.domain.model.RoomWidget;
import com.fiveoutoffive.moa_backend.dashboard.domain.model.WidgetType;
import com.fiveoutoffive.moa_backend.dashboard.domain.repository.RoomLayoutSnapshotRepository;
import com.fiveoutoffive.moa_backend.dashboard.domain.repository.RoomWidgetRepository;
import com.fiveoutoffive.moa_backend.dashboard.exception.DashboardErrorCode;
import com.fiveoutoffive.moa_backend.global.exception.BusinessException;
import com.fiveoutoffive.moa_backend.global.exception.GlobalErrorCode;
import com.fiveoutoffive.moa_backend.global.websocket.RealtimePublisher;
import com.fiveoutoffive.moa_backend.room.application.service.RoomAccessService;
import com.fiveoutoffive.moa_backend.room.domain.event.RoomCreatedEvent;
import com.fiveoutoffive.moa_backend.room.domain.model.Room;
import com.fiveoutoffive.moa_backend.room.domain.repository.RoomRepository;
import com.fiveoutoffive.moa_backend.room.exception.RoomErrorCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 대시보드 배치. 위젯은 배치만 저장하고 카드·업무 데이터와 연결하지 않는다. */
@Service
@Transactional
@RequiredArgsConstructor
public class DashboardService implements DashboardUseCase {

    private static final int GRID_COLUMNS = 12;
    private static final int MAX_HEIGHT = 8;
    private static final String RECOMMEND_PATH = "/v1/layouts/recommend";
    private static final List<WidgetPlacement> DEFAULT_LAYOUT = List.of(
            new WidgetPlacement(null, WidgetType.MOOD, 0, 0, 3, 4),
            new WidgetPlacement(null, WidgetType.IDEA_BOARD, 3, 0, 6, 7),
            new WidgetPlacement(null, WidgetType.CATCHUP_BRIEFING, 9, 0, 3, 7),
            new WidgetPlacement(null, WidgetType.TASK_BOARD, 3, 7, 6, 4));

    private final RoomWidgetRepository widgetRepository;
    private final RoomLayoutSnapshotRepository snapshotRepository;
    private final RoomRepository roomRepository;
    private final RoomAccessService access;
    private final RealtimePublisher realtime;
    private final AiGateway aiGateway;
    private final tools.jackson.databind.json.JsonMapper jsonMapper;

    @Transactional(readOnly = true)
    @Override
    public DashboardResponse get(Long accountId, Long roomId) {
        access.requireMember(roomId, accountId);
        return view(roomId, access.requireRoom(roomId).getLayoutVersion());
    }

    @Override
    public DashboardResponse addWidget(Long accountId, Long roomId, WidgetPlacement placement) {
        lockLayout(roomId, accountId);
        if (placement.widgetType() == null) {
            throw new BusinessException(GlobalErrorCode.INVALID_REQUEST);
        }
        if (widgetRepository.existsByRoomIdAndWidgetType(roomId, placement.widgetType())) {
            throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_ALREADY_EXISTS);
        }
        List<WidgetPlacement> all = new ArrayList<>(currentPlacements(roomId));
        all.add(placement);
        validate(all);
        try {
            save(roomId, accountId, placement);
        } catch (DataIntegrityViolationException e) {
            // 두 사람이 같은 위젯을 동시에 추가하면 DB 유니크 제약(방마다 종류 1개)이 늦은 쪽을 막는다. 500 대신 409.
            throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_ALREADY_EXISTS);
        }
        return changed(roomId, accountId);
    }

    @Override
    public DashboardResponse removeWidget(Long accountId, Long roomId, Long widgetId) {
        lockLayout(roomId, accountId);
        List<RoomWidget> widgets = widgetRepository.findByRoomId(roomId);
        if (widgets.stream().noneMatch(w -> w.getId().equals(widgetId))) {
            throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_NOT_FOUND);
        }
        if (widgets.size() == 1) {
            throw new BusinessException(DashboardErrorCode.DASHBOARD_LAST_WIDGET);
        }
        widgetRepository.deleteById(widgetId);
        return changed(roomId, accountId);
    }

    /**
     * 위젯 관리 창에서 바꾼 것(추가·제거)만 한 번에 반영한다. 요청에 없는 위젯은 건드리지 않아서, 창을 연 뒤 다른 멤버가
     * 추가·제거한 위젯이 덮어써지지 않는다. 이미 있는 종류의 추가, 이미 없는 종류의 제거는 넘어간다.
     * 남는 위젯은 제자리에 두고, 새 종류는 요청 순서대로 빈자리에 최소 크기로 놓는다. 전부 되거나 전부 안 되며,
     * 실제로 바뀐 게 없으면 버전을 올리지 않는다.
     */
    @Override
    public DashboardResponse changeWidgets(Long accountId, Long roomId, List<WidgetType> add, List<WidgetType> remove) {
        lockLayout(roomId, accountId);
        List<WidgetType> requested = new ArrayList<>(add);
        requested.addAll(remove);
        if (requested.stream().anyMatch(Objects::isNull) || new HashSet<>(requested).size() != requested.size()) {
            // 같은 종류를 두 번 넣거나, 추가와 제거에 함께 넣으면 무엇을 원하는지 알 수 없다.
            throw new BusinessException(GlobalErrorCode.INVALID_REQUEST);
        }
        List<RoomWidget> current = widgetRepository.findByRoomId(roomId);
        List<RoomWidget> removed = current.stream().filter(w -> remove.contains(w.getWidgetType())).toList();
        List<WidgetPlacement> kept = new ArrayList<>(current.stream().filter(w -> !remove.contains(w.getWidgetType())).map(this::toPlacement).toList());
        List<WidgetType> present = kept.stream().map(WidgetPlacement::widgetType).toList();
        List<WidgetType> added = add.stream().filter(t -> !present.contains(t)).toList();
        if (kept.isEmpty() && added.isEmpty()) {
            throw new BusinessException(DashboardErrorCode.DASHBOARD_LAST_WIDGET);
        }
        if (removed.isEmpty() && added.isEmpty()) {
            return view(roomId, access.requireRoom(roomId).getLayoutVersion());
        }
        List<WidgetPlacement> newOnes = new ArrayList<>();
        for (WidgetType type : added) {
            WidgetPlacement placement = openPlacement(kept, type);
            kept.add(placement);
            newOnes.add(placement);
        }
        validate(kept);
        removed.forEach(w -> widgetRepository.deleteById(w.getId()));
        widgetRepository.flush();
        newOnes.forEach(p -> save(roomId, accountId, p));
        return changed(roomId, accountId);
    }

    /** 프론트 위젯 추가(findOpenPlacement)와 같은 방식: 맨 위 행과 기존 위젯이 끝나는 행을 위에서부터, 왼쪽부터 본다. */
    private WidgetPlacement openPlacement(List<WidgetPlacement> placed, WidgetType type) {
        int[] min = minSize(type);
        TreeSet<Integer> rows = new TreeSet<>(List.of(0));
        placed.forEach(p -> rows.add(p.y() + p.h()));
        for (int y : rows) {
            for (int x = 0; x <= GRID_COLUMNS - min[0]; x++) {
                WidgetPlacement candidate = new WidgetPlacement(null, type, x, y, min[0], min[1]);
                if (placed.stream().noneMatch(p -> overlaps(p, candidate))) {
                    return candidate;
                }
            }
        }
        // 마지막 행(가장 아래 위젯의 끝) 왼쪽은 항상 비어 있어 여기까지 오지 않는다.
        throw new IllegalStateException("빈자리를 찾지 못했습니다.");
    }

    private static boolean overlaps(WidgetPlacement a, WidgetPlacement b) {
        return a.x() < b.x() + b.w() && b.x() < a.x() + a.w() && a.y() < b.y() + b.h() && b.y() < a.y() + a.h();
    }

    @Override
    public DashboardResponse updateLayout(Long accountId, Long roomId, List<WidgetPlacement> placements) {
        lockLayout(roomId, accountId);
        Map<Long, RoomWidget> widgets = widgetRepository.findByRoomId(roomId).stream().collect(Collectors.toMap(RoomWidget::getId, Function.identity()));
        Map<Long, WidgetPlacement> incoming = new HashMap<>();
        for (WidgetPlacement placement : placements) {
            RoomWidget widget = widgets.get(placement.widgetId());
            if (widget == null) {
                throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_NOT_FOUND);
            }
            incoming.put(widget.getId(), new WidgetPlacement(widget.getId(), widget.getWidgetType(), placement.x(), placement.y(), placement.w(), placement.h()));
        }
        // 요청에 없는 위젯은 제자리에 있다고 보고 함께 검사한다.
        List<WidgetPlacement> all = widgets.values().stream().map(w -> incoming.getOrDefault(w.getId(), toPlacement(w))).toList();
        validate(all);
        incoming.values().forEach(p -> widgetRepository.save(widgets.get(p.widgetId()).toBuilder().posX(p.x()).posY(p.y()).width(p.w()).height(p.h()).updatedByAccountId(accountId).build()));
        return changed(roomId, accountId);
    }

    @Override
    public DashboardResponse reset(Long accountId, Long roomId) {
        lockLayout(roomId, accountId);
        replaceAll(roomId, accountId, DEFAULT_LAYOUT);
        return changed(roomId, accountId);
    }

    // 저장 없이 AI 추천만 돌려준다. 클래스 트랜잭션을 끄고 호출해 AI 응답을 기다리는 동안 DB 연결을 붙잡지 않는다.
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LayoutRecommendResponse recommend(Long accountId, Long roomId, String purpose) {
        access.requireMember(roomId, accountId);
        LayoutRecommendResponse response = aiGateway.call(roomId, accountId, AiFeature.LAYOUT, RECOMMEND_PATH,
                Map.of("purpose", purpose, "widgetTypes", WidgetType.values(), "gridColumns", GRID_COLUMNS), LayoutRecommendResponse.class);
        validate(response.widgets());
        return response;
    }

    @Override
    public DashboardResponse applyRecommendation(Long accountId, Long roomId, List<WidgetPlacement> placements) {
        lockLayout(roomId, accountId);
        validate(placements);
        String snapshot = jsonMapper.writeValueAsString(currentPlacements(roomId));
        snapshotRepository.deleteByRoomId(roomId);
        snapshotRepository.flush();
        replaceAll(roomId, accountId, placements);
        DashboardResponse response = changed(roomId, accountId);
        snapshotRepository.save(RoomLayoutSnapshot.builder().roomId(roomId).layoutJson(snapshot).createdByAccountId(accountId).build());
        return response;
    }

    @Override
    public DashboardResponse undoRecommendation(Long accountId, Long roomId) {
        lockLayout(roomId, accountId);
        RoomLayoutSnapshot snapshot = snapshotRepository.findByRoomId(roomId).orElseThrow(() -> new BusinessException(DashboardErrorCode.DASHBOARD_UNDO_NOT_AVAILABLE));
        WidgetPlacement[] placements = jsonMapper.readValue(snapshot.getLayoutJson(), WidgetPlacement[].class);
        replaceAll(roomId, accountId, List.of(placements));
        return changed(roomId, accountId);
    }

    @EventListener
    @Override
    public void onRoomCreated(RoomCreatedEvent event) {
        DEFAULT_LAYOUT.forEach(p -> save(event.roomId(), event.ownerAccountId(), p));
    }

    /**
     * 배치를 바꾸는 요청은 방 행을 잠가 차례로 처리한다. 잠그지 않으면 거의 동시에 들어온 두 저장이 둘 다 예전 배치로
     * 검사를 통과해 위젯이 겹친 채 저장되고, layoutVersion 도 같은 값이 두 번 나온다. 늦은 쪽은 앞 저장이 끝난 배치로 검사한다.
     */
    private void lockLayout(Long roomId, Long accountId) {
        access.requireMember(roomId, accountId);
        roomRepository.findLockedById(roomId).orElseThrow(() -> new BusinessException(RoomErrorCode.ROOM_NOT_FOUND));
    }

    private void replaceAll(Long roomId, Long accountId, List<WidgetPlacement> placements) {
        widgetRepository.deleteByRoomId(roomId);
        widgetRepository.flush();
        placements.forEach(p -> save(roomId, accountId, p));
    }

    private void save(Long roomId, Long accountId, WidgetPlacement p) {
        widgetRepository.save(RoomWidget.builder().roomId(roomId).widgetType(p.widgetType()).posX(p.x()).posY(p.y()).width(p.w()).height(p.h()).updatedByAccountId(accountId).build());
    }

    /** 배치가 바뀌면 버전을 올리고, AI 되돌리기는 적용 직후에만 가능하므로 스냅샷을 지운 뒤 방 전체에 보낸다. */
    private DashboardResponse changed(Long roomId, Long accountId) {
        Room room = access.requireRoom(roomId);
        Long version = room.getLayoutVersion() + 1;
        roomRepository.save(room.toBuilder().layoutVersion(version).build());
        snapshotRepository.deleteByRoomId(roomId);
        snapshotRepository.flush();
        widgetRepository.flush();
        DashboardResponse response = view(roomId, version);
        realtime.toRoom(roomId, "LAYOUT_CHANGED", response, accountId);
        return response;
    }

    private DashboardResponse view(Long roomId, Long version) {
        return new DashboardResponse(version, widgetRepository.findByRoomId(roomId).stream().map(w -> new DashboardResponse.Widget(w.getId(), w.getWidgetType(), w.getPosX(), w.getPosY(), w.getWidth(), w.getHeight())).toList());
    }

    private List<WidgetPlacement> currentPlacements(Long roomId) {
        return widgetRepository.findByRoomId(roomId).stream().map(this::toPlacement).toList();
    }

    private WidgetPlacement toPlacement(RoomWidget w) {
        return new WidgetPlacement(w.getId(), w.getWidgetType(), w.getPosX(), w.getPosY(), w.getWidth(), w.getHeight());
    }

    private void validate(List<WidgetPlacement> placements) {
        // 종류 없음·같은 종류 중복은 DB(uk_room_widget_type)에서 500 으로 터지기 전에 막는다. (AI 구성 적용·추천 응답)
        if (placements.stream().anyMatch(p -> p.widgetType() == null)
                || placements.stream().map(WidgetPlacement::widgetType).distinct().count() != placements.size()) {
            throw new BusinessException(GlobalErrorCode.INVALID_REQUEST);
        }
        for (int i = 0; i < placements.size(); i++) {
            WidgetPlacement a = placements.get(i);
            int[] min = minSize(a.widgetType());
            if (a.w() < min[0] || a.h() < min[1]) {
                throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_TOO_SMALL);
            }
            if (a.x() < 0 || a.y() < 0 || a.x() + a.w() > GRID_COLUMNS || a.h() > MAX_HEIGHT) {
                throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_OUT_OF_GRID);
            }
            for (int j = i + 1; j < placements.size(); j++) {
                WidgetPlacement b = placements.get(j);
                if (overlaps(a, b)) {
                    throw new BusinessException(DashboardErrorCode.DASHBOARD_WIDGET_OVERLAP);
                }
            }
        }
    }

    private int[] minSize(WidgetType type) {
        return switch (type) {
            case IDEA_BOARD -> new int[]{6, 5};
            case TASK_BOARD -> new int[]{4, 4};
            case PROGRESS -> new int[]{2, 2};
            default -> new int[]{3, 3};
        };
    }
}
