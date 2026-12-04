package com.example.storage_service.controller;

import com.example.storage_service.dto.StorageKey;
import com.example.storage_service.dto.StorageResponseDto;
import com.example.storage_service.dto.request.StorageRequestDto;
import com.example.storage_service.entity.Storage;
import com.example.storage_service.exception.StorageNotFoundException;
import com.example.storage_service.exception.StorageValidationException;
import com.example.storage_service.exception.UserNotFoundException;
import com.example.storage_service.mapper.StorageMapper;
import com.example.storage_service.security.AuthUser;
import com.example.storage_service.service.StorageService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Map;

@RestController
public class StorageController {
    private static final String INVALID_REQUEST_BODY_MESSAGE = "Invalid request body";

    private final StorageService storageService;
    private final StorageMapper storageMapper;

    public StorageController(StorageService storageService, StorageMapper storageMapper) {
        this.storageService = storageService;
        this.storageMapper = storageMapper;
    }

    @PostMapping("/add")
    public ResponseEntity<StorageResponseDto> createStorageSettings(
            @AuthenticationPrincipal AuthUser authUser,
            @RequestBody StorageRequestDto storageRequest
    ) {
        long userId = extractUserId(authUser);
        Storage storage = storageService.createNewVersion(storageMapper.toCreateCommand(userId, storageRequest));
        return ResponseEntity.status(HttpStatus.CREATED).body(storageMapper.toResponseDto(storage));
    }

    @GetMapping("/page")
    public ResponseEntity<List<StorageResponseDto>> getAllStorages(
            @AuthenticationPrincipal AuthUser user
    ) {
        return ResponseEntity.status(HttpStatus.OK).body(storageService.getUserActualStorages(extractUserId(user)));
    }

    @GetMapping(value = "/{storageName}/options", params = "!version")
    public ResponseEntity<Map<String, String>> getStorageSettings(
            @AuthenticationPrincipal AuthUser user,
            @PathVariable String storageName
    ) {
        StorageKey storageKey = new StorageKey(extractUserId(user), storageName);
        StorageResponseDto storage = storageService.getActualStorage(storageKey);
        return ResponseEntity.status(HttpStatus.OK).body(storage.settings());
    }

    @GetMapping(value = "/{storageName}/options", params = "version")
    public ResponseEntity<Map<String, String>> getStorageSettingsByVersion(
            @AuthenticationPrincipal AuthUser user,
            @PathVariable String storageName,
            @RequestParam(required = false) int version
    ) {
        StorageKey storageKey = new StorageKey(extractUserId(user), storageName);
        StorageResponseDto storage = storageService.getStorageByVersion(storageKey, version);
        return ResponseEntity.status(HttpStatus.OK).body(storage.settings());
    }

    @PatchMapping(value = "/{storageName}/options", params = "version")
    public ResponseEntity<StorageResponseDto> activateStorageVersion(
            @AuthenticationPrincipal AuthUser user,
            @PathVariable String storageName,
            @RequestParam int version
    ) {
        StorageKey storageKey = new StorageKey(extractUserId(user), storageName);
        StorageResponseDto activated = storageService.activateStorageVersion(storageKey, version);
        return ResponseEntity.status(HttpStatus.OK).body(activated);
    }

    @ExceptionHandler({StorageNotFoundException.class, UserNotFoundException.class})
    public ProblemDetail handleNotFound(RuntimeException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler({StorageValidationException.class, IllegalArgumentException.class})
    public ProblemDetail handleBadRequest(RuntimeException exception) {
        return buildBadRequest(exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return buildBadRequest("Invalid parameter: " + exception.getName());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingParameter(MissingServletRequestParameterException exception) {
        return buildBadRequest("Missing required parameter: " + exception.getParameterName());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableBody(HttpMessageNotReadableException exception) {
        return buildBadRequest(INVALID_REQUEST_BODY_MESSAGE);
    }

    private static long extractUserId(AuthUser authUser) {
        if (authUser == null || authUser.getUser() == null) {
            throw new StorageValidationException("Authenticated user must not be null");
        }
        return authUser.getUser().getId();
    }

    private static ProblemDetail buildBadRequest(String detail) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }
}
