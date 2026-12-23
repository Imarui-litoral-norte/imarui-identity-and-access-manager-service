package br.com.imarui.ima.authorization.api.http;

import br.com.imarui.ima.authorization.core.application.usecase.AuthorizationQueries;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/authorization/me")
@RequiredArgsConstructor
public class OwnAuthorizationController {
  private final AuthorizationQueries queries;

  @GetMapping
  public ResponseEntity<AuthorizationQueries.OwnAuthorization> me() {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(queries.ownAuthorization());
  }

  @GetMapping("/permission")
  public ResponseEntity<Map<String, Boolean>> permission(@RequestParam UUID tenantId,
      @RequestParam String code) {
    if (!code.matches("[A-Za-z][A-Za-z0-9_.:-]{0,99}")) return ResponseEntity.badRequest().build();
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .body(Map.of("allowed", queries.ownPermission(tenantId, code)));
  }
}
