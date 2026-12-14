package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.silverithm.vehicleplacementsystem.exception.ApprovalDocException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문서형 결재 본문 소독기 — 계약서 §1.4·§5 */
class ApprovalDocSanitizerTest {

    private static List<String> samples(String name) throws IOException {
        try (var in = ApprovalDocSanitizerTest.class.getResourceAsStream("/approval-doc/" + name)) {
            String all = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return Arrays.stream(all.split("\n=====\n")).filter(s -> !s.isBlank()).toList();
        }
    }

    private static String clean(String html) {
        return ApprovalDocSanitizer.sanitize(html);
    }

    private static byte[] pngBytes(int size) {
        byte[] b = new byte[size];
        new Random(7).nextBytes(b);
        byte[] magic = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R',
                0, 0, 0, 10, 0, 0, 0, 10};
        System.arraycopy(magic, 0, b, 0, magic.length);
        return b;
    }

    private static String imgTag(byte[] bytes) {
        return "<img src=\"data:image/png;base64," + Base64.getEncoder().encodeToString(bytes) + "\">";
    }

    @Test
    @DisplayName("XSS 9종 — 스크립트·on*·javascript:·expression·iframe·svg·url()·position이 하나도 남지 않는다")
    void xss샘플() throws IOException {
        List<String> xss = samples("xss.txt");
        assertThat(xss).hasSize(9);
        for (String sample : xss) {
            String out = clean(sample);
            String lower = out.toLowerCase();
            Document doc = Jsoup.parseBodyFragment(out);
            assertThat(doc.select("script, iframe, svg, math, object, embed, style, link, meta, form, a")).as(out).isEmpty();
            assertThat(lower).as(out).doesNotContain("javascript:").doesNotContain("expression")
                    .doesNotContain("url(").doesNotContain("position").doesNotContain("onerror")
                    .doesNotContain("onclick").doesNotContain("onload").doesNotContain("onmouseover");
            doc.getAllElements().forEach(e -> e.attributes().forEach(a ->
                    assertThat(a.getKey()).as(out).doesNotStartWith("on")));
        }
    }

    @Test
    @DisplayName("XSS — 정상 글은 남고 위험한 style 속성만 빠진다")
    void xss_정상부분은_남는다() {
        assertThat(clean("<p>정상 글</p><script>alert(1)</script><p>뒤</p>")).isEqualTo("<p>정상 글</p><p>뒤</p>");
        assertThat(clean("<p style=\"width:expression(alert(4));color:red\">식</p>"))
                .isEqualTo("<p style=\"color: red;\">식</p>");
        assertThat(clean("<div onmouseover=\"alert(8)\" style=\"color:#b91c1c;font-size:16pt;position:fixed;top:0\">큰 글</div>"))
                .isEqualTo("<div style=\"color: #b91c1c; font-size: 16pt;\">큰 글</div>");
        assertThat(clean("<p>&lt;script&gt;alert(9)&lt;/script&gt;</p>")).contains("&lt;script&gt;").doesNotContain("<script");
    }

    @Test
    @DisplayName("정상 HTML 5종 — 다시 소독해도 같고(왕복 동일), 표 구조·글자·병합이 그대로다")
    void 정상샘플_왕복() throws IOException {
        List<String> inputs = samples("rt_in.txt");
        assertThat(inputs).hasSizeGreaterThanOrEqualTo(5);
        for (String in : inputs) {
            String once = clean(in);
            assertThat(clean(once)).as("두 번 소독해도 같다").isEqualTo(once);

            Document a = Jsoup.parseBodyFragment(in);
            Document b = Jsoup.parseBodyFragment(once);
            assertThat(b.text()).isEqualTo(a.text());
            assertThat(b.select("table").size()).isEqualTo(a.select("table").size());
            assertThat(b.select("td").size()).isEqualTo(a.select("td").size());
            assertThat(b.select("th").size()).isEqualTo(a.select("th").size());
            assertThat(b.select("tr").size()).isEqualTo(a.select("tr").size());
            assertThat(b.select("[colspan]").size()).isEqualTo(a.select("[colspan]").size());
            assertThat(b.select("ul > li").size()).isEqualTo(a.select("ul > li").size());
        }
    }

    @Test
    @DisplayName("계약서 속성을 모두 쓴 정규형 HTML은 한 글자도 바뀌지 않고 그대로 나온다")
    void 정규형_그대로() {
        String canonical = "<table data-fit=\"page\" data-align=\"center\" data-protect=\"1\" style=\"width: 100%;\">"
                + "<colgroup><col style=\"width: 120px;\"><col style=\"min-width: 25px;\"></colgroup><tbody>"
                + "<tr data-rh=\"40\"><th colspan=\"2\" colwidth=\"120,200\" data-bt=\"thick\" data-br=\"none\" data-bb=\"thin\" data-bl=\"medium\" "
                + "data-bc=\"#112233\" data-va=\"middle\" style=\"background-color: rgb(254, 243, 199); text-align: center;\"><p data-indent=\"2\">머리</p></th></tr>"
                + "<tr><td rowspan=\"2\" data-field-key=\"meeting_name\"><p>값</p></td>"
                + "<td><p data-field-key=\"meeting_place\">장소</p></td></tr></tbody></table>"
                + "<div data-pagebreak=\"1\"></div>"
                + "<p>채울 칸 <span data-carev-field=\"select\" data-key=\"kind\" data-label=\"종류\" data-required=\"true\" "
                + "data-options=\"연차,반차\" data-value=\"연차\"></span> "
                + "<span data-carev-field=\"number\" data-key=\"total\" data-calc=\"sum:a\" data-sum-group=\"a\" data-value=\"10\"></span></p>"
                + "<ul><li data-indent=\"1\"><p>항목</p></li></ul><h2>제목</h2><hr><p><strong>굵게</strong><em>기울임</em><u>밑줄</u><s>취소</s><mark style=\"background-color: yellow;\">형광</mark><br>줄</p>";
        assertThat(clean(canonical)).isEqualTo(canonical);
    }

    @Test
    @DisplayName("정상 그림(png)은 통과하고 alt·data-w가 남는다")
    void 이미지_정상() {
        String out = clean("<p>" + imgTag(pngBytes(2000)).replace("<img ", "<img alt=\"서명\" data-w=\"300\" ") + "</p>");
        Document doc = Jsoup.parseBodyFragment(out);
        assertThat(doc.select("img")).hasSize(1);
        assertThat(doc.select("img").attr("alt")).isEqualTo("서명");
        assertThat(doc.select("img").attr("data-w")).isEqualTo("300");
        assertThat(doc.select("img").attr("src")).startsWith("data:image/png;base64,");
    }

    @Test
    @DisplayName("그림 — 글자 파일을 png로 속이거나 바깥 주소·다른 형식이면 그림을 뺀다")
    void 이미지_위조() {
        String fake = "<img src=\"data:image/png;base64," + Base64.getEncoder().encodeToString(
                "이건 그림이 아니에요 <script>alert(1)</script>".getBytes(StandardCharsets.UTF_8)) + "\">";
        assertThat(clean("<p>가" + fake + "나</p>")).isEqualTo("<p>가나</p>");
        assertThat(clean("<p><img src=\"https://evil.example/a.png\"></p>")).isEqualTo("<p></p>");
        assertThat(clean("<p><img src=\"data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=\"></p>")).isEqualTo("<p></p>");
        assertThat(clean("<p><img src=\"data:image/png;base64,@@@@\"></p>")).isEqualTo("<p></p>");
        assertThat(clean("<p><img src=\"javascript:alert(1)\"></p>")).isEqualTo("<p></p>");
    }

    @Test
    @DisplayName("그림 — 1장 800KB 초과·13장·합계 4MB 초과는 DOC_TOO_LARGE")
    void 이미지_한도() {
        assertThatThrownBy(() -> clean("<p>" + imgTag(pngBytes(800 * 1024 + 1)) + "</p>"))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_TOO_LARGE");
        // 딱 800KB는 통과
        assertThat(clean("<p>" + imgTag(pngBytes(800 * 1024)) + "</p>")).contains("<img");

        StringBuilder twelve = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            twelve.append(imgTag(pngBytes(100 + i)));
        }
        assertThat(Jsoup.parseBodyFragment(clean(twelve.toString())).select("img")).hasSize(12);
        assertThatThrownBy(() -> clean(twelve + imgTag(pngBytes(500))))
                .isInstanceOf(ApprovalDocException.class).hasMessageContaining("12장");

        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            big.append(imgTag(pngBytes(750 * 1024)));   // 합 4.4MB
        }
        assertThatThrownBy(() -> clean(big.toString()))
                .isInstanceOf(ApprovalDocException.class).hasMessageContaining("4MB");
    }

    @Test
    @DisplayName("표 안의 표는 풀어서 글자만 남긴다")
    void 표안의_표() {
        String out = clean("<table><tbody><tr><td><p>바깥</p><table><tbody><tr><td>안1</td><td>안2</td></tr></tbody></table></td></tr></tbody></table>");
        Document doc = Jsoup.parseBodyFragment(out);
        assertThat(doc.select("table")).hasSize(1);
        assertThat(doc.select("table table")).isEmpty();
        assertThat(doc.text()).contains("바깥").contains("안1 안2");
    }

    @Test
    @DisplayName("rowspan=99999·colspan=3;x 처럼 범위 밖이면 속성을 버린다")
    void 병합_범위() {
        String out = clean("<table><tbody><tr><td rowspan=\"99999\" colspan=\"3;x\">a</td></tr><tr><td colspan=\"20\" rowspan=\"20\">b</td></tr><tr><td colspan=\"21\">c</td></tr><tr><td colspan=\"0\">d</td></tr></tbody></table>");
        Document doc = Jsoup.parseBodyFragment(out);
        assertThat(doc.select("td").get(0).hasAttr("rowspan")).isFalse();
        assertThat(doc.select("td").get(0).hasAttr("colspan")).isFalse();
        assertThat(doc.select("td").get(1).attr("colspan")).isEqualTo("20");
        assertThat(doc.select("td").get(1).attr("rowspan")).isEqualTo("20");
        assertThat(doc.select("td").get(2).hasAttr("colspan")).isFalse();
        assertThat(doc.select("td").get(3).hasAttr("colspan")).isFalse();
    }

    private static String table(int rows, int cols) {
        StringBuilder sb = new StringBuilder("<table><tbody>");
        for (int r = 0; r < rows; r++) {
            sb.append("<tr>");
            for (int c = 0; c < cols; c++) {
                sb.append("<td><p>x</p></td>");
            }
            sb.append("</tr>");
        }
        return sb.append("</tbody></table>").toString();
    }

    @Test
    @DisplayName("구조 상한 — 칸 600개·줄 200개·열 20개·글자 20만자")
    void 구조_상한() {
        assertThat(clean(table(60, 10))).contains("<table");            // 600칸 딱 맞게
        assertThatThrownBy(() -> clean(table(61, 10))).isInstanceOf(ApprovalDocException.class)
                .extracting("code").isEqualTo("DOC_TOO_LARGE");          // 610칸
        assertThatThrownBy(() -> clean(table(201, 1))).isInstanceOf(ApprovalDocException.class)
                .hasMessageContaining("줄");
        assertThat(clean(table(1, 20))).contains("<table");
        assertThatThrownBy(() -> clean(table(1, 21))).isInstanceOf(ApprovalDocException.class)
                .hasMessageContaining("칸(세로)");
        assertThatThrownBy(() -> clean("<p>" + "가".repeat(200_001) + "</p>")).isInstanceOf(ApprovalDocException.class)
                .hasMessageContaining("글자");
        assertThat(clean("<p>" + "가".repeat(200_000) + "</p>")).startsWith("<p>");
    }

    @Test
    @DisplayName("HTML 전체 6MB 초과는 DOC_TOO_LARGE")
    void 전체_상한() {
        assertThatThrownBy(() -> clean("<p>" + "a".repeat(6 * 1024 * 1024) + "</p>"))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_TOO_LARGE");
    }

    @Test
    @DisplayName("채울 칸 속성 형식 위반은 그 속성만(종류가 틀리면 채울 칸 속성 전부) 버린다")
    void 채울칸_형식위반() {
        String bad = clean("<p><span data-carev-field=\"date\" data-key=\"Bad Key!\" data-label=\"" + "가".repeat(41)
                + "\" data-required=\"yes\" data-options=\"" + "a".repeat(501) + "\" data-value=\"" + "v".repeat(201)
                + "\" data-calc=\"avg:x\" data-sum-group=\"UPPER\"></span></p>");
        Document doc = Jsoup.parseBodyFragment(bad);
        var span = doc.selectFirst("span");
        assertThat(span.attributes().asList()).extracting(a -> a.getKey()).containsExactly("data-carev-field");

        String wrongType = clean("<p><span data-carev-field=\"script\" data-key=\"k\" data-value=\"1\">x</span></p>");
        assertThat(wrongType).isEqualTo("<p><span>x</span></p>");

        String good = clean("<p><span data-carev-field=\"text\" data-key=\"ok_1\" data-required=\"false\" data-value=\"" + "v".repeat(200) + "\"></span></p>");
        assertThat(good).contains("data-key=\"ok_1\"").contains("data-required=\"false\"");

        // 표 속성도 형식이 틀리면 버린다
        String cell = clean("<table><tbody><tr data-rh=\"5\"><td data-bt=\"dotted\" data-bc=\"red\" data-va=\"left\" data-field-key=\"A B\" colwidth=\"x\">a</td></tr></tbody></table>");
        assertThat(cell).isEqualTo("<table><tbody><tr><td>a</td></tr></tbody></table>");
        assertThat(clean("<p data-indent=\"9\">a</p><p data-indent=\"8\">b</p>")).isEqualTo("<p>a</p><p data-indent=\"8\">b</p>");
    }

    @Test
    @DisplayName("style — 허용 속성·값만 남고 url()·음수 margin·position·z-index는 그 속성이 빠진다")
    void style_규칙() {
        assertThat(clean("<p style=\"margin-left:-20px;text-indent:2em;line-height:1.5;font-weight:bold\">a</p>"))
                .isEqualTo("<p style=\"text-indent: 2em; line-height: 1.5; font-weight: bold;\">a</p>");
        assertThat(clean("<p style=\"background-color:url(x);color:red;z-index:5;float:left;position:absolute\">a</p>"))
                .isEqualTo("<p style=\"color: red;\">a</p>");
        assertThat(clean("<p style=\"color:re\\d\">a</p>")).isEqualTo("<p>a</p>");
        assertThat(clean("<p style=\"font-size:12pt;font-size:99999px\">a</p>")).isEqualTo("<p style=\"font-size: 12pt;\">a</p>");
    }

    @Test
    @DisplayName("글자 뽑기 — 머리칸(th) 제외, 칸 사이 공백, &nbsp; 공백, 채울 칸은 값 글자")
    void 글자_뽑기() {
        String html = clean("<table><tbody><tr><th>성명</th><td><p>홍길동</p></td></tr><tr><th>사유</th><td><p>병원&nbsp;방문</p>"
                + "<p><span data-carev-field=\"text\" data-key=\"k\" data-label=\"메모\" data-value=\"감기\">[메모]</span></p></td></tr></tbody></table><p>끝</p>");
        String text = ApprovalDocSanitizer.extractText(html);
        assertThat(text).isEqualTo("홍길동 병원 방문 감기 끝");
        assertThat(text).doesNotContain("성명").doesNotContain("사유").doesNotContain("<");
        assertThat(ApprovalDocSanitizer.extractText("")).isEmpty();
    }

    @Test
    @DisplayName("필수 칸 — 값이 비면 첫 라벨을 돌려주고 다 채웠으면 비어 있다")
    void 필수칸() {
        String html = clean("<p><span data-carev-field=\"text\" data-key=\"a\" data-label=\"성명\" data-required=\"true\" data-value=\"홍\"></span>"
                + "<span data-carev-field=\"date\" data-key=\"d\" data-label=\"날짜\" data-required=\"true\"></span>"
                + "<span data-carev-field=\"text\" data-key=\"o\" data-label=\"선택\" data-required=\"false\"></span></p>");
        assertThat(ApprovalDocSanitizer.firstEmptyRequiredLabel(html)).contains("날짜");
        assertThat(ApprovalDocSanitizer.firstEmptyRequiredLabel(html.replace("data-key=\"d\"", "data-key=\"d\" data-value=\"2026-12-14\"")))
                .isEmpty();
    }

    @Test
    @DisplayName("회의록 연동 — 키가 달린 칸만 채우고 머리칸 글자 매칭은 쓰지 않는다")
    void 회의록_키채우기() {
        String html = clean("<table><tbody><tr><th>회의명</th><td data-field-key=\"meeting_name\"><p></p></td></tr>"
                + "<tr><th>일시</th><td><p data-field-key=\"meeting_datetime\"></p></td></tr>"
                + "<tr><th>내용</th><td data-field-key=\"meeting_content\"><p></p></td></tr>"
                + "<tr><th>장소</th><td><p>그대로</p></td></tr></tbody></table>"
                + "<p><span data-carev-field=\"text\" data-key=\"meeting_place\" data-label=\"장소\"></span></p>");
        assertThat(ApprovalDocSanitizer.hasFieldKey(html)).isTrue();
        String filled = ApprovalDocSanitizer.fillFieldKeys(html, Map.of(
                "meeting_name", "12월 직원회의", "meeting_datetime", "2026-12-14 10:00",
                "meeting_content", "첫줄\n둘째줄 <b>x</b>", "meeting_place", "2층 회의실"));
        Document doc = Jsoup.parseBodyFragment(filled);
        assertThat(doc.select("td[data-field-key=meeting_name]").text()).isEqualTo("12월 직원회의");
        assertThat(doc.select("p[data-field-key=meeting_datetime]").text()).isEqualTo("2026-12-14 10:00");
        assertThat(doc.select("td[data-field-key=meeting_content] p")).hasSize(2);
        assertThat(doc.select("td[data-field-key=meeting_content]").text()).contains("둘째줄 <b>x</b>");
        assertThat(doc.select("b")).isEmpty();
        assertThat(doc.select("span[data-key=meeting_place]").attr("data-value")).isEqualTo("2층 회의실");
        assertThat(doc.text()).contains("그대로");
        assertThat(ApprovalDocSanitizer.hasFieldKey("<p>a</p>")).isFalse();
    }

    @Test
    @DisplayName("Gemini 리뷰 반영 — 음수 길이·큰 PNG 해상도·caption·마지막 선언·체크박스 값·line-height 백분율")
    void 리뷰_반영() {
        assertThat(clean("<p style=\"text-indent:-9999px;font-size:-5px\">a</p>")).isEqualTo("<p>a</p>");
        assertThat(clean("<p style=\"line-height:120%\">a</p>")).isEqualTo("<p style=\"line-height: 120%;\">a</p>");
        assertThat(clean("<p style=\"color:black;color:red\">a</p>")).isEqualTo("<p style=\"color: red;\">a</p>");
        assertThat(clean("<table><caption>설명</caption><tbody><tr><td>a</td></tr></tbody></table>"))
                .isEqualTo("<table><tbody><tr><td>a</td></tr></tbody></table>");

        byte[] bomb = pngBytes(2000);
        bomb[18] = 0x27; bomb[19] = 0x11;   // 가로 10001
        assertThat(clean("<p>" + imgTag(bomb) + "</p>")).isEqualTo("<p></p>");

        String box = "<p><span data-carev-field=\"checkbox\" data-key=\"c\" data-required=\"true\" data-value=\"%s\"></span></p>";
        assertThat(clean(String.format(box, "FALSE"))).doesNotContain("data-value");
        assertThat(ApprovalDocSanitizer.firstEmptyRequiredLabel(clean(String.format(box, "false")))).isPresent();
        assertThat(ApprovalDocSanitizer.firstEmptyRequiredLabel(clean(String.format(box, "true")))).isEmpty();

        // 안쪽 표는 깊어도 글자가 한 번씩만 남는다
        String nested = "<table><tbody><tr><td><table><tbody><tr><td>가<table><tbody><tr><td>나</td></tr></tbody></table></td></tr></tbody></table></td></tr></tbody></table>";
        String out = clean(nested);
        assertThat(org.jsoup.Jsoup.parseBodyFragment(out).text()).isEqualTo("가 나");
        assertThat(clean("<table><tbody><tr><td><table><tbody><tr><td>보임<textarea>새는 글</textarea></td></tr></tbody></table></td></tr></tbody></table>"))
                .doesNotContain("새는 글");
    }

    private static String dataUri(String mime, byte[] b) {
        return "<p><img src=\"data:image/" + mime + ";base64," + Base64.getEncoder().encodeToString(b) + "\"></p>";
    }

    @Test
    @DisplayName("JPEG·WebP도 해상도를 읽어 정상은 통과, 거대 해상도·읽을 수 없는 헤더는 그림을 뺀다")
    void jpeg_webp_해상도() {
        java.util.function.BiFunction<Integer, Integer, byte[]> jpeg = (w, h) -> new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0, 17, 8, (byte) (h >> 8), (byte) (int) h,
                (byte) (w >> 8), (byte) (int) w, 3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1, 0, 0};
        assertThat(clean(dataUri("jpeg", jpeg.apply(800, 600)))).contains("<img");
        assertThat(clean(dataUri("jpeg", jpeg.apply(20000, 100)))).isEqualTo("<p></p>");
        assertThat(clean(dataUri("jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 2, 0, 0, 0, 0, 0}))).isEqualTo("<p></p>");

        java.util.function.BiFunction<Integer, Integer, byte[]> webpX = (w, h) -> {
            byte[] b = new byte[40];
            System.arraycopy("RIFF".getBytes(), 0, b, 0, 4);
            System.arraycopy("WEBPVP8X".getBytes(), 0, b, 8, 8);
            b[24] = (byte) ((w - 1) & 0xFF); b[25] = (byte) (((w - 1) >> 8) & 0xFF); b[26] = (byte) (((w - 1) >> 16) & 0xFF);
            b[27] = (byte) ((h - 1) & 0xFF); b[28] = (byte) (((h - 1) >> 8) & 0xFF); b[29] = (byte) (((h - 1) >> 16) & 0xFF);
            return b;
        };
        assertThat(clean(dataUri("webp", webpX.apply(640, 480)))).contains("<img");
        assertThat(clean(dataUri("webp", webpX.apply(16000, 16000)))).isEqualTo("<p></p>");
        // 10000x10000 PNG는 픽셀 총량(2천5백만) 초과
        byte[] big = pngBytes(2000);
        big[18] = 0x27; big[19] = 0x10; big[22] = 0x27; big[23] = 0x10;
        assertThat(clean("<p>" + imgTag(big) + "</p>")).isEqualTo("<p></p>");
    }

    @Test
    @DisplayName("채울 칸 값만으로 글자 한도를 넘기면 DOC_TOO_LARGE")
    void 채울칸_값_글자한도() {
        String span = "<span data-carev-field=\"text\" data-value=\"" + "가".repeat(200) + "\"></span>";
        assertThatThrownBy(() -> clean("<p>" + span.repeat(1001) + "</p>")).isInstanceOf(ApprovalDocException.class);
    }

    @Test
    @DisplayName("긴 글(textarea) 채울 칸 — 줄바꿈 포함 값 보존, 5000자까지, 5001자면 값 속성만 빠지고, 필수·검색 글자에 걸린다")
    void 긴_글_칸() {
        String span = "<p><span data-carev-field=\"textarea\" data-key=\"memo\" data-label=\"상담 내용\" data-required=\"true\"%s></span></p>";
        String html = clean(String.format(span, " data-value=\"첫 줄\n둘째 줄 감기\""));
        assertThat(html).contains("data-carev-field=\"textarea\"").contains("data-value=\"첫 줄\n둘째 줄 감기\"");
        assertThat(clean(html)).isEqualTo(html);   // 정규형이 왕복해도 그대로
        assertThat(ApprovalDocSanitizer.extractText(html)).contains("둘째 줄 감기");
        assertThat(ApprovalDocSanitizer.firstEmptyRequiredLabel(html)).isEmpty();

        String max = "가".repeat(5000);
        assertThat(clean(String.format(span, " data-value=\"" + max + "\""))).contains("data-value=\"" + max + "\"");
        String over = clean(String.format(span, " data-value=\"" + max + "가\""));
        assertThat(over).contains("data-carev-field=\"textarea\"").doesNotContain("data-value");
        assertThat(ApprovalDocSanitizer.firstEmptyRequiredLabel(over)).contains("상담 내용");   // 값이 빠졌으니 필수 검사에 걸린다

        // 다른 종류는 그대로 200자까지
        String text201 = clean("<p><span data-carev-field=\"text\" data-key=\"t\" data-label=\"메모\" data-value=\""
                + "가".repeat(201) + "\"></span></p>");
        assertThat(text201).doesNotContain("data-value");
    }
}
