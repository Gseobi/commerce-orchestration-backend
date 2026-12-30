package io.github.gseobi.commerce.orchestration.common.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    MERCHANT_NOT_FOUND(HttpStatus.NOT_FOUND, "MERCHANT_NOT_FOUND", "사업자를 찾을 수 없습니다."),
    STORE_NOT_FOUND(HttpStatus.NOT_FOUND, "STORE_NOT_FOUND", "스토어를 찾을 수 없습니다."),
    DUPLICATE_MERCHANT_CODE(HttpStatus.CONFLICT, "DUPLICATE_MERCHANT_CODE", "이미 사용 중인 사업자 코드입니다."),
    DUPLICATE_STORE_CODE(HttpStatus.CONFLICT, "DUPLICATE_STORE_CODE", "이미 사용 중인 스토어 코드입니다."),
    ORDER_HOURS_CONFLICT(HttpStatus.CONFLICT, "ORDER_HOURS_CONFLICT", "영업 정책을 다시 조회해 주세요."),
    ORDER_ACCEPTANCE_CLOSED(HttpStatus.CONFLICT, "ORDER_ACCEPTANCE_CLOSED", "현재 주문 접수 시간이 아닙니다."),
    ORDER_DAILY_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "ORDER_DAILY_LIMIT", "일일 주문 한도를 초과했습니다."),
    ORDER_CREATION_REQUEST_CONFLICT(HttpStatus.CONFLICT, "ORDER_CREATION_REQUEST_CONFLICT",
            "다른 주문 정보로 사용된 생성 요청 ID입니다."),
    STOCK_CHANGE_CONFLICT(HttpStatus.CONFLICT, "STOCK_CHANGE_CONFLICT", "현재 수량과 전표를 다시 확인하세요."),
    STOCK_BALANCE_NOT_FOUND(HttpStatus.NOT_FOUND, "STOCK_BALANCE_NOT_FOUND", "등록된 재고가 없습니다."),
    STOCK_THRESHOLD_NOT_FOUND(HttpStatus.NOT_FOUND, "STOCK_THRESHOLD_NOT_FOUND", "재고 임계치 설정 대상을 찾을 수 없습니다."),
    RECOVERY_POLICY_CONFLICT(HttpStatus.CONFLICT, "RECOVERY_POLICY_CONFLICT", "복구 정책을 다시 조회해 주세요."),
    PRODUCT_NAME_CONFLICT(HttpStatus.CONFLICT, "PRODUCT_NAME_CONFLICT", "상품을 다시 조회해 주세요."),
    SKU_OFFER_CONFLICT(HttpStatus.CONFLICT, "SKU_OFFER_CONFLICT", "판매 조건을 다시 조회해 주세요."),
    INSUFFICIENT_STOCK(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK", "가용 재고가 부족합니다."),
    INVALID_STOCK_RESERVATION(HttpStatus.CONFLICT, "INVALID_STOCK_RESERVATION", "재고 예약을 처리할 수 없습니다."),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "주문을 찾을 수 없습니다."),
    INVALID_ORDER_STATE(HttpStatus.BAD_REQUEST, "INVALID_ORDER_STATE", "현재 주문 상태에서는 요청을 처리할 수 없습니다."),
    PAYMENT_FAILED(HttpStatus.BAD_REQUEST, "PAYMENT_FAILED", "결제 처리에 실패했습니다."),
    SETTLEMENT_REQUEST_FAILED(HttpStatus.BAD_REQUEST, "SETTLEMENT_REQUEST_FAILED", "정산 요청 처리에 실패했습니다."),
    NOTIFICATION_REQUEST_FAILED(HttpStatus.BAD_REQUEST, "NOTIFICATION_REQUEST_FAILED", "알림 요청 처리에 실패했습니다."),
    NOTIFICATION_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "NOTIFICATION_EVENT_NOT_FOUND", "알림 이벤트를 찾을 수 없습니다."),
    OUTBOX_PUBLISH_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "OUTBOX_PUBLISH_FAILED", "Outbox publish에 실패했습니다."),
    OUTBOX_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "OUTBOX_EVENT_NOT_FOUND", "Outbox 이벤트를 찾을 수 없습니다."),
    WEBHOOK_REVIEW_CONFLICT(HttpStatus.CONFLICT, "WEBHOOK_REVIEW_CONFLICT", "확인 가능한 웹훅 내역이 없습니다."),
    TENANT_STOCK_SHORTAGE_REQUEUE_CONFLICT(HttpStatus.CONFLICT, "TENANT_STOCK_SHORTAGE_REQUEUE_CONFLICT",
            "재등록할 수 있는 재고 부족 이벤트가 없습니다."),
    TENANT_SETTLEMENT_REQUEUE_CONFLICT(HttpStatus.CONFLICT, "TENANT_SETTLEMENT_REQUEUE_CONFLICT",
            "재등록할 수 있는 정산 이벤트가 없습니다."),
    ADMIN_REPROCESS_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "ADMIN_REPROCESS_NOT_ALLOWED", "현재 상태에서는 재처리할 수 없습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다."),
    BAD_REQUEST(HttpStatus.BAD_REQUEST, "BAD_REQUEST", "잘못된 요청입니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "서버 내부 오류가 발생했습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    ErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus;
        this.code = code;
        this.message = message;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }
}
