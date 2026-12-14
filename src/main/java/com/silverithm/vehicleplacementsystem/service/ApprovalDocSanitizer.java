package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.exception.ApprovalDocException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Tag;

/**
 * 문서형 결재 본문(HTML) 소독기 — 허용 태그·속성·style 값을 직접 정한 목록으로만 통과시킨다.
 *
 * 소독이 바꾼 내용이 있어도 오류로 막지 않고 조용히 정리한다(웹이 같은 규칙으로 이미 걸러서 보낸다).
 * 다만 크기·구조 상한과 이미지 한도를 넘으면 {@code DOC_TOO_LARGE}(400)로 거절한다.
 * 출력 style은 브라우저 직렬화 모양({@code "width: 100%;"})을 따라 왕복해도 그대로다.
 */
public final class ApprovalDocSanitizer {

    public static final int MAX_HTML_CHARS = 6 * 1024 * 1024;
    public static final int MAX_TEXT_CHARS = 200_000;
    public static final int MAX_CELLS = 600;
    public static final int MAX_ROWS = 200;
    public static final int MAX_COLS = 20;
    public static final int MAX_NODES = 200_000;
    public static final int MAX_IMAGES = 12;
    public static final int MAX_IMAGE_BYTES = 800 * 1024;
    public static final int MAX_IMAGE_TOTAL_BYTES = 4 * 1024 * 1024;

    private ApprovalDocSanitizer() {
    }

    private static final Set<String> ALLOWED_TAGS = Set.of(
            "p", "br", "strong", "b", "em", "i", "u", "s", "strike", "span", "ul", "ol", "li", "table", "thead",
            "tbody", "tr", "th", "td", "colgroup", "col", "hr", "h1", "h2", "h3", "mark", "blockquote", "div", "img");

    /** 태그째 내용까지 버린다 (나머지 모르는 태그는 껍데기만 벗기고 글자를 남긴다) */
    private static final Set<String> DROP_WITH_CONTENT = Set.of(
            "script", "style", "iframe", "object", "embed", "svg", "math", "noscript", "template", "head", "title",
            "link", "meta", "base", "applet", "frame", "frameset", "audio", "video", "canvas", "input", "textarea",
            "select", "option", "caption", "xmp", "plaintext", "noembed", "noframes");

    private static final Set<String> STYLE_PROPS = Set.of(
            "color", "background-color", "font-size", "text-align", "vertical-align", "height", "width", "min-width",
            "border-color", "border-width", "font-weight", "text-decoration", "line-height", "margin-left",
            "text-indent");

    private static final String COLOR_RE =
            "(?:#[0-9a-fA-F]{3,8}|rgba?\\(\\s*\\d{1,3}(?:\\.\\d+)?%?\\s*(?:,\\s*\\d{1,3}(?:\\.\\d+)?%?\\s*){2}(?:,\\s*\\d?\\.?\\d+\\s*)?\\)|[a-zA-Z]{3,20})";
    private static final String LEN_RE = "\\d{1,4}(?:\\.\\d{1,3})?(?:px|pt|em|rem|%)?";
    private static final Pattern COLOR = Pattern.compile("^" + COLOR_RE + "$");
    private static final Pattern COLORS = Pattern.compile("^" + COLOR_RE + "(?:\\s+" + COLOR_RE + "){0,3}$");
    private static final Pattern LENGTH = Pattern.compile("^" + LEN_RE + "$");
    private static final Pattern LENGTHS = Pattern.compile("^" + LEN_RE + "(?:\\s+" + LEN_RE + "){0,3}$");
    private static final Pattern WIDTH = Pattern.compile("^(?:auto|" + LEN_RE + ")$");
    private static final Pattern LINE_HEIGHT = Pattern.compile("^(?:normal|\\d{1,3}(?:\\.\\d{1,3})?(?:px|pt|em|rem|%)?)$");
    private static final Pattern FONT_WEIGHT = Pattern.compile("^(?:normal|bold|bolder|lighter|[1-9]00)$");
    private static final Pattern TEXT_ALIGN = Pattern.compile("^(?:left|right|center|justify|start|end)$");
    private static final Pattern V_ALIGN = Pattern.compile("^(?:top|middle|bottom|baseline)$");
    private static final Pattern TEXT_DECO = Pattern.compile("^(?:none|underline|line-through|underline line-through|line-through underline)$");

