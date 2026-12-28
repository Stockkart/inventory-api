package com.inventory.app;

import io.github.cdimascio.dotenv.Dotenv;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = {
    "com.inventory.*"
})
@ConfigurationPropertiesScan(basePackages = "com.inventory")
@EnableMongoRepositories(basePackages = {
    "com.inventory.product.domain.repository",
    "com.inventory.plan.domain.repository",
    "com.inventory.pricing.domain.repository",
    "com.inventory.user.domain.repository",
    "com.inventory.shopvoucher.domain.repository",
    "com.inventory.reminders.domain.repository",
    "com.inventory.notifications.domain.repository",
    "com.inventory.credit.domain.repository",
    "com.inventory.accounting.domain.repository",
    "com.inventory.resource.domain.repository",
    "com.inventory.hr.domain.repository",
    "com.inventory.taxation.gstin",
    "com.inventory.plugins.medical.domain",
    "com.inventory.plugins.grocery.domain.repository",
    "com.inventory.plugins.sports.domain",
    "com.inventory.plugins.cafe.domain"
})
@EnableAsync
@EnableScheduling
@Slf4j
public class AppApplication {

  public static void main(String[] args) {
    // Load .env file if it exists
    try {
      Dotenv dotenv = Dotenv.configure()
          .directory("./")  // Look for .env in project root
          .ignoreIfMissing()  // Don't fail if .env doesn't exist
          .load();

      // Set system properties from .env file
      dotenv.entries().forEach(entry -> {
        System.setProperty(entry.getKey(), entry.getValue());
      });
    } catch (Exception e) {
      // If .env file doesn't exist, continue with default values
      System.out.println("No .env file found, using default/system properties");
    }

    SpringApplication.run(AppApplication.class, args);
  }

  @Bean
  CommandLineRunner logDbUri(@Value("${spring.data.mongodb.uri}") String mongoUri) {
    return args -> {
      // Mask password in URI for security
      String maskedUri = mongoUri.replaceAll("://[^:]+:[^@]+@", "://*****:*****@");
      log.info("MongoDB URI: {}", maskedUri);
    };
  }

}