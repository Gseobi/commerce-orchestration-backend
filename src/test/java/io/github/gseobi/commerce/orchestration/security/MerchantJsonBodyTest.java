package io.github.gseobi.commerce.orchestration.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class MerchantJsonBodyTest {
    @Test
    void enforcesActualBytesEvenWithoutContentLength() {
        var request = new MockHttpServletRequest() {
            @Override public long getContentLengthLong() { return -1; }
        };
        var mapper = new ObjectMapper();
        request.setContentType("application/json");
        request.setContent(("{}" + " ".repeat(1022)).getBytes(StandardCharsets.UTF_8));
        assertThat(MerchantJsonBody.read(request, mapper).isObject()).isTrue();
        for (String input : java.util.List.of("{}" + " ".repeat(1023), "[]", "null", "{} {}", "{\"a\":1,\"a\":2}")) {
            request.setContent(input.getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> MerchantJsonBody.read(request, mapper)).isInstanceOf(BusinessException.class);
        }
    }
}
