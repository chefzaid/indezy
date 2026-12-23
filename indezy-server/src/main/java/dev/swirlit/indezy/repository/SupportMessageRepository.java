package dev.swirlit.indezy.repository;

import dev.swirlit.indezy.model.SupportMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface SupportMessageRepository extends JpaRepository<SupportMessage, Long> {

    List<SupportMessage> findByRequestIdOrderBySentAtAscIdAsc(Long requestId);

    List<SupportMessage> findByRequestIdInOrderBySentAtAscIdAsc(Collection<Long> requestIds);
}
