package br.com.imarui.ima.authorization.core.application.usecase;

import br.com.imarui.ima.authorization.api.module.SecurityAuditEvents;
import br.com.imarui.ima.authorization.core.application.port.AuthorizationActor;
import br.com.imarui.ima.authorization.core.application.service.AuthorizationMutationGuard;
import br.com.imarui.ima.authorization.core.domain.model.*;
import br.com.imarui.ima.authorization.core.domain.policy.*;
import br.com.imarui.ima.authorization.core.repository.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@RequiredArgsConstructor
@Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.REPEATABLE_READ,timeout=5)
public class AuthorizationQueries {
  public record Page<T>(List<T> items,long total,int page,int size) {}
  public record RoleView(Long id,String name,Role.Ownership ownership,UUID ownerScopeId,UUID ownerTenantId,
      Role.Status status,long version,boolean available,boolean manageable) {}
  public record PermissionView(Long id,String code,String description,String module,String owner,String namespace,boolean deprecated,long version) {}
  public record EffectivePermission(String code,boolean allowed,String reason) {}
  public record AssignmentIdentity(UUID id,String name,String nickname,String kind,String status) {}
  private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;
  private final AuthorizationPolicyRepository policies;

  public Page<AssignmentIdentity> assignmentIdentities(UUID scope,String search,int page) {
    return assignmentIdentities(scope,search,page,false);
  }

  public Page<AssignmentIdentity> assignmentIdentities(UUID scope,String search,int page,boolean delegation) {
    if (page < 0 || page > 1000 || search.length() > 100)
      throw new IllegalArgumentException("Invalid identity search.");
    var state=policies.current();
    var tree=new ScopeHierarchy(state.scopes());
    var actor=actors.requireIdentityId();
    guard.require(state,actor,delegation ? "AUTHORIZATION_DELEGATION_MANAGE" : "AUTHORIZATION_ASSIGNMENT_MANAGE",scope,tree);
    var platform=AuthorizationScope.PLATFORM_ID.equals(scope);
    var tenants=state.tenantScopes().entrySet().stream()
        .filter(binding -> state.activeTenants().contains(binding.getKey()))
        .filter(binding -> tree.active(binding.getValue()) && tree.covers(scope,binding.getValue()))
        .map(Map.Entry::getKey).toList();
    if (!platform && tenants.isEmpty()) return new Page<>(List.of(),0,page,20);
    var args=new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
        .addValue("actor",actor).addValue("search",search.strip()).addValue("offset",page*20);
    String filter=platform ? "" : """
        and exists (select 1 from ima_affiliations af where af.identity_id=i.id
          and af.status='ACTIVE' and af.tenant_id in (:tenants))
        """;
    if (!platform) args.addValue("tenants",tenants);
    String recipientFilter="i.id<>:actor and i.status in ('ACTIVE','PENDING')" + filter;
    if (delegation) {
      var term=search.strip();
      if (term.matches("[0-9. -]+")) {
        var cpf=term.replaceAll("[^0-9]","");
        if (cpf.length()!=11) return new Page<>(List.of(),0,page,20);
        args.addValue("cpf",cpf);
        return searchIdentities(recipientFilter,args,page,"p.cpf=:cpf");
      }
      if (term.length()<2) return new Page<>(List.of(),0,page,20);
    }
    return searchIdentities(recipientFilter,args,page);
  }

  public Page<AssignmentIdentity> identityDirectory(String search,int page,UUID scope) {
    if (page < 0 || page > 1000 || search.length() > 100)
      throw new IllegalArgumentException("Invalid identity search.");
    var state=policies.current();
    guard.require(state,actors.requireIdentityId(),"IDENTITY_READ",AuthorizationScope.PLATFORM_ID);
    var args=new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
        .addValue("search",search.strip()).addValue("offset",page*20);
    if (scope==null || AuthorizationScope.PLATFORM_ID.equals(scope))
      return searchIdentities("true",args,page);

    var tree=new ScopeHierarchy(state.scopes());
    guard.require(state,actors.requireIdentityId(),"IDENTITY_READ",scope,tree);
    var tenants=state.tenantScopes().entrySet().stream()
        .filter(binding -> state.activeTenants().contains(binding.getKey()))
        .filter(binding -> tree.active(binding.getValue()) && tree.covers(scope,binding.getValue()))
        .map(Map.Entry::getKey).toList();
    if (tenants.isEmpty()) return new Page<>(List.of(),0,page,20);
    args.addValue("tenants",tenants);
    return searchIdentities("""
        exists (select 1 from ima_affiliations af where af.identity_id=i.id
          and af.status='ACTIVE' and af.tenant_id in (:tenants))
        """,args,page);
  }

