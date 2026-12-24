package com.xodud1202.springbackend.controller.bo;

import com.xodud1202.springbackend.config.SecurityConfig;
import com.xodud1202.springbackend.config.properties.JwtProperties;
import com.xodud1202.springbackend.controller.resume.ResumeAppCatalogController;
import com.xodud1202.springbackend.domain.appcatalog.AppCatalogItem;
import com.xodud1202.springbackend.domain.appcatalog.AppPolicyDocument;
import com.xodud1202.springbackend.entity.UserBaseEntity;
import com.xodud1202.springbackend.security.JwtTokenProvider;
import com.xodud1202.springbackend.security.SignedLoginTokenService;
import com.xodud1202.springbackend.service.AppCatalogService;
import com.xodud1202.springbackend.service.AppPolicyService;
import com.xodud1202.springbackend.service.CustomUserDetailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(properties = "spring.config.location=optional:classpath:/app-catalog-isolated.properties")
@ContextConfiguration(classes = {AdminAppCatalogController.class, ResumeAppCatalogController.class, SecurityConfig.class})
@Import(SecurityConfig.class)
class AdminAppCatalogControllerTests {
    @Autowired private MockMvc mvc;
    @MockBean private AppCatalogService service;
    @MockBean private AppPolicyService policyService;
    @MockBean private JwtTokenProvider tokenProvider;
    @MockBean private CustomUserDetailService userDetailsService;

    private UserBaseEntity admin;
    private JwtTokenProvider realTokens;
    private SignedLoginTokenService otherTokens;
    private String accessToken;

