package com.xodud1202.springbackend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

// Jira가 표시용으로 제공한 본문이나 구조화된 원문을 업무 화면에 저장할 HTML로 변환합니다.
final class JiraDescriptionHtml {
	private static final Cleaner CLEANER = new Cleaner(Safelist.relaxed()
		.addTags("del", "ins", "s", "hr", "tfoot", "kbd")
		.addAttributes("th", "scope")
		.addAttributes("ol", "start"));

	// 인스턴스 상태 없이 이슈 본문 변환 함수만 제공합니다.
	private JiraDescriptionHtml() {}

	// 이슈 응답과 회사의 Jira 주소를 받아 안전한 HTML을 반환하고, 원문이 없으면 빈 문자열을 반환합니다.
	static String fromIssue(JsonNode issue, String baseUrl) {
		if (issue == null) {
			return "";
		}

		// Jira가 렌더링한 표와 서식을 우선 사용하고 상대 링크는 해당 Jira 주소를 기준으로 해석합니다.
		String rendered = issue.path("renderedFields").path("description").asText("");
		if (!rendered.isBlank()) {
			String html = cleanBody(Jsoup.parseBodyFragment(rendered, baseUrl));
			if (!html.isBlank()) {
				return html;
			}
		}

		// 표시용 본문이 없을 때는 원문 노드를 순회하며 일반 문자열도 태그로 해석되지 않게 삽입합니다.
		Document document = Document.createShell(baseUrl);
		JsonNode description = issue.path("fields").path("description");
		if (description.isTextual()) {
			Element paragraph = document.body().appendElement("p");
			String[] lines = description.textValue().split("\\R", -1);
			for (int i = 0; i < lines.length; i++) {
				if (i > 0) {
					paragraph.appendElement("br");
				}
				paragraph.appendText(lines[i]);
			}
		} else {
			appendNode(description, document.body());
		}
		return cleanBody(document);
	}

	// 허용한 서식과 주소만 남기고 화면에 표시할 내용이 있는 본문 조각을 직렬화합니다.
	private static String cleanBody(Document source) {
		Document clean = CLEANER.clean(source);
		clean.outputSettings().prettyPrint(false);
		Element body = clean.body();
		if (!body.hasText() && body.selectFirst("table, img[src], hr") == null) {
			return "";
		}

		// 태그 없는 표시용 본문도 HTML 문단으로 구분해 읽기 화면에서 이스케이프된 문자를 한 번만 해석합니다.
		return body.childrenSize() == 0 ? "<p>" + body.html() + "</p>" : body.html();
	}

	// 구조화된 원문의 자식 순서를 따라 표, 문단, 인라인 요소를 만들고 미지원 컨테이너의 내용도 보존합니다.
	private static void appendNode(JsonNode node, Element parent) {
		String type = node.path("type").asText("");
		JsonNode attrs = node.path("attrs");
		Element target = parent;
		switch (type) {
			// 텍스트에 부여된 강조나 링크는 허용한 요소만 중첩하고 실제 문자는 이스케이프합니다.
			case "text" -> {
				for (JsonNode mark : node.path("marks")) {
					target = switch (mark.path("type").asText("")) {
						case "strong", "em", "code" -> target.appendElement(mark.get("type").textValue());
						case "strike" -> target.appendElement("s");
						case "underline" -> target.appendElement("u");
						case "link" -> target.appendElement("a").attr("href", mark.path("attrs").path("href").asText(""));
						default -> target;
					};
				}
				target.appendText(node.path("text").asText(""));
			}
			case "mention" -> parent.appendText(attrs.path("text").asText(attrs.path("id").asText("")));
			case "emoji" -> parent.appendText(attrs.path("text").asText(attrs.path("shortName").asText("")));
			case "inlineCard", "blockCard" -> parent.appendText(attrs.path("url").asText(""));
			case "hardBreak" -> parent.appendElement("br");
			case "rule" -> parent.appendElement("hr");

			// 표의 행, 헤더, 데이터 셀과 병합 범위를 구별해 빈 셀도 원래 위치에 남깁니다.
			case "table" -> target = parent.appendElement("table").appendElement("tbody");
			case "tableRow" -> target = parent.appendElement("tr");
			case "tableHeader", "tableCell" -> {
				target = parent.appendElement("tableHeader".equals(type) ? "th" : "td");
				for (String span : new String[]{"rowspan", "colspan"}) {
					int value = attrs.path(span).asInt(1);
					if (value > 1) {
						target.attr(span, Integer.toString(value));
					}
				}
			}

			// 블록별 경계를 살려 셀 안에서도 목록과 문단, 코드, 줄바꿈을 구분해 표시합니다.
			case "paragraph" -> target = parent.appendElement("p");
			case "heading" -> target = parent.appendElement("h" + Math.clamp(attrs.path("level").asInt(1), 1, 6));
			case "blockquote" -> target = parent.appendElement("blockquote");
			case "codeBlock" -> target = parent.appendElement("pre").appendElement("code");
			case "bulletList" -> target = parent.appendElement("ul");
			case "orderedList" -> target = parent.appendElement("ol").attr("start", attrs.path("order").asText("1"));
			case "listItem" -> target = parent.appendElement("li");
			case "panel" -> target = parent.appendElement("div");
			default -> { }
		}
		for (JsonNode child : node.path("content")) {
			appendNode(child, target);
		}
	}
}
