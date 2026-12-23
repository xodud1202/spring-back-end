package com.xodud1202.springbackend.service;

import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.mapper.AppCatalogMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.*;
import org.springframework.dao.DuplicateKeyException;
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
            bean.setConfiguration(configuration);
            return bean.getObject();
        }

        @Bean AppCatalogMapper mapper(SqlSessionFactory factory) {
            return new SqlSessionTemplate(factory).getMapper(AppCatalogMapper.class);
        }

        @Bean AppCatalogService service(AppCatalogMapper mapper) {
            return new AppCatalogService(mapper);
        }
    }

    @BeforeEach void setup() {
        context = new AnnotationConfigApplicationContext(TestConfig.class);
        jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        jdbc.execute("CREATE SCHEMA eshop");
        jdbc.execute("""
            CREATE TABLE eshop.APP_CATALOG (
                APP_ID BIGINT AUTO_INCREMENT PRIMARY KEY, APP_CODE VARCHAR(50) NOT NULL UNIQUE,
                APP_NAME VARCHAR(100) NOT NULL, DESCRIPTION VARCHAR(500) NOT NULL,
                ICON_DATA_URL CLOB, PRIVACY_URL VARCHAR(1024) NOT NULL, TERMS_URL VARCHAR(1024) NOT NULL,
                STORE_URL VARCHAR(1024), DISPLAY_YN CHAR(1) NOT NULL, RELEASE_YN CHAR(1) DEFAULT 'N' NOT NULL, SORT_ORDER INT NOT NULL,
                REG_DT TIMESTAMP DEFAULT CURRENT_TIMESTAMP, UDT_DT TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """);
        service = context.getBean(AppCatalogService.class);
    }

    @AfterEach void close() {
        jdbc.execute("DROP ALL OBJECTS");
        context.close();
    }

    static AppCatalogItem item(String code, String visible, int sort) {
        AppCatalogItem item = new AppCatalogItem();
        item.setAppCode(code);
        item.setAppName("테스트 앱");
        item.setDescription("앱 소개");
        item.setPrivacyUrl("https://front.example/" + code + "/privacy");
        item.setTermsUrl("https://front.example/" + code + "/terms");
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
        assertThat(service.list(false)).extracting(AppCatalogItem::getAppCode)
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

    @Test void rejectsDuplicateCodeAndChangingExistingCode() {
        AppCatalogItem saved = service.save(item("unique", "Y", 10));
        assertThatThrownBy(() -> service.save(item("unique", "N", 20)))
            .isInstanceOf(DuplicateKeyException.class);
        saved.setAppCode("renamed");
        assertThatThrownBy(() -> service.save(saved)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(false)).extracting(AppCatalogItem::getAppCode).containsExactly("unique");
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

    @Test void rejectsUnsafeOrMissingVisibleLinksAndInvalidMetadata() {
        AppCatalogItem invalid = item("bad", "Y", 10);
        invalid.setPrivacyUrl("javascript:alert(1)");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setPrivacyUrl("https://user@front.example/privacy");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        invalid.setPrivacyUrl("");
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
        invalid.setAppCode("../bad");
        assertThatThrownBy(() -> service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(false)).isEmpty();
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