    private static final Pattern KEY = Pattern.compile("^[a-z0-9_]{1,40}$");
    private static final Pattern GROUP = Pattern.compile("^[a-z0-9_]{1,20}$");
    private static final Pattern COLWIDTH = Pattern.compile("^\\d{1,4}(?:,\\d{1,4}){0,19}$");
    private static final Pattern HEX_COLOR = Pattern.compile("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$");
    private static final Set<String> BORDER_KINDS = Set.of("none", "thin", "medium", "thick");
    /** 채울 칸 값 길이 상한 — 긴 글(textarea)만 길게 받는다 */
    private static final int MAX_FIELD_VALUE = 200;
    private static final int MAX_TEXTAREA_VALUE = 5000;
    private static final Set<String> FIELD_TYPES = Set.of("date", "number", "select", "checkbox", "text", "textarea");
    private static final String DATA_PNG = "data:image/png;base64,";
    private static final String DATA_JPEG = "data:image/jpeg;base64,";
    private static final String DATA_WEBP = "data:image/webp;base64,";

    private static final class Ctx {
        int cells;
        int rows;
        int images;
        long imageBytes;
        int textChars;
        int tableDepth;
        int nodes;
    }

    /** 소독한 HTML을 돌려준다. null·빈 문자열은 빈 문자열. */
    public static String sanitize(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        if (html.length() > MAX_HTML_CHARS) {
            throw ApprovalDocException.tooLarge("문서가 너무 커요. 사진을 줄이거나 내용을 나눠 주세요");
        }

        Document src = Jsoup.parseBodyFragment(html);
        Document out = Document.createShell("");
        out.outputSettings().prettyPrint(false);
        Ctx ctx = new Ctx();
        cleanChildren(src.body(), out.body(), ctx);

        if (ctx.textChars > MAX_TEXT_CHARS) {
            throw ApprovalDocException.tooLarge("글자가 너무 많아요 (" + MAX_TEXT_CHARS + "자까지)");
        }
        if (ctx.rows > MAX_ROWS) {
            throw ApprovalDocException.tooLarge("표 줄이 너무 많아요 (" + MAX_ROWS + "줄까지)");
        }
        if (ctx.cells > MAX_CELLS) {
            throw ApprovalDocException.tooLarge("표 칸이 너무 많아요 (" + MAX_CELLS + "칸까지)");
        }
        for (Element table : out.body().select("table")) {
            for (Element tr : table.select("> tbody > tr, > thead > tr, > tr")) {
                int cols = 0;
                for (Element cell : tr.children()) {
                    cols += parseIntOr(cell.attr("colspan"), 1);
                }
                if (cols > MAX_COLS) {
                    throw ApprovalDocException.tooLarge("표 칸(세로)이 너무 많아요 (" + MAX_COLS + "칸까지)");
                }
            }
        }

        String result = out.body().html();
        if (result.length() > MAX_HTML_CHARS) {
            throw ApprovalDocException.tooLarge("문서가 너무 커요. 사진을 줄이거나 내용을 나눠 주세요");
        }
        return result;
    }

    // ───────────────────────── 트리 걷기 ─────────────────────────

    private static void cleanChildren(Element from, Element to, Ctx ctx) {
        for (Node node : from.childNodes()) {
            if (node instanceof TextNode text) {
                String value = text.getWholeText();
                if (!value.isEmpty()) {
                    ctx.textChars += value.length();
                    to.appendChild(new TextNode(value));
                }
            } else if (node instanceof Element el) {
                cleanElement(el, to, ctx);
            }
            // 주석·CDATA 등은 버린다
        }
    }

