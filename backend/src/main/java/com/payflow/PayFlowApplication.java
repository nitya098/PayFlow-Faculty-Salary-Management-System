package com.payflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the PayFlow backend.
 *
 * <p>{@code @SpringBootApplication} turns on component scanning for {@code com.payflow}
 * and all sub-packages, plus Spring Boot auto-configuration.
 */
@SpringBootApplication
public class PayFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(PayFlowApplication.class, args);
    }
}
