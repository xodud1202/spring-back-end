package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.appcatalog.AppPolicyDocument;
import com.xodud1202.springbackend.mapper.AppCatalogMapper;
import com.xodud1202.springbackend.mapper.AppPolicyMapper;
import lombok.RequiredArgsConstructor;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.NoSuchElementException;

/** 앱별 약관 문서의 조회·저장 및 공개 HTML 안전 처리를 담당합니다. */
@Service
@RequiredArgsConstructor
public class AppPolicyService {
    private static final int MAX_CONTENT_LENGTH = 1_000_000;
    private static final String PUBLIC_ROOT = "https://front.xodud1202.kro.kr/";
    // 스크립트, 이벤트, 스타일, 이미지, iframe 등 실행·추적 가능한 요소와 속성은 허용하지 않습니다.
    private static final Safelist POLICY_HTML = Safelist.none()
        .addTags("p", "div", "span", "br", "hr", "h1", "h2", "h3", "h4", "h5", "h6",
            "ul", "ol", "li", "b", "strong", "i", "em", "u", "s", "strike", "del", "sub", "sup",
            "blockquote", "pre", "code", "table", "caption", "thead", "tbody", "tfoot", "tr", "th", "td", "a")
        .addAttributes("a", "href", "title")
        .addProtocols("a", "href", "https", "http", "mailto");

    private final AppPolicyMapper mapper;
    private final AppCatalogMapper catalogMapper;

    public List<AppPolicyDocument> list(Long appId) {
        if (appId != null && appId <= 0) {
            throw new IllegalArgumentException("앱 번호를 확인해 주세요.");
        }
        return mapper.list(appId).stream().map(AppPolicyService::safeDocument).toList();
    }

    public AppPolicyDocument findPublic(String type, Long appId) {
        String documentType = switch (type) {
            case "privacy" -> "PRIVACY";
            case "terms" -> "TERMS";
            default -> null;
        };
        if (documentType == null || appId == null || appId <= 0) {
            return null;
        }
        // 앱 목록 노출·출시 여부와 약관의 공개 여부는 독립적입니다.
        return safeDocument(mapper.find(appId, documentType));
    }

    @Transactional
    public AppPolicyDocument save(AppPolicyDocument document) {
        validate(document);
        // 동일 앱의 카탈로그 행을 잠가 신규 생성과 수정의 경쟁을 방지합니다.
        if (catalogMapper.lock(document.getAppId()) == null) {
            throw new NoSuchElementException("등록된 앱을 찾을 수 없습니다.");
        }
        if (mapper.find(document.getAppId(), document.getDocumentType()) == null) {
            mapper.insert(document);
        } else {
            mapper.update(document);
        }
        return safeDocument(mapper.find(document.getAppId(), document.getDocumentType()));
    }

    private static void validate(AppPolicyDocument document) {
        if (document == null || document.getAppId() == null || document.getAppId() <= 0) {
            throw new IllegalArgumentException("앱 번호를 확인해 주세요.");
        }
        if (!"PRIVACY".equals(document.getDocumentType()) && !"TERMS".equals(document.getDocumentType())) {
            throw new IllegalArgumentException("문서 구분은 PRIVACY 또는 TERMS여야 합니다.");
        }
        String title = document.getTitle() == null ? "" : document.getTitle().strip();
        if (title.isEmpty() || title.length() > 200) {
            throw new IllegalArgumentException("문서 제목은 1~200자로 입력해 주세요.");
        }
        String content = document.getContent();
        if (content == null || content.isBlank() || content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException("본문을 1~1,000,000자로 입력해 주세요.");
        }
        content = sanitizeHtml(content);
        if (Jsoup.parseBodyFragment(content).body().text().isBlank() || content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException("본문에 표시할 내용을 입력해 주세요.");
        }
        document.setTitle(title);
        document.setContent(content);
    }

    private static AppPolicyDocument safeDocument(AppPolicyDocument document) {
        // 기존 데이터를 직접 이관했더라도 공개 응답에서 다시 HTML 허용 요소를 확인합니다.
        if (document != null) {
            document.setContent(sanitizeHtml(document.getContent()));
        }
        return document;
    }

    private static String sanitizeHtml(String content) {
        return Jsoup.clean(content, PUBLIC_ROOT, POLICY_HTML, new Document.OutputSettings().prettyPrint(false));
    }
}
