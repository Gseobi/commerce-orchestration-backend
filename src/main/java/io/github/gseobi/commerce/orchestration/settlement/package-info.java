@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "common",
                "common::error",
                "notification::api"
        }
)
package io.github.gseobi.commerce.orchestration.settlement;
