package br.com.imarui.ima.identity.core.application.usecase.identity;

import br.com.imarui.ima.identity.core.application.command.identityapplication.CreatePersonIdentityApplicationCommand;
import br.com.imarui.ima.identity.core.application.exception.IdentityConflictException;
import br.com.imarui.ima.identity.core.application.port.IdentityOperationAccess;
import br.com.imarui.ima.identity.core.application.port.IdentityRegistrationLock;
import br.com.imarui.ima.identity.core.application.service.IdentityApplicationConflicts;
import br.com.imarui.ima.identity.core.domain.model.affiliation.employee.EmployeeAffiliation;
import br.com.imarui.ima.identity.core.domain.model.affiliation.employee.EmployeeRegistration;
import br.com.imarui.ima.identity.core.domain.model.identity.person.PersonIdentity;
import br.com.imarui.ima.identity.core.domain.model.tenant.Tenant;
import br.com.imarui.ima.identity.core.domain.model.tenant.TenantId;
import br.com.imarui.ima.identity.core.repository.AffiliationRepository;
import br.com.imarui.ima.identity.core.repository.IdentityRepository;
import br.com.imarui.ima.identity.core.repository.TenantRepository;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CreateEmployeeIdentityUseCaseTest {
    private final IdentityOperationAccess access = mock(IdentityOperationAccess.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final IdentityRepository identities = mock(IdentityRepository.class);
    private final AffiliationRepository affiliations = mock(AffiliationRepository.class);
    private final TenantId tenantId = TenantId.generate();
    private final CreatePersonIdentityApplicationCommand person = new CreatePersonIdentityApplicationCommand(
            "Funcionario de Teste", "52998224725", "employee@example.test", null, null, "employee-test");
    private final CreateEmployeeIdentityUseCase useCase = new CreateEmployeeIdentityUseCase(
            access, mock(IdentityRegistrationLock.class), mock(IdentityApplicationConflicts.class),
            tenants, identities, affiliations, Clock.systemUTC());

    @Test
    void createsPendingPersonWithEmployeeLink() {
        allowTenant();
        var result = useCase.execute(person, tenantId, "123");
        verify(identities).save(argThat(identity -> identity instanceof PersonIdentity
                && identity.getId().value().equals(result.identityId()) && identity.isPending()));
        verify(affiliations).save(argThat(link -> link instanceof EmployeeAffiliation employee
                && link.getId().value().equals(result.affiliationId())
                && link.getIdentityId().value().equals(result.identityId())
                && tenantId.equals(link.getTenantId()) && link.isActive()
                && "123".equals(employee.getRegistration().value())));
        assertThat(result.tenantId()).isEqualTo(tenantId.value());
    }

    @Test
    void deniesUnauthorizedCallerBeforeReadingOrWriting() {
        doThrow(new AccessDeniedException("Denied")).when(access).requirePlatform("IDENTITY_MANAGE");
        assertThatThrownBy(() -> useCase.execute(person, tenantId, "123")).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(tenants, identities, affiliations);
    }

    @Test
    void rejectsDuplicateRegistrationBeforeSavingIdentity() {
        allowTenant();
        when(affiliations.existsEmployeeRegistration(tenantId, EmployeeRegistration.from("123"))).thenReturn(true);
        assertThatThrownBy(() -> useCase.execute(person, tenantId, "123")).isInstanceOf(IdentityConflictException.class);
        verifyNoInteractions(identities);
        verify(affiliations, never()).save(any());
    }

    @Test
    void createsEmployeeWithoutContactOrBirthDate() {
        allowTenant();
        var minimal = new CreatePersonIdentityApplicationCommand(
                "Funcionario de Teste", "52998224725", null, null, null, "employee-test");
        useCase.execute(minimal, tenantId, "123");
        verify(identities).save(argThat(identity -> identity instanceof PersonIdentity p
                && p.getPrimaryEmail() == null && p.getBirthDate() == null && p.getPhoneNumber() == null));
        verify(affiliations).save(any());
    }

    private void allowTenant() {
        Tenant tenant = mock(Tenant.class);
        when(tenant.canProvisionIdentities()).thenReturn(true);
        when(tenants.findByIdForUpdate(tenantId)).thenReturn(Optional.of(tenant));
    }
}
