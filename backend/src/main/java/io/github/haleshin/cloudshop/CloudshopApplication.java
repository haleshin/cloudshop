package io.github.haleshin.cloudshop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CloudshopApplication {

    public static void main(String[] args) {
        SpringApplication.run(CloudshopApplication.class, args);
    }
}
