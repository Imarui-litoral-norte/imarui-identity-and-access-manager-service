package br.com.imarui.ima.authentication.infra.persistence.jpa;

import br.com.imarui.ima.authentication.core.domain.enums.RefreshTokenStatus;
import br.com.imarui.ima.authentication.infra.persistence.entity.RefreshTokenEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RefreshTokenJpaRepository
        extends JpaRepository<RefreshTokenEntity, Long> {

    Optional<RefreshTokenEntity> findByTokenHash(
            String tokenHash
    );

    @Query("""
            SELECT token.sessionId
            FROM RefreshTokenEntity token
            WHERE token.tokenHash = :tokenHash
            """)
    Optional<Long> findSessionIdByTokenHash(
            @Param("tokenHash") String tokenHash
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT token
            FROM RefreshTokenEntity token
            WHERE token.tokenHash = :tokenHash
            """)
    Optional<RefreshTokenEntity> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT token
            FROM RefreshTokenEntity token
            WHERE token.id = :id
            """)
    Optional<RefreshTokenEntity> findByIdForUpdate(
            @Param("id") Long id
    );

    Optional<RefreshTokenEntity> findBySessionIdAndStatus(
            Long sessionId,
            RefreshTokenStatus status
    );

    java.util.List<RefreshTokenEntity> findAllBySessionId(Long sessionId, org.springframework.data.domain.Pageable pageable);

    Optional<RefreshTokenEntity> findBySessionId(
            Long sessionId
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE RefreshTokenEntity token
            SET token.status =
                br.com.imarui.ima.authentication.core.domain.enums.RefreshTokenStatus.REVOKED,
                token.replacedByTokenId = null
            WHERE token.status =
                br.com.imarui.ima.authentication.core.domain.enums.RefreshTokenStatus.ACTIVE
              AND token.sessionId = :sessionId
            """)
    void revokeActiveBySessionId(@Param("sessionId") Long sessionId);
}
