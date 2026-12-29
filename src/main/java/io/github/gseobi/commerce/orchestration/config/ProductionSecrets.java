package io.github.gseobi.commerce.orchestration.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile({"prod", "production"})
class ProductionSecrets {
    // Validate before normal DataSource and Flyway singleton creation.
    @Bean
    static BeanFactoryPostProcessor requireProductionDatabasePassword(Environment environment) {
        return beanFactory -> {
            String password = environment.getProperty("spring.datasource.password");
            if (password == null || password.isBlank() || "commerce".equals(password.strip())) {
                throw new IllegalStateException("Production requires a non-default database password");
            }
        };
    }
}
