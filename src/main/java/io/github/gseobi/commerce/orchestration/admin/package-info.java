@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "common::api",
                "common::metrics",
                "audit::api",
                "merchant::api",
                "order::api",
                "notification::api",
                "outbox::api"
        }
)
package io.github.gseobi.commerce.orchestration.admin;
