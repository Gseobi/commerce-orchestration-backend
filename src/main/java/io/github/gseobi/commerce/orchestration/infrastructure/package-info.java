@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "common",
                "config",
                "outbox::api",
                "notification::api",
                "settlement::api"
        }
)
package io.github.gseobi.commerce.orchestration.infrastructure;
