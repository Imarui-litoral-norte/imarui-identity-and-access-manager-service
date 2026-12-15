package br.com.imarui.ima.identity.core.application.usecase.identity;

import br.com.imarui.ima.identity.core.application.command.identityapplication.AffiliationSelection;
import br.com.imarui.ima.identity.core.application.command.identityapplication.CreatePersonIdentityApplicationCommand;
import br.com.imarui.ima.identity.core.application.exception.TenantUnavailableException;
import br.com.imarui.ima.identity.core.application.exception.tenant.TenantNotFoundException;
import br.com.imarui.ima.identity.core.application.port.IdentityOperationAccess;
import br.com.imarui.ima.identity.core.application.port.IdentityRegistrationLock;
import br.com.imarui.ima.identity.core.application.service.IdentityApplicationConflicts;
import br.com.imarui.ima.identity.core.application.service.IdentityProvisioning;
import br.com.imarui.ima.identity.core.application.usecase.identityapplication.CreateIdentityApplicationUseCase;
import br.com.imarui.ima.identity.core.domain.enums.affiliation.AffiliationType;
import br.com.imarui.ima.identity.core.domain.model.identity.Email;
import br.com.imarui.ima.identity.core.domain.model.identityapplication.IdentityApplication;
import br.com.imarui.ima.identity.core.domain.model.identityapplication.IdentityApplicationId;
import br.com.imarui.ima.identity.core.domain.model.tenant.TenantId;
import br.com.imarui.ima.identity.core.repository.AffiliationRepository;
import br.com.imarui.ima.identity.core.repository.IdentityRepository;
import br.com.imarui.ima.identity.core.repository.TenantRepository;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CreateEmployeeIdentityUseCase {
    private final IdentityOperationAccess access;
    private final IdentityRegistrationLock registrationLock;
    private final IdentityApplicationConflicts conflicts;
    private final TenantRepository tenants;
    private final IdentityRepository identities;
    private final AffiliationRepository affiliations;
    private final Clock clock;

    @Transactional
    public Result execute(CreatePersonIdentityApplicationCommand person, TenantId tenantId, String registration) {
        access.requirePlatform("IDENTITY_MANAGE");
        var now = clock.instant();
        // Reuse provisioning and uniqueness rules without persisting an onboarding request.
        var candidate = IdentityApplication.employeeCandidate(IdentityApplicationId.generate(),
                person.email() == null ? null : Email.from(person.email()), CreateIdentityApplicationUseCase.detailsFrom(person),
                now, person.nickname());
        candidate.assignNickname(person.nickname());
        registrationLock.acquire(candidate);
        conflicts.check(candidate, true);

        var tenant = tenants.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new TenantNotFoundException(tenantId));
        if (!tenant.canProvisionIdentities()) throw new TenantUnavailableException();
        access.requirePlatform("IDENTITY_MANAGE");

        var identity = IdentityProvisioning.identity(candidate, now);
        identity.assignNickname(candidate.getNickname());
        var selection = new AffiliationSelection(AffiliationType.EMPLOYEE, registration, null, null);
        var affiliation = IdentityProvisioning.affiliation(selection, tenantId, identity.getId(), now, affiliations);
        identities.save(identity);
        affiliations.save(affiliation);
        return new Result(identity.getId().value(), affiliation.getId().value(), tenantId.value());
    }

    public record Result(UUID identityId, UUID affiliationId, UUID tenantId) {}
}
