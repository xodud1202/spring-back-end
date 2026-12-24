package com.xodud1202.springbackend.domain.appcatalog;

import lombok.Data;

/** 공개 앱 목록과 관리자 앱 정보입니다. */
@Data
public class AppCatalogItem {
    private Long appId;
    private String appName;
    private String description;
    private String iconDataUrl;
    private String privacyUrl;
    private String termsUrl;
    private String storeUrl;
    private String androidTestUrl;
    private String webTestUrl;
    private String displayYn;
    private String releaseYn;
    private Integer sortOrder;
}