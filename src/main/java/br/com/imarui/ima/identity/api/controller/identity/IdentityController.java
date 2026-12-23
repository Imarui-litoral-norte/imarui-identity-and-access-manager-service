package br.com.imarui.ima.identity.api.controller.identity;

import br.com.imarui.ima.authorization.core.application.usecase.AuthorizationQueries;
import br.com.imarui.ima.identity.api.dto.identity.response.IdentityResponse;
import br.com.imarui.ima.identity.core.application.command.identity.GetIdentityUseCaseCommand;
import br.com.imarui.ima.identity.core.application.result.identity.IdentityResult;
import br.com.imarui.ima.identity.core.application.usecase.identity.GetIdentityUseCase;
import br.com.imarui.ima.identity.core.domain.model.identity.IdentityId;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@io.swagger.v3.oas.annotations.tags.Tag(name = "Identity", description = "Identidades, solicitações e contexto Tenant/Affiliation")
@RestController
@RequestMapping(
        value = "/api/v1/identities",
        produces = MediaType.APPLICATION_JSON_VALUE
)
@RequiredArgsConstructor
public class IdentityController {

    private final GetIdentityUseCase getIdentityUseCase;

    private final AuthorizationQueries authorizationQueries;

    @GetMapping
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('IDENTITY_READ')")
    public ResponseEntity<AuthorizationQueries.Page<AuthorizationQueries.AssignmentIdentity>> directory(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "") String q,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID scopeId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(authorizationQueries.identityDirectory(q,page,scopeId));
    }

    public record CpfLookup(@NotBlank @Size(max = 14) String cpf) {}
    public record IdentityReference(UUID identityId) {}

    @PostMapping("/lookup-by-cpf")
    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('IDENTITY_READ')")
    @br.com.imarui.ima.platform.openapi.security.RequiredPermission("IDENTITY_READ")
    @io.swagger.v3.oas.annotations.Operation(summary = "Localizar identidade por CPF, inclusive antes do primeiro acesso")
    public ResponseEntity<IdentityReference> lookup(@Valid @RequestBody CpfLookup request) {
        var id = getIdentityUseCase.findIdByCpf(request.cpf());
        if (id.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new IdentityReference(id.get()));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('IDENTITY_READ') or authentication.name == #identityId")
    @GetMapping("/{identityId}/employee-affiliations")
    @io.swagger.v3.oas.annotations.Operation(summary = "Consultar matrículas e vínculos de funcionário da identidade")
    public ResponseEntity<java.util.List<GetIdentityUseCase.EmployeeLink>> employeeLinks(
            @PathVariable String identityId
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(getIdentityUseCase.employeeLinks(IdentityId.from(identityId)));
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasAuthority('IDENTITY_READ') or authentication.name == #identityId")
    @GetMapping("/{identityId}")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", content = @io.swagger.v3.oas.annotations.media.Content(schema = @io.swagger.v3.oas.annotations.media.Schema(implementation = IdentityResponse.class)))
    @io.swagger.v3.oas.annotations.Operation(summary = "Consultar identidade", description = "Consulta dados cadastrais por UUID, incluindo estados PENDING e DISABLED. O proprietário pode consultar a própria identidade; a leitura de outra identidade exige IDENTITY_READ. O campo kind discrimina os detalhes de Person, LegalEntity ou Service. Não retorna credenciais.")
    @br.com.imarui.ima.platform.openapi.group.SwaggerOperationGroup(value = "Identidades · Consulta", order = 10)
    public ResponseEntity<IdentityResponse> findById(
            @PathVariable String identityId
    ) {
        GetIdentityUseCaseCommand command =
                new GetIdentityUseCaseCommand(
                        IdentityId.from(identityId)
                );

        IdentityResult result = getIdentityUseCase.execute(command);

        return ResponseEntity.ok(
                IdentityResponse.from(result,
                        result.kind() == br.com.imarui.ima.identity.core.domain.enums.identity.IdentityKind.PERSON
                                ? getIdentityUseCase.employeeLinks(IdentityId.from(identityId)) : java.util.List.of())
        );
    }
}
