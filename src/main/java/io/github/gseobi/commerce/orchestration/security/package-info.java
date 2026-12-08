@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "admin::api",
                "common::api",
                "common::error",
                "common::web",
                "merchant::api",
                "notification::api",
                "order::api",
                "config"
        }
)
package io.github.gseobi.commerce.orchestration.security;
