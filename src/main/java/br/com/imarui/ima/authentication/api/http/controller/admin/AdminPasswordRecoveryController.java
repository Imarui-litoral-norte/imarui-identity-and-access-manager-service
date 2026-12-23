package br.com.imarui.ima.authentication.api.http.controller.admin;

import br.com.imarui.ima.authentication.core.application.usecase.AuthenticationUseCases;
import br.com.imarui.ima.authorization.core.application.port.AuthorizationActor;
import br.com.imarui.ima.authorization.core.domain.model.AuthorizationScope;
import br.com.imarui.ima.authorization.core.domain.policy.*;
import br.com.imarui.ima.authorization.core.repository.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
@Validated
public class AdminPasswordRecoveryController {
  private static final String EVENTS = "'PASSWORD_RECOVERY_REQUESTED','PASSWORD_RECOVERY_REQUESTED_NO_EMAIL'";
  private static final String UNRESOLVED = """
      not exists (select 1 from authentication_audit done
        where done.identity_id=a.identity_id and done.id>a.id
          and done.event in ('PASSWORD_RESET','PASSWORD_CHANGED'))
      """;
  private static final String FIRST_OPEN = """
      not exists (
        select 1 from authentication_audit earlier
        where earlier.identity_id=a.identity_id and earlier.id<a.id and earlier.event in (%s)
          and not exists (
            select 1 from authentication_audit done where done.identity_id=earlier.identity_id
              and done.id>earlier.id and done.event in ('PASSWORD_RESET','PASSWORD_CHANGED')
          )
      )
      """.formatted(EVENTS);
  private final NamedParameterJdbcTemplate jdbc;
  private final AuthorizationActor actors;
  private final AuthorizationPolicyRepository policies;
  private final AuthorizationMutationRepository mutations;
  private final AuthenticationUseCases authentication;
  private final EffectiveAuthorizationEvaluator evaluator = new EffectiveAuthorizationEvaluator();

  public record RecoveryRequest(long id, UUID identityId, Instant requestedAt, boolean emailAvailable, boolean awaitingCompletion) {}
  public record Issued(String token) {
    @Override public String toString() { return "Issued[REDACTED]"; }
  }

  @GetMapping("/authentication/admin/recovery-requests")
  @Transactional(readOnly = true)
  public ResponseEntity<List<RecoveryRequest>> list(
      @RequestParam UUID scopeId,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    var ctx = context(scopeId, "AUTHENTICATION_PASSWORD_RECOVERY_READ");
    if (!ctx.platform() && ctx.tenants().isEmpty())
      return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(List.of());
    var restrictions = ctx.platform() ? """
        and not exists (select 1 from ima_affiliations f where f.identity_id=a.identity_id
          and f.status='ACTIVE')
        """ : """
        and exists (select 1 from ima_affiliations f where f.identity_id=a.identity_id
          and f.status='ACTIVE' and f.tenant_id in (:tenants))
        """;
    var requests = jdbc.query("""
        select a.id, a.identity_id, a.occurred_at, a.event,
          exists (select 1 from authentication_challenges c where c.identity_id=a.identity_id
            and c.purpose='PASSWORD_RESET' and c.created_at>=a.occurred_at
            and c.consumed_at is null and c.expires_at>current_timestamp) as awaiting_completion
        from authentication_audit a
        join ima_identities i on i.id=a.identity_id
        where a.event in (%s) and %s and %s
        %s order by a.id desc limit :size offset :offset
        """.formatted(EVENTS, UNRESOLVED, FIRST_OPEN, restrictions),
        Map.of("tenants", ctx.tenants(), "size", size, "offset", (long) page * size),
        (rs, row) -> new RecoveryRequest(rs.getLong("id"), rs.getObject("identity_id", UUID.class),
            rs.getTimestamp("occurred_at").toInstant(), rs.getString("event").equals("PASSWORD_RECOVERY_REQUESTED"), rs.getBoolean("awaiting_completion")));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(requests);
  }

  @PostMapping("/authentication/admin/recovery-requests/{id}/issue")
  @Transactional
  public ResponseEntity<Issued> issue(@PathVariable @Positive long id, @RequestParam UUID scopeId, @RequestParam(defaultValue = "false") boolean provisional, HttpServletRequest request) {
    if (!request.isSecure()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "HTTPS required.");
    mutations.lock();
    var ctx = context(scopeId, "AUTHENTICATION_PASSWORD_RECOVERY_ISSUE");
    var owner = jdbc.query("select identity_id from authentication_audit where id=:id and event in (" + EVENTS + ")",
        Map.of("id", id), (rs, row) -> rs.getObject(1, UUID.class)).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    var affiliations = jdbc.query("select tenant_id from ima_affiliations where identity_id=:owner and status='ACTIVE'",
        Map.of("owner", owner), (rs, row) -> rs.getObject(1, UUID.class));
    if (ctx.platform() && !affiliations.isEmpty())
      throw new AccessDeniedException("The request belongs to a company context.");
    if (!ctx.platform()) {
      var outside = ctx.state().assignments().stream().anyMatch(a -> a.active() && a.identityId().equals(owner)
          && !ctx.tree().covers(scopeId, a.scopeId()));
      outside |= ctx.state().delegations().stream().anyMatch(d -> d.active() && d.identityId().equals(owner)
          && !ctx.tree().covers(scopeId, d.scopeId()));
      if (affiliations.stream().noneMatch(ctx.tenants()::contains))
        throw new AccessDeniedException("The request does not belong to this company context.");
      if ((outside || !ctx.tenants().containsAll(affiliations))
          && !evaluator.evaluate(ctx.state(), actors.requireIdentityId(), "AUTHENTICATION_PASSWORD_RECOVERY_ISSUE",
              AuthorizationScope.PLATFORM_ID, ctx.tree()).allowed())
        throw new AccessDeniedException("Identity recovery requires authority over the entire account.");
    }
    jdbc.query("select id from ima_identities where id=:id for update",
        Map.of("id", owner), (rs, row) -> rs.getObject(1, UUID.class));
    var pending = jdbc.queryForObject("select exists(select 1 from authentication_audit a where a.id=:id and "
        + UNRESOLVED + " and " + FIRST_OPEN + ")", Map.of("id", id), Boolean.class);
    if (!Boolean.TRUE.equals(pending))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Recovery request is no longer the open request.");
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(new Issued(authentication.issueAdministrativeRecovery(actors.requireIdentityId(), owner, request.getRemoteAddr(), provisional)));
  }

  private record Context(AuthorizationPolicyState state, ScopeHierarchy tree, boolean platform, List<UUID> tenants) {}

  private Context context(UUID scope, String permission) {
    var state = policies.current();
    var tree = new ScopeHierarchy(state.scopes());
    var actor = actors.requireIdentityId();
    if (!evaluator.evaluate(state, actor, permission, scope, tree).allowed())
      throw new AccessDeniedException("Recovery operation denied in this scope.");
    var tenants = state.tenantScopes().entrySet().stream()
        .filter(binding -> scope.equals(binding.getValue()))
        .filter(binding -> evaluator.evaluate(state, actor, permission, binding.getValue(), tree).allowed())
        .map(Map.Entry::getKey).toList();
    return new Context(state, tree, AuthorizationScope.PLATFORM_ID.equals(scope), tenants);
  }
}
