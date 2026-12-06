package com.fiveoutoffive.moa_backend.task.infrastructure.persistence;

import com.fiveoutoffive.moa_backend.task.domain.model.SprintStatus;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SpringDataSprintRepository extends JpaRepository<SprintJpaEntity, Long> {

    Optional<SprintJpaEntity> findFirstByRoomIdAndStatusOrderBySprintNoDesc(Long roomId, SprintStatus status);

    List<SprintJpaEntity> findByRoomIdAndStatusOrderBySprintNoAsc(Long roomId, SprintStatus status);

    Page<SprintJpaEntity> findByRoomIdAndStatus(Long roomId, SprintStatus status, Pageable pageable);

    Page<SprintJpaEntity> findByRoomId(Long roomId, Pageable pageable);

    // 트랜잭션 범위 advisory lock. pg_advisory_xact_lock 은 void 를 돌려줘서 바로 매핑할 수 없으므로 감싸서 센다.
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    long lockByKey(@Param("key") String key);

    List<SprintJpaEntity> findByStatusAndEndDateBefore(SprintStatus status, LocalDate date);

    @Query("select coalesce(max(s.sprintNo), 0) from SprintJpaEntity s where s.roomId = :roomId")
    int findMaxSprintNo(@Param("roomId") Long roomId);
}
