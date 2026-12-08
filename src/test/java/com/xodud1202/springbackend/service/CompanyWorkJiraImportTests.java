package com.xodud1202.springbackend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.xodud1202.springbackend.domain.admin.companywork.AdminCompanyWorkImportCompanyInfoVO;
import com.xodud1202.springbackend.domain.admin.companywork.AdminCompanyWorkImportPO;
import com.xodud1202.springbackend.domain.admin.companywork.AdminCompanyWorkImportJobSavePO;
import com.xodud1202.springbackend.mapper.CompanyWorkMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

// 회사 업무 가져오기의 신규 등록과 본문 갱신이 서로 다른 저장 경로만 호출하는지 모의 응답으로 검증합니다.
class CompanyWorkJiraImportTests {
	private final CompanyWorkMapper mapper = mock();
	private final DiningBrandsGroupJiraApiClient jira = mock();
	private final CompanyWorkService service = new CompanyWorkService(mapper, null, jira, null, null);
	private final AdminCompanyWorkImportPO request = new AdminCompanyWorkImportPO();
	private final ObjectNode issue = new ObjectMapper().createObjectNode();
	private static final String BASE = "https://jira.example.test/";
	private static final String TABLE = "<table><tbody><tr><th>표</th></tr></tbody></table>";

	@BeforeEach
	// 지원 회사의 프로젝트와 로그인 사용자의 요청을 준비하고 외부 Jira 호출을 고정된 이슈 응답으로 대체합니다.
	void setUp() {
		request.setWorkCompanySeq(1);
		request.setWorkCompanyProjectSeq(5);
		request.setWorkKey("TEST-7");
		request.setRegNo(3L);
		request.setUdtNo(3L);
		var company = new AdminCompanyWorkImportCompanyInfoVO();
		company.setWorkCompanySeq(1);
		company.setApiUrl(BASE);
		when(mapper.getAdminCompanyWorkImportCompanyInfo(1)).thenReturn(company);
		when(mapper.countAdminCompanyWorkProjectMatch(1, 5)).thenReturn(1);
		issue.put("key", "TEST-7");
		issue.putObject("fields").put("created", "2026-01-01T12:00:00+09:00");
		issue.putObject("renderedFields").put("description", TABLE);
		when(jira.getIssue(BASE, "TEST-7")).thenReturn(issue);
	}

	@Test
	// 신규 등록에 사용되는 실제 저장 파라미터의 본문이 표 HTML인지 확인합니다.
	void insertsTable() {
		service.importAdminCompanyWork(request);
		var saved = ArgumentCaptor.forClass(AdminCompanyWorkImportJobSavePO.class);
		verify(mapper).insertAdminCompanyWorkImportJob(saved.capture());
		assertThat(saved.getValue().getContent()).isEqualTo(TABLE);
		verify(mapper, never()).refreshCompanyWorkImportContent(anyLong(), any(), anyString());
	}

	@Test
	// 같은 키의 단건을 지정한 갱신 요청은 해당 업무의 본문만 바꾸고 첨부파일을 다시 받지 않습니다.
	void refreshesOnlyContent() {
		request.setRefreshContentOnly(true);
		when(mapper.findCompanyWorkSeqsByKey(1, 5, "TEST-7")).thenReturn(List.of(19L));
		issue.withObject("/fields").putArray("attachment").addObject().put("filename", "예시.txt").put("content", BASE);
		when(mapper.refreshCompanyWorkImportContent(eq(19L), eq(request), eq(TABLE))).thenReturn(1);
		assertThat(service.importAdminCompanyWork(request).getWorkSeq()).isEqualTo(19L);
		verify(mapper, never()).insertAdminCompanyWorkImportJob(any());
		verify(mapper, never()).insertAdminCompanyWorkImportFile(any());
		verify(jira, never()).downloadAttachment(anyString());
	}

	@Test
	// 일반 중복, 대상 누락 또는 다중 일치는 Jira 호출과 저장 전에 거절합니다.
	void rejectsAmbiguousOrMissingTarget() {
		when(mapper.findCompanyWorkSeqsByKey(1, 5, "TEST-7")).thenReturn(List.of(19L), List.of(), List.of(19L, 20L));
		assertThatIllegalArgumentException().isThrownBy(() -> service.importAdminCompanyWork(request)).withMessageContaining("이미 등록");
		request.setRefreshContentOnly(true);
		for (int i = 0; i < 2; i++) {
			assertThatIllegalArgumentException().isThrownBy(() -> service.importAdminCompanyWork(request)).withMessageContaining("한 건");
		}
		verifyNoInteractions(jira);
	}

	@Test
	// Jira 응답에 유효한 본문이 없으면 기존 본문을 빈 값으로 갱신하지 않습니다.
	void keepsContentWhenSourceIsEmpty() {
		request.setRefreshContentOnly(true);
		issue.remove("renderedFields");
		when(mapper.findCompanyWorkSeqsByKey(1, 5, "TEST-7")).thenReturn(List.of(19L));
		assertThatIllegalArgumentException().isThrownBy(() -> service.importAdminCompanyWork(request)).withMessageContaining("기존 본문을 유지");
		verify(mapper, never()).refreshCompanyWorkImportContent(anyLong(), any(), anyString());
	}
}
