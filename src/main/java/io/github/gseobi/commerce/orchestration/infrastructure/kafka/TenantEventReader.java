package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

final class TenantEventReader {
    private TenantEventReader() {}

    static <T> T read(ObjectMapper mapper, String payload, Class<T> contract) throws JsonProcessingException {
        if (payload == null) {
            throw new IllegalArgumentException("Missing event");
        }
        JsonNode root = mapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readValue(payload);
        var fields = contract.getRecordComponents();
        if (root == null || !root.isObject() || root.size() != fields.length) {
            throw new IllegalArgumentException("Unexpected event shape");
        }
        // Both supported contracts consist exclusively of long-valued fields.
        for (var field : fields) {
            var value = root.path(field.getName());
            if (!value.isIntegralNumber() || !value.canConvertToLong()) {
                throw new IllegalArgumentException("Invalid event field");
            }
        }
        return mapper.treeToValue(root, contract);
    }
}
