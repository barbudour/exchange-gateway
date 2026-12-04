package multitool.exchange.repo;

import java.util.List;
import java.util.UUID;
import multitool.exchange.domain.OperatorDeclaration;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OperatorDeclarationRepository extends JpaRepository<OperatorDeclaration, UUID> {

  List<OperatorDeclaration> findByJobIdOrderByTimeCreatedDesc(UUID jobId);
}