  private Page<AssignmentIdentity> searchIdentities(String filter,
      org.springframework.jdbc.core.namedparam.MapSqlParameterSource args,int page) {
    return searchIdentities(filter,args,page,"""
        (strpos(lower(coalesce(p.full_name,l.legal_name,i.nickname)),lower(:search))>0
        or strpos(lower(i.nickname),lower(:search))>0)
        """);
  }

  private Page<AssignmentIdentity> searchIdentities(String filter,
      org.springframework.jdbc.core.namedparam.MapSqlParameterSource args,int page,String searchFilter) {
    String from="""
        from ima_identities i
        left join ima_person_identities p on p.id=i.id
        left join ima_legal_entity_identities l on l.id=i.id
        where
        """ + searchFilter + " and " + filter;
    var items=jdbc.query("""
        select i.id,coalesce(p.full_name,l.legal_name,i.nickname) as name,i.nickname,i.kind,i.status
        """ + from + " order by lower(coalesce(p.full_name,l.legal_name,i.nickname)),i.id limit 20 offset :offset",
        args,(rs,row) -> new AssignmentIdentity(rs.getObject("id",UUID.class),rs.getString("name"),
            rs.getString("nickname"),rs.getString("kind"),rs.getString("status")));
    return new Page<>(items,jdbc.queryForObject("select count(*) " + from,args,Long.class),page,20);
  }
  private final AuthorizationActor actors;
  private final AuthorizationMutationGuard guard;
  private final AuthorizationCatalog catalog;
  private final ScopeRepository scopes;
  private final SecurityAuditEvents events;
  private final EffectiveAuthorizationEvaluator evaluator=new EffectiveAuthorizationEvaluator();

  public record OwnScope(UUID id, String name) {}
  public record OwnAuthorization(List<String> permissions, List<OwnScope> scopes) {}

  public OwnAuthorization ownAuthorization() {
    var state = policies.current();
    var actor = actors.requireIdentityId();
    var tree = new ScopeHierarchy(state.scopes());
    var permissions = state.deprecatedPermissions().keySet().stream()
        .filter(code -> evaluator.evaluate(state, actor, code, AuthorizationScope.PLATFORM_ID, tree).allowed())
        .sorted().toList();
    var scopes = selectableScopes(state, actor, tree).stream()
        .map(scope -> new OwnScope(scope.id(), scope.name())).toList();
    return new OwnAuthorization(permissions, scopes);
  }

  private List<AuthorizationScope> selectableScopes(AuthorizationPolicyState state, UUID actor, ScopeHierarchy tree) {
    var unavailableTenantScopes = state.tenantScopes().entrySet().stream()
        .filter(binding -> !state.activeTenants().contains(binding.getKey()))
        .map(Map.Entry::getValue).collect(java.util.stream.Collectors.toSet());
    return state.scopes().stream()
        .filter(scope -> tree.ancestors(scope.id()).stream()
            .noneMatch(ancestor -> unavailableTenantScopes.contains(ancestor.id())))
        .filter(scope -> evaluator.evaluate(state, actor, "AUTHORIZATION_AUDIT_READ", scope.id(), tree).allowed())
        .sorted(Comparator.comparing(AuthorizationScope::code)).toList();
  }

  public record ScopeView(AuthorizationScope scope, String parentName) {}

  public Page<ScopeView> scopes(UUID scope,int page,int size) {
    var state=scope==null ? policies.current() : state(scope);
    var tree=new ScopeHierarchy(state.scopes());
    var actor=actors.requireIdentityId();
    var visible = scope==null ? selectableScopes(state,actor,tree) : tree.descendants(scope).stream()
        .filter(s -> evaluator.evaluate(state,actor,"AUTHORIZATION_AUDIT_READ",s.id(),tree).allowed())
        .sorted(Comparator.comparing(AuthorizationScope::code)).toList();
    return withParentNames(page(visible,page,size),tree);
  }

