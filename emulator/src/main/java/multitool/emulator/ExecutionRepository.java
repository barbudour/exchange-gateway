package multitool.emulator;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ExecutionRepository extends JpaRepository<Execution, UUID> {

  Optional<Execution> findByBusinessKey(UUID businessKey);

  List<Execution> findByBusinessKeyOrderByAcceptedSeqnAsc(UUID businessKey);

  long countByBusinessKey(UUID businessKey);

  /** Следующий accepted_seqn. Доступ к последовательности живёт в слое данных, не в API. */
  @Query(value = "SELECT nextval('accepted_seqn_seq')", nativeQuery = true)
  long nextAcceptedSeqn();
}
