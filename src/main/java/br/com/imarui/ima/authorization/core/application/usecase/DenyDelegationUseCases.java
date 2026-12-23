package br.com.imarui.ima.authorization.core.application.usecase;

import br.com.imarui.ima.authorization.core.application.command.PolicyChangeReason;
import br.com.imarui.ima.authorization.core.application.service.AuthorizationMutationGuard;
import br.com.imarui.ima.authorization.core.domain.model.*;
import br.com.imarui.ima.authorization.core.application.port.AuthorizationActor;
import br.com.imarui.ima.authorization.core.domain.policy.AuthorizationPolicyState;
import br.com.imarui.ima.authorization.core.domain.policy.EffectiveAuthorizationEvaluator;
import br.com.imarui.ima.authorization.core.domain.policy.ScopeHierarchy;
import br.com.imarui.ima.authorization.core.repository.*;
import java.time.Clock;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class DenyDelegationUseCases {
  private final AuthorizationMutationGuard guard;
  private final AuthorizationMutationRepository mutations;
  private final AuthorizationPolicyRepository policies;
  private final AuthorizationCatalog catalog;
  private final Clock clock;
  private final AuthorizationActor actors;
  private final EffectiveAuthorizationEvaluator evaluator = new EffectiveAuthorizationEvaluator();

  public DenyRule deny(String permission,UUID scope,UUID identity,Long role,PolicyChangeReason reason) {
    var context=guard.begin("AUTHORIZATION_DENY_MANAGE",scope,reason);
    known(context.before(),permission);
    // Serialize lookup and insertion under the same policy lock. A revoked record remains
    // immutable history; explicitly creating a new block afterwards gets a new UUID.
    var existing=context.before().denies().stream()
        .filter(d -> d.active() && d.sameTarget(permission,scope,identity,role)).findFirst();
    if (existing.isPresent()) return existing.get();
    if (role!=null) {
      var definition=context.before().roles().get(role);
      var tree=new br.com.imarui.ima.authorization.core.domain.policy.ScopeHierarchy(context.before().scopes());
      if (definition==null || definition.ownership()!=Role.Ownership.GLOBAL
          && !tree.covers(scope,definition.ownerScopeId()) && !definition.availableAt(scope,tree,context.before().tenantScopes()))
        throw new SecurityException("Role is unavailable at this Scope.");
    }
    var now=clock.instant();
    var deny=new DenyRule(UUID.randomUUID(),permission,scope,identity,role,true,reason.reason(),now,now,0);
    mutations.saveDeny(deny);
    guard.assertRecovery(policies.current());
    mutations.audit(context.actor(),"DENY_CREATED","DENY",deny.id().toString(),scope,reason,null,deny,now);
    return deny;
  }

  public void revokeDeny(UUID id,PolicyChangeReason reason) {
    var context=guard.begin("AUTHORIZATION_DENY_MANAGE",s -> deny(s,id).scopeId(),reason);
    var previous=deny(context.before(),id);
    if (!previous.active()) return;
    var now=clock.instant();
    var changed=new DenyRule(previous.id(),previous.permission(),previous.scopeId(),previous.identityId(),previous.roleId(),
        false,reason.reason(),previous.createdAt(),now,previous.version()+1);
    mutations.saveDeny(changed);
    guard.assertGains(context,policies.current(),guard.descendants(context.before(),previous.scopeId()),Set.of(previous.permission()),Map.of());
    mutations.audit(context.actor(),"DENY_REVOKED","DENY",id.toString(),previous.scopeId(),reason,previous,changed,now);
  }

  public PermissionDelegation delegate(UUID recipient,String permission,UUID scope,boolean redelegable,PolicyChangeReason reason) {
    return delegateBulk(recipient,Set.of(permission),scope,redelegable,reason).get(0);
  }

  public List<PermissionDelegation> delegateBulk(UUID recipient,Set<String> permissions,UUID scope,
      boolean redelegable,PolicyChangeReason reason) {
    var context=guard.begin("AUTHORIZATION_DELEGATION_MANAGE",scope,reason);
    if (context.actor().equals(recipient)) throw new SecurityException("Self-delegation is forbidden.");
    var targets=guard.descendants(context.before(),scope);
    for (var permission:permissions) {
      known(context.before(),permission);
      // Passing grant authority requires redelegation rights, regardless of the recipient's settings.
      for (var target:targets) guard.delegate(context.before(),context.actor(),permission,target,true,context.hierarchy());
    }
    return permissions.stream()
        .map(permission -> saveDelegation(context,recipient,permission,scope,redelegable,reason))
        .toList();
  }

  private PermissionDelegation saveDelegation(AuthorizationMutationGuard.Context context,UUID recipient,
      String permission,UUID scope,boolean redelegable,PolicyChangeReason reason) {
    var existing=context.before().delegations().stream().filter(d -> d.active() && d.identityId().equals(recipient)
        && d.permission().equals(permission) && d.scopeId().equals(scope)).findFirst().orElse(null);
    if (existing!=null && existing.redelegable()==redelegable) return existing;
    if (existing!=null && guard.rootIdentity(context.before(),recipient)) throw new SecurityException("ROOT bootstrap delegation is protected.");
    var now=clock.instant();
    var delegation=new PermissionDelegation(existing==null?UUID.randomUUID():existing.id(),recipient,permission,scope,
        redelegable,true,reason.reason(),existing==null?now:existing.createdAt(),now,existing==null?0:existing.version()+1);
    mutations.saveDelegation(delegation);
    mutations.audit(context.actor(),"PERMISSION_DELEGATED","PERMISSION_DELEGATION",delegation.id().toString(),scope,reason,existing,delegation,now);
    return delegation;
  }

  public void revokeDelegation(UUID id,PolicyChangeReason reason) {
    var context=guard.begin("AUTHORIZATION_DELEGATION_MANAGE",s -> delegation(s,id).scopeId(),reason);
    var previous=delegation(context.before(),id);
    if (guard.rootIdentity(context.before(),previous.identityId())) throw new SecurityException("ROOT bootstrap delegation is protected.");
    if (!previous.active()) return;
    var now=clock.instant();
    var changed=new PermissionDelegation(previous.id(),previous.identityId(),previous.permission(),previous.scopeId(),
        previous.redelegable(),false,reason.reason(),previous.createdAt(),now,previous.version()+1);
    mutations.saveDelegation(changed);
    mutations.audit(context.actor(),"PERMISSION_DELEGATION_REVOKED","PERMISSION_DELEGATION",id.toString(),previous.scopeId(),reason,previous,changed,now);
  }

  /** Explicit central first-authority approval; registration alone cannot invoke or perform this operation. */
  public record InitialPermission(String code, String description, String module, String owner) {}
  public record InitialRoot(UUID id, String name, List<InitialPermission> permissions) {}
  public record InitialAuthorityOptions(UUID preferredRootId, List<InitialRoot> roots) {}

  @Transactional(readOnly = true)
  public InitialAuthorityOptions initialAuthorityOptions(UUID scopeId) {
    var state = policies.current();
    var tree = new ScopeHierarchy(state.scopes());
    var actor = actors.requireIdentityId();
    requireInitialCatalogManager(state, actor, tree);
    var permissions = initialCatalogPermissions();
    var roots = state.scopes().stream()
        .filter(scope -> scope.parentId() == null)
        .filter(scope -> evaluator.evaluate(state, actor, "AUTHORIZATION_DELEGATION_MANAGE", scope.id(), tree).allowed())
        .sorted(Comparator.comparing(AuthorizationScope::name).thenComparing(AuthorizationScope::id))
        .map(scope -> {
          var existing = previousAuthority(state, tree, scope.id());
          var available = permissions.stream()
              .filter(permission -> !existing.contains(permission.code()))
              .filter(permission -> !explicitlyDenied(state, tree, actor, permission.code(), scope.id()))
              .toList();
          return new InitialRoot(scope.id(), scope.name(), available);
        }).toList();
    UUID preferred = state.scopes().stream().filter(scope -> scope.id().equals(scopeId))
        .findFirst().map(scope -> {
          var path = tree.ancestors(scope.id());
          return path.get(path.size() - 1).id();
        }).orElse(null);
    return new InitialAuthorityOptions(preferred, roots);
  }

  public PermissionDelegation bootstrapCatalogAuthority(String permission, UUID rootScope, PolicyChangeReason reason) {
    return bootstrapCatalogAuthorityBulk(Set.of(permission), rootScope, reason).get(0);
  }

  public List<PermissionDelegation> bootstrapCatalogAuthorityBulk(
      Set<String> permissions, UUID rootScope, PolicyChangeReason reason) {
    var context = guard.begin("AUTHORIZATION_DELEGATION_MANAGE", rootScope, reason);
    var state = context.before();
    var actor = context.actor();
    var tree = context.hierarchy();
    requireInitialCatalogManager(state, actor, tree);
    if (tree.ancestors(rootScope).size() != 1)
      throw new IllegalArgumentException("Initial authority must use an administered root boundary.");
    var catalogCodes = initialCatalogPermissions().stream().map(InitialPermission::code)
        .collect(java.util.stream.Collectors.toSet());
    var existing = previousAuthority(state, tree, rootScope);
    var ordered = permissions.stream().sorted().toList();
    for (var permission : ordered) {
      known(state, permission);
      if (!catalogCodes.contains(permission))
        throw new SecurityException("Internal and deprecated permissions cannot use catalog authority bootstrap.");
      if (existing.contains(permission))
        throw new SecurityException("Initial authority already existed; ordinary redelegation or controlled recovery is required.");
      if (explicitlyDenied(state, tree, actor, permission, rootScope))
        throw new SecurityException("A DENY cannot be bypassed by initial governance approval.");
    }
    var now = clock.instant();
    return ordered.stream().map(permission -> {
      var delegation = new PermissionDelegation(UUID.randomUUID(), actor, permission, rootScope,
          true, true, reason.reason(), now, now, 0);
      mutations.saveDelegation(delegation);
      mutations.audit(actor, "CATALOG_AUTHORITY_BOOTSTRAPPED", "PERMISSION_DELEGATION",
          delegation.id().toString(), rootScope, reason, null, delegation, now);
      return delegation;
    }).toList();
  }

  private void requireInitialCatalogManager(AuthorizationPolicyState state, UUID actor, ScopeHierarchy tree) {
    guard.require(state, actor, "AUTHORIZATION_CATALOG_MANAGE", AuthorizationScope.PLATFORM_ID, tree);
    if (!guard.rootIdentity(state, actor))
      throw new SecurityException("Initial catalog authority requires an existing ROOT operator.");
  }

  private List<InitialPermission> initialCatalogPermissions() {
    return catalog.permissions().stream()
        .filter(permission -> !"iiam".equals(permission.getServiceCode()) && !permission.isDeprecated())
        .map(permission -> new InitialPermission(permission.getCode(), permission.getDescription(),
            permission.getModule(), permission.getServiceCode()))
        .sorted(Comparator.comparing(InitialPermission::code)).toList();
  }

  private Set<String> previousAuthority(AuthorizationPolicyState state, ScopeHierarchy tree, UUID root) {
    return state.delegations().stream().filter(delegation -> tree.covers(root, delegation.scopeId()))
        .map(PermissionDelegation::permission).collect(java.util.stream.Collectors.toSet());
  }

  private boolean explicitlyDenied(AuthorizationPolicyState state, ScopeHierarchy tree, UUID actor,
      String permission, UUID root) {
    return evaluator.evaluate(state, actor, permission, root, tree).reason()
        == EffectiveAuthorizationEvaluator.Reason.EXPLICIT_DENY;
  }

  private void known(AuthorizationPolicyState state,String code) {
    if (!state.deprecatedPermissions().containsKey(code)) throw new NoSuchElementException("Permission not found.");
  }
  private DenyRule deny(AuthorizationPolicyState state,UUID id) {
    return state.denies().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow(() -> new NoSuchElementException("DENY not found."));
  }
  private PermissionDelegation delegation(AuthorizationPolicyState state,UUID id) {
    return state.delegations().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow(() -> new NoSuchElementException("Delegation not found."));
  }
}
