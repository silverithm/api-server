-- 결재함 상태별 조회용. 온라인(쓰기 허용)으로만 만들고, 불가하면 락 대신 즉시 실패한다.
CREATE INDEX idx_approval_requests_company_status ON approval_requests (company_id, status)
    ALGORITHM = INPLACE LOCK = NONE;
