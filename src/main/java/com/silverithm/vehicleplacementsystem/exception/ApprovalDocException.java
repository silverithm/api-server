package com.silverithm.vehicleplacementsystem.exception;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 문서형 전자결재에서 클라이언트에 코드까지 돌려줘야 하는 오류.
 * 응답 본문은 {@code {"error": 메시지, "code": 코드, ...extra}} 꼴이다.
 */
public class ApprovalDocException extends RuntimeException {

    private final int status;
    private final String code;
    private final Map<String, Object> extra = new LinkedHashMap<>();

    public ApprovalDocException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public ApprovalDocException with(String key, Object value) {
        extra.put(key, value);
        return this;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Map<String, Object> body() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", getMessage());
        body.put("code", code);
        body.putAll(extra);
        return body;
    }

    public static ApprovalDocException disabled() {
        return new ApprovalDocException(403, "DOC_DISABLED", "문서형 양식은 아직 켜지지 않았어요");
    }

    public static ApprovalDocException clientTooOld() {
        return new ApprovalDocException(403, "DOC_CLIENT_TOO_OLD", "이 문서는 새 버전 앱이나 웹에서 볼 수 있어요");
    }

    public static ApprovalDocException tooLarge(String message) {
        return new ApprovalDocException(400, "DOC_TOO_LARGE", message);
    }

    public static ApprovalDocException badBody(String message) {
        return new ApprovalDocException(400, "DOC_BAD_BODY", message);
    }
}
