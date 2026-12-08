package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.gseobi.commerce.orchestration.common.api.ApiResponse;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@ConditionalOnProperty(name = "app.security.mode", havingValue = "oidc")
class MerchantMembershipInvitationController {

    static final String ACCEPT_PATH = "/api/merchants/{merchantId}/membership-invitations/accept";
    private static final int MAX_BODY_BYTES = 1024;

    private final MerchantRequestAccessAdapter access;
    private final MerchantMembershipInvitations invitations;
    private final ObjectReader requestReader;

    MerchantMembershipInvitationController(MerchantRequestAccessAdapter access,
            MerchantMembershipInvitations invitations, ObjectMapper objectMapper) {
        this.access = access;
        this.invitations = invitations;
        this.requestReader = objectMapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @PostMapping(ACCEPT_PATH)
    ResponseEntity<Void> accept(@PathVariable long merchantId, HttpServletRequest request) {
        if (merchantId <= 0 || request.getQueryString() != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        String token = readToken(request);
        if (!invitations.accept(merchantId, access.trustedActorId(), token)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private String readToken(HttpServletRequest request) {
        try {
            String contentType = request.getContentType();
            if (contentType == null
                    || !MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(contentType))) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            JsonNode input = requestReader.readValue(body);
            if (input == null || !input.isObject() || input.size() != 1 || !input.path("token").isTextual()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            return input.path("token").textValue();
        } catch (IOException | IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidPath() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(ErrorCode.BAD_REQUEST.getCode(), ErrorCode.BAD_REQUEST.getMessage()));
    }
}