    private static void cleanElement(Element el, Element to, Ctx ctx) {
        String name = el.normalName();

        if (DROP_WITH_CONTENT.contains(name)) {
            return;
        }
        if (!ALLOWED_TAGS.contains(name)) {
            cleanChildren(el, to, ctx);   // 껍데기만 벗긴다 (a, font, section 등)
            return;
        }

        if (name.equals("table") && ctx.tableDepth > 0) {
            flattenInnerTable(el, to, ctx);
            return;
        }

        if (name.equals("img")) {
            cleanImage(el, to, ctx);
            return;
        }

        if (++ctx.nodes > MAX_NODES) {
            throw ApprovalDocException.tooLarge("문서 구조가 너무 복잡해요");
        }
        Element copy = new Element(Tag.valueOf(name), "");
        copyAttributes(el, copy, name);
        ctx.textChars += copy.attr("data-value").length();
        if (ctx.textChars > MAX_TEXT_CHARS) {
            throw ApprovalDocException.tooLarge("글자가 너무 많아요 (" + MAX_TEXT_CHARS + "자까지)");
        }

        if (name.equals("td") || name.equals("th")) {
            ctx.cells++;
        } else if (name.equals("tr")) {
            ctx.rows++;
        }
        boolean isTable = name.equals("table");
        if (isTable) {
            ctx.tableDepth++;
        }
        cleanChildren(el, copy, ctx);
        if (isTable) {
            ctx.tableDepth--;
        }
        to.appendChild(copy);
    }

    /** 표 안의 표 — 풀어서 줄마다 글자만 남긴다 */
    private static void flattenInnerTable(Element table, Element to, Ctx ctx) {
        if (ctx.nodes + table.getAllElements().size() > MAX_NODES) {
            throw ApprovalDocException.tooLarge("문서 구조가 너무 복잡해요");
        }
        Element copy = table.clone();
        copy.select(String.join(",", DROP_WITH_CONTENT)).remove();   // 소독 대상 태그의 글자가 새지 않게
        for (Element tr : copy.select("tr")) {
            if (tr.closest("table") != copy) {
                continue;   // 더 안쪽 표의 줄은 바깥 칸 글자(cell.text())에 이미 한 번 들어 있다
            }
            List<String> cells = new ArrayList<>();
            for (Element cell : tr.children()) {
                String text = cell.text().trim();
                if (!text.isEmpty()) {
                    cells.add(text);
                }
            }
            if (cells.isEmpty()) {
                continue;
            }
            String line = String.join(" ", cells);
            ctx.textChars += line.length();
            if (ctx.textChars > MAX_TEXT_CHARS) {
                throw ApprovalDocException.tooLarge("글자가 너무 많아요 (" + MAX_TEXT_CHARS + "자까지)");
            }
            ctx.nodes++;
            Element p = new Element(Tag.valueOf("p"), "");
            p.appendChild(new TextNode(line));
            to.appendChild(p);
        }
    }

