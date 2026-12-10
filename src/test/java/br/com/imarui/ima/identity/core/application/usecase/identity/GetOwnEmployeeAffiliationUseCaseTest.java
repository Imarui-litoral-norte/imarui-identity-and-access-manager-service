package br.com.imarui.ima.identity.core.application.usecase.identity;

import br.com.imarui.ima.identity.core.domain.model.affiliation.AffiliationId;
import br.com.imarui.ima.identity.core.domain.model.affiliation.employee.EmployeeAffiliation;
import br.com.imarui.ima.identity.core.domain.model.affiliation.employee.EmployeeRegistration;
import br.com.imarui.ima.identity.core.domain.model.identity.IdentityId;
import br.com.imarui.ima.identity.core.domain.model.tenant.Tenant;
import br.com.imarui.ima.identity.core.domain.model.tenant.TenantId;
import br.com.imarui.ima.identity.core.repository.AffiliationRepository;
import br.com.imarui.ima.identity.core.repository.TenantRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class GetOwnEmployeeAffiliationUseCaseTest {
    private final IdentityId identity = IdentityId.from(UUID.randomUUID());
    private final TenantId tenantId = TenantId.generate();
    private final AffiliationRepository affiliations = mock(AffiliationRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final GetOwnEmployeeAffiliationUseCase useCase =
            new GetOwnEmployeeAffiliationUseCase(() -> identity, affiliations, tenants);

    @Test
    void returnsOnlyUniqueActiveLinkForAuthenticatedIdentityAndTenant() {
        Tenant tenant = mock(Tenant.class);
        when(tenant.isActive()).thenReturn(true);
        when(tenants.findById(tenantId)).thenReturn(Optional.of(tenant));

        var own = link(tenantId, "123");
        var otherTenant = link(TenantId.generate(), "456");
        var inactive = link(tenantId, "321");
        inactive.deactivate(Instant.now());
        when(affiliations.findByIdentityId(identity)).thenReturn(List.of(own, inactive, otherTenant));
        assertThat(useCase.execute(tenantId)).contains("123");

        when(affiliations.findByIdentityId(identity)).thenReturn(List.of(own, link(tenantId, "789")));
        assertThat(useCase.execute(tenantId)).isEmpty();

        when(tenant.isActive()).thenReturn(false);
        assertThat(useCase.execute(tenantId)).isEmpty();
    }

    private EmployeeAffiliation link(TenantId tenant, String registration) {
        return EmployeeAffiliation.create(AffiliationId.from(UUID.randomUUID()), tenant, identity,
                EmployeeRegistration.from(registration), Instant.now());
    }
}
