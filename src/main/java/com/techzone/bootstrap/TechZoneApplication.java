package com.techzone.bootstrap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "techzone")
@AutoConfigurationPackage(basePackages = "techzone")
public class TechZoneApplication {

    public static void main(String[] args) throws Exception {
        if(java.util.Arrays.stream(args).anyMatch(a->a.startsWith("--techzone.catalog.command="))) {
            CatalogImportCli.main(args);
            return;
        }
        SpringApplication.run(TechZoneApplication.class, args);
    }
}
