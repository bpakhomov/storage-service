package com.example.storage_service.security;

import com.example.storage_service.entity.User;
import com.example.storage_service.entity.UserStatus;
import com.example.storage_service.service.IssuedTokenService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JwtAuthFilterTest {
    private static final String SECRET = "test-secret-key-at-least-32-bytes-long";

    private JwtService jwtService;
    private UserDetailsService userDetailsService;
    private IssuedTokenService issuedTokenService;
    private JwtAuthFilter filter;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private FilterChain chain;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(SECRET, 60);
        userDetailsService = mock(UserDetailsService.class);
        issuedTokenService = mock(IssuedTokenService.class);
        filter = new JwtAuthFilter(jwtService, userDetailsService, issuedTokenService);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        chain = mock(FilterChain.class);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    class DoFilterInternal {
        @Test
        void authenticatesValidBearerToken() throws Exception {
            String token = jwtService.generateToken("alice");
            when(issuedTokenService.isTokenActive(token)).thenReturn(true);
            when(userDetailsService.loadUserByUsername("alice"))
                    .thenReturn(new AuthUser(new User("alice", "hashed")));
            request.addHeader("Authorization", "Bearer " + token);

            filter.doFilter(request, response, chain);

            assertNotNull(SecurityContextHolder.getContext().getAuthentication());
            assertEquals("alice", SecurityContextHolder.getContext().getAuthentication().getName());
            verify(chain).doFilter(request, response);
        }

        @Test
        void leavesContextEmptyWhenTokenIsRevoked() throws Exception {
            String token = jwtService.generateToken("alice");
            when(issuedTokenService.isTokenActive(token)).thenReturn(false);
            request.addHeader("Authorization", "Bearer " + token);

            filter.doFilter(request, response, chain);

            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verify(userDetailsService, never()).loadUserByUsername("alice");
            verify(chain).doFilter(request, response);
        }

        @Test
        void leavesContextEmptyWhenUserIsDisabled() throws Exception {
            String token = jwtService.generateToken("alice");
            User disabledUser = new User("alice", "hashed");
            disabledUser.setStatus(UserStatus.DISABLED);
            when(issuedTokenService.isTokenActive(token)).thenReturn(true);
            when(userDetailsService.loadUserByUsername("alice"))
                    .thenReturn(new AuthUser(disabledUser));
            request.addHeader("Authorization", "Bearer " + token);

            filter.doFilter(request, response, chain);

            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verify(chain).doFilter(request, response);
        }

        @Test
        void leavesContextEmptyWhenUserNotFound() throws Exception {
            String token = jwtService.generateToken("ghost");
            when(issuedTokenService.isTokenActive(token)).thenReturn(true);
            when(userDetailsService.loadUserByUsername("ghost"))
                    .thenThrow(new UsernameNotFoundException("Missing"));
            request.addHeader("Authorization", "Bearer " + token);

            filter.doFilter(request, response, chain);

            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verify(chain).doFilter(request, response);
        }

        @Test
        void leavesContextEmptyWhenAuthorizationHeaderMissing() throws Exception {
            filter.doFilter(request, response, chain);

            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verifyNoInteractions(userDetailsService, issuedTokenService);
            verify(chain).doFilter(request, response);
        }

        @ParameterizedTest
        @EmptySource
        @ValueSource(strings = {"Basic abc", "Bearer ", "Bearer invalid-token"})
        void leavesContextEmptyWhenAuthorizationHeaderInvalid(String header) throws Exception {
            request.addHeader("Authorization", header);

            filter.doFilter(request, response, chain);

            assertNull(SecurityContextHolder.getContext().getAuthentication());
            verifyNoInteractions(userDetailsService, issuedTokenService);
            verify(chain).doFilter(request, response);
        }
    }
}
