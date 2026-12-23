package br.com.imarui.ima.identity.api.controller.identity;

import br.com.imarui.ima.identity.core.application.command.identity.GetIdentityUseCaseCommand;
import br.com.imarui.ima.identity.core.application.usecase.identity.GetIdentityUseCase;
import br.com.imarui.ima.identity.core.domain.model.identity.IdentityId;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class OwnIdentityController {
  private final GetIdentityUseCase identities;

  public record Profile(UUID id, String nickname, String kind, String status, String primaryEmail) {}

  public static Profile profile(GetIdentityUseCase identities, String subject) {
    var identity = identities.execute(new GetIdentityUseCaseCommand(IdentityId.from(subject)));
    return new Profile(identity.id(), identity.nickname(), identity.kind().name(),
        identity.status().name(), identity.primaryEmail());
  }

  @GetMapping("/api/v1/identity/me")
  public ResponseEntity<Profile> me(@AuthenticationPrincipal Jwt jwt) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(profile(identities, jwt.getSubject()));
  }
}
