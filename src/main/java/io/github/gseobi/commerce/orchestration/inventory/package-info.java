@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {"catalog::api", "common::error", "merchant::api", "outbox::api"}
)
package io.github.gseobi.commerce.orchestration.inventory;
