package multitool.exchange.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import multitool.exchange.domain.DeliveryAttempt;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryAttemptRepository extends JpaRepository<DeliveryAttempt, UUID> {

  List<DeliveryAttempt> findByJobIdOrderByAttemptedAtDesc(UUID jobId);

  Optional<DeliveryAttempt> findTopByJobIdOrderByAttemptedAtDesc(UUID jobId);

  List<DeliveryAttempt> findByState(DeliveryAttempt.State state);
}
