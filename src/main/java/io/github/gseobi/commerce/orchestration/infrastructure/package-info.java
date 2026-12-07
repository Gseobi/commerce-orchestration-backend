@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "common",
                "config",
                "outbox::api",
                "settlement::api"
        }
)
package io.github.gseobi.commerce.orchestration.infrastructure;
