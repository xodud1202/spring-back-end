package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.domain.appcatalog.AppPolicyDocument;
import com.xodud1202.springbackend.mapper.AppCatalogMapper;
import com.xodud1202.springbackend.mapper.AppPolicyMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.imageio.ImageIO;
import javax.sql.DataSource;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class AppCatalogServiceTests {
    private AnnotationConfigApplicationContext context;
    private AppCatalogService service;
    private AppPolicyService policyService;
    private JdbcTemplate jdbc;

    @Configuration
    @EnableTransactionManagement
    static class TestConfig {
        @Bean DataSource dataSource() {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean PlatformTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            SqlSessionFactoryBean bean = new SqlSessionFactoryBean();
            bean.setDataSource(ds);
            org.apache.ibatis.session.Configuration configuration = new org.apache.ibatis.session.Configuration();
            configuration.addMapper(AppCatalogMapper.class);
            configuration.addMapper(AppPolicyMapper.class);
            bean.setConfiguration(configuration);
            return bean.getObject();
        }

        @Bean AppCatalogMapper mapper(SqlSessionFactory factory) {
            return new SqlSessionTemplate(factory).getMapper(AppCatalogMapper.class);
        }

        @Bean AppPolicyMapper policyMapper(SqlSessionFactory factory) {
            return new SqlSessionTemplate(factory).getMapper(AppPolicyMapper.class);
        }

        @Bean AppCatalogService service(AppCatalogMapper mapper, AppPolicyMapper policyMapper) {
            return new AppCatalogService(mapper, policyMapper);
        }

        @Bean AppPolicyService policyService(AppPolicyMapper policyMapper, AppCatalogMapper mapper) {
            return new AppPolicyService(policyMapper, mapper);
        }
    }

    @BeforeEach void setup() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        jdbc.execute("CREATE SCHEMA eshop");
        jdbc.execute("""
            CREATE TABLE eshop.APP_CATALOG (
                APP_ID BIGINT AUTO_INCREMENT PRIMARY KEY,
                APP_NAME VARCHAR(100) NOT NULL, DESCRIPTION VARCHAR(500) NOT NULL,
                ICON_DATA_URL CLOB, PRIVACY_URL VARCHAR(1024), TERMS_URL VARCHAR(1024),
                STORE_URL VARCHAR(1024), ANDROID_TEST_URL VARCHAR(1024), WEB_TEST_URL VARCHAR(1024), DISPLAY_YN CHAR(1) NOT NULL, RELEASE_YN CHAR(1) DEFAULT 'N' NOT NULL, SORT_ORDER INT NOT NULL,
                REG_DT TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UDT_DT TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """);
        jdbc.execute("""
            CREATE TABLE eshop.APP_POLICY (
                APP_ID BIGINT NOT NULL, DOCUMENT_TYPE VARCHAR(10) NOT NULL,
                TITLE VARCHAR(200) NOT NULL, CONTENT CLOB NOT NULL,
                UPDATED_AT TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
                PRIMARY KEY (APP_ID, DOCUMENT_TYPE),
                FOREIGN KEY (APP_ID) REFERENCES eshop.APP_CATALOG(APP_ID)
            )
            """);
        service = context.getBean(AppCatalogService.class);
        policyService = context.getBean(AppPolicyService.class);
    }

    @AfterEach void close() {
        jdbc.execute("DROP ALL OBJECTS");
        context.close();
    }

    static AppCatalogItem item(String name, String visible, int sort) {
        AppCatalogItem item = new AppCatalogItem();
        item.setAppName(name);
        item.setDescription("앱 소개");
        item.setPrivacyUrl("https://front.example/privacy");
        item.setTermsUrl("https://front.example/terms");
        item.setDisplayYn(visible);
        item.setReleaseYn("N");
        item.setSortOrder(sort);
        return item;
    }

    static String png(int width, int height) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    @Test void publicListExcludesHiddenAndSortsByOrderThenId() {
        AppCatalogItem later = service.save(item("later", "Y", 20));
        AppCatalogItem hidden = item("private-app", "N", 0);
        hidden.setPrivacyUrl("");
        hidden.setTermsUrl("");
        service.save(hidden);
        AppCatalogItem first = service.save(item("first", "Y", 10));
        AppCatalogItem second = service.save(item("second", "Y", 10));
        assertThat(service.list(true)).extracting(AppCatalogItem::getAppId)
            .containsExactly(first.getAppId(), second.getAppId(), later.getAppId());
        assertThat(service.list(false)).extracting(AppCatalogItem::getAppName)
            .containsExactly("private-app", "first", "second", "later");
    }

    @Test void createAndUpdatePersistAllFieldsAndVisibility() throws IOException {
        AppCatalogItem request = item("test", "Y", 2);
        request.setReleaseYn("Y");
        request.setStoreUrl("https://play.google.com/store/apps/details?id=test");
        request.setIconDataUrl(png(16, 16));
        AppCatalogItem saved = service.save(request);
        assertThat(saved.getAppId()).isPositive();
        assertThat(saved.getIconDataUrl()).isEqualTo(request.getIconDataUrl());
        assertThat(saved.getReleaseYn()).isEqualTo("Y");
        assertThat(saved.getStoreUrl()).isEqualTo(request.getStoreUrl());
        saved.setAppName("수정한 이름");
        saved.setDescription("새 소개");
        saved.setIconDataUrl(null);
        saved.setStoreUrl(null);
        saved.setPrivacyUrl("");
        saved.setTermsUrl("");
        saved.setDisplayYn("N");
        saved.setReleaseYn("N");
        saved.setSortOrder(5);
        AppCatalogItem updated = service.save(saved);
        assertThat(updated).isEqualTo(saved);
        assertThat(service.list(true)).isEmpty();
        assertThat(service.list(false)).containsExactly(updated);
    }

    @Test void usesGeneratedIdAsSoleIdentityAllowsDuplicateNamesAndRejectsUnknownId() {
        AppCatalogItem first = service.save(item("same", "Y", 10));
        AppCatalogItem second = service.save(item("same", "N", 20));
        assertThat(first.getAppId()).isPositive();
        assertThat(second.getAppId()).isPositive().isNotEqualTo(first.getAppId());
        second.setAppName("renamed");
        service.save(second);
        assertThat(service.list(false)).extracting(AppCatalogItem::getAppName).containsExactly("same", "renamed");
        AppCatalogItem absent = item("absent", "N", 0);
        absent.setAppId(98765L);
        assertThatThrownBy(() -> service.save(absent)).isInstanceOf(NoSuchElementException.class);
    }

    @Test void temporaryFrontHttpAllowedOnlyForPolicyLinks() {
        AppCatalogItem request = item("legacy", "Y", 10);
        request.setPrivacyUrl("http://front.xodud1202.kro.kr/legacy/privacy");
        request.setTermsUrl("http://front.xodud1202.kro.kr/legacy/terms");
        AppCatalogItem saved = service.save(request);
        assertThat(saved.getPrivacyUrl()).isEqualTo(request.getPrivacyUrl());
        assertThat(saved.getTermsUrl()).isEqualTo(request.getTermsUrl());
        for (String url : new String[]{"http://other.example/privacy", "//front.xodud1202.kro.kr/privacy",
            "http://front.xodud1202.kro.kr.evil.example/privacy", "http://front.xodud1202.kro.kr:8080/privacy",
            "http://user@front.xodud1202.kro.kr/privacy"}) {
            saved.setPrivacyUrl(url);
            assertThatThrownBy(() -> service.save(saved)).isInstanceOf(IllegalArgumentException.class);
        }
        saved.setPrivacyUrl("http://front.xodud1202.kro.kr/legacy/privacy");
        saved.setStoreUrl("http://front.xodud1202.kro.kr/store");
        assertThatThrownBy(() -> service.save(saved)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(true)).hasSize(1);
    }

    @Test void rejectsUnsafeLinksAndInvalidMetadata() {
        AppCatalogItem invalid = item("bad", "Y", 10);
        invalid.setPrivacyUrl("javascript:alert(1)");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setPrivacyUrl("https://user@front.example/privacy");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setPrivacyUrl("https://front.example/privacy");
        invalid.setStoreUrl("http://front.example/store");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setStoreUrl(null);
        invalid.setDisplayYn("X");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setDisplayYn("N");
        invalid.setReleaseYn("X");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setReleaseYn("N");
        invalid.setSortOrder(-1);
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setSortOrder(0);
        invalid.setAppName("");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(false)).isEmpty();
    }

    @Test void publicLinksUseRegisteredDocsOnlyAndPreserveManualLinks() {
        AppCatalogItem blank = item("자동 URL", "Y", 0);
        blank.setPrivacyUrl(null);
        blank.setTermsUrl("");
        AppCatalogItem saved = service.save(blank);
        assertThat(saved.getPrivacyUrl()).isNull();
        assertThat(saved.getTermsUrl()).isNull();
        assertThat(service.list(true)).containsExactly(saved);
        // 기존 설치에서 이미 저장한 빈 문자열은 일괄 변경하지 않습니다.
        jdbc.update("UPDATE eshop.APP_CATALOG SET TERMS_URL = '' WHERE APP_ID = ?", saved.getAppId());
        assertThat(service.list(false).getFirst().getTermsUrl()).isEmpty();

        policyService.save(policy(saved.getAppId(), "PRIVACY", "<p>개인정보처리방침</p>"));
        AppCatalogItem listed = service.list(true).getFirst();
        assertThat(listed.getPrivacyUrl()).isEqualTo("https://front.xodud1202.kro.kr/privacy/" + saved.getAppId());
        assertThat(listed.getTermsUrl()).isEmpty();
        assertThat(service.list(false).getFirst().getPrivacyUrl()).isNull();

        saved.setPrivacyUrl("https://front.xodud1202.kro.kr/kkugit/privacy");
        service.save(saved);
        policyService.save(policy(saved.getAppId(), "TERMS", "<p>이용약관</p>"));
        listed = service.list(true).getFirst();
        assertThat(listed.getPrivacyUrl()).isEqualTo("https://front.xodud1202.kro.kr/kkugit/privacy");
        assertThat(listed.getTermsUrl()).isEqualTo("https://front.xodud1202.kro.kr/terms/" + saved.getAppId());
        assertThat(service.list(false).getFirst().getTermsUrl()).isNull();
    }

    @Test void policiesAreUpsertedByAppAndTypeAndHiddenAppCanExposeItsPolicies() {
        AppCatalogItem hidden = service.save(item("미출시 앱", "N", 1));
        AppCatalogItem another = service.save(item("다른 앱", "Y", 2));
        // 원문 줄바꿈·특수 문자를 HTML로 이관한 문서의 표시 내용과 순서를 보존합니다.
        String original = "<p>첫 줄<br><br>둘째 줄 &lt;문구&gt; &amp; 기호</p>";
        AppPolicyDocument privacy = policyService.save(policy(hidden.getAppId(), "PRIVACY", original));
        assertThat(privacy.getAppName()).isEqualTo("미출시 앱");
        assertThat(privacy.getContent()).isEqualTo(original);
        assertThat(org.jsoup.Jsoup.parseBodyFragment(privacy.getContent()).text()).isEqualTo("첫 줄 둘째 줄 <문구> & 기호");
        assertThat(privacy.getUpdatedAt()).isNotNull();
        assertThat(policyService.findPublic("privacy", hidden.getAppId())).isEqualTo(privacy);
        assertThat(policyService.findPublic("terms", hidden.getAppId())).isNull();
        assertThat(policyService.findPublic("anything", hidden.getAppId())).isNull();
        assertThat(policyService.findPublic("privacy", 0L)).isNull();

        policyService.save(policy(hidden.getAppId(), "TERMS", "<p>또 다른 문서</p>"));
        policyService.save(policy(another.getAppId(), "PRIVACY", "<p>다른 앱의 약관</p>"));
        assertThat(policyService.list(null)).hasSize(3);
        assertThat(policyService.list(hidden.getAppId())).hasSize(2);

        AppPolicyDocument modified = policyService.save(policy(hidden.getAppId(), "PRIVACY", "<p>새 문서</p>"));
        assertThat(modified.getContent()).isEqualTo("<p>새 문서</p>");
        assertThat(policyService.list(null)).hasSize(3);
        assertThat(policyService.findPublic("privacy", another.getAppId()).getContent()).isEqualTo("<p>다른 앱의 약관</p>");
        assertThat(service.list(true)).extracting(AppCatalogItem::getAppId).containsExactly(another.getAppId());
    }

    @Test void sanitizesHtmlOnWriteAndReadEvenForMigratedData() {
        AppCatalogItem app = service.save(item("html", "Y", 0));
        String original = "<h2>제목</h2><p style='display:none' onclick='alert(1)'>본문 <strong>강조</strong>"
            + "<a href='https://example.org/privacy'>공식 링크</a><a href='javascript:alert(2)'>위험한 링크</a>"
            + "<a href='mailto:example@example.org'>문의</a></p>"
            + "<img src='https://example.org/tracker'><iframe src='https://example.org/'></iframe>"
            + "<script>alert(3)</script>";
        AppPolicyDocument saved = policyService.save(policy(app.getAppId(), "PRIVACY", original));
        assertThat(saved.getContent()).contains("<h2>제목</h2>", "<strong>강조</strong>",
            "href=\"https://example.org/privacy\"", "href=\"mailto:example@example.org\"")
            .doesNotContain("style=", "onclick=", "javascript:", "<img", "<iframe", "<script");
        assertThat(jdbc.queryForObject("SELECT CONTENT FROM eshop.APP_POLICY WHERE APP_ID = ? AND DOCUMENT_TYPE = 'PRIVACY'",
            String.class, app.getAppId())).isEqualTo(saved.getContent());
        jdbc.update("UPDATE eshop.APP_POLICY SET CONTENT = ? WHERE APP_ID = ? AND DOCUMENT_TYPE = 'PRIVACY'",
            original, app.getAppId());
        assertThat(policyService.findPublic("privacy", app.getAppId()).getContent()).isEqualTo(saved.getContent());
        assertThat(policyService.list(app.getAppId()).getFirst().getContent()).isEqualTo(saved.getContent());
    }

    @Test void validatesDocumentIdentityTitleAndBody() {
        AppCatalogItem app = service.save(item("validation", "Y", 1));
        assertThatThrownBy(() -> policyService.save(policy(99999L, "PRIVACY", "<p>test</p>")))
            .isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> policyService.save(policy(app.getAppId(), "WRONG", "<p>test</p>")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policyService.save(policy(app.getAppId(), "PRIVACY", "  ")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policyService.save(policy(app.getAppId(), "PRIVACY", "<p><br></p><script>alert(1)</script>")))
            .isInstanceOf(IllegalArgumentException.class);
        AppPolicyDocument document = policy(app.getAppId(), "PRIVACY", "<p>test</p>");
        document.setTitle("가".repeat(201));
        assertThatThrownBy(() -> policyService.save(document)).isInstanceOf(IllegalArgumentException.class);
        assertThat(policyService.list(null)).isEmpty();
    }

    private static AppPolicyDocument policy(Long appId, String type, String body) {
        AppPolicyDocument document = new AppPolicyDocument();
        document.setAppId(appId);
        document.setDocumentType(type);
        document.setTitle(type);
        document.setContent(body);
        return document;
    }

    @Test void testingListIncludesUnreleasedPublicAppsWithSafeLinksAndOmitsHiddenOrUnlinked() {
        AppCatalogItem both = item("both", "Y", 20);
        both.setAndroidTestUrl("https://play.google.com/apps/testing/example");
        both.setWebTestUrl(" http://example.org/test ");
        both = service.save(both);
        assertThat(both.getWebTestUrl()).isEqualTo("http://example.org/test");
        AppCatalogItem only = item("only", "Y", 10);
        only.setAndroidTestUrl("https://example.org/test");
        only = service.save(only);
        AppCatalogItem hidden = item("hidden", "N", 0);
        hidden.setWebTestUrl("https://example.org/private-testing");
        service.save(hidden);
        service.save(item("unlinked", "Y", 0));
        assertThat(service.listTestApps()).extracting(it -> it.appName()).containsExactly("only", "both");
        assertThat(service.list(true)).allSatisfy(it -> {
            assertThat(it.getAndroidTestUrl()).isNull();
            assertThat(it.getWebTestUrl()).isNull();
        });
        both.setAndroidTestUrl("");
        both.setWebTestUrl(null);
        service.save(both);
        assertThat(service.listTestApps()).extracting(it -> it.appName()).containsExactly("only");
        final AppCatalogItem invalid = only;
        for (String bad : new String[]{"javascript:alert(1)", "//example.org", "https://user:pass@example.org/", "https://example.org/" + "a".repeat(1024)}) {
            invalid.setAndroidTestUrl(bad);
            assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        jdbc.update("UPDATE eshop.APP_CATALOG SET ANDROID_TEST_URL = ? WHERE APP_ID = ?", "javascript:alert(1)", only.getAppId());
        assertThat(service.listTestApps()).isEmpty();
    }

    @Test void rejectsInvalidImageTypesBytesDimensionsAndSize() throws IOException {
        AppCatalogItem invalid = item("icon", "Y", 1);
        for (String icon : new String[]{"data:image/svg+xml;base64,abcd", "data:image/png;base64,abcd",
            "data:image/png;base64,@@@@", png(513, 8),
            "data:image/png;base64," + Base64.getEncoder().encodeToString(new byte[256 * 1024 + 1])}) {
            invalid.setIconDataUrl(icon);
            assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(service.list(false)).isEmpty();
    }
}