    @BeforeEach void setup() {
        // 실제 JWT 파서를 사용하는 테스트 전용 설정이며 운영 키 및 계정에 접근하지 않습니다.
        JwtProperties testProperties = new JwtProperties("app-catalog-test-signing-key-0123456789-only-test",
            Duration.ofMinutes(10), Duration.ofHours(1), false);
        admin = new UserBaseEntity();
        admin.setUsrNo(1L);
        admin.setLoginId("test-admin");
        admin.setPwd("unused");
        when(userDetailsService.loadUserByUsername("test-admin")).thenReturn(admin);
        realTokens = new JwtTokenProvider(userDetailsService, testProperties);
        otherTokens = new SignedLoginTokenService(testProperties);
        when(tokenProvider.validateToken(anyString())).thenAnswer(inv -> realTokens.validateToken(inv.getArgument(0)));
        when(tokenProvider.isAccessToken(anyString())).thenAnswer(inv -> realTokens.isAccessToken(inv.getArgument(0)));
        when(tokenProvider.getUsernameFromJWT(anyString())).thenAnswer(inv -> realTokens.getUsernameFromJWT(inv.getArgument(0)));
        accessToken = realTokens.generateAccessToken(new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));
    }

    @Test void anonymousPublicReadAllowedButAdminReadAndWriteForbidden() throws Exception {
        when(service.list(true)).thenReturn(List.of());
        mvc.perform(get("/api/resume/app-catalog/list"))
            .andExpect(status().isOk()).andExpect(content().json("[]"))
            .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/admin/app/list")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/app/save").contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/app/policy/list")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/app/policy/save").contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        verify(service).list(true);
        verifyNoMoreInteractions(service);
        verifyNoInteractions(policyService);
    }

    @Test void anonymousTestingListUsesSeparatePublicEndpoint() throws Exception {
        when(service.listTestApps()).thenReturn(List.of(new com.xodud1202.springbackend.domain.appcatalog.AppCatalogTestItem(
            1L, "Test app", "Description", null, "https://example.org/android", "https://example.org/web", 0)));
        mvc.perform(get("/api/resume/app-catalog/test/list"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$[0].androidTestUrl").value("https://example.org/android"))
            .andExpect(jsonPath("$[0].webTestUrl").value("https://example.org/web"))
            .andExpect(jsonPath("$[0].privacyUrl").doesNotExist());
    }

    @Test void authenticatedAdminCanReadAndSave() throws Exception {
        AppCatalogItem item = new AppCatalogItem();
        item.setAppId(1L);
        item.setAppName("test");
        item.setDisplayYn("N");
        item.setReleaseYn("N");
        when(service.list(false)).thenReturn(List.of(item));
        when(service.save(any())).thenReturn(item);
        mvc.perform(get("/api/admin/app/list").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].appName").value("test"))
            .andExpect(jsonPath("$[0].appCode").doesNotExist());
        mvc.perform(post("/api/admin/app/save").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{\"appName\":\"test\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.appId").value(1))
            .andExpect(jsonPath("$.displayYn").value("N"))
            .andExpect(jsonPath("$.releaseYn").value("N"))
            .andExpect(jsonPath("$.appCode").doesNotExist());
        verify(service).list(false);
        verify(service).save(any());
    }

    @Test void rejectsNonBoAccessTokensEvenWithExistingSessionAuthentication() throws Exception {
        // SHOP/WORK/SNIPPET은 같은 서명 키라도 BO ACCESS 토큰이 아닙니다.
        for (String token : List.of(realTokens.generateRefreshToken("test-admin"),
                otherTokens.generateShopAuthToken(1L), otherTokens.generateWorkAuthToken(1L),
                otherTokens.generateSnippetAuthToken(1L), "a".repeat(43), "invalid-token")) {
            mvc.perform(post("/api/admin/app/save").with(user(admin)).header("Authorization", "Bearer " + token)
                    .contentType("application/json").content("{}")).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/app/policy/save").with(user(admin)).header("Authorization", "Bearer " + token)
                    .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/admin/app/list").with(user(admin))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/app/policy/list").with(user(admin))).andExpect(status().isForbidden());
        verifyNoInteractions(service, policyService);
    }

    @Test void adminCanListFilterAndUpsertPolicyAndAnonymousCanReadPublicDocument() throws Exception {
        AppPolicyDocument doc = new AppPolicyDocument();
        doc.setAppId(1L);
        doc.setAppName("test");
        doc.setDocumentType("PRIVACY");
        doc.setTitle("개인정보처리방침");
        doc.setContent("<p>test document</p>");
        when(policyService.list(null)).thenReturn(List.of(doc));
        when(policyService.list(1L)).thenReturn(List.of(doc));
        when(policyService.save(any())).thenReturn(doc);
        when(policyService.findPublic("privacy", 1L)).thenReturn(doc);
        mvc.perform(get("/api/admin/app/policy/list").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].documentType").value("PRIVACY"))
            .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/admin/app/policy/list").param("appId", "1").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].appId").value(1));
        mvc.perform(post("/api/admin/app/policy/save").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{\"appId\":1,\"documentType\":\"PRIVACY\",\"title\":\"test\",\"content\":\"<p>body</p>\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content").value("<p>test document</p>"))
            .andExpect(jsonPath("$.contentFormat").doesNotExist());
        mvc.perform(get("/api/resume/app/policy/privacy/1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content").value("<p>test document</p>"))
            .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/resume/app/policy/terms/1"))
            .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"));
        verify(policyService).list(null);
        verify(policyService).list(1L);
        verify(policyService).save(argThat(request -> request.getAppId() == 1L
            && "PRIVACY".equals(request.getDocumentType()) && "<p>body</p>".equals(request.getContent())));
    }

    @Test void policySaveReturnsFriendlyValidationAndNotFoundResponses() throws Exception {
        when(policyService.save(any())).thenThrow(new IllegalArgumentException("invalid policy"))
            .thenThrow(new NoSuchElementException("unknown app"));
        mvc.perform(post("/api/admin/app/policy/save").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("invalid policy"));
        mvc.perform(post("/api/admin/app/policy/save").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{}"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("unknown app"));
        when(policyService.list(-1L)).thenThrow(new IllegalArgumentException("invalid appId"));
        mvc.perform(get("/api/admin/app/policy/list").param("appId", "-1").header("Authorization", "Bearer " + accessToken))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("invalid appId"));
    }

    @Test void saveReturnsFriendlyValidationAndNotFoundResponses() throws Exception {
        when(service.save(any())).thenThrow(new IllegalArgumentException("invalid"))
            .thenThrow(new NoSuchElementException("not found"));
        mvc.perform(post("/api/admin/app/save").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("invalid"));
        mvc.perform(post("/api/admin/app/save").header("Authorization", "Bearer " + accessToken)
                .contentType("application/json").content("{}"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").exists())
            .andExpect(jsonPath("$.error").doesNotExist());
    }
}