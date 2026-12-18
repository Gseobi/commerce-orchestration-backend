package io.github.gseobi.commerce.orchestration.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.Test;

class RuntimeBaselineTest {
    @Test
    void distinguishesSecurityPatchFromBuildNumber() {
        RuntimeBaseline.verify(Runtime.Version.parse("21.0.13.1+2-LTS"));
        RuntimeBaseline.verify(Runtime.Version.parse("21.0.14+1"));
        for (String version : java.util.List.of("21.0.12+8", "21.0.13+9", "21.0.14-ea+1")) {
            assertThatThrownBy(() -> RuntimeBaseline.verify(Runtime.Version.parse(version)))
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}
