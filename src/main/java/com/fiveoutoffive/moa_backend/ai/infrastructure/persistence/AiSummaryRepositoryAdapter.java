package com.fiveoutoffive.moa_backend.ai.infrastructure.persistence;

import com.fiveoutoffive.moa_backend.ai.domain.model.AiSummary;
import com.fiveoutoffive.moa_backend.ai.domain.repository.AiSummaryRepository;
import com.fiveoutoffive.moa_backend.ai.infrastructure.mapper.AiSummaryMapper;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class AiSummaryRepositoryAdapter implements AiSummaryRepository {

    private final SpringDataAiSummaryRepository springDataRepository;
    private final AiSummaryMapper aiSummaryMapper;

    @Override
    public AiSummary save(AiSummary aiSummary) {
        AiSummaryJpaEntity saved = springDataRepository.save(aiSummaryMapper.toJpaEntity(aiSummary));
        return aiSummaryMapper.toDomain(saved);
    }

    @Override
    public Optional<AiSummary> findById(Long id) {
        return springDataRepository.findById(id)
                .map(aiSummaryMapper::toDomain);
    }

    @Override
    public Optional<AiSummary> findByIdForUpdate(Long id) {
        return springDataRepository.findByIdForUpdate(id).map(aiSummaryMapper::toDomain);
    }

    @Override
    public Page<AiSummary> findByRoomId(Long roomId, Pageable pageable) {
        return springDataRepository.findByRoomId(roomId, pageable).map(aiSummaryMapper::toDomain);
    }

    @Override
    public Set<Long> findSavedCardIdsIn(Collection<Long> cardIds) {
        return cardIds.isEmpty() ? Set.of() : Set.copyOf(springDataRepository.findSavedCardIdsIn(cardIds));
    }
}
