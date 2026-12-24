package com.xodud1202.springbackend.domain.appcatalog;

/** 테스트 목록에서 공개할 정보만 제한합니다. */
public record AppCatalogTestItem(Long appId, String appName, String description, String iconDataUrl,
                                 String androidTestUrl, String webTestUrl, Integer sortOrder) {}