  public ScopeView scope(UUID id) {
    var state=state(id);
    var tree=new ScopeHierarchy(state.scopes());
    return withParentName(tree.ancestors(id).get(0),tree);
  }

  public Page<ScopeView> ancestors(UUID scope,int page,int size) {
    var tree=new ScopeHierarchy(state(scope).scopes());
    return withParentNames(page(tree.ancestors(scope),page,size),tree);
  }

  private Page<ScopeView> withParentNames(Page<AuthorizationScope> scopes, ScopeHierarchy tree) {
    return new Page<>(scopes.items().stream().map(scope -> withParentName(scope,tree)).toList(),
        scopes.total(),scopes.page(),scopes.size());
  }

  private ScopeView withParentName(AuthorizationScope scope, ScopeHierarchy tree) {
    return new ScopeView(scope,scope.parentId()==null ? null : tree.ancestors(scope.parentId()).get(0).name());
  }

  public Page<RoleView> roles(UUID scope,Role.Ownership ownership,Role.Status status,boolean available,int page,int size) {
    var state=state(scope); var tree=new ScopeHierarchy(state.scopes()); var actor=actors.requireIdentityId();
    var list=state.roles().values().stream().filter(r -> ownership==null || r.ownership()==ownership)
        .filter(r -> status==null || r.status()==status)
        .filter(r -> available ? r.active() && !r.name().equals("ROOT") && tree.active(scope) && r.availableAt(scope,tree,state.tenantScopes())
            : r.ownership()==Role.Ownership.GLOBAL ? scope.equals(AuthorizationScope.PLATFORM_ID) : scope.equals(r.ownerScopeId()))
        .sorted(Comparator.comparing(Role::name).thenComparing(Role::id))
        .map(r -> view(r,state,actor,scope,tree)).toList();
    return page(list,page,size);
  }
  public Page<RoleView> tenantRoles(UUID tenant,int page,int size) {
    return roles(scopes.tenantScope(tenant).orElseThrow(() -> new NoSuchElementException("Tenant not found.")),null,null,true,page,size);
  }
  public RoleView role(long id) {
    var state=policies.current(); var r=role(state,id); var owner=jurisdiction(r); read(state,owner);
    return view(r,state,actors.requireIdentityId(),owner,new ScopeHierarchy(state.scopes()));
  }
  public Set<String> rolePermissions(long id) {
    var state=policies.current(); read(state,jurisdiction(role(state,id))); return state.rolePermissions().getOrDefault(id,Set.of());
  }
  public Page<RoleAssignment> assignments(UUID scope,UUID identity,boolean inherited,int page,int size) {
    var state=state(scope); var tree=new ScopeHierarchy(state.scopes());
    return page(state.assignments().stream().filter(a -> identity==null || identity.equals(a.identityId()))
        .filter(a -> inherited?tree.covers(a.scopeId(),scope):a.scopeId().equals(scope))
        .sorted(Comparator.comparing(a -> a.id().toString())).toList(),page,size);
  }
  public Page<DenyRule> denies(UUID scope,Boolean active,int page,int size) {
    var state=state(scope);
    return page(state.denies().stream().filter(d -> d.scopeId().equals(scope) && (active==null || d.active()==active))
        .sorted(Comparator.comparing(d -> d.id().toString())).toList(),page,size);
  }
  public Page<PermissionDelegation> delegations(UUID scope,UUID identity,int page,int size) {
    var state=state(scope);
    return page(state.delegations().stream().filter(d -> d.scopeId().equals(scope) && (identity==null || identity.equals(d.identityId())))
        .sorted(Comparator.comparing(d -> d.id().toString())).toList(),page,size);
  }
  public Page<PermissionView> permissions(UUID scope,String owner,String prefix,int page,int size) {
    state(scope);
    return page(catalog.permissions().stream().filter(p -> owner==null || owner.equals(p.getServiceCode()))
        .filter(p -> prefix==null || p.getCode().startsWith(prefix))
        .map(p -> new PermissionView(p.getId(),p.getCode(),p.getDescription(),p.getModule(),p.getServiceCode(),p.getNamespace(),p.isDeprecated(),p.getCatalogVersion())).toList(),page,size);
  }
  public boolean ownPermission(UUID tenantId, String permission) {
    var state = policies.current();
    var identity = actors.requireIdentityId();
    var scope = state.tenantScopes().get(tenantId);
    return scope != null && state.activeTenants().contains(tenantId)
        && evaluator.evaluate(state, identity, permission, scope).allowed();
  }

