package com.silverithm.vehicleplacementsystem.service;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalTemplate;
import com.silverithm.vehicleplacementsystem.exception.ApprovalDocException;

/**
 * 문서형(templateType='doc') 결재의 JSON 봉투 처리.
 *
 * 양식 formSchema = {"kind":"doc","v":1,"docHtml":…,"orientation":…,"protectHeaders":…}
 * 기안 formData   = {"__v":1,"__doc":"<소독된 HTML>"}
 *
 * 본문이 최대 약 6MB(data: 그림 포함)라 문자열 길이 제한을 넉넉히 잡은 전용 매퍼를 쓴다.
 */
public final class ApprovalDocSupport {

    public static final String TYPE_DOC = "doc";
    public static final String DOC_HEADER = "X-Carev-Doc";

    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxStringLength(64 * 1024 * 1024).build())
            .build());

    private ApprovalDocSupport() {
    }

    public static boolean isDocTemplate(ApprovalTemplate template) {
        return template != null && TYPE_DOC.equals(template.getTemplateType());
    }

    public static boolean isDocRequest(ApprovalRequest request) {
        return request != null && (isDocTemplate(request.getTemplate()) || request.isDocMode());
    }

    /** 요청 헤더 {@code X-Carev-Doc: 1} 이 있는 새 클라이언트인지 */
    public static boolean isDocClient(String headerValue) {
        return headerValue != null && headerValue.trim().equals("1");
    }

    /** 소독을 마친 기안 본문 */
    public record PreparedBody(String formData, String docText, String docHtml) {
    }

    /**
     * 문서형 기안 formData를 검사·소독한다.
     * @param submit true면 필수 칸 검사까지 한다(상신). 임시저장은 false.
     */
    public static PreparedBody prepareRequestBody(String formData, boolean submit) {
        if (formData == null || formData.isBlank()) {
            throw ApprovalDocException.badBody("문서 본문이 없어요");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(formData);
        } catch (Exception e) {
            throw ApprovalDocException.badBody("문서 본문 형식이 올바르지 않아요");
        }
        if (root == null || !root.isObject() || !root.has("__v") || !root.has("__doc")
                || !root.get("__doc").isTextual()) {
            throw ApprovalDocException.badBody("문서 본문 형식이 올바르지 않아요");
        }
        String html = ApprovalDocSanitizer.sanitize(root.get("__doc").asText());
        if (submit) {
            ApprovalDocSanitizer.firstEmptyRequiredLabel(html).ifPresent(label -> {
                throw new ApprovalDocException(400, "DOC_REQUIRED", "‘" + label + "’을 입력해 주세요");
            });
        }
        String orientation = root.has("__o") && root.get("__o").isTextual() ? root.get("__o").asText() : null;
        return new PreparedBody(wrapRequestBody(html, orientation), ApprovalDocSanitizer.extractText(html), html);
    }

    /** 문서형 요청 행의 form_data 에 두는 표식 — 본문은 approval_request_doc_bodies 에 있다 */
    public static final String BODY_MARKER = "{\"__v\":1,\"__body\":1}";

    public static String wrapRequestBody(String html) {
        return wrapRequestBody(html, null);
    }

    /** @param orientation portrait | landscape — 그 외는 버린다(가로 문서의 방향 유지용 __o) */
    public static String wrapRequestBody(String html, String orientation) {
        ObjectNode out = MAPPER.createObjectNode();
        out.put("__v", 1);
        out.put("__doc", html);
        if ("portrait".equals(orientation) || "landscape".equals(orientation)) {
            out.put("__o", orientation);
        }
        return out.toString();
    }

    /** 저장돼 있는 본문에서 소독된 HTML만 꺼낸다. 문서형이 아니거나 읽을 수 없으면 null */
    public static String readStoredHtml(String formData) {
        if (formData == null || formData.isBlank()) {
            return null;
        }
        try {
            JsonNode root = readStored(formData);
            return root != null && root.has("__doc") && root.get("__doc").isTextual()
                    ? root.get("__doc").asText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 문서형 양식의 formSchema를 검사·소독한다. 정리된 JSON 문자열을 돌려준다. */
    public static String prepareTemplateSchema(String formSchema) {
        if (formSchema == null || formSchema.isBlank()) {
            throw ApprovalDocException.badBody("문서형 양식의 본문이 없어요");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(formSchema);
        } catch (Exception e) {
            throw ApprovalDocException.badBody("문서형 양식 형식이 올바르지 않아요");
        }
        if (root == null || !root.isObject() || !root.has("docHtml") || !root.get("docHtml").isTextual()) {
            throw ApprovalDocException.badBody("문서형 양식 형식이 올바르지 않아요");
        }
        String orientation = "landscape".equals(root.path("orientation").asText("")) ? "landscape" : "portrait";
        boolean protect = !root.has("protectHeaders") || root.get("protectHeaders").asBoolean(true);

        ObjectNode out = MAPPER.createObjectNode();
        out.put("kind", "doc");
        out.put("v", 1);
        out.put("docHtml", ApprovalDocSanitizer.sanitize(root.get("docHtml").asText()));
        out.put("orientation", orientation);
        out.put("protectHeaders", protect);
        return out.toString();
    }

    /** 양식 formSchema에서 소독된 docHtml을 꺼낸다. 없으면 null */
    public static String readTemplateHtml(String formSchema) {
        if (formSchema == null || formSchema.isBlank()) {
            return null;
        }
        try {
            JsonNode root = readStored(formSchema);
            return root != null && root.has("docHtml") && root.get("docHtml").isTextual()
                    ? root.get("docHtml").asText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * DB에서 읽은 JSON 열 값을 파싱한다. 일부 DB(시험용 H2)는 JSON 열에 문자열을 넣으면 그 문자열을
     * 다시 JSON 문자열로 감싸 돌려주므로, 한 겹 더 벗겨 읽는다. (MySQL에서는 늘 한 번에 읽힌다)
     */
    private static JsonNode readStored(String stored) throws java.io.IOException {
        JsonNode root = MAPPER.readTree(stored);
        if (root != null && root.isTextual()) {
            root = MAPPER.readTree(root.asText());
        }
        return root;
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }
}
