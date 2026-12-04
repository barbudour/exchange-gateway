package multitool.emulator;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ResultOutboxRepository extends JpaRepository<ResultOutbox, UUID> {

  List<ResultOutbox> findByClaimedAtIsNullOrderByCreatedAtAsc();
}
