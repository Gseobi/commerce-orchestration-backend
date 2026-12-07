@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "admin::api",
                "common::api",
                "common::error",
                "common::web",
                "merchant::api",
                "order::api",
                "config"
        }
)
package io.github.gseobi.commerce.orchestration.security;
