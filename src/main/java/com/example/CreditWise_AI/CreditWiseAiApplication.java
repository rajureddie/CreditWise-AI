package com.example.CreditWise_AI;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CreditWiseAiApplication {

	public static void main(String[] args) {
		SpringApplication.run(CreditWiseAiApplication.class, args);
	}

}
