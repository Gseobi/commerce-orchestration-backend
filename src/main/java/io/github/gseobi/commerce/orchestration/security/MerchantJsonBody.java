package io.github.gseobi.commerce.orchestration.security;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.MediaType;

final class MerchantJsonBody {
    private static final int MAX_BYTES = 1024;

    private MerchantJsonBody() {}

    static JsonNode read(HttpServletRequest request, ObjectMapper mapper) {
        return read(request, mapper, MAX_BYTES);
    }

    static JsonNode readCatalog(HttpServletRequest request, ObjectMapper mapper) {
        return read(request, mapper, 4096);
    }

    private static JsonNode read(HttpServletRequest request, ObjectMapper mapper, int limit) {
        try {
            String type = request.getContentType();
            if (type == null || !MediaType.APPLICATION_JSON.equalsTypeAndSubtype(MediaType.parseMediaType(type))
                    || request.getContentLengthLong() > limit) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            byte[] bytes = request.getInputStream().readNBytes(limit + 1);
            if (bytes.length > limit) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            JsonNode input = mapper.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                            DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .readValue(bytes);
            if (input == null || !input.isObject()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST);
            }
            return input;
        } catch (IOException | IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
    }
}
