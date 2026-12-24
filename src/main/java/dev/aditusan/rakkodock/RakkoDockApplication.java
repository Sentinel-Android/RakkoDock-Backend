package dev.aditusan.rakkodock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class RakkoDockApplication {
    public static void main(String[] args) {
        SpringApplication.run(RakkoDockApplication.class, args);
    }
}
