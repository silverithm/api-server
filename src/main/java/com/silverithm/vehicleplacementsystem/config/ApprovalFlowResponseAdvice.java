package com.silverithm.vehicleplacementsystem.config;

import com.silverithm.vehicleplacementsystem.dto.ApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalStepDTO;
import com.silverithm.vehicleplacementsystem.service.ApprovalFlowSupport;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 결재 응답 하향 — {@code X-Carev-Flow: 1} 헤더가 없는 옛 클라이언트에게는 새 결재 개념을 옛 모양으로 내린다.
 * 합의(AGREE)는 검토(REVIEWER)로, 병렬 묶음 번호는 뺀다. 새 개념이 없는 문서는 아무것도 바뀌지 않는다.
 */
@ControllerAdvice(basePackages = "com.silverithm.vehicleplacementsystem.controller")
public class ApprovalFlowResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (body == null || ApprovalFlowSupport.isFlowClient(request.getHeaders().getFirst(ApprovalFlowSupport.FLOW_HEADER))) {
            return body;
        }
        downgrade(body, 0);
        return body;
    }

    private static void downgrade(Object o, int depth) {
        if (o == null || depth > 4) {
            return;
        }
        if (o instanceof ApprovalRequestDTO r) {
            downgradeSteps(r.getApprovalLine());
        } else if (o instanceof ApprovalStepDTO s) {
            downgradeStep(s);
        } else if (o instanceof Map<?, ?> m) {
            for (Object v : m.values()) {
                downgrade(v, depth + 1);
            }
        } else if (o instanceof Iterable<?> c) {   // List·Set·Page 등
            for (Object v : c) {
                downgrade(v, depth + 1);
            }
        }
    }

    private static void downgradeSteps(List<ApprovalStepDTO> steps) {
        if (steps != null) {
            steps.forEach(ApprovalFlowResponseAdvice::downgradeStep);
        }
    }

    private static void downgradeStep(ApprovalStepDTO s) {
        if ("AGREE".equals(s.getRoleLabel())) {
            s.setRoleLabel("REVIEWER");
        }
        s.setParallelGroup(null);
        s.setDelegatedFromName(null);
        s.setProcessedByName(null);
    }
}
