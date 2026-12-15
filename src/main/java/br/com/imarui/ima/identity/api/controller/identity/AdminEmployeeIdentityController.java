package br.com.imarui.ima.identity.api.controller.identity;

import br.com.imarui.ima.identity.api.dto.identityapplication.request.create.CreateUserIdentityApplicationRequest;
import br.com.imarui.ima.identity.core.application.command.identityapplication.CreatePersonIdentityApplicationCommand;
import br.com.imarui.ima.identity.core.application.usecase.identity.CreateEmployeeIdentityUseCase;
import br.com.imarui.ima.identity.core.domain.model.tenant.TenantId;
import br.com.imarui.ima.platform.openapi.security.RequiredPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/identities")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('IDENTITY_MANAGE')")
@RequiredPermission("IDENTITY_MANAGE")
@SecurityRequirement(name = "bearerAuth")
public class AdminEmployeeIdentityController {
    private final CreateEmployeeIdentityUseCase createEmployee;

    @PostMapping("/employees")
    @Operation(summary = "Cadastrar funcionário diretamente",
            description = "Cria identidade pessoa física pendente e vínculo EMPLOYEE em uma transação. O primeiro acesso usa o fluxo de ativação do IIAM.")
    public ResponseEntity<CreateEmployeeIdentityUseCase.Result> create(@Valid @RequestBody Request request) {
        var result = createEmployee.execute(request.person().toCommand(), TenantId.from(request.tenantId()), request.matricula());
        return ResponseEntity.created(URI.create("/api/v1/identities/" + result.identityId()))
                .cacheControl(CacheControl.noStore()).body(result);
    }

    public record Request(@NotNull UUID tenantId, @NotBlank @Size(max = 255) String matricula,
                          @NotNull @Valid EmployeePerson person) {}

    public record EmployeePerson(
            @NotBlank @Size(max = 150) String name,
            @NotBlank @Size(max = 24) String document,
            @jakarta.validation.constraints.Email @Size(max = 254) String email,
            @jakarta.validation.constraints.Past java.time.LocalDate birthDate,
            @jakarta.validation.constraints.Pattern(regexp="^(?=(?:\\D*\\d){10,15}\\D*$)[0-9+()\\-\\s]+$") String phoneNumber,
            @NotBlank @Size(min = 3, max = 64) String nickname) {
        public EmployeePerson {
            if (email != null && email.isBlank()) email = null;
            if (phoneNumber != null && phoneNumber.isBlank()) phoneNumber = null;
        }

        CreatePersonIdentityApplicationCommand toCommand() {
            var request = new CreateUserIdentityApplicationRequest(
                    name, document, email, birthDate, phoneNumber, null, nickname);
            if (!(request.toCommand() instanceof CreatePersonIdentityApplicationCommand person)) {
                throw new IllegalArgumentException("Employee identity requires a CPF.");
            }
            return person;
        }
    }
}
