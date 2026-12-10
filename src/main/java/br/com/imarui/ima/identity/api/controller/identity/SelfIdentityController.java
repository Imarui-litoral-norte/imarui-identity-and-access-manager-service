package br.com.imarui.ima.identity.api.controller.identity;

import br.com.imarui.ima.identity.core.application.command.identity.SelfDeleteIdentityCommand;
import br.com.imarui.ima.identity.core.application.usecase.identity.GetOwnEmployeeAffiliationUseCase;
import br.com.imarui.ima.identity.core.domain.model.tenant.TenantId;
import java.util.UUID;
import org.springframework.http.CacheControl;
import br.com.imarui.ima.identity.core.application.usecase.identity.SelfDeleteIdentityUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "bearerAuth")
@io.swagger.v3.oas.annotations.tags.Tag(name = "Identity", description = "Identidades, solicitações e contexto Tenant/Affiliation")
@RestController
@RequestMapping("/api/v1/identities/me")
@RequiredArgsConstructor
public class SelfIdentityController {
    private final SelfDeleteIdentityUseCase deletion;
    public record DeleteRequest(@Size(min = 1, max = 500) String reason) {}

    private final GetOwnEmployeeAffiliationUseCase employeeAffiliation;

    public record EmployeeAffiliationResponse(UUID tenantId, String matricula) {}

    @GetMapping("/employee-affiliation")
    @Operation(summary = "Consultar o próprio vínculo de funcionário ativo")
    public ResponseEntity<EmployeeAffiliationResponse> employeeAffiliation(@RequestParam UUID tenantId) {
        return employeeAffiliation.execute(TenantId.from(tenantId))
                .map(matricula -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .body(new EmployeeAffiliationResponse(tenantId, matricula)))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }

    @DeleteMapping
    @ApiResponse(responseCode = "204", description = "Identity deleted")
    @io.swagger.v3.oas.annotations.Operation(summary = "Excluir definitivamente a própria identidade", description = "Resolve o alvo exclusivamente pelo subject autenticado de uma Identity ACTIVE. Grava histórico independente da Identity e de cada Affiliation (incluindo dados do tipo, ator, motivo e instante), registra revogação e remove os registros operacionais na mesma transação. O histórico não reserva e-mail, CPF/CNPJ ou códigos de vínculo e não utiliza status DELETED. O motivo é opcional; quando informado, é aparado e exige 1–500 caracteres não brancos. Falha em qualquer etapa desfaz todos os efeitos. Sucesso retorna 204 sem corpo.")
    @br.com.imarui.ima.platform.openapi.group.SwaggerOperationGroup(value = "Identidades · Exclusão própria", order = 30)
    public ResponseEntity<Void> delete(@Valid @RequestBody(required = false) DeleteRequest request) {
        deletion.execute(new SelfDeleteIdentityCommand(request == null ? null : request.reason()));
        return ResponseEntity.noContent().build();
    }
}
