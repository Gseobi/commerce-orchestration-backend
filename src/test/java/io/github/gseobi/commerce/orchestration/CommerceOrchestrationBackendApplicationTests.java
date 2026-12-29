package io.github.gseobi.commerce.orchestration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.context.SpringBootTest;

@ActiveProfiles("test")
@SpringBootTest
class CommerceOrchestrationBackendApplicationTests {

    @Test
    void contextLoads(@Autowired ApplicationContext context) {
        assertThat(context.containsBean("loopbackMetrics")).isFalse();
    }

}
