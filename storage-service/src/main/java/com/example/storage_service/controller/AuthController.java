package com.example.storage_service.controller;

import com.example.storage_service.dto.AuthRequestDto;
import com.example.storage_service.dto.AuthTokenResponseDto;
import com.example.storage_service.dto.RegisterUserCommand;
import com.example.storage_service.dto.UserResponseDto;
import com.example.storage_service.entity.User;
import com.example.storage_service.exception.DuplicateUsernameException;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.security.AuthUser;
import com.example.storage_service.service.IssuedTokenService;
import com.example.storage_service.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {
    private static final String INVALID_CREDENTIALS_MESSAGE = "Invalid username or password";

    private final UserService userService;
    private final AuthenticationManager authenticationManager;
    private final IssuedTokenService issuedTokenService;

    public AuthController(
            UserService userService,
            AuthenticationManager authenticationManager,
            IssuedTokenService issuedTokenService
    ) {
        this.userService = userService;
        this.authenticationManager = authenticationManager;
        this.issuedTokenService = issuedTokenService;
    }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @SecurityRequirements
    @Operation(summary = "Регистрация нового пользователя")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Пользователь зарегистрирован"),
            @ApiResponse(responseCode = "400", description = "Некорректные данные или username уже занят")
    })
    public ResponseEntity<UserResponseDto> register(@RequestBody AuthRequestDto request) {
        validateRequest(request);
        User created = userService.registerUser(new RegisterUserCommand(request.username(), request.password()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new UserResponseDto(created.getId(), created.getUsername()));
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @SecurityRequirements
    @Operation(summary = "Вход и получение JWT-токена")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "JWT-токен выдан"),
            @ApiResponse(responseCode = "400", description = "Пустой логин или пароль"),
            @ApiResponse(responseCode = "401", description = "Неверный логин или пароль")
    })
    public ResponseEntity<AuthTokenResponseDto> login(@RequestBody AuthRequestDto request) {
        validateRequest(request);
        Authentication authentication = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.username(), request.password())
        );
        String token = issuedTokenService.issueToken(extractAuthenticatedUser(authentication));
        return ResponseEntity.ok(new AuthTokenResponseDto(token));
    }

    @ExceptionHandler({IllegalArgumentException.class, StorageValidationException.class, DuplicateUsernameException.class})
    public ProblemDetail handleBadRequest(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(AuthenticationException.class)
    public ProblemDetail handleAuthenticationError(AuthenticationException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS_MESSAGE);
    }

    private static void validateRequest(AuthRequestDto request) {
        if (request == null || isBlank(request.username()) || isBlank(request.password())) {
            throw new IllegalArgumentException("Username and password must not be blank");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static User extractAuthenticatedUser(Authentication authentication) {
        return ((AuthUser) authentication.getPrincipal()).getUser();
    }
}
