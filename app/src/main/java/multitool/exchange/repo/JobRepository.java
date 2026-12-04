package multitool.exchange.repo;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import multitool.exchange.domain.Job;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobRepository extends JpaRepository<Job, UUID> {

  Optional<Job> findByBusinessKey(UUID businessKey);

  List<Job> findByInitiatorIdOrderByTimeCreatedDesc(String initiatorId);

  Optional<Job> findFirstByInitiatorIdAndTitleAndPayloadOrderByTimeCreatedDesc(
      String initiatorId, String title, String payload);
}
