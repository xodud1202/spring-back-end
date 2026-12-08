package com.xodud1202.springbackend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// 외부 서비스 없이 Jira 본문의 저장 결과를 다시 파싱해 실제 표 구조와 안전한 서식을 검증합니다.
class JiraDescriptionHtmlTests {
	private final ObjectMapper json = new ObjectMapper();
	private static final String BASE = "https://jira.example.test/rest/api/3/issue/";

	@Test
	// 표시용 HTML이 우선하며 셀 병합과 링크는 남고 허용하지 않은 요소와 속성은 제거되는지 확인합니다.
	void keepsRenderedTable() {
		ObjectNode issue = json.createObjectNode();
		issue.putObject("fields").put("description", "원문");
		issue.putObject("renderedFields").put("description", """
			<table><tr><th colspan="2" onclick="ignored">항목</th></tr>
			<tr><td rowspan="2"><a href="/browse/TEST-1">링크</a></td><td></td></tr><tr><td>끝</td></tr></table>
			<script>ignored</script><a href="javascript:void(0)">문자</a>
			""");

		// 문자열 비교 대신 브라우저가 해석할 행·셀·병합과 주소를 검사합니다.
		Element body = Jsoup.parseBodyFragment(JiraDescriptionHtml.fromIssue(issue, BASE)).body();
		assertThat(body.select("table tr")).hasSize(3);
		assertThat(body.select("th[colspan=2],td[rowspan=2]")).hasSize(2);
		assertThat(body.select("td:empty")).hasSize(1);
		assertThat(body.select("script,[onclick]")).isEmpty();
		assertThat(body.select("a[href]").eachAttr("href")).containsExactly("https://jira.example.test/browse/TEST-1");
		assertThat(body.text()).doesNotContain("원문");
	}

	@Test
	// 표시용 HTML이 없는 응답에서도 구조화된 표의 병합 셀, 줄바꿈, 태그처럼 보이는 문자를 보존합니다.
	void fallsBackToStructuredTable() throws Exception {
		var issue = json.readTree("""
			{"fields":{"description":{"type":"doc","content":[{"type":"table","content":[
			{"type":"tableRow","content":[{"type":"tableHeader","attrs":{"colspan":2},"content":[
			{"type":"paragraph","content":[{"type":"text","text":"제목"}]}]}]},
			{"type":"tableRow","content":[{"type":"tableCell"},{"type":"tableCell","content":[{"type":"paragraph","content":[
			{"type":"mention","attrs":{"text":"담당자"}},{"type":"hardBreak"},{"type":"text","text":"<b>예시</b>"}]}]}]}]}]}}}
			""");
		Element body = Jsoup.parseBodyFragment(JiraDescriptionHtml.fromIssue(issue, BASE)).body();
		assertThat(body.select("table tr")).hasSize(2);
		assertThat(body.select("th[colspan=2]").text()).isEqualTo("제목");
		assertThat(body.select("td")).hasSize(2);
		assertThat(body.select("td br")).hasSize(1);
		assertThat(body.select("td b")).isEmpty();
		assertThat(body.select("td").text()).contains("담당자", "<b>예시</b>");
	}

	@Test
	// 본문이 없으면 빈 값을, 일반 문자열이면 줄바꿈과 특수문자를 보존한 HTML을 반환하는지 확인합니다.
	void handlesMissingAndPlainText() {
		ObjectNode issue = json.createObjectNode();
		assertThat(JiraDescriptionHtml.fromIssue(issue, BASE)).isEmpty();
		issue.putObject("fields").put("description", "첫 줄\n<표> & 끝");
		assertThat(JiraDescriptionHtml.fromIssue(issue, BASE)).isEqualTo("<p>첫 줄<br>&lt;표&gt; &amp; 끝</p>");

		// 렌더링된 응답이 태그 없이 문자 참조만 포함해도 화면에 실제 기호가 표시되어야 합니다.
		issue.putObject("renderedFields").put("description", "항목 A &amp; B");
		assertThat(JiraDescriptionHtml.fromIssue(issue, BASE)).isEqualTo("<p>항목 A &amp; B</p>");
	}
}
