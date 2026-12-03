package com.example.storage_service.service;

import com.example.storage_service.dao.IssuedTokenDao;
import com.example.storage_service.entity.IssuedToken;
import com.example.storage_service.entity.User;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IssuedTokenServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
    private static final String RAW_TOKEN = "eyJhbGciOiJIUzI1NiJ9.payload.12345678";

    private IssuedTokenDao issuedTokenDao;
    private TransactionTemplate transactionTemplate;
    private JwtService jwtService;
    private IssuedTokenService issuedTokenService;

    @BeforeEach
    void setUp() {
        issuedTokenDao = mock(IssuedTokenDao.class);
        transactionTemplate = new TransactionTemplate(mock(PlatformTransactionManager.class));
        jwtService = mock(JwtService.class);
        issuedTokenService = new IssuedTokenService(
                issuedTokenDao,
                transactionTemplate,
                jwtService,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    @Nested
    class IssueToken {
        @Test
        void generatesPersistsHashedTokenAndReturnsRawToken() {
            User user = new User("alice", "hashed");
            JwtService.GeneratedToken generated = new JwtService.GeneratedToken(
                    RAW_TOKEN,
                    NOW,
                    NOW.plusSeconds(3600)
            );
            when(jwtService.generateTokenInfo("alice")).thenReturn(generated);
            when(issuedTokenDao.save(any(IssuedToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

            String token = issuedTokenService.issueToken(user);

            assertThat(token).isEqualTo(RAW_TOKEN);
            ArgumentCaptor<IssuedToken> captor = ArgumentCaptor.forClass(IssuedToken.class);
            verify(issuedTokenDao).save(captor.capture());
            IssuedToken saved = captor.getValue();
            assertThat(saved.getUser()).isSameAs(user);
            assertThat(saved.getTokenHash()).isEqualTo(issuedTokenService.hashToken(RAW_TOKEN));
            assertThat(saved.getTokenPreview()).isEqualTo("...12345678");
            assertThat(saved.isRevoked()).isFalse();
        }

        @Test
        void throwsWhenUserIsNull() {
            assertThatThrownBy(() -> issuedTokenService.issueToken(null))
                    .isInstanceOf(StorageValidationException.class);

            verifyNoInteractions(jwtService, issuedTokenDao);
        }
    }

    @Nested
    class IsTokenActive {
        @Test
        void returnsTrueWhenStoredTokenIsActive() {
            IssuedToken activeToken = createToken(NOW.plusSeconds(60));
            String tokenHash = issuedTokenService.hashToken(RAW_TOKEN);
            when(issuedTokenDao.findByTokenHash(tokenHash)).thenReturn(Optional.of(activeToken));

            assertThat(issuedTokenService.isTokenActive(RAW_TOKEN)).isTrue();
        }

        @Test
        void returnsFalseWhenStoredTokenIsExpired() {
            IssuedToken expiredToken = createToken(NOW);
            String tokenHash = issuedTokenService.hashToken(RAW_TOKEN);
            when(issuedTokenDao.findByTokenHash(tokenHash)).thenReturn(Optional.of(expiredToken));

            assertThat(issuedTokenService.isTokenActive(RAW_TOKEN)).isFalse();
        }

        @Test
        void returnsFalseWhenStoredTokenIsRevoked() {
            IssuedToken revokedToken = createToken(NOW.plusSeconds(60));
            revokedToken.revoke();
            String tokenHash = issuedTokenService.hashToken(RAW_TOKEN);
            when(issuedTokenDao.findByTokenHash(tokenHash)).thenReturn(Optional.of(revokedToken));

            assertThat(issuedTokenService.isTokenActive(RAW_TOKEN)).isFalse();
        }

        @Test
        void returnsFalseWhenTokenNotFound() {
            String tokenHash = issuedTokenService.hashToken(RAW_TOKEN);
            when(issuedTokenDao.findByTokenHash(tokenHash)).thenReturn(Optional.empty());

            assertThat(issuedTokenService.isTokenActive(RAW_TOKEN)).isFalse();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void returnsFalseWhenTokenIsBlank(String blankToken) {
            assertThat(issuedTokenService.isTokenActive(blankToken)).isFalse();

            verifyNoInteractions(issuedTokenDao);
        }
    }

    @Nested
    class RevokeToken {
        @Test
        void revokesByHashWhenTokenIsValid() {
            String tokenHash = issuedTokenService.hashToken(RAW_TOKEN);

            issuedTokenService.revokeToken(RAW_TOKEN);

            verify(issuedTokenDao).revokeByTokenHash(tokenHash);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t"})
        void ignoresBlankToken(String blankToken) {
            issuedTokenService.revokeToken(blankToken);

            verifyNoInteractions(issuedTokenDao);
        }
    }

    private IssuedToken createToken(Instant expiresAt) {
        User user = new User("alice", "hashed");
        IssuedToken.TokenDetails details = new IssuedToken.TokenDetails(
                issuedTokenService.hashToken(RAW_TOKEN),
                "...12345678",
                NOW.minusSeconds(60),
                expiresAt
        );
        return new IssuedToken(user, details);
    }
}
