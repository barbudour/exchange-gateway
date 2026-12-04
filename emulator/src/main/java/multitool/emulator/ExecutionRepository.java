package multitool.emulator;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ExecutionRepository extends JpaRepository<Execution, UUID> {

  Optional<Execution> findByBusinessKey(UUID businessKey);

  List<Execution> findByBusinessKeyOrderByAcceptedSeqnAsc(UUID businessKey);

  long countByBusinessKey(UUID businessKey);
}
