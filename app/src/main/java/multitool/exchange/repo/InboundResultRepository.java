package multitool.exchange.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import multitool.exchange.domain.InboundResult;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InboundResultRepository extends JpaRepository<InboundResult, UUID> {

  List<InboundResult> findByJobIdOrderByAcceptedSeqnDesc(UUID jobId);

  Optional<InboundResult> findTopByJobIdOrderByAcceptedSeqnDesc(UUID jobId);

  /** Порядок приёма: «последнее пришедшее» из D04, а не номер последовательности. */
  Optional<InboundResult> findTopByJobIdOrderByReceivedAtDescIdDesc(UUID jobId);

  Optional<InboundResult> findByJobIdAndAcceptedSeqnAndStatus(
      UUID jobId, long acceptedSeqn, String status);
}
