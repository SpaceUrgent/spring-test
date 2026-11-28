package io.spaceurgent.healt.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@EnableConfigurationProperties(Config.class)
@SpringBootApplication
public class HealtDemoApplication {

	static void main(String[] args) {
		SpringApplication.run(HealtDemoApplication.class, args);
	}
}
