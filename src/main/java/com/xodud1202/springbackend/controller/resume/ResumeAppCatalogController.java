package com.xodud1202.springbackend.controller.resume;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.service.AppCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 공개 앱 목록 조회 API입니다. 비노출 앱 정보는 반환하지 않습니다. */
@RestController
@RequiredArgsConstructor
public class ResumeAppCatalogController {
    private final AppCatalogService service;

    @GetMapping("/api/resume/app-catalog/list")
    public ResponseEntity<List<AppCatalogItem>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(true));
    }
}