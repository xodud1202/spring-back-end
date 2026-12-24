package com.xodud1202.springbackend.controller.bo;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.domain.appcatalog.AppPolicyDocument;
import com.xodud1202.springbackend.entity.UserBaseEntity;
import com.xodud1202.springbackend.security.JwtTokenProvider;
import com.xodud1202.springbackend.service.AppCatalogService;
import com.xodud1202.springbackend.service.AppPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.NoSuchElementException;

/** 기존 BO JWT 인증 정책을 적용받는 앱 관리 API입니다. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/app")
public class AdminAppCatalogController {
    private final AppCatalogService service;
    private final AppPolicyService policyService;
    private final JwtTokenProvider tokenProvider;

    @GetMapping("/list")
    public ResponseEntity<?> list(Authentication authentication,
                                  @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isBoAccess(authentication, authorization)) {
            return forbidden();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(false));
    }

    @PostMapping("/save")
    public ResponseEntity<?> save(@RequestBody AppCatalogItem item, Authentication authentication,
                                  @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isBoAccess(authentication, authorization)) {
            return forbidden();
        }
        try {
            return ResponseEntity.ok(service.save(item));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", e.getMessage()));
        }
    }

    @GetMapping("/policy/list")
    public ResponseEntity<?> listPolicies(@RequestParam(required = false) Long appId, Authentication authentication,
                                          @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isBoAccess(authentication, authorization)) {
            return forbidden();
        }
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(policyService.list(appId));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/policy/save")
    public ResponseEntity<?> savePolicy(@RequestBody AppPolicyDocument document, Authentication authentication,
                                         @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!isBoAccess(authentication, authorization)) {
            return forbidden();
        }
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(policyService.save(document));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", e.getMessage()));
        }
    }

    /** BO 액세스 토큰과 기존 사용자 인증 정보가 일치해야 하며 일반 앱·세션 권한을 공유하지 않습니다. */
    private boolean isBoAccess(Authentication authentication, String authorization) {
        if (authentication == null || !authentication.isAuthenticated()
            || !(authentication.getPrincipal() instanceof UserBaseEntity user)
            || user.getUsrNo() == null || user.getUsrNo() <= 0
            || authorization == null || !authorization.startsWith("Bearer ")) {
            return false;
        }
        String token = authorization.substring(7);
        try {
            // isAccessToken과 subject 파싱은 모두 서명 및 만료 검증을 포함합니다.
            return tokenProvider.isAccessToken(token) && user.getUsername().equals(tokenProvider.getUsernameFromJWT(token));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private ResponseEntity<Map<String, String>> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "백오피스 로그인 인증이 필요합니다."));
    }
}