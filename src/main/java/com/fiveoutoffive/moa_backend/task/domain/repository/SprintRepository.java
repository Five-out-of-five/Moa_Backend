package com.fiveoutoffive.moa_backend.task.domain.repository;

import com.fiveoutoffive.moa_backend.task.domain.model.Sprint;
import com.fiveoutoffive.moa_backend.task.domain.model.SprintStatus;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.query.Param;

// Application, Domain 계층이 사용할 레포지토리 포트. 조회 메서드는 기능을 만들면서 추가한다.
public interface SprintRepository {

    Sprint save(Sprint sprint);

    Optional<Sprint> findById(Long id);

    /** 가장 최근에 시작한(번호가 가장 큰) 해당 상태의 스프린트. */
    Optional<Sprint> findLatestByRoomIdAndStatus(Long roomId, SprintStatus status);

    /** 해당 상태의 스프린트 전체, 번호 오름차순. */
    List<Sprint> findAllByRoomIdAndStatus(Long roomId, SprintStatus status);

    Page<Sprint> findByRoomIdAndStatus(Long roomId, SprintStatus status, Pageable pageable);

    Page<Sprint> findByRoomId(Long roomId, Pageable pageable);

    List<Sprint> findByStatusAndEndDateBefore(SprintStatus status, LocalDate date);

    int findMaxSprintNo(@Param("roomId") Long roomId);

    /** 방의 스프린트 번호를 매기는 동안 같은 방의 다른 시작 요청을 트랜잭션이 끝날 때까지 기다리게 한다. */
    void lockSprintNumbering(Long roomId);
}
