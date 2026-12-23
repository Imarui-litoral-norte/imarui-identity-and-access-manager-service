package br.com.imarui.ima.platform.web;

import br.com.imarui.ima.authentication.api.http.CurrentAuthentication;
import br.com.imarui.ima.authorization.core.application.usecase.AuthorizationQueries;
import br.com.imarui.ima.identity.api.controller.identity.OwnIdentityController;
import br.com.imarui.ima.identity.core.application.usecase.identity.GetIdentityUseCase;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class CurrentUserController {
  private final GetIdentityUseCase identities;
  private final AuthorizationQueries authorization;

  public record CurrentUser(OwnIdentityController.Profile identity,
      CurrentAuthentication authentication, AuthorizationQueries.OwnAuthorization authorization) {}

  @GetMapping("/api/v1/me")
  public ResponseEntity<CurrentUser> me(@AuthenticationPrincipal Jwt jwt) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new CurrentUser(
        OwnIdentityController.profile(identities, jwt.getSubject()),
        CurrentAuthentication.from(jwt), authorization.ownAuthorization()));
  }
}
