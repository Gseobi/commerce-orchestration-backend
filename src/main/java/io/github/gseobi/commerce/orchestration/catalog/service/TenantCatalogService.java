package io.github.gseobi.commerce.orchestration.catalog.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.gseobi.commerce.orchestration.catalog.api.CatalogOrderRead;
import io.github.gseobi.commerce.orchestration.catalog.api.CatalogSkuOwnership;
import io.github.gseobi.commerce.orchestration.catalog.api.TenantCatalogApplication;
import io.github.gseobi.commerce.orchestration.common.error.BusinessException;
import io.github.gseobi.commerce.orchestration.common.error.ErrorCode;
import io.github.gseobi.commerce.orchestration.merchant.api.ActiveMerchantAccess;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
class TenantCatalogService implements TenantCatalogApplication, CatalogOrderRead, CatalogSkuOwnership {

    private final ActiveMerchantAccess merchants;
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    @Override
    public Page search(long merchantId, String query, long after) {
        if (after < 0 || query.length() > 120 || query.indexOf(0) >= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST);
        }
        merchants.lockActiveMerchant(merchantId);
        var rows = jdbc.sql("""
                select s.id, s.product_id, p.name, s.sku_code, s.sellable, s.options
                from catalog_skus s join catalog_products p
                  on p.id = s.product_id and p.merchant_id = s.merchant_id
                where s.merchant_id = :merchant and s.id > :after
                  and (strpos(lower(p.name), lower(:term)) > 0
                    or strpos(lower(s.sku_code), lower(:term)) > 0)
                order by s.id limit 21
                """)
                .param("merchant", merchantId).param("after", after).param("term", query.strip())
                .query((row, index) -> new Item(row.getString("id"), row.getString("product_id"), row.getString("name"),
                        row.getString("sku_code"), row.getBoolean("sellable"), decode(row.getString("options")))).list();
        return rows.size() > 20 ? new Page(rows.subList(0, 20), rows.get(19).skuId()) : new Page(rows, null);
    }

    @Override
    public Created createProduct(long merchantId, String name, String code, BigDecimal price, String currency, Map<String, String> options) {
        long product = registerProduct(merchantId, name);
        long sku = registerSku(merchantId, product, code, price, currency, options);
        return new Created(Long.toString(product), Long.toString(sku));
    }

    @Override
    public void rename(long merchantId, long productId, String previousName, String name) {
        validateName(name);
        validateName(previousName);
        merchants.lockActiveMerchant(merchantId);
        int changed = jdbc.sql("""
                update catalog_products set name = :name
                where merchant_id = :merchant and id = :product and name = :previous
                """).param("name", name.strip()).param("merchant", merchantId)
                .param("product", productId).param("previous", previousName).update();
        if (changed != 1) {
            throw new BusinessException(ErrorCode.PRODUCT_NAME_CONFLICT);
        }
    }

    private static void validateName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 120 || name.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Product name must contain 1 to 120 characters");
        }
    }

    @Override
    public long registerProduct(long merchantId, String name) {
        validateName(name);
        merchants.lockActiveMerchant(merchantId);
        return jdbc.sql("""
                insert into catalog_products (merchant_id, name) values (:merchantId, :name) returning id
                """)
                .param("merchantId", merchantId)
                .param("name", name.strip())
                .query(Long.class)
                .single();
    }

    @Override
    public long registerSku(long merchantId, long productId, String skuCode, BigDecimal unitPrice, String currency) {
        return registerSku(merchantId, productId, skuCode, unitPrice, currency, Map.of());
    }

    @Override
    public long registerSku(long merchantId, long productId, String skuCode, BigDecimal unitPrice, String currency,
            Map<String, String> options) {
        String selection = encode(options);
        if (skuCode == null || !skuCode.matches("[A-Z0-9-]{1,64}")) {
            throw new IllegalArgumentException("SKU code must contain 1 to 64 uppercase letters, digits, or hyphens");
        }
        validateOffer(unitPrice, currency);
        merchants.lockActiveMerchant(merchantId);

        var product = jdbc.sql("""
                select id from catalog_products where merchant_id = :merchantId and id = :productId for share
                """)
                .param("merchantId", merchantId)
                .param("productId", productId)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, "Catalog product is unavailable"));

        return jdbc.sql("""
                insert into catalog_skus (merchant_id, product_id, sku_code, unit_price, currency, options)
                values (:merchantId, :productId, :skuCode, :unitPrice, :currency, cast(:options as jsonb))
                on conflict do nothing
                returning id
                """)
                .param("merchantId", merchantId)
                .param("productId", product)
                .param("skuCode", skuCode)
                .param("options", selection)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, selection.equals("{}") ? "SKU code already exists" : "SKU code or option selection already exists"));
    }

    @Override
    public Map<String, String> skuOptions(long merchantId, long skuId) {
        merchants.lockActiveMerchant(merchantId);
        String json = jdbc.sql("select options from catalog_skus where merchant_id = :merchant and id = :sku")
                .param("merchant", merchantId).param("sku", skuId)
                .query(String.class).optional().orElseThrow(TenantCatalogService::unavailableSku);
        return decode(json);
    }

    private Map<String, String> decode(String json) {
        try {
            return Map.copyOf(mapper.readValue(json, new TypeReference<Map<String, String>>() {}));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid stored SKU options", ex);
        }
    }

    private String encode(Map<String, String> options) {
        if (options == null || options.size() > 8) {
            throw new IllegalArgumentException("Expected at most eight SKU options");
        }
        Map<String, String> normalized = new HashMap<>();
        options.forEach((key, value) -> {
            if (normalized.putIfAbsent(label(key), label(value)) != null) {
                throw new IllegalArgumentException("Duplicate option name");
            }
        });
        try {
            return mapper.writeValueAsString(normalized);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Invalid SKU options", ex);
        }
    }

    private static String label(String input) {
        if (input == null || input.isBlank() || input.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("An option needs a printable name and value");
        }
        String label = Normalizer.normalize(input.strip(), Normalizer.Form.NFC);
        if (label.length() > 32) {
            throw new IllegalArgumentException("Option label exceeds 32 characters");
        }
        return label;
    }

    @Override
    public Offer offer(long merchantId, long skuId) {
        merchants.lockActiveMerchant(merchantId);
        return jdbc.sql("""
                select unit_price, currency, sellable, offer_version from catalog_skus
                where merchant_id = :merchantId and id = :skuId
                """)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .query((row, index) -> new Offer(row.getBigDecimal("unit_price"),
                        row.getString("currency"), row.getBoolean("sellable"), row.getLong("offer_version")))
                .optional()
                .orElseThrow(TenantCatalogService::unavailableSku);
    }

    @Override
    public void updateSkuOffer(long merchantId, long skuId, BigDecimal unitPrice, String currency, boolean sellable, long expectedVersion) {
        validateOffer(unitPrice, currency);
        merchants.lockActiveMerchant(merchantId);

        int updated = jdbc.sql("""
                update catalog_skus set unit_price = :unitPrice, currency = :currency, sellable = :sellable,
                    offer_version = offer_version + 1
                where merchant_id = :merchantId and id = :skuId and offer_version = :expected
                """)
                .param("unitPrice", unitPrice)
                .param("currency", currency)
                .param("sellable", sellable)
                .param("expected", expectedVersion)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .update();
        if (updated == 0) {
            offer(merchantId, skuId); // Keep missing and foreign SKUs indistinguishable.
            throw new BusinessException(ErrorCode.SKU_OFFER_CONFLICT);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SkuSnapshot lockSellableSku(long merchantId, long skuId) {
        merchants.lockActiveMerchant(merchantId);
        return jdbc.sql("""
                select s.id, s.sku_code, p.name, s.unit_price, s.currency
                from catalog_skus s
                join catalog_products p on p.merchant_id = s.merchant_id and p.id = s.product_id
                where s.merchant_id = :merchantId and s.id = :skuId and s.sellable
                for share of p, s
                """)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .query((row, index) -> new SkuSnapshot(row.getLong("id"), row.getString("sku_code"),
                        row.getString("name"), row.getBigDecimal("unit_price"), row.getString("currency")))
                .optional()
                .orElseThrow(TenantCatalogService::unavailableSku);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockOwnedSku(long merchantId, long skuId) {
        return jdbc.sql("""
                select id from catalog_skus
                where merchant_id = :merchantId and id = :skuId
                for key share
                """)
                .param("merchantId", merchantId)
                .param("skuId", skuId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    private static void validateOffer(BigDecimal unitPrice, String currency) {
        if (unitPrice == null || unitPrice.signum() <= 0 || unitPrice.scale() > 2
                || (long) unitPrice.precision() - unitPrice.scale() > 16) {
            throw new IllegalArgumentException("Unit price must fit positive numeric(18,2)");
        }
        if (currency == null || !currency.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Currency must contain three uppercase letters");
        }
    }

    private static BusinessException unavailableSku() {
        return new BusinessException(ErrorCode.BAD_REQUEST, "Catalog SKU is unavailable");
    }
}
