@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {
                "common",
                "common::error",
                "config",
                "merchant::api"
        }
)
package io.github.gseobi.commerce.orchestration.payment;
