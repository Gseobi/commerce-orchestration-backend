@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "admin::api",
                "catalog::api",
                "common::api",
                "common::error",
                "common::web",
                "inventory::api",
                "merchant::api",
                "notification::api",
                "order::api",
                "orchestration::financial",
                "orchestration::dashboard",
                "config"
        }
)
package io.github.gseobi.commerce.orchestration.security;
