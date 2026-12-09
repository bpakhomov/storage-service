package com.example.storage_service.service;

import com.example.storage_service.dao.IssuedTokenDao;
import com.example.storage_service.entity.IssuedToken;
import com.example.storage_service.entity.User;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.security.JwtService;
import com.example.storage_service.security.TokenMasker;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;

@Service
public class IssuedTokenService {
    private static final String HASH_ALGORITHM = "SHA-256";
    private static final String TOKENS_CACHE = "tokens";

    private final IssuedTokenDao issuedTokenDao;
    private final TransactionTemplate transactionTemplate;
    private final JwtService jwtService;
    private final Clock clock;

    @Autowired
    public IssuedTokenService(
            IssuedTokenDao issuedTokenDao,
            TransactionTemplate transactionTemplate,
            JwtService jwtService
    ) {
        this(issuedTokenDao, transactionTemplate, jwtService, Clock.systemUTC());
    }

    IssuedTokenService(
            IssuedTokenDao issuedTokenDao,
            TransactionTemplate transactionTemplate,
            JwtService jwtService,
            Clock clock
    ) {
        this.issuedTokenDao = issuedTokenDao;
        this.transactionTemplate = transactionTemplate;
        this.jwtService = jwtService;
        this.clock = clock;
    }

    @Transactional
    public String issueToken(User user) {
        if (user == null) {
            throw new StorageValidationException("User must not be null");
        }
        JwtService.GeneratedToken tokenInfo = jwtService.generateTokenInfo(user.getUsername());
        IssuedToken.TokenDetails details = buildTokenDetails(tokenInfo);
        issuedTokenDao.save(new IssuedToken(user, details));
        return tokenInfo.token();
    }

    @Cacheable(
            condition = "#token != null && !#token.isBlank()",
            key = "#root.target.hashToken(#token)",
            unless = "!#result",
            value = TOKENS_CACHE
    )
    public boolean isTokenActive(String token) {
        if (token == null || token.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(
                transactionTemplate.execute(_ -> isTokenActiveInDb(token))
        );
    }

    @CacheEvict(
            key = "#root.target.hashToken(#token)",
            value = TOKENS_CACHE,
            condition = "#token != null && !#token.isBlank()"
    )
    @Transactional
    public void revokeToken(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        issuedTokenDao.revokeByTokenHash(hashToken(token));
    }

    public String hashToken(String token) {
        byte[] digest = createDigest().digest(token.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }

    private boolean isTokenActiveInDb(String token) {
        return issuedTokenDao.findByTokenHash(hashToken(token))
                .filter(issuedToken -> issuedToken.isActiveAt(clock.instant()))
                .isPresent();
    }

    private IssuedToken.TokenDetails buildTokenDetails(JwtService.GeneratedToken tokenInfo) {
        return new IssuedToken.TokenDetails(
                hashToken(tokenInfo.token()),
                TokenMasker.maskToken(tokenInfo.token()),
                tokenInfo.issuedAt(),
                tokenInfo.expiresAt()
        );
    }

    private static MessageDigest createDigest() {
        try {
            return MessageDigest.getInstance(HASH_ALGORITHM);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm not available", exception);
        }
    }
}
