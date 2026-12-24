package com.xodud1202.springbackend.domain.appcatalog;

import lombok.Data;
import java.time.LocalDateTime;

/** 앱별 공개 개인정보처리방침 또는 이용약관입니다. */
@Data
public class AppPolicyDocument {
    private Long appId;
    private String appName;
    private String documentType;
    private String title;
    private String content;
    private LocalDateTime updatedAt;
}
