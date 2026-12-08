package io.github.gseobi.commerce.orchestration.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.MerchantMembershipInvitations;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

class MerchantMembershipInvitationControllerTest {

    private final MerchantMembershipInvitations invitations = mock(MerchantMembershipInvitations.class);
    private final MerchantRequestAccessAdapter access = mock(MerchantRequestAccessAdapter.class);
    private final MerchantMembershipInvitationController controller =
            new MerchantMembershipInvitationController(access, invitations, new ObjectMapper());

    @ParameterizedTest
    @ValueSource(strings = {
            "", "null", "[\"fake\"]", "{}", "{\"token\":null}", "{\"token\":1}", "{\"token\":true}",
            "{\"token\":{\"value\":\"fake\"}}", "{\"token\":\"fake\",\"actorId\":\"spoof\"}",
            "{\"token\":\"fake\",\"role\":\"OPERATOR\"}", "{\"token\":\"fake\",\"token\":\"other\"}",
            "{\"token\":\"fake\"} {\"token\":\"other\"}", "{\"token\":\"fake\""
    })
    void rejectsNonExactJsonWithoutPassingInputToTheService(String body) {
        assertRejected(request(body));
    }

    @Test
    void boundsBodyAndRejectsQueryStringAndWrongContentType() {
        assertRejected(request("{\"token\":\"" + "x".repeat(1024) + "\"}"));

        var query = request("{\"token\":\"fake\"}");
        query.setQueryString("actorId=spoof");
        assertRejected(query);

        var wrongType = request("{\"token\":\"fake\"}");
        wrongType.setContentType("text/plain");
        assertRejected(wrongType);
    }

    @Test
    void acceptsStringUsingOnlyTrustedActorWithoutPriorMembership() {
        when(access.trustedActorId()).thenReturn("verified-actor");
        when(invitations.accept(7, "verified-actor", "fixture-token")).thenReturn(true);
        var request = request("{\"token\":\"fixture-token\"}");
        request.setContentType("application/json;charset=UTF-8");
        request.addHeader("X-Actor-Id", "spoof");

        var response = controller.accept(7, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getBody()).isNull();
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        verify(invitations).accept(7, "verified-actor", "fixture-token");
    }

    private void assertRejected(MockHttpServletRequest request) {
        assertThatThrownBy(() -> controller.accept(7, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verifyNoInteractions(access, invitations);
    }

    private static MockHttpServletRequest request(String body) {
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }
}
