package br.com.imarui.ima.authentication.core.application.service.session;

import br.com.imarui.ima.authentication.core.application.exceptions.session.SessionNotFoundException;
import br.com.imarui.ima.authentication.core.application.result.admin.session.AdminSessionResult;
import br.com.imarui.ima.authentication.core.domain.model.Session;
import br.com.imarui.ima.authentication.core.repository.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AdminSessionService {
    private final br.com.imarui.ima.authentication.core.port.AuthenticationOperationAccess access;

    private final SessionRepository sessionRepository;
    private final Clock clock;
    private final br.com.imarui.ima.authentication.core.repository.RefreshTokenRepository refreshTokens;

    @Transactional(readOnly=true)
    public List<AdminSessionResult> findPage(int page, int size) {
        return findPage(page, size, null);
    }

    @Transactional(readOnly=true)
    public List<AdminSessionResult> findPage(int page, int size, java.util.UUID identityId) {
        access.requirePlatform("AUTHENTICATION_SESSION_READ");
        return AdminSessionResult.from(identityId == null ? sessionRepository.findPage(page, size)
                : sessionRepository.findPageByIdentityId(identityId, page, size));
    }

    @Transactional(readOnly = true)
    public List<AdminSessionResult> findAll() {
        access.requirePlatform("AUTHENTICATION_SESSION_READ");
        return AdminSessionResult.from(
                sessionRepository.findAll()
        );
    }

    @Transactional(readOnly = true)
    public AdminSessionResult findById(
            Long sessionId
    ) {
        Session session =
                findSessionById(sessionId);
        access.requirePlatform("AUTHENTICATION_SESSION_READ");

        return AdminSessionResult.from(session);
    }

    @Transactional
    public AdminSessionResult logout(
            Long sessionId
    ) {
        Session session =
                findSessionByIdForUpdate(sessionId);
        access.requirePlatform("AUTHENTICATION_SESSION_LOGOUT");

        Instant now = Instant.now(clock);

        session.logout(now);

        refreshTokens.revokeActiveBySessionId(sessionId);
        Session savedSession =
                sessionRepository.save(session);

        return AdminSessionResult.from(
                savedSession
        );
    }

    private Session findSessionById(
            Long sessionId
    ) {
        return sessionRepository.findById(sessionId)
                .orElseThrow(
                        () -> new SessionNotFoundException(
                                sessionId
                        )
                );
    }

    private Session findSessionByIdForUpdate(
            Long sessionId
    ) {
        return sessionRepository
                .findByIdForUpdate(sessionId)
                .orElseThrow(
                        () -> new SessionNotFoundException(
                                sessionId
                        )
                );
    }

}
