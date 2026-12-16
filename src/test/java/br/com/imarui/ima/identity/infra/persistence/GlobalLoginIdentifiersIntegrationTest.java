package br.com.imarui.ima.identity.infra.persistence;

import static org.junit.jupiter.api.Assertions.*;

import br.com.imarui.ima.identity.support.IdentityIntegrationSupport;
import br.com.imarui.ima.identity.core.domain.enums.identity.*;
import br.com.imarui.ima.identity.core.domain.model.identity.*;
import br.com.imarui.ima.identity.core.application.command.identityapplication.*;
import br.com.imarui.ima.identity.core.application.usecase.identity.ChangeNicknameUseCase;
import br.com.imarui.ima.identity.core.application.exception.IdentityConflictException;
import br.com.imarui.ima.identity.api.module.IdentityAuthenticationApi;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class GlobalLoginIdentifiersIntegrationTest extends IdentityIntegrationSupport {
  @Autowired IdentityAuthenticationApi resolver;
  @Autowired ChangeNicknameUseCase rename;
  @Autowired br.com.imarui.ima.identity.core.application.usecase.identity.CreateEmployeeIdentityUseCase employees;

  @Test void findsDirectEmployeeBeforeFirstAccessOnlyWithReadPermission() throws Exception {
    var created = employees.execute(new CreatePersonIdentityApplicationCommand(
        "Pessoa Teste", "52998224725", null, null, null, "pendente"), tenant.getId(), "456");
    var path = "/api/v1/identities/lookup-by-cpf";
    var body = "{\"cpf\":\"529.982.247-25\"}";
    assertEquals(403, http("POST", path, body, token(reviewer.getId())).statusCode());
    var reader = token(reviewer.getId(), "IDENTITY_READ");
    var response = http("POST", path, body, reader);
    assertEquals(200, response.statusCode(), response.body());
    assertTrue(response.body().contains(created.identityId().toString()));
    assertFalse(response.body().contains("52998224725"));
    assertEquals(404, http("POST", path, "{\"cpf\":\"11144477735\"}", reader).statusCode());
    var dossier = http("GET", "/api/v1/identities/" + created.identityId(), null, reader);
    assertEquals(200, dossier.statusCode(), dossier.body());
    assertTrue(dossier.body().contains("PENDING"));
  }

  @Test void employeeCanActivateAndLogInByCpfWithoutEmail() {
    var created = employees.execute(new CreatePersonIdentityApplicationCommand(
        "Pessoa Teste", "52998224725", null, null, null, "teste-sem-email"), tenant.getId(), "123");
    var id = IdentityId.from(created.identityId());
    assertNull(identities.findById(id).orElseThrow().getPrimaryEmail());
    var purpose = br.com.imarui.ima.authentication.core.domain.model.AuthenticationChallenge.Purpose.ACCOUNT_ACTIVATION;
    var invitation = authentication.issueChallenge(id.value(), purpose);
    assertThrows(IllegalArgumentException.class, () -> authentication.complete(invitation, "123", purpose));
    authentication.complete(invitation, "1234", purpose);
    assertNotNull(authentication.login(null, "52998224725", "1234").accessToken());
    var reset = br.com.imarui.ima.authentication.core.domain.model.AuthenticationChallenge.Purpose.PASSWORD_RESET;
    authentication.complete(authentication.issueChallenge(id.value(), reset), "abcd", reset);
    actor(id);
    authentication.changePassword(id.value(), "abcd", "9876");
    assertNotNull(authentication.login(null, "52998224725", "9876").accessToken());
    grantFixtureAdministration(id);
    assertThrows(br.com.imarui.ima.authentication.core.application.exception.AuthenticationFailure.class,
        () -> authentication.login(null, "52998224725", "9876"));
    var recovery = authentication.issueChallenge(id.value(), reset);
    assertThrows(IllegalArgumentException.class, () -> authentication.complete(recovery, "1234", reset));
    authentication.complete(recovery, "Fixture password 123!", reset);
  }

  @Test void nonEmployeeCannotActivateWithFourDigits() {
    var person = identities.save(sample(IdentityKind.PERSON, "ordinary@example.test"));
    var purpose = br.com.imarui.ima.authentication.core.domain.model.AuthenticationChallenge.Purpose.ACCOUNT_ACTIVATION;
    var invitation = authentication.issueChallenge(person.getId().value(), purpose);
    assertThrows(IllegalArgumentException.class, () -> authentication.complete(invitation, "1234", purpose));
    authentication.complete(invitation, "Fixture password 123!", purpose);
  }

  @ParameterizedTest @EnumSource(IdentityKind.class)
  void resolvesAllKindsByGlobalNicknameAndEmailWithoutKind(IdentityKind kind) {
    var i=sample(kind,"account@example.test"); i.assignNickname("global-account"); i=identities.save(i);
    firstAccess(i.getId());
    assertEquals(i.getId().value(),resolver.resolve(null," GLOBAL-ACCOUNT ").orElseThrow().id());
    assertEquals(i.getId().value(),resolver.resolve(null," ACCOUNT@EXAMPLE.TEST ").orElseThrow().id());
    assertNotNull(authentication.login(null,"ACCOUNT@example.test","Fixture password 123!").accessToken());
    if(kind==IdentityKind.PERSON) assertEquals(i.getId().value(),resolver.resolve(null,"529.982.247-25").orElseThrow().id());
    if(kind==IdentityKind.LEGAL_ENTITY) assertEquals(i.getId().value(),resolver.resolve(null,"11.222.333/0001-81").orElseThrow().id());
  }

  @Test void pendingNicknameAndEmailReserveAcrossTypesAndBlockRename() {
    create.execute(new CreateServiceIdentityApplicationCommand("Integration",null,"reserved@example.test","reserved-login"));
    assertThrows(IdentityConflictException.class,()->create.execute(new CreatePersonIdentityApplicationCommand("Person","52998224725","other@example.test",null,null,"RESERVED-LOGIN")));
    assertThrows(IdentityConflictException.class,()->create.execute(new CreatePersonIdentityApplicationCommand("Person","52998224725","RESERVED@EXAMPLE.TEST",null,null,"different-login")));
    assertThrows(IdentityConflictException.class,()->rename.execute(reviewer.getId(),"reserved-login"));
  }

  @Test void existingIdentityReservesEmailAndNicknameAcrossTypes() {
    assertThrows(IdentityConflictException.class,()->create.execute(new CreatePersonIdentityApplicationCommand("Person","52998224725","reviewer@example.test",null,null,"different-login")));
    assertThrows(IdentityConflictException.class,()->create.execute(new CreatePersonIdentityApplicationCommand("Person","52998224725","other@example.test",null,null,"reviewer")));
  }

  @Test void concurrentApplicationsAcrossKindsHaveOnlyOneEmailWinner() throws Exception {
    var gate=new java.util.concurrent.CountDownLatch(1);
    var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var commands=java.util.List.<CreateIdentityApplicationCommand>of(
        new CreatePersonIdentityApplicationCommand("Person","52998224725","race@example.test",null,null,"race-person"),
        new CreateServiceIdentityApplicationCommand("Service",null,"RACE@example.test","race-service"));
      var results=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
      for(var command:commands) results.add(pool.submit(()->{gate.await();try{create.execute(command);return true;}catch(IdentityConflictException expected){return false;}}));
      gate.countDown();int winners=0;for(var result:results)if(result.get(15,java.util.concurrent.TimeUnit.SECONDS))winners++;
      assertEquals(1,winners);
      assertEquals(1,jdbc.queryForObject("select count(*) from ima_identity_applications where status='PENDING'",Integer.class));
    }finally{pool.shutdownNow();}
  }
}
