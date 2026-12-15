@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "admin::api",
                "common::api",
                "common::error",
                "common::web",
                "inventory::api",
                "merchant::api",
                "notification::api",
                "order::api",
                "config"
        }
)
package io.github.gseobi.commerce.orchestration.security;
