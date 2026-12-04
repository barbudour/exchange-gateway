package multitool.exchange.repo;

import java.util.List;
import java.util.UUID;
import multitool.exchange.domain.JobEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobEventRepository extends JpaRepository<JobEvent, UUID> {

  List<JobEvent> findByJobIdOrderByTimeCreatedAsc(UUID jobId);

  List<JobEvent> findByKindOrderByTimeCreatedAsc(String kind);
}
