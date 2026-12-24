package com.xodud1202.springbackend.controller.resume;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.domain.appcatalog.AppCatalogTestItem;
import com.xodud1202.springbackend.domain.appcatalog.AppPolicyDocument;
import com.xodud1202.springbackend.service.AppCatalogService;
import com.xodud1202.springbackend.service.AppPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 공개 앱 목록 및 앱별 개인정보처리방침·이용약관 조회 API입니다. */
@RestController
@RequiredArgsConstructor
public class ResumeAppCatalogController {
    private final AppCatalogService service;
    private final AppPolicyService policyService;

    @GetMapping("/api/resume/app-catalog/list")
    public ResponseEntity<List<AppCatalogItem>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(true));
    }

    @GetMapping("/api/resume/app-catalog/test/list")
    public ResponseEntity<List<AppCatalogTestItem>> listTestApps() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.listTestApps());
    }

    @GetMapping("/api/resume/app/policy/{type}/{appId}")
    public ResponseEntity<AppPolicyDocument> getPolicy(@PathVariable String type, @PathVariable Long appId) {
        AppPolicyDocument document = policyService.findPublic(type, appId);
        return document == null
            ? ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build()
            : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(document);
    }
}