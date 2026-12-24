package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.domain.appcatalog.AppCatalogTestItem;
import com.xodud1202.springbackend.mapper.AppCatalogMapper;
import com.xodud1202.springbackend.mapper.AppPolicyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

/** 앱 정보 등록·수정과 공개 카탈로그 조회입니다. */
@Service
@RequiredArgsConstructor
public class AppCatalogService {
    private static final String PNG_PREFIX = "data:image/png;base64,";
    private static final int MAX_ICON_BYTES = 256 * 1024;
    private static final int MAX_ICON_EDGE = 512;
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};

    private static final String PUBLIC_POLICY_ROOT = "https://front.xodud1202.kro.kr/";
    private final AppCatalogMapper mapper;
    private final AppPolicyMapper policyMapper;

    public List<AppCatalogItem> list(boolean visibleOnly) {
        List<AppCatalogItem> items = mapper.list(visibleOnly);
        // 관리 화면은 원래 입력한 URL을 그대로 조회하며, 공개 목록만 자동 URL을 계산합니다.
        if (visibleOnly && items.stream().anyMatch(item ->
            text(item.getPrivacyUrl()).isEmpty() || text(item.getTermsUrl()).isEmpty())) {
            Set<String> registered = policyMapper.listPublicKeys().stream()
                .map(document -> document.getAppId() + ":" + document.getDocumentType())
                .collect(Collectors.toSet());
            for (AppCatalogItem item : items) {
                if (text(item.getPrivacyUrl()).isEmpty() && registered.contains(item.getAppId() + ":PRIVACY")) {
                    item.setPrivacyUrl(PUBLIC_POLICY_ROOT + "privacy/" + item.getAppId());
                }
                if (text(item.getTermsUrl()).isEmpty() && registered.contains(item.getAppId() + ":TERMS")) {
                    item.setTermsUrl(PUBLIC_POLICY_ROOT + "terms/" + item.getAppId());
                }
            }
        }
        // 일반 앱 서비스 안내 응답에는 테스트 주소를 포함하지 않습니다.
        if (visibleOnly) {
            items.forEach(item -> {
                item.setAndroidTestUrl(null);
                item.setWebTestUrl(null);
            });
        }
        return items;
    }

    public List<AppCatalogTestItem> listTestApps() {
        return mapper.listTestApps().stream()
            .map(item -> new AppCatalogTestItem(item.getAppId(), item.getAppName(), item.getDescription(),
                item.getIconDataUrl(), safeTestUrl(item.getAndroidTestUrl()), safeTestUrl(item.getWebTestUrl()),
                item.getSortOrder()))
            .filter(item -> item.androidTestUrl() != null || item.webTestUrl() != null)
            .toList();
    }

    @Transactional
    public AppCatalogItem save(AppCatalogItem item) {
        validate(item);
        if (item.getAppId() == null) {
            mapper.insert(item);
        } else {
            AppCatalogItem existing = mapper.lock(item.getAppId());
            if (existing == null) {
                throw new NoSuchElementException("등록된 앱을 찾을 수 없습니다.");
            }
            mapper.update(item);
        }
        return mapper.find(item.getAppId());
    }

    private static void validate(AppCatalogItem item) {
        if (item == null || (item.getAppId() != null && item.getAppId() <= 0)) {
            throw new IllegalArgumentException("앱 정보를 확인해 주세요.");
        }
        String name = text(item.getAppName());
        String description = text(item.getDescription());
        if (name.isEmpty() || name.length() > 100) {
            throw new IllegalArgumentException("앱 이름은 1~100자로 입력해 주세요.");
        }
        if (description.length() > 500) {
            throw new IllegalArgumentException("앱 소개는 500자 이내로 입력해 주세요.");
        }
        item.setAppName(name);
        item.setDescription(description);
        if (!"Y".equals(item.getDisplayYn()) && !"N".equals(item.getDisplayYn())) {
            throw new IllegalArgumentException("노출 여부는 Y 또는 N으로 지정해 주세요.");
        }
        if (!"Y".equals(item.getReleaseYn()) && !"N".equals(item.getReleaseYn())) {
            throw new IllegalArgumentException("출시 여부는 Y 또는 N으로 지정해 주세요.");
        }
        if (item.getSortOrder() == null || item.getSortOrder() < 0 || item.getSortOrder() > 999999) {
            throw new IllegalArgumentException("정렬 순서는 0~999999 사이로 지정해 주세요.");
        }
        item.setPrivacyUrl(validateUrl(item.getPrivacyUrl(), "개인정보처리방침", true));
        item.setTermsUrl(validateUrl(item.getTermsUrl(), "이용약관", true));
        item.setStoreUrl(validateUrl(item.getStoreUrl(), "스토어", false));
        item.setAndroidTestUrl(validateTestUrl(item.getAndroidTestUrl(), "Android 테스트"));
        item.setWebTestUrl(validateTestUrl(item.getWebTestUrl(), "웹 테스트"));
        item.setIconDataUrl(validateIcon(item.getIconDataUrl()));
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    private static String validateTestUrl(String value, String label) {
        String url = text(value);
        if (url.isEmpty()) return null;
        try {
            if (url.length() > 1024) throw new IllegalArgumentException();
            URI uri = URI.create(url);
            if ((!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException();
            }
            return url;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(label + " 주소는 HTTP 또는 HTTPS URL(1024자 이내)을 입력해 주세요.");
        }
    }

    private static String safeTestUrl(String value) {
        try {
            return validateTestUrl(value, "테스트");
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String validateUrl(String value, String label, boolean allowLegacyFront) {
        String url = text(value);
        if (url.isEmpty()) {
            return null;
        }
        try {
            if (url.length() > 1024) {
                throw new IllegalArgumentException();
            }
            URI uri = URI.create(url);
            boolean https = "https".equalsIgnoreCase(uri.getScheme());
            // front 도메인 SSL 적용 전 해당 호스트의 공개 정책 URL에만 HTTP를 임시 허용합니다.
            boolean frontHttp = allowLegacyFront && "http".equalsIgnoreCase(uri.getScheme())
                && "front.xodud1202.kro.kr".equalsIgnoreCase(uri.getHost())
                && (uri.getPort() == -1 || uri.getPort() == 80);
            if ((!https && !frontHttp) || uri.getHost() == null || uri.getRawUserInfo() != null) {
                throw new IllegalArgumentException();
            }
            return url;
        } catch (IllegalArgumentException e) {
            String allowed = allowLegacyFront ? "HTTPS 또는 front.xodud1202.kro.kr의 임시 HTTP" : "HTTPS";
            throw new IllegalArgumentException(label + " 주소는 올바른 " + allowed + " URL(1024자 이내)을 입력해 주세요.");
        }
    }

    /** 클라이언트 형식 검증에 의존하지 않고 실제 PNG 시그니처 및 디코딩 가능한 크기를 확인합니다. */
    private static String validateIcon(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (!value.startsWith(PNG_PREFIX) || value.length() - PNG_PREFIX.length() > 4 * ((MAX_ICON_BYTES + 2) / 3)) {
            throw invalidIcon();
        }
        byte[] data;
        try {
            data = Base64.getDecoder().decode(value.substring(PNG_PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw invalidIcon();
        }
        if (data.length < PNG_SIGNATURE.length || data.length > MAX_ICON_BYTES
            || !Arrays.equals(PNG_SIGNATURE, Arrays.copyOf(data, PNG_SIGNATURE.length))) {
            throw invalidIcon();
        }
        try (MemoryCacheImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("PNG");
            if (!readers.hasNext()) {
                throw invalidIcon();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_ICON_EDGE || height > MAX_ICON_EDGE || reader.read(0) == null) {
                    throw invalidIcon();
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            throw invalidIcon();
        }
        return PNG_PREFIX + Base64.getEncoder().encodeToString(data);
    }

    private static IllegalArgumentException invalidIcon() {
        return new IllegalArgumentException("앱 아이콘은 512×512 이하, 256KiB 이하의 유효한 PNG 이미지여야 합니다.");
    }
}