    private static void cleanImage(Element el, Element to, Ctx ctx) {
        String src = el.attr("src").trim();
        String prefix = null;
        String mime = null;
        if (src.startsWith(DATA_PNG)) {
            prefix = DATA_PNG;
            mime = "png";
        } else if (src.startsWith(DATA_JPEG)) {
            prefix = DATA_JPEG;
            mime = "jpeg";
        } else if (src.startsWith(DATA_WEBP)) {
            prefix = DATA_WEBP;
            mime = "webp";
        }
        if (prefix == null) {
            return;   // 바깥 주소·다른 형식은 그림 자체를 뺀다
        }

        String b64 = src.substring(prefix.length());
        // 800KB의 base64는 약 1.07M자 — 디코드하기 전에 상한을 본다
        if (b64.length() > MAX_IMAGE_BYTES / 3 * 4 + 16) {
            throw ApprovalDocException.tooLarge("사진 한 장은 800KB까지 넣을 수 있어요");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            return;
        }
        if (bytes.length > MAX_IMAGE_BYTES) {
            throw ApprovalDocException.tooLarge("사진 한 장은 800KB까지 넣을 수 있어요");
        }
        if (!magicMatches(mime, bytes)) {
            return;   // 글자 파일을 png로 속인 경우 등
        }

        ctx.images++;
        ctx.imageBytes += bytes.length;
        if (ctx.images > MAX_IMAGES) {
            throw ApprovalDocException.tooLarge("사진은 문서에 " + MAX_IMAGES + "장까지 넣을 수 있어요");
        }
        if (ctx.imageBytes > MAX_IMAGE_TOTAL_BYTES) {
            throw ApprovalDocException.tooLarge("사진 크기의 합은 4MB까지예요");
        }

        Element img = new Element(Tag.valueOf("img"), "");
        img.attr("src", prefix + Base64.getEncoder().encodeToString(bytes));
        String alt = el.attr("alt");
        if (!alt.isEmpty()) {
            img.attr("alt", alt.length() > 100 ? alt.substring(0, 100) : alt);
        }
        intInRange(el.attr("data-w"), 20, 1000).ifPresent(v -> img.attr("data-w", String.valueOf(v)));
        cleanStyle(el, img);
        to.appendChild(img);
    }

    private static final long MAX_IMAGE_PIXELS = 25_000_000L;

    private static boolean magicMatches(String mime, byte[] b) {
        long[] dim;
        switch (mime) {
            case "png" -> {
                if (b.length < 24 || (b[0] & 0xFF) != 0x89 || b[1] != 'P' || b[2] != 'N' || b[3] != 'G'
                        || b[4] != 0x0D || b[5] != 0x0A || b[6] != 0x1A || b[7] != 0x0A
                        || b[12] != 'I' || b[13] != 'H' || b[14] != 'D' || b[15] != 'R') {
                    return false;
                }
                dim = new long[]{be32(b, 16), be32(b, 20)};
            }
            case "jpeg" -> {
                if (b.length < 4 || (b[0] & 0xFF) != 0xFF || (b[1] & 0xFF) != 0xD8 || (b[2] & 0xFF) != 0xFF) {
                    return false;
                }
                dim = jpegSize(b);
            }
            case "webp" -> {
                if (b.length < 30 || b[0] != 'R' || b[1] != 'I' || b[2] != 'F' || b[3] != 'F'
                        || b[8] != 'W' || b[9] != 'E' || b[10] != 'B' || b[11] != 'P') {
                    return false;
                }
                dim = webpSize(b);
            }
            default -> {
                return false;
            }
        }
        // 작은 파일에 거대 해상도를 숨긴 그림 폭탄 차단 — 해상도를 못 읽는 그림도 받지 않는다
        return dim != null && dim[0] >= 1 && dim[1] >= 1 && dim[0] <= 10_000 && dim[1] <= 10_000
                && dim[0] * dim[1] <= MAX_IMAGE_PIXELS;
    }

