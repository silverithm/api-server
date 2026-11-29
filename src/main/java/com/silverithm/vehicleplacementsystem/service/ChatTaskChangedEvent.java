package com.silverithm.vehicleplacementsystem.service;

/**
 * 채팅 업무가 채팅 밖(업무진행도)에서 바뀌었다 — 커밋 뒤에 {@link ChatService}가 TASK_UPDATED를 방송한다.
 * 이벤트로 이어 두어 ChatService ↔ ChatTaskService가 서로를 참조하지 않는다.
 */
public record ChatTaskChangedEvent(Long messageId) {
}
