package multitool.exchange.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import multitool.exchange.domain.InboundResult;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InboundResultRepository extends JpaRepository<InboundResult, UUID> {

  List<InboundResult> findByJobIdOrderByAcceptedSeqnDesc(UUID jobId);

  Optional<InboundResult> findTopByJobIdOrderByAcceptedSeqnDesc(UUID jobId);
}
