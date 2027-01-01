package com.ticketflow.eventservice;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;

@Configuration
public class InventoryClock {
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    HibernatePropertiesCustomizer validateCatalogueSchema() {
        return properties -> properties.put("hibernate.hbm2ddl.auto", "validate");
    }
}
