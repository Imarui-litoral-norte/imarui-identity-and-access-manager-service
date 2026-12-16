package br.com.imarui.ima.identity.core.application.usecase.identity;

import br.com.imarui.ima.identity.core.application.command.identity.GetIdentityUseCaseCommand;
import br.com.imarui.ima.identity.core.application.exception.identity.IdentityNotFoundException;
import br.com.imarui.ima.identity.core.application.result.identity.IdentityResult;
import br.com.imarui.ima.identity.core.domain.model.identity.Identity;
import br.com.imarui.ima.identity.core.domain.model.identity.IdentityId;
import br.com.imarui.ima.identity.core.repository.IdentityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.imarui.ima.identity.core.domain.model.identity.person.Cpf;
import br.com.imarui.ima.identity.core.domain.model.affiliation.employee.EmployeeAffiliation;
import br.com.imarui.ima.identity.core.repository.AffiliationRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class GetIdentityUseCase {
    private final br.com.imarui.ima.identity.core.application.port.IdentityOperationAccess access;

    private final IdentityRepository identityRepository;
    private final AffiliationRepository affiliations;

    public record EmployeeLink(UUID tenantId, String matricula, boolean active) {}

    @Transactional(readOnly = true)
    public List<EmployeeLink> employeeLinks(IdentityId identityId) {
        access.requireSelfOrPlatform("IDENTITY_READ", identityId.value());
        return affiliations.findByIdentityId(identityId).stream()
                .filter(EmployeeAffiliation.class::isInstance)
                .map(EmployeeAffiliation.class::cast)
                .map(link -> new EmployeeLink(link.getTenantId().value(), link.getRegistration().value(), link.isActive()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<UUID> findIdByCpf(String cpf) {
        access.requirePlatform("IDENTITY_READ");
        return identityRepository.findPersonByCpf(Cpf.from(cpf)).map(person -> person.getId().value());
    }

    @Transactional(readOnly = true)
    public IdentityResult execute(GetIdentityUseCaseCommand command) {
        IdentityId identityId = command.identityId();
        access.requireSelfOrPlatform("IDENTITY_READ", identityId.value());

        Identity identity = identityRepository.findById(identityId)
                .orElseThrow(() -> new IdentityNotFoundException(identityId));

        return IdentityResult.from(identity);
    }
}
