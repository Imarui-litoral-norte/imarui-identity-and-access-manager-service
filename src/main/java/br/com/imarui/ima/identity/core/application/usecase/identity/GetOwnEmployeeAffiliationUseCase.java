package br.com.imarui.ima.identity.core.application.usecase.identity;

import br.com.imarui.ima.identity.core.application.port.CurrentActor;
import br.com.imarui.ima.identity.core.domain.model.affiliation.employee.EmployeeAffiliation;
import br.com.imarui.ima.identity.core.domain.model.tenant.TenantId;
import br.com.imarui.ima.identity.core.repository.AffiliationRepository;
import br.com.imarui.ima.identity.core.repository.TenantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class GetOwnEmployeeAffiliationUseCase {
    private final CurrentActor actors;
    private final AffiliationRepository affiliations;
    private final TenantRepository tenants;

    @Transactional(readOnly = true)
    public Optional<String> execute(TenantId tenantId) {
        var subject = actors.requireIdentityId();
        if (tenants.findById(tenantId).filter(tenant -> tenant.isActive()).isEmpty()) {
            return Optional.empty();
        }
        var links = affiliations.findByIdentityId(subject).stream()
                .filter(EmployeeAffiliation.class::isInstance)
                .map(EmployeeAffiliation.class::cast)
                .filter(link -> link.isActive() && tenantId.equals(link.getTenantId()))
                .limit(2).toList();
        return links.size() == 1 ? Optional.of(links.get(0).getRegistration().value()) : Optional.empty();
    }
}
