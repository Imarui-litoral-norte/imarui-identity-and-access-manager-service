package br.com.imarui.ima.authentication.api.http;

import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

public record CurrentAuthentication(UUID identityId, UUID sessionId, Instant accessTokenExpiresAt) {
  public static CurrentAuthentication from(Jwt jwt) {
    return new CurrentAuthentication(UUID.fromString(jwt.getSubject()),
        UUID.fromString(jwt.getClaimAsString("sid")), jwt.getExpiresAt());
  }
}
