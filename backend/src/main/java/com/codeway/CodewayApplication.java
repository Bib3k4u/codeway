package com.codeway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class CodewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(CodewayApplication.class, args);
    }
}
