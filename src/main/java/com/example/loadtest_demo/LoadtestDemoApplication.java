package com.example.loadtest_demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import com.example.loadtest_demo.monitoring.MonitoringProperties;
import com.example.loadtest_demo.monitoring.RuntimeIdentity;

@EnableConfigurationProperties(MonitoringProperties.class)
@SpringBootApplication
public class LoadtestDemoApplication {

	@Bean
	RuntimeIdentity runtimeIdentity(MonitoringProperties properties) {
		return new RuntimeIdentity(properties);
	}

	public static void main(String[] args) {
		SpringApplication.run(LoadtestDemoApplication.class, args);
	}

}
