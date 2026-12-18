@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "common",
                "common::error",
                "common::metrics",
                "merchant::api",
                "config"
        }
)
package io.github.gseobi.commerce.orchestration.outbox;