  public Page<EffectivePermission> effective(UUID identity,UUID scope,String prefix,int page,int size) {
    var state=state(scope); var tree=new ScopeHierarchy(state.scopes());
    // Page codes before evaluation: at most 100 decisions, all from one current snapshot.
    var codes=state.deprecatedPermissions().keySet().stream().filter(c -> prefix==null || c.startsWith(prefix)).sorted().toList();
    var selected=page(codes,page,size);
    var values=selected.items().stream().map(code -> {
      var result=evaluator.evaluate(state,identity,code,scope,tree);
      return new EffectivePermission(code,result.allowed(),result.reason().name());
    }).toList();
    auditRead(identity,scope); return new Page<>(values,selected.total(),page,size);
  }
  public EffectiveAuthorizationEvaluator.Explanation explain(UUID identity,String permission,UUID scope) {
    var state=state(scope); var explanation=evaluator.explain(state,identity,permission,scope);
    auditRead(identity,scope); return explanation;
  }
  private AuthorizationPolicyState state(UUID scope) { var state=policies.current(); read(state,scope); return state; }
  private void read(AuthorizationPolicyState state,UUID scope) {
    if(state.scopes().stream().noneMatch(s -> s.id().equals(scope))) throw new NoSuchElementException("Scope not found.");
    var tree=new ScopeHierarchy(state.scopes()); var actor=actors.requireIdentityId();
    if(tree.active(scope)) guard.require(state,actor,"AUTHORIZATION_AUDIT_READ",scope,tree);
    else {
      var ancestor=tree.ancestors(scope).stream().filter(s -> tree.active(s.id())).findFirst()
          .orElseThrow(() -> new SecurityException("No active administrative boundary."));
      guard.require(state,actor,"AUTHORIZATION_AUDIT_READ",ancestor.id(),tree);
      guard.requirePotential(state,actor,"AUTHORIZATION_AUDIT_READ",scope);
    }
  }
  private void auditRead(UUID identity,UUID scope) {
    events.recordInTransaction("EFFECTIVE_POLICY_READ",actors.requireIdentityId(),"iiam",identity.toString(),scope,"AUTHORIZED_AUDIT_READ",UUID.randomUUID());
  }
  private RoleView view(Role role,AuthorizationPolicyState state,UUID actor,UUID scope,ScopeHierarchy tree) {
    return new RoleView(role.id(),role.name(),role.ownership(),role.ownerScopeId(),role.ownerTenantId(),role.status(),role.version(),
        role.active() && !role.name().equals("ROOT") && tree.active(scope) && role.availableAt(scope,tree,state.tenantScopes()),
        !role.name().equals("ROOT") && evaluator.evaluate(state,actor,"AUTHORIZATION_ROLE_MANAGE",jurisdiction(role),tree).allowed());
  }
  private UUID jurisdiction(Role role) { return role.ownership()==Role.Ownership.GLOBAL?AuthorizationScope.PLATFORM_ID:role.ownerScopeId(); }
  private Role role(AuthorizationPolicyState state,long id) { var r=state.roles().get(id); if(r==null) throw new NoSuchElementException("Role not found."); return r; }
  public static <T> Page<T> page(List<T> list,int page,int size) {
    if(page<0 || page>1000000 || size<1 || size>100) throw new IllegalArgumentException("Page must be >=0 and size 1–100.");
    int start=(int)Math.min((long)list.size(),(long)page*size);
    return new Page<>(List.copyOf(list.subList(start,Math.min(list.size(),start+size))),list.size(),page,size);
  }
}
