package io.github.gseobi.commerce.orchestration.infrastructure.kafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.notification.api.TenantStockShortageNotifications;
import io.github.gseobi.commerce.orchestration.settlement.api.TenantSettlementRequests;
import org.junit.jupiter.api.Test;

class TenantEventReaderTest {
    @Test
    void rejectsAmbiguousOwnershipBeforeEitherConsumerWrites() throws Exception {
        var mapper = new ObjectMapper();
        var requests = mock(TenantSettlementRequests.class);
        var notifications = mock(TenantStockShortageNotifications.class);
        var settlement = new TenantSettlementListener(mapper, requests);
        var stock = new TenantStockShortageListener(mapper, notifications);
        for (String id : new String[]{"1,\"merchantId\":2", "\"2\"", "2.0", "null", "9223372036854775808"}) {
            String prefix = "{\"merchantId\":" + id + ",\"orderId\":3";
            assertThatThrownBy(() -> settlement.receive(prefix + "}")).isInstanceOf(Exception.class);
            assertThatThrownBy(() -> stock.receive(prefix + """
                    ,"storeId":1,"skuId":1,"movementId":4,"threshold":3,"availableBefore":4,"availableAfter":2}
                    """)).isInstanceOf(Exception.class);
        }
        verifyNoInteractions(requests, notifications);
        settlement.receive("{\"merchantId\":2,\"orderId\":3}");
        verify(requests).request(2L, 3L);
    }
}