    private static long be32(byte[] b, int o) {
        return ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    /** JPEG SOF 마커에서 {가로, 세로} */
    private static long[] jpegSize(byte[] b) {
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                return null;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                i += 2;
                continue;
            }
            int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            boolean sof = marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (sof) {
                long h = ((b[i + 5] & 0xFF) << 8) | (b[i + 6] & 0xFF);
                long w = ((b[i + 7] & 0xFF) << 8) | (b[i + 8] & 0xFF);
                return new long[]{w, h};
            }
            if (len < 2) {
                return null;
            }
            i += 2 + len;
        }
        return null;
    }

    /** WebP VP8 / VP8L / VP8X 헤더에서 {가로, 세로} */
    private static long[] webpSize(byte[] b) {
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'X') {
            long w = 1 + ((b[24] & 0xFF) | ((b[25] & 0xFF) << 8) | ((b[26] & 0xFF) << 16));
            long h = 1 + ((b[27] & 0xFF) | ((b[28] & 0xFF) << 8) | ((b[29] & 0xFF) << 16));
            return new long[]{w, h};
        }
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == 'L' && (b[20] & 0xFF) == 0x2F) {
            long bits = (b[21] & 0xFFL) | ((b[22] & 0xFFL) << 8) | ((b[23] & 0xFFL) << 16) | ((b[24] & 0xFFL) << 24);
            return new long[]{(bits & 0x3FFF) + 1, ((bits >> 14) & 0x3FFF) + 1};
        }
        if (b[12] == 'V' && b[13] == 'P' && b[14] == '8' && b[15] == ' ') {
            long w = ((b[26] & 0xFF) | ((b[27] & 0xFF) << 8)) & 0x3FFF;
            long h = ((b[28] & 0xFF) | ((b[29] & 0xFF) << 8)) & 0x3FFF;
            return new long[]{w, h};
        }
        return null;
    }

    // ───────────────────────── 속성 ─────────────────────────

    /** 원본 속성 순서를 그대로 지키며 하나씩 검사한다 — 정규형 HTML이 왕복해도 한 글자도 바뀌지 않게 */
    private static void copyAttributes(Element from, Element to, String name) {
        boolean field = name.equals("span") && FIELD_TYPES.contains(from.attr("data-carev-field"));
        for (org.jsoup.nodes.Attribute attr : from.attributes()) {
            String key = attr.getKey().toLowerCase(Locale.ROOT);
            String value = attr.getValue();
            if (key.equals("style")) {
                cleanStyle(from, to);
            } else if (acceptAttribute(name, key, value, field, from.attr("data-carev-field"))) {
                to.attr(key, value);
            }
        }
    }

    private static boolean acceptAttribute(String name, String key, String v, boolean field, String type) {
        switch (name) {
            case "td", "th" -> {
                return switch (key) {
                    case "colspan", "rowspan" -> intInRange(v, 1, 20).isPresent();
                    case "colwidth" -> COLWIDTH.matcher(v).matches();
                    case "data-bt", "data-br", "data-bb", "data-bl" -> BORDER_KINDS.contains(v);
                    case "data-bc" -> HEX_COLOR.matcher(v).matches();
                    case "data-va" -> v.equals("top") || v.equals("middle") || v.equals("bottom");
                    case "data-field-key" -> KEY.matcher(v).matches();
                    default -> false;
                };
            }
            case "tr" -> {
                return key.equals("data-rh") && intInRange(v, 16, 800).isPresent();
            }
            case "table" -> {
                return switch (key) {
                    case "data-fit" -> v.equals("page") || v.equals("content");
                    case "data-align" -> v.equals("left") || v.equals("center");
                    case "data-protect" -> v.equals("1");
                    default -> false;
                };
            }
            case "div" -> {
                return key.equals("data-pagebreak") && v.equals("1");
            }
            case "p" -> {
                return (key.equals("data-indent") && intInRange(v, 0, 8).isPresent())
                        || (key.equals("data-field-key") && KEY.matcher(v).matches());
            }
            case "li", "h1", "h2", "h3" -> {
                return key.equals("data-indent") && intInRange(v, 0, 8).isPresent();
            }
            case "span" -> {
                // 채울 칸 — 종류가 올바르지 않으면 채울 칸 속성을 전부 버려 평범한 span으로 만든다
                if (!field) {
                    return false;
                }
                return switch (key) {
                    case "data-carev-field" -> true;
                    case "data-key" -> KEY.matcher(v).matches();
                    case "data-label" -> !v.isEmpty() && v.length() <= 40;
                    case "data-required" -> v.equals("true") || v.equals("false");
                    case "data-options" -> !v.isEmpty() && v.length() <= 500;
                    case "data-value" -> !v.isEmpty()
                            && v.length() <= ("textarea".equals(type) ? MAX_TEXTAREA_VALUE : MAX_FIELD_VALUE)
                            && (!"checkbox".equals(type) || v.equals("true") || v.equals("false"));
                    case "data-calc" -> v.startsWith("sum:") && GROUP.matcher(v.substring(4)).matches();
                    case "data-sum-group" -> GROUP.matcher(v).matches();
                    default -> false;
                };
            }
            default -> {
                return false;
            }
        }
    }

    private static void cleanStyle(Element from, Element to) {
        String style = from.attr("style");
        if (style.isEmpty()) {
            return;
        }
        // 규칙은 위험 문자열이 한 글자라도 있으면 그 속성을 통째로 버린다
        StringBuilder kept = new StringBuilder();
        Map<String, String> seen = new LinkedHashMap<>();
        for (String decl : style.split(";")) {
            int i = decl.indexOf(':');
            if (i < 0) {
                continue;
            }
            String prop = decl.substring(0, i).trim().toLowerCase(Locale.ROOT);
            String value = decl.substring(i + 1).trim();
            if (!STYLE_PROPS.contains(prop) || value.isEmpty() || !styleValueOk(prop, value)) {
                continue;
            }
            seen.remove(prop);   // 같은 속성이 거듭 나오면 브라우저처럼 마지막 유효 선언이 이긴다
            seen.put(prop, value);
        }
        for (Map.Entry<String, String> e : seen.entrySet()) {
            if (kept.length() > 0) {
                kept.append(' ');
            }
            kept.append(e.getKey()).append(": ").append(e.getValue()).append(';');
        }
        if (kept.length() > 0) {
            to.attr("style", kept.toString());
        }
    }

    private static boolean styleValueOk(String prop, String value) {
        String lv = value.toLowerCase(Locale.ROOT);
        if (lv.contains("url(") || lv.contains("expression") || lv.contains("javascript")
                || lv.contains("position") || lv.contains("z-index") || lv.contains("\\")
                || lv.contains("/*") || lv.contains("@import")) {
            return false;
        }
        return switch (prop) {
            case "color", "background-color" -> COLOR.matcher(value).matches();
            case "border-color" -> COLORS.matcher(value).matches();
            case "font-size", "height", "min-width", "text-indent" -> LENGTH.matcher(value).matches();
            case "width" -> WIDTH.matcher(value).matches();
            case "border-width" -> LENGTHS.matcher(value).matches();
            case "margin-left" -> LENGTH.matcher(value).matches() && !value.startsWith("-");
            case "line-height" -> LINE_HEIGHT.matcher(value).matches();
            case "font-weight" -> FONT_WEIGHT.matcher(lv).matches();
            case "text-align" -> TEXT_ALIGN.matcher(lv).matches();
            case "vertical-align" -> V_ALIGN.matcher(lv).matches();
            case "text-decoration" -> TEXT_DECO.matcher(lv).matches();
            default -> false;
        };
    }

    private static Optional<Integer> intInRange(String raw, int min, int max) {
        if (raw == null || !raw.matches("\\d{1,6}")) {
            return Optional.empty();
        }
        int v = Integer.parseInt(raw);
        return v >= min && v <= max ? Optional.of(v) : Optional.empty();
    }

    private static int parseIntOr(String raw, int fallback) {
        try {
            return raw == null || raw.isEmpty() ? fallback : Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ───────────────────────── 글자·필수 칸·연동 ─────────────────────────

    private static final Set<String> BLOCK_TAGS = Set.of(
            "p", "li", "h1", "h2", "h3", "tr", "td", "th", "div", "blockquote", "br", "hr", "ul", "ol", "table");

    /**
     * 검색용 글자 — 머리칸(th)은 빼고, 칸·문단 사이를 공백으로 잇고, 채울 칸은 값 글자를 넣는다.
     * (이미 소독된 HTML을 넣는다)
     */
    public static String extractText(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return "";
        }
        Document doc = Jsoup.parseBodyFragment(sanitizedHtml);
        StringBuilder sb = new StringBuilder();
        collectText(doc.body(), sb);
        return sb.toString().replace(' ', ' ').replaceAll("\\s+", " ").trim();
    }

    private static void collectText(Node node, StringBuilder sb) {
        if (node instanceof TextNode text) {
            sb.append(text.getWholeText());
            return;
        }
        if (!(node instanceof Element el)) {
            return;
        }
        String name = el.normalName();
        if (name.equals("th") || name.equals("img")) {
            sb.append(' ');
            return;
        }
        if (name.equals("span") && el.hasAttr("data-carev-field")) {
            if (!"checkbox".equals(el.attr("data-carev-field"))) {
                sb.append(' ').append(el.attr("data-value")).append(' ');
            }
            return;
        }
        boolean block = BLOCK_TAGS.contains(name);
        if (block) {
            sb.append(' ');
        }
        for (Node child : el.childNodes()) {
            collectText(child, sb);
        }
        if (block) {
            sb.append(' ');
        }
    }

    /** 제출 때 필수 칸이 비어 있으면 그 라벨(없으면 키)을 돌려준다 */
    public static Optional<String> firstEmptyRequiredLabel(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return Optional.empty();
        }
        Document doc = Jsoup.parseBodyFragment(sanitizedHtml);
        for (Element span : doc.body().select("span[data-carev-field][data-required=true]")) {
            String value = span.attr("data-value").trim();
            boolean empty = value.isEmpty()
                    || ("checkbox".equals(span.attr("data-carev-field")) && !value.equals("true"));
            if (empty) {
                String label = span.attr("data-label");
                if (label.isBlank()) {
                    label = span.attr("data-key");
                }
                return Optional.of(label.isBlank() ? "필수 칸" : label);
            }
        }
        return Optional.empty();
    }

    /** 회의록 연동용 키가 양식 HTML에 하나라도 있는지 */
    public static boolean hasFieldKey(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return false;
        }
        return !Jsoup.parseBodyFragment(sanitizedHtml).body().select("[data-field-key]").isEmpty();
    }

    /**
     * 회의록 연동 — {@code data-field-key} 가 값 목록에 있는 칸(td/th/p)의 본문을 채우고,
     * 같은 키를 {@code data-key}로 가진 채울 칸(span)은 data-value를 채운다. 값은 줄마다 문단이 된다.
     * 머리칸 글자 매칭은 쓰지 않는다. 결과는 다시 소독해서 돌려준다.
     */
    public static String fillFieldKeys(String sanitizedHtml, Map<String, String> values) {
        Document doc = Jsoup.parseBodyFragment(sanitizedHtml == null ? "" : sanitizedHtml);
        doc.outputSettings().prettyPrint(false);
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            if (key == null || !KEY.matcher(key).matches()) {
                continue;
            }
            String value = entry.getValue() == null ? "" : entry.getValue();
            for (Element el : doc.body().select("[data-field-key=" + key + "]")) {
                if (el.normalName().equals("p")) {
                    el.empty();
                    el.appendText(value.replace("\r", "").replace("\n", " "));
                } else {
                    el.empty();
                    for (String line : value.replace("\r", "").split("\n", -1)) {
                        el.appendElement("p").appendText(line);
                    }
                }
            }
            for (Element span : doc.body().select("span[data-carev-field][data-key=" + key + "]")) {
                String flat = value.replace("\r", "").replace("\n", " ");
                span.attr("data-value", flat.length() > 200 ? flat.substring(0, 200) : flat);
            }
        }
        return sanitize(doc.body().html());
    }